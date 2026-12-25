//! Every call into the app (Java), by the method's name: each must be in
//! `app/proguard-rules.pro` with the same parameters (`JniCallbacksTest`).

use jni::objects::JObject;
use jni::JNIEnv;

use crate::status::Status;

/// Tells the app (the keyboard or a screen) what the engine is doing.
/// `text` is for showing: the app goes by the code.
pub fn notify_status(env: &mut JNIEnv, obj: &JObject, status: Status, text: &str) {
    if let Ok(jtext) = env.new_string(text) {
        let _ = env.call_method(
            obj,
            "onStatusUpdate",
            "(ILjava/lang/String;)V",
            &[status.code().into(), (&jtext).into()],
        );
    }
}

/// Something went wrong: `Error: ` and what.
pub fn notify_error(env: &mut JNIEnv, obj: &JObject, what: &str) {
    notify_status(env, obj, Status::Error, &format!("Error: {}", what));
}

/// How loud the microphone hears you now, 0 to 1.
pub fn notify_level(env: &mut JNIEnv, obj: &JObject, level: f32) {
    let _ = env.call_method(obj, "onAudioLevel", "(F)V", &[level.into()]);
}

/// A dictation's text.
pub fn notify_text(env: &mut JNIEnv, obj: &JObject, text: &str) {
    if let Ok(jtxt) = env.new_string(text) {
        let _ = env.call_method(
            obj,
            "onTextTranscribed",
            "(Ljava/lang/String;)V",
            &[(&jtxt).into()],
        );
    }
}

/// One side of transcription A/B: `which` 0 for A, 1 for B, its text and
/// time (NaN: failed). False when the keyboard didn't take it.
pub fn notify_ab(env: &mut JNIEnv, obj: &JObject, which: i32, text: &str, secs: f32) -> bool {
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

/// Reports a finished benchmark run back to `ModelsActivity.onBenchmarkResult`.
/// `error` is empty on success.
pub fn notify_benchmark(
    env: &mut JNIEnv,
    activity: &JObject,
    audio_secs: f32,
    compute_secs: f32,
    error: &str,
) {
    if let Ok(jerr) = env.new_string(error) {
        let _ = env.call_method(
            activity,
            "onBenchmarkResult",
            "(FFLjava/lang/String;)V",
            &[audio_secs.into(), compute_secs.into(), (&jerr).into()],
        );
    }
}
