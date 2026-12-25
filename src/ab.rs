//! Transcription A/B (developer mode): the same recording through a second
//! model, or through the same model one way changed, so both texts can be
//! compared over the keys. A is the usual engine (the model of the language
//! on the key); B is kept loaded beside it while the test is on.
//!
//! The app writes what B is in `ab_transcribe` in filesDir: `model` and a
//! model file on the next line (`builtin` for the bundled model), or
//! `no_phrase` (the same model without the phrase before short dictations),
//! or `no_hint` (the same model without the language hint). Absent: off.

use std::path::Path;
use std::sync::{Arc, Mutex};

use jni::objects::JObject;
use jni::JNIEnv;
use once_cell::sync::Lazy;

use crate::engine::Engine;
use crate::loader;

const AB_FILE: &str = "ab_transcribe";

pub use crate::ab_config::{parse, B};

pub fn config(files_dir: &Path) -> Option<B> {
    parse(&std::fs::read_to_string(files_dir.join(AB_FILE)).ok()?)
}

/// B's own engine while it is another model: its file (None = bundled) and the engine.
static B_ENGINE: Lazy<Mutex<Option<(Option<String>, Arc<Mutex<Engine>>)>>> = Lazy::new(|| Mutex::new(None));

/// Frees B's model (the test is off, or B changed).
pub fn release() {
    if B_ENGINE.lock().unwrap().take().is_some() {
        log::info!("transcription A/B: B's model unloaded");
    }
}

/// B's engine for `model`, loading it if needed (kept loaded for the next dictations).
pub fn engine_for(env: &mut JNIEnv, context: &JObject, files_dir: &Path, model: &Option<String>)
    -> Result<Arc<Mutex<Engine>>, String> {
    {
        let held = B_ENGINE.lock().unwrap();
        if let Some((name, e)) = &*held {
            if name == model {
                return Ok(e.clone());
            }
        }
    }
    release();
    let path = match model {
        Some(name) => files_dir.join("models").join(name),
        None => crate::assets::extract_builtin_model(env, context).map_err(|e| e.to_string())?,
    };
    let started = std::time::Instant::now();
    let e = Arc::new(Mutex::new(loader::load_other(&path, files_dir)?));
    log::info!("transcription A/B: B's model loaded in {:.1}s", started.elapsed().as_secs_f64());
    *B_ENGINE.lock().unwrap() = Some((model.clone(), e.clone()));
    Ok(e)
}
