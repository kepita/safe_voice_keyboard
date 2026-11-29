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
