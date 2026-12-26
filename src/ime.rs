use jni::objects::{JClass, JObject};
use jni::JNIEnv;
use once_cell::sync::Lazy;
use std::sync::Mutex;

use crate::voice_session::{self, VoiceSessionState};

static IME_STATE: Lazy<Mutex<Option<VoiceSessionState>>> = Lazy::new(|| Mutex::new(None));

#[no_mangle]
pub unsafe extern "system" fn Java_dev_notune_transcribe_RustInputMethodService_initNative(
    env: JNIEnv,
    _class: JClass,
    service: JObject,
) {
    let state = voice_session::init_session(env, service);
    *IME_STATE.lock().unwrap() = Some(state);
}

/// Only clears the session if it belongs to `service`.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_notune_transcribe_RustInputMethodService_cleanupNative(
    env: JNIEnv,
    _class: JClass,
    service: JObject,
) {
    let mut guard = IME_STATE.lock().unwrap();
    if guard
        .as_ref()
        .is_some_and(|s| env.is_same_object(&s.target_ref, &service).unwrap_or(false))
    {
        *guard = None;
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_notune_transcribe_RustInputMethodService_startRecording(
    env: JNIEnv,
    _class: JClass,
) -> jni::sys::jboolean {
    let mut guard = IME_STATE.lock().unwrap();
    guard.as_mut().is_some_and(|state| voice_session::start_recording(env, state)).into()
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_notune_transcribe_RustInputMethodService_stopRecording(
    env: JNIEnv,
    _class: JClass,
) {
    let mut guard = IME_STATE.lock().unwrap();
    if let Some(state) = guard.as_mut() {
        voice_session::stop_recording(env, state);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_notune_transcribe_RustInputMethodService_cancelRecording(
    env: JNIEnv,
    _class: JClass,
) {
    let mut guard = IME_STATE.lock().unwrap();
    if let Some(state) = guard.as_mut() {
        voice_session::cancel_recording(env, state);
    }
}

/// The language on the key changed, and with it maybe the model (the app
/// rewrote the model files); may happen while recording.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_notune_transcribe_RustInputMethodService_modelChanged(
    _env: JNIEnv,
    _class: JClass,
) {
    let mut guard = IME_STATE.lock().unwrap();
    if let Some(state) = guard.as_mut() {
        voice_session::model_changed(state);
    }
}

/// The lead phrase of the language on the key (its audio, 16 kHz mono, and
/// its text), or none: `samples` null. Set before each recording and when
/// the language changes.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_notune_transcribe_RustInputMethodService_setLeadPhrase(
    mut env: JNIEnv,
    _class: JClass,
    samples: jni::objects::JFloatArray,
    text: jni::objects::JString,
) {
    let lead = if samples.is_null() || text.is_null() {
        None
    } else {
        let len = env.get_array_length(&samples).unwrap_or(0) as usize;
        let mut buffer = vec![0.0f32; len];
        let text: Option<String> = env.get_string(&text).ok().map(|s| s.into());
        match text {
            Some(text) if len > 0 && env.get_float_array_region(&samples, 0, &mut buffer).is_ok() => {
                Some(crate::lead::LeadPhrase { samples: buffer, text })
            }
            _ => None,
        }
    };
    let mut guard = IME_STATE.lock().unwrap();
    if let Some(state) = guard.as_mut() {
        state.lead = lead;
    }
}

/// The dictionary hint: your words for the language on the key, for the
/// models that take a prompt or a vocabulary (Whisper, Parakeet…). Set before each
/// recording and when the language changes; held in memory only.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_notune_transcribe_RustInputMethodService_setDictionaryHint(
    mut env: JNIEnv,
    _class: JClass,
    words: jni::objects::JObjectArray,
) {
    let mut out = Vec::new();
    if !words.is_null() {
        let n = env.get_array_length(&words).unwrap_or(0);
        for i in 0..n {
            let Ok(item) = env.get_object_array_element(&words, i) else { continue };
            // Given back at once: of a thousand words they would pile up until the call returns.
            let item = env.auto_local(jni::objects::JString::from(item));
            let word: Option<String> = env.get_string(&item).ok().map(|w| w.into());
            if let Some(w) = word {
                out.push(w);
            }
        }
    }
    crate::engine::set_dictionary_words(out);
}
