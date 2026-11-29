use crate::engine;
use jni::objects::{JClass, JObject};
use jni::JNIEnv;
use std::sync::Arc;

/// Called after the user changes the model selection (or language hint):
/// drops the current engine and reloads with the new selection, reporting
/// progress via the activity's `onStatusUpdate` callback.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_notune_transcribe_ModelsActivity_reloadModelNative(
    env: JNIEnv,
    _class: JClass,
    activity: JObject,
) {
    reload_main_model(env, activity);
}

/// Same reload for the main screen (after the CPU thread count changes).
#[no_mangle]
pub unsafe extern "system" fn Java_dev_notune_transcribe_MainActivity_reloadModelNative(
    env: JNIEnv,
    _class: JClass,
    activity: JObject,
) {
    reload_main_model(env, activity);
}

fn reload_main_model(env: JNIEnv, activity: JObject) {
    android_logger::init_once(
        android_logger::Config::default().with_max_level(log::LevelFilter::Info),
    );
    let vm = match env.get_java_vm() {
        Ok(vm) => Arc::new(vm),
        Err(_) => return,
    };
    let activity_ref = match env.new_global_ref(&activity) {
        Ok(r) => r,
        Err(_) => return,
    };
    std::thread::spawn(move || {
        // Only the main model is reloaded right away; a stale English engine
        // is dropped and reloaded the next time voice input uses it.
        engine::reset(engine::Slot::Main);
        let _ = engine::ensure_loaded_from_thread(&vm, &activity_ref);
    });
}

/// Reports a finished benchmark run back to `ModelsActivity.onBenchmarkResult`.
/// `error` is empty on success.
fn deliver_benchmark_result(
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

/// Benchmark: transcribes the given samples once on a worker thread with the
/// international (main) or English model and calls back with audio seconds vs
/// compute seconds. Engine loading (if it is still in progress) is waited for
/// but not counted into the measured time.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_notune_transcribe_ModelsActivity_benchmarkNative(
    env: JNIEnv,
    _class: JClass,
    activity: JObject,
    samples: jni::objects::JFloatArray,
    length: jni::sys::jint,
    use_english: jni::sys::jboolean,
) {
    let slot = if use_english != 0 {
        engine::Slot::English
    } else {
        engine::Slot::Main
    };
    let len = length as usize;
    let mut buffer = vec![0.0f32; len];
    if len == 0 || env.get_float_array_region(&samples, 0, &mut buffer).is_err() {
        return;
    }

    let vm = match env.get_java_vm() {
        Ok(vm) => Arc::new(vm),
        Err(_) => return,
    };
    let activity_ref = match env.new_global_ref(&activity) {
        Ok(r) => r,
        Err(_) => return,
    };

    std::thread::spawn(move || {
        let mut env = match vm.attach_current_thread() {
            Ok(e) => e,
            Err(_) => return,
        };
        let audio_secs = buffer.len() as f32 / 16_000.0;

        if let Err(e) = engine::ensure_loaded_slot_from_thread(&vm, &activity_ref, slot) {
            deliver_benchmark_result(&mut env, &activity_ref.as_obj(), audio_secs, 0.0, &e);
            return;
        }
        let engine_arc = match engine::get_engine_slot(slot) {
            Some(e) => e,
            None => {
                deliver_benchmark_result(
                    &mut env,
                    &activity_ref.as_obj(),
                    audio_secs,
                    0.0,
                    "model not loaded",
                );
                return;
            }
        };

        let started = std::time::Instant::now();
        let result = engine::transcribe_shared(&engine_arc, buffer);
        let compute_secs = started.elapsed().as_secs_f32();

        match result {
            Ok(text) => {
                log::info!(
                    "benchmark: {:.1}s audio in {:.2}s -> {:?}",
                    audio_secs,
                    compute_secs,
                    text
                );
                deliver_benchmark_result(
                    &mut env,
                    &activity_ref.as_obj(),
                    audio_secs,
                    compute_secs,
                    "",
                );
            }
            Err(e) => {
                deliver_benchmark_result(&mut env, &activity_ref.as_obj(), audio_secs, 0.0, &e);
            }
        }
    });
}
