use std::sync::{Arc, Mutex};

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use jni::objects::{GlobalRef, JObject};
use jni::JNIEnv;

use crate::engine::{self, Slot};

pub struct SendStream(#[allow(dead_code)] pub cpal::Stream);
unsafe impl Send for SendStream {}
unsafe impl Sync for SendStream {}

pub struct VoiceSessionState {
    pub stream: Option<SendStream>,
    pub audio_buffer: Arc<Mutex<Vec<f32>>>,
    pub jvm: Arc<jni::JavaVM>,
    pub target_ref: GlobalRef,
    pub last_level_sent: Arc<Mutex<std::time::Instant>>,
    /// The user's model choice: the English model instead of the main
    /// (international) one. Can change at any time while recording; the
    /// value at stop decides which model transcribes.
    pub use_english: bool,
}

/// The slot to transcribe with for a requested English/international
/// choice: English only if an English model is selected at all.
fn chosen_slot(env: &mut JNIEnv, target: &JObject, use_english: bool) -> Slot {
    if use_english && engine::english_configured(env, target) {
        Slot::English
    } else {
        Slot::Main
    }
}

/// Loads the engine of `slot` in the background unless it is loaded and up
/// to date, so it is ready by the time the recording stops.
///
/// Skipped while a load of `slot` is already running: several triggers fire
/// together (the model choice and the recording start), and a second
/// loader would only wait for the first and report "Waiting for model...",
/// which the keyboard shows as busy in the middle of the recording.
fn preload(state: &VoiceSessionState, slot: Slot) {
    if engine::is_current_slot(slot) || engine::is_loading(slot) {
        return;
    }
    let jvm = state.jvm.clone();
    let target_ref = state.target_ref.clone();
    std::thread::spawn(move || {
        let _ = engine::ensure_loaded_slot_from_thread(&jvm, &target_ref, slot);
    });
}

fn notify_status(env: &mut JNIEnv, obj: &JObject, msg: &str) {
    if let Ok(jmsg) = env.new_string(msg) {
        let _ = env.call_method(
            obj,
            "onStatusUpdate",
            "(Ljava/lang/String;)V",
            &[(&jmsg).into()],
        );
    }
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

/// Sets up a session and loads the model of the initial choice
/// (`use_english`) in the background.
pub fn init_session(mut env: JNIEnv, target: JObject, use_english: bool) -> VoiceSessionState {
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
        use_english,
    };

    let slot = chosen_slot(&mut env, &target, use_english);
    preload(&state, slot);
    state
}

/// Switches between the English and the international model. Allowed until
/// the recording stops; the newly chosen model starts loading right away
/// (if it isn't already), so it is ready when the user stops speaking.
pub fn set_model_choice(mut env: JNIEnv, state: &mut VoiceSessionState, use_english: bool) {
    state.use_english = use_english;
    let slot = chosen_slot(&mut env, state.target_ref.as_obj(), use_english);
    log::info!("voice input model: {:?}", slot);
    preload(state, slot);
}

/// Begin microphone capture, until the user taps to stop.
pub fn start_recording(mut env: JNIEnv, state: &mut VoiceSessionState) {
    let host = cpal::default_host();
    let device = match host.default_input_device() {
        Some(d) => d,
        None => {
            notify_status(
                &mut env,
                state.target_ref.as_obj(),
                "Error: no microphone available. Check permissions.",
            );
            return;
        }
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

    match stream {
        Ok(s) => {
            s.play().ok();
            state.stream = Some(SendStream(s));
            notify_status(&mut env, state.target_ref.as_obj(), "Listening...");

            // The chosen model isn't loaded yet, or settings changed in the
            // app since this process loaded it: load while the user speaks
            // rather than after.
            let slot = chosen_slot(&mut env, state.target_ref.as_obj(), state.use_english);
            preload(state, slot);
        }
        Err(e) => {
            notify_status(
                &mut env,
                state.target_ref.as_obj(),
                &format!("Error: failed to open microphone: {}", e),
            );
        }
    }
}

pub fn stop_recording(mut env: JNIEnv, state: &mut VoiceSessionState) {
    // Drop the stream to stop recording.
    state.stream = None;

    let buffer = state.audio_buffer.lock().unwrap().clone();

    // Guard against empty buffer (mic permission denied, instant stop, etc.)
    if buffer.is_empty() {
        notify_status(
            &mut env,
            state.target_ref.as_obj(),
            "Error: no audio recorded. Check microphone permissions.",
        );
        return;
    }

    let jvm = state.jvm.clone();
    let target_ref = state.target_ref.clone();
    // The choice is final now: the model selected at stop transcribes.
    let slot = chosen_slot(&mut env, target_ref.as_obj(), state.use_english);

    notify_status(&mut env, target_ref.as_obj(), "Transcribing...");

    std::thread::spawn(move || {
        let mut env = match jvm.attach_current_thread() {
            Ok(e) => e,
            Err(_) => return,
        };
        let obj = target_ref.as_obj();

        // Wait for the engine if it is still loading, or reload it if the
        // model settings changed since it was loaded.
        if !engine::is_current_slot(slot) {
            if let Err(_) = engine::ensure_loaded_slot(&mut env, obj, slot) {
                return;
            }
        }

        if let Some(eng_arc) = engine::get_engine_slot(slot) {
            let res = engine::transcribe_speech(&eng_arc, buffer);

            match res {
                Ok(text) => {
                    notify_status(&mut env, obj, "Ready");
                    notify_text(&mut env, obj, &text);
                }
                Err(e) => notify_status(&mut env, obj, &format!("Error: {}", e)),
            }
            // Only the model just used stays in memory.
            engine::release_other(slot);
        } else {
            notify_status(&mut env, obj, "Error: model not loaded");
        }
    });
}

pub fn cancel_recording(mut env: JNIEnv, state: &mut VoiceSessionState) {
    state.stream = None;
    state.audio_buffer.lock().unwrap().clear();
    notify_status(&mut env, state.target_ref.as_obj(), "Canceled");
}
