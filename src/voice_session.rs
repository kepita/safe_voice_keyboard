use std::sync::{Arc, Mutex};

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use jni::objects::{GlobalRef, JObject};
use jni::JNIEnv;

use crate::engine::{self, notify_error, notify_status};
use crate::status::Status;

pub struct SendStream(#[allow(dead_code)] pub cpal::Stream);
unsafe impl Send for SendStream {}
unsafe impl Sync for SendStream {}

pub struct VoiceSessionState {
    pub stream: Option<SendStream>,
    pub audio_buffer: Arc<Mutex<Vec<f32>>>,
    pub jvm: Arc<jni::JavaVM>,
    pub target_ref: GlobalRef,
    pub last_level_sent: Arc<Mutex<std::time::Instant>>,
    /// The lead phrase of the language on the key, if any (see [`crate::lead`]).
    pub lead: Option<crate::lead::LeadPhrase>,
}

/// Loads the model of the language on the key in the background unless it
/// is loaded and up to date, so it is ready by the time the recording stops.
///
/// Skipped while a load is already running: several triggers fire
/// together (the model choice and the recording start), and a second
/// loader would only wait for the first and report "Waiting for model...",
/// which the keyboard shows as busy in the middle of the recording.
fn preload(state: &VoiceSessionState) {
    preload_b(state);
    if engine::is_current() || engine::is_loading() {
        return;
    }
    let jvm = state.jvm.clone();
    let target_ref = state.target_ref.clone();
    std::thread::spawn(move || {
        let _ = engine::ensure_loaded_from_thread(&jvm, &target_ref);
    });
}

/// Transcription A/B with another model as B: load it beside A ahead of
/// the recording's end (then it stays loaded while the test is on).
fn preload_b(state: &VoiceSessionState) {
    let jvm = state.jvm.clone();
    let target_ref = state.target_ref.clone();
    std::thread::spawn(move || {
        let Ok(mut env) = jvm.attach_current_thread() else { return };
        let obj = target_ref.as_obj();
        let Ok(dir) = crate::assets::files_dir(&mut env, obj) else { return };
        match crate::ab::config(&dir) {
            Some(crate::ab::B::Model(model)) => {
                if let Err(e) = crate::ab::engine_for(&mut env, obj, &dir, &model) {
                    log::warn!("transcription A/B: B's model failed to load: {}", e);
                }
            }
            Some(_) => crate::ab::release(),
            None => crate::ab::release(),
        }
    });
}

fn notify_level(env: &mut JNIEnv, obj: &JObject, level: f32) {
    let _ = env.call_method(obj, "onAudioLevel", "(F)V", &[level.into()]);
}

fn notify_text(env: &mut JNIEnv, obj: &JObject, text: &str) {
    if let Ok(jtxt) = env.new_string(text) {
        let _ = env.call_method(
            obj,
            "onTextTranscribed",
            "(Ljava/lang/String;)V",
            &[(&jtxt).into()],
        );
    }
}

/// Sets up a session and loads the model in the background.
pub fn init_session(env: JNIEnv, target: JObject) -> VoiceSessionState {
    android_logger::init_once(
        android_logger::Config::default().with_max_level(log::LevelFilter::Info),
    );

    let vm = env.get_java_vm().expect("Failed to get JavaVM");
    let vm_arc = Arc::new(vm);
    let target_ref = env.new_global_ref(&target).expect("Failed to ref target");

    let state = VoiceSessionState {
        stream: None,
        audio_buffer: Arc::new(Mutex::new(Vec::new())),
        jvm: vm_arc.clone(),
        target_ref: target_ref.clone(),
        last_level_sent: Arc::new(Mutex::new(std::time::Instant::now())),
        lead: None,
    };

    preload(&state);
    state
}

/// The language on the key changed (and with it maybe the model). Allowed
/// until the recording stops; a new model starts loading right away (if it
/// isn't already), so it is ready when the user stops speaking.
pub fn model_changed(state: &mut VoiceSessionState) {
    preload(state);
}

/// Begin microphone capture, until the user taps to stop. False when the
/// microphone can't be opened: nothing is being recorded, and the keyboard
/// says so (it isn't an error of the engine, so no status either).
///
/// Another app or a call using it is an error here up to Android 9 only.
/// From Android 10 it opens all the same, and hears digital silence: the
/// keyboard sees that by the levels (`VoiceState.isSilent`).
pub fn start_recording(mut env: JNIEnv, state: &mut VoiceSessionState) -> bool {
    state.stream = None;
    let host = cpal::default_host();
    let Some(device) = host.default_input_device() else {
        log::error!("no microphone available");
        return false;
    };

    let config = cpal::StreamConfig {
        channels: 1,
        sample_rate: cpal::SampleRate(16000),
        buffer_size: cpal::BufferSize::Default,
    };

    state.audio_buffer.lock().unwrap().clear();
    let buffer_clone = state.audio_buffer.clone();

    let jvm = state.jvm.clone();
    let target_ref = state.target_ref.clone();
    let last_sent = state.last_level_sent.clone();

    let stream = device.build_input_stream(
        &config,
        move |data: &[f32], _: &_| {
            buffer_clone.lock().unwrap().extend_from_slice(data);

            // compute RMS
            let mut sum = 0.0f32;
            for &x in data {
                sum += x * x;
            }
            let rms = (sum / (data.len().max(1) as f32)).sqrt();
            let level = (rms * 6.0).clamp(0.0, 1.0);

            // throttle updates
            let mut last = last_sent.lock().unwrap();
            if last.elapsed() >= std::time::Duration::from_millis(50) {
                *last = std::time::Instant::now();

                if let Ok(mut env) = jvm.attach_current_thread() {
                    let obj = target_ref.as_obj();
                    notify_level(&mut env, obj, level);
                }
            }
        },
        |e| log::error!("Stream err: {}", e),
        None,
    );

    let playing = stream.map_err(|e| e.to_string()).and_then(|s| match s.play() {
        Ok(()) => Ok(s),
        Err(e) => Err(e.to_string()),
    });
    match playing {
        Ok(s) => {
            state.stream = Some(SendStream(s));
            notify_status(&mut env, state.target_ref.as_obj(), Status::Listening, "Listening...");

            // The chosen model isn't loaded yet, or settings changed in the
            // app since this process loaded it: load while the user speaks
            // rather than after.
            preload(state);
            true
        }
        Err(e) => {
            log::error!("failed to open microphone: {}", e);
            false
        }
    }
}

pub fn stop_recording(mut env: JNIEnv, state: &mut VoiceSessionState) {
    // Drop the stream to stop recording.
    state.stream = None;

    let buffer = state.audio_buffer.lock().unwrap().clone();

    // Guard against empty buffer (mic permission denied, instant stop, etc.)
    if buffer.is_empty() {
        notify_error(
            &mut env,
            state.target_ref.as_obj(),
            "no audio recorded. Check microphone permissions.",
        );
        return;
    }

    let jvm = state.jvm.clone();
    let target_ref = state.target_ref.clone();
    // The choice is final now: the language on the key at stop transcribes,
    // after its lead phrase if it has one.
    let lead = state.lead.clone();

    notify_status(&mut env, target_ref.as_obj(), Status::Transcribing, "Transcribing...");

    std::thread::spawn(move || {
        let mut env = match jvm.attach_current_thread() {
            Ok(e) => e,
            Err(_) => return,
        };
        let obj = target_ref.as_obj();

        // Wait for the engine if it is still loading, or reload it if the
        // model settings changed since it was loaded.
        if !engine::is_current() {
            if let Err(_) = engine::ensure_loaded(&mut env, obj) {
                return;
            }
        }

        if let Some(eng_arc) = engine::get_engine() {
            engine::apply_language(true);
            // Developer mode's transcription A/B: B as well, on the same audio.
            let files_dir = crate::assets::files_dir(&mut env, obj).ok();
            let ab = files_dir.as_deref().and_then(crate::ab::config);
            if ab.is_none() {
                // Off: B's model, if one was kept, goes.
                crate::ab::release();
            }
            // B gets the same recording after A (a copy only while the test is on).
            let for_b = if ab.is_some() { Some(buffer.clone()) } else { None };
            let started = std::time::Instant::now();
            let res = engine::transcribe_speech(&eng_arc, buffer, lead.as_ref());
            let secs_a = started.elapsed().as_secs_f32();

            match (res, ab) {
                (Ok(text), None) => {
                    notify_status(&mut env, obj, Status::Ready, "Ready");
                    notify_text(&mut env, obj, &text);
                }
                (Err(e), None) => notify_error(&mut env, obj, &e),
                (res_a, Some(b)) => {
                    notify_status(&mut env, obj, Status::Ready, "Ready");
                    let text_a = res_a.as_deref().unwrap_or("");
                    if !notify_ab(&mut env, obj, 0, text_a, if res_a.is_ok() { secs_a } else { f32::NAN }) {
                        // No A/B on this screen (or this build): A's text goes in as usual.
                        notify_text(&mut env, obj, text_a);
                        return;
                    }
                    let (text_b, secs_b) = transcribe_b(&mut env, obj, files_dir.as_deref(), &eng_arc, &b,
                        for_b.unwrap_or_default(), lead.as_ref());
                    notify_ab(&mut env, obj, 1, &text_b, secs_b);
                }
            }
        } else {
            notify_error(&mut env, obj, "model not loaded");
        }
    });
}

/// Transcription A/B's B on the same audio: its text ("" when it failed)
/// and its time, without loading its model.
fn transcribe_b(
    env: &mut JNIEnv,
    obj: &JObject,
    files_dir: Option<&std::path::Path>,
    a: &Arc<Mutex<engine::Engine>>,
    b: &crate::ab::B,
    buffer: Vec<f32>,
    lead: Option<&crate::lead::LeadPhrase>,
) -> (String, f32) {
    use crate::ab::B;
    let (engine, lead, hint) = match b {
        B::NoPhrase => (a.clone(), None, true),
        B::NoHint => (a.clone(), lead, false),
        B::Model(model) => {
            let Some(dir) = files_dir else { return (String::new(), f32::NAN) };
            match crate::ab::engine_for(env, obj, dir, model) {
                Ok(e) => {
                    engine::apply_language_to(&e, dir);
                    (e, lead, true)
                }
                Err(err) => {
                    log::warn!("transcription A/B: B's model failed to load: {}", err);
                    return (String::new(), f32::NAN);
                }
            }
        }
    };
    let started = std::time::Instant::now();
    let res = if hint {
        engine::transcribe_speech(&engine, buffer, lead)
    } else {
        engine::transcribe_speech_without_hint(&engine, buffer, lead)
    };
    let secs = started.elapsed().as_secs_f32();
    match res {
        Ok(text) => (text, secs),
        Err(err) => {
            log::warn!("transcription A/B: B failed: {}", err);
            (String::new(), f32::NAN)
        }
    }
}

/// One side of transcription A/B: `which` 0 for A, 1 for B, its text and
/// time (NaN: failed). False when the keyboard didn't take it.
fn notify_ab(env: &mut JNIEnv, obj: &JObject, which: i32, text: &str, secs: f32) -> bool {
    let Ok(jtxt) = env.new_string(text) else { return false };
    let ok = env
        .call_method(obj, "onAbTranscribed", "(ILjava/lang/String;F)V", &[which.into(), (&jtxt).into(), secs.into()])
        .is_ok();
    if !ok {
        // A Java exception left pending would break the next call.
        let _ = env.exception_clear();
        log::warn!("transcription A/B: the keyboard didn't take side {}", which);
    }
    ok
}

pub fn cancel_recording(mut env: JNIEnv, state: &mut VoiceSessionState) {
    state.stream = None;
    state.audio_buffer.lock().unwrap().clear();
    notify_status(&mut env, state.target_ref.as_obj(), Status::Canceled, "Canceled");
}
