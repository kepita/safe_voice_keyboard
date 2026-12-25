use crate::callbacks::notify_benchmark;
use crate::{assets, engine, loader};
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
    crate::init_logging();
    let vm = match env.get_java_vm() {
        Ok(vm) => Arc::new(vm),
        Err(_) => return,
    };
    let activity_ref = match env.new_global_ref(&activity) {
        Ok(r) => r,
        Err(_) => return,
    };
    std::thread::spawn(move || {
        loader::reset();
        let _ = loader::ensure_loaded(&vm, &activity_ref);
    });
}

/// Benchmark: transcribes the given samples once on a worker thread with the
/// model of the language on the key and calls back with audio seconds vs
/// compute seconds. Engine loading (if it is still in progress) is waited for
/// but not counted into the measured time.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_notune_transcribe_ModelsActivity_benchmarkNative(
    env: JNIEnv,
    _class: JClass,
    activity: JObject,
    samples: jni::objects::JFloatArray,
    length: jni::sys::jint,
) {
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

        let engine = match loader::ensure_loaded(&vm, &activity_ref) {
            Ok(engine) => engine,
            Err(e) => {
                notify_benchmark(&mut env, activity_ref.as_obj(), audio_secs, 0.0, &e);
                return;
            }
        };
        if let Ok(dir) = assets::files_dir(&mut env, activity_ref.as_obj()) {
            engine::apply_language(&engine, &dir, false);
        }

        let started = std::time::Instant::now();
        let result = engine::transcribe_guarded(&engine, buffer);
        let compute_secs = started.elapsed().as_secs_f32();

        match result {
            Ok(text) => {
                log::info!(
                    "benchmark: {:.1}s audio in {:.2}s -> {:?}",
                    audio_secs,
                    compute_secs,
                    text
                );
                notify_benchmark(
                    &mut env,
                    activity_ref.as_obj(),
                    audio_secs,
                    compute_secs,
                    "",
                );
            }
            Err(e) => {
                notify_benchmark(&mut env, activity_ref.as_obj(), audio_secs, 0.0, &e);
            }
        }
    });
}
