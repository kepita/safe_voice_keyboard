//! Loads the engine, keeps the one that is loaded, and reloads it when the
//! model's settings changed.
//!
//! There is one engine, a process-wide singleton behind `Arc<Mutex<..>>`: a
//! transcribe.cpp session may only be used by one thread at a time, which the
//! mutex guarantees. Model selection is read from marker files in filesDir,
//! written by the app for the language on the keyboard's language key
//! (`Languages.java`): an imported GGUF if that language uses one, the bundled
//! model otherwise — with the bundled model as fallback if the imported one
//! fails to load. Switching to a language with another model reloads; the
//! language hint alone is applied per transcription, without a reload.

use once_cell::sync::Lazy;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Condvar, Mutex};

use jni::objects::{GlobalRef, JObject};
use jni::JNIEnv;

use crate::callbacks::{notify_error, notify_status};
use crate::config::{self, EngineConfig};
use crate::engine::{Engine, WORDS};
use crate::status::Status;
use crate::{assets, cpu};

/// The engine, the settings it was loaded with, and the load coordination.
struct EngineState {
    /// The loaded engine, if any.
    engine: Mutex<Option<Arc<Mutex<Engine>>>>,
    /// The settings the loaded engine was built from, and where they live.
    /// Comparing against the files on disk before transcribing makes any
    /// user of the engine pick up a changed model, whichever screen changed
    /// it, instead of keeping the old one until the process dies.
    loaded_config: Mutex<Option<(PathBuf, EngineConfig)>>,
    /// Loading coordination state + condvar for waiters.
    load: (Mutex<LoadState>, Condvar),
}

static STATE: Lazy<EngineState> = Lazy::new(|| EngineState {
    engine: Mutex::new(None),
    loaded_config: Mutex::new(None),
    load: (Mutex::new(LoadState::Idle), Condvar::new()),
});

fn state() -> &'static EngineState {
    &STATE
}

#[derive(Debug, Clone, PartialEq)]
enum LoadState {
    /// No load in progress
    Idle,
    /// A thread is currently loading the model
    Loading,
    /// Loading completed successfully
    Done,
    /// Loading failed
    Failed(String),
}

pub fn get_engine() -> Option<Arc<Mutex<Engine>>> {
    state().engine.lock().unwrap().clone()
}

fn is_loaded() -> bool {
    state().engine.lock().unwrap().is_some()
}

/// True while a thread is loading the engine.
pub fn is_loading() -> bool {
    *state().load.0.lock().unwrap() == LoadState::Loading
}

/// True if the engine is loaded and matches the current settings.
pub fn is_current() -> bool {
    is_loaded() && !config_is_stale()
}

/// True if the model settings changed since the engine was loaded.
fn config_is_stale() -> bool {
    match &*state().loaded_config.lock().unwrap() {
        Some((dir, loaded)) => &EngineConfig::read(dir) != loaded,
        None => false,
    }
}

/// Drops the engine if its settings are outdated, so the next load picks up
/// the current ones. Re-checked under the load lock, so concurrent callers
/// don't throw away a load that already uses the new settings.
fn reset_if_stale() {
    let st = state();
    let (lock, cvar) = &st.load;
    let mut load = lock.lock().unwrap();
    while *load == LoadState::Loading {
        load = cvar.wait(load).unwrap();
    }
    if config_is_stale() {
        log::info!("model settings changed; reloading the engine");
        *st.engine.lock().unwrap() = None;
        *st.loaded_config.lock().unwrap() = None;
        *load = LoadState::Idle;
    }
}

/// Drops the loaded engine and clears its load state so the next
/// `ensure_loaded*` call reloads with the current model selection. Waits for
/// an in-flight load to finish first, so a reload can't race a load of the
/// previous selection. Call from a background thread.
pub fn reset() {
    let st = state();
    let (lock, cvar) = &st.load;
    let mut load = lock.lock().unwrap();
    while *load == LoadState::Loading {
        load = cvar.wait(load).unwrap();
    }
    *st.engine.lock().unwrap() = None;
    *st.loaded_config.lock().unwrap() = None;
    *load = LoadState::Idle;
}

/// Ensures the engine is loaded; see [`ensure_loaded_from_thread`]. For JNI
/// entry points that already hold an attached `JNIEnv`.
pub fn ensure_loaded(env: &mut JNIEnv, context: &JObject) -> Result<(), String> {
    let jvm = Arc::new(env.get_java_vm().map_err(|e| e.to_string())?);
    let context_ref = env.new_global_ref(context).map_err(|e| e.to_string())?;
    ensure_loaded_from_thread(&jvm, &context_ref)
}

/// Ensures the engine is loaded. Safe to call from multiple threads concurrently.
///
/// - If already loaded, returns immediately.
/// - If another thread is loading, waits for it to finish.
/// - If no one is loading, this thread takes ownership of loading.
/// - If a previous load failed, retries.
///
/// Reports status via the target's `onStatusUpdate` JNI callback.
pub fn ensure_loaded_from_thread(
    jvm: &Arc<jni::JavaVM>,
    target_ref: &GlobalRef,
) -> Result<(), String> {
    let notify = |status: Status, text: &str| {
        if let Ok(mut env) = jvm.attach_current_thread() {
            notify_status(&mut env, target_ref.as_obj(), status, text);
        }
    };

    if config_is_stale() {
        reset_if_stale();
    }

    // Fast path: already loaded
    if is_loaded() {
        notify(Status::Ready, "Ready");
        return Ok(());
    }

    let (lock, cvar) = &state().load;
    let mut state = lock.lock().unwrap();

    // Re-check under lock
    if is_loaded() {
        notify(Status::Ready, "Ready");
        return Ok(());
    }

    match &*state {
        LoadState::Loading => {
            // Another thread is loading — wait for it
            notify(Status::Waiting, "Waiting for model...");
            while *state == LoadState::Loading {
                state = cvar.wait(state).unwrap();
            }
            drop(state);

            if is_loaded() {
                notify(Status::Ready, "Ready");
                Ok(())
            } else {
                let msg = "Model failed to load".to_string();
                notify(Status::Error, &format!("Error: {}", msg));
                Err(msg)
            }
        }
        LoadState::Done => {
            notify(Status::Ready, "Ready");
            Ok(())
        }
        LoadState::Idle | LoadState::Failed(_) => {
            // We take ownership of loading (retry on previous failure)
            *state = LoadState::Loading;
            drop(state);

            // A panic must not leave the engine "Loading" forever: every later
            // request would wait on it and voice input would hang on
            // "Processing". Turn it into a failed load instead, which the
            // next request retries.
            let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
                if let Ok(mut env) = jvm.attach_current_thread() {
                    do_load(&mut env, target_ref.as_obj())
                } else {
                    Err("Failed to attach JNI thread".to_string())
                }
            }))
            .unwrap_or_else(|_| {
                log::error!("model loading panicked; reporting as error");
                let msg = "model loading failed unexpectedly, please try again".to_string();
                notify(Status::Error, &format!("Error: {}", msg));
                Err(msg)
            });

            let mut state = lock.lock().unwrap();
            match &result {
                Ok(()) => *state = LoadState::Done,
                Err(msg) => *state = LoadState::Failed(msg.clone()),
            }
            cvar.notify_all();
            result
        }
    }
}

/// Performs the model load: the selected imported GGUF if any
/// (falling back to the bundled model on failure), otherwise the bundled
/// model.
fn do_load(env: &mut JNIEnv, context: &JObject) -> Result<(), String> {
    if let Err(msg) = cpu::check_cpu_features() {
        notify_error(env, context, &msg);
        return Err(msg);
    }

    let files_dir = assets::files_dir(env, context).map_err(|e| {
        let msg = format!("Failed to resolve filesDir: {}", e);
        notify_error(env, context, &msg);
        msg
    })?;
    let config = EngineConfig::read(&files_dir);
    let st = state();
    let language = config::read_language(&files_dir);
    let threads = config.threads.unwrap_or_else(cpu::performance_core_count);
    let has_builtin = assets::has_builtin_model(env, context);

    if let Some(name) = config.active_model.clone() {
        let path = files_dir.join("models").join(&name);
        notify_status(env, context, Status::Loading, &format!("Loading model {}...", name));
        match Engine::load(&path, language.clone(), threads) {
            Ok(engine) => {
                *st.engine.lock().unwrap() = Some(Arc::new(Mutex::new(engine)));
                *st.loaded_config.lock().unwrap() = Some((files_dir, config));
                notify_status(env, context, Status::Ready, "Ready");
                return Ok(());
            }
            Err(e) => {
                log::error!("Imported model {} failed to load: {}", path.display(), e);
                if !has_builtin {
                    let msg = format!("Error loading {}: {}", name, e);
                    notify_status(env, context, Status::Error, &msg);
                    return Err(msg);
                }
                notify_status(
                    env,
                    context,
                    Status::Error,
                    &format!("Error loading {}: {} — using built-in model", name, e),
                );
                // fall through to the bundled model
            }
        }
    }

    if !has_builtin {
        // Nothing to load: no imported model is selected and this build
        // bundles none (F-Droid). The app shows its own, translated hint.
        let msg = "no speech model installed".to_string();
        notify_status(env, context, Status::NoModel, &msg);
        return Err(msg);
    }

    notify_status(env, context, Status::Loading, "Checking assets...");

    let path = assets::extract_builtin_model(env, context).map_err(|e| {
        let msg = format!("Asset error: {}", e);
        notify_error(env, context, &msg);
        msg
    })?;

    notify_status(env, context, Status::Loading, "Loading model...");

    match Engine::load(&path, language, threads) {
        Ok(engine) => {
            *st.engine.lock().unwrap() = Some(Arc::new(Mutex::new(engine)));
            *st.loaded_config.lock().unwrap() = Some((files_dir, config));
            notify_status(env, context, Status::Ready, "Ready");
            Ok(())
        }
        Err(e) => {
            // Load failed — likely corrupt/incomplete extraction. Invalidate
            // it so the next attempt re-extracts from the APK.
            assets::invalidate_builtin_model(&path);
            let msg = format!("Model error: {}", e);
            notify_error(env, context, &msg);
            Err(msg)
        }
    }
}

/// Loads a model beside the usual engine (transcription A/B's B), with the
/// current language hint, your words and thread count.
pub fn load_other(path: &Path, files_dir: &Path) -> Result<Engine, String> {
    let threads = EngineConfig::read(files_dir).threads.unwrap_or_else(cpu::performance_core_count);
    let mut engine = Engine::load(path, config::read_language(files_dir), threads)?;
    engine.words = WORDS.lock().unwrap().clone();
    Ok(engine)
}

/// Gives the loaded engine the current language hint (the language on the
/// key) and, with `with_words`, your words, right before a transcription.
/// No reload: both are run options. The benchmark goes without your words,
/// so its results stay comparable.
pub fn apply_language(with_words: bool) {
    let dir = match &*state().loaded_config.lock().unwrap() {
        Some((dir, _)) => dir.clone(),
        None => return,
    };
    if let Some(engine) = get_engine() {
        let language = config::read_language(&dir);
        let mut engine = engine.lock().unwrap_or_else(|p| p.into_inner());
        engine.set_language(language);
        engine.words = if with_words { WORDS.lock().unwrap().clone() } else { Vec::new() };
    }
}

/// Gives a model beside the usual engine the current language hint and your words.
pub fn apply_language_to(engine: &Arc<Mutex<Engine>>, files_dir: &Path) {
    let mut e = engine.lock().unwrap_or_else(|p| p.into_inner());
    e.set_language(config::read_language(files_dir));
    e.words = WORDS.lock().unwrap().clone();
}
