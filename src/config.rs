//! The settings the engine reads from files in filesDir, written by the app
//! (`AppSettings.java`, `Languages.java`).

use std::path::Path;
use std::time::SystemTime;

/// File in filesDir naming the imported GGUF (a file under `models/`) to use
/// instead of the bundled model: the model of the language on the key.
/// Absent or empty = bundled model.
const ACTIVE_MODEL_FILE: &str = "active_model";
/// File in filesDir with an optional language hint — the language on the
/// key, like `fr`, or `auto`. Absent or empty = let the model autodetect.
const MODEL_LANGUAGE_FILE: &str = "model_language";
/// Optional file in filesDir with the CPU thread count for inference.
/// Absent/invalid/0 = default (the performance cores, up to 4).
const MODEL_THREADS_FILE: &str = "model_threads";

/// The settings an engine is built from. The language hint isn't one: it
/// changes with the language key and is applied per run ([`apply_language`]).
#[derive(Debug, Clone, PartialEq)]
pub struct EngineConfig {
    pub active_model: Option<String>,
    /// Size and mtime of the imported model file, so re-importing a file
    /// under the same name also reloads.
    model_stamp: Option<(u64, Option<SystemTime>)>,
    pub threads: Option<i32>,
}

impl EngineConfig {
    pub fn read(files_dir: &Path) -> EngineConfig {
        let threads = read_config(&files_dir.join(MODEL_THREADS_FILE))
            .and_then(|s| s.parse::<i32>().ok())
            .filter(|&n| n > 0);
        let active_model = read_config(&files_dir.join(ACTIVE_MODEL_FILE));
        let model_stamp = active_model.as_ref().and_then(|name| {
            let meta = std::fs::metadata(files_dir.join("models").join(name)).ok()?;
            Some((meta.len(), meta.modified().ok()))
        });
        EngineConfig {
            active_model,
            model_stamp,
            threads,
        }
    }
}

/// The language hint in `files_dir`: absent/empty or "auto" = none (the
/// model's automatic mode). A tag the model doesn't know is degraded per run
/// (Engine::run).
pub fn read_language(files_dir: &Path) -> Option<String> {
    read_config(&files_dir.join(MODEL_LANGUAGE_FILE)).filter(|l| !l.eq_ignore_ascii_case("auto"))
}

/// Reads a single-value config file (trimmed); `None` if absent or empty.
fn read_config(path: &Path) -> Option<String> {
    let s = std::fs::read_to_string(path).ok()?;
    let s = s.trim();
    if s.is_empty() {
        None
    } else {
        Some(s.to_string())
    }
}
