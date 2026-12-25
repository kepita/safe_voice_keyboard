//! The settings the engine reads from files in filesDir, written by the app
//! (`AppSettings.java`, `Languages.java`). Only the standard library here, so
//! the tests run on a computer.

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
/// changes with the language key and is applied per run ([`crate::engine::apply_language`]).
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
/// ([`crate::engine::Engine`]).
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

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::Duration;

    /// A filesDir of its own for a test, gone after it.
    struct Files(std::path::PathBuf);

    impl Files {
        fn new(test: &str) -> Files {
            let dir = std::env::temp_dir().join(format!("config-test-{}-{test}", std::process::id()));
            std::fs::create_dir_all(dir.join("models")).unwrap();
            Files(dir)
        }

        fn write(&self, name: &str, text: &str) {
            std::fs::write(self.0.join(name), text).unwrap();
        }

        fn read(&self) -> EngineConfig {
            EngineConfig::read(&self.0)
        }
    }

    impl Drop for Files {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }

    #[test]
    fn nothing_set() {
        let files = Files::new("nothing");
        let nothing = EngineConfig { active_model: None, model_stamp: None, threads: None };
        assert_eq!(files.read(), nothing);
        assert_eq!(read_language(&files.0), None);
        // An empty file is the same as none.
        for name in [ACTIVE_MODEL_FILE, MODEL_LANGUAGE_FILE, MODEL_THREADS_FILE] {
            files.write(name, " \n");
        }
        assert_eq!(files.read(), nothing);
        assert_eq!(read_language(&files.0), None);
    }

    #[test]
    fn language() {
        let files = Files::new("language");
        for (text, language) in [("fr", Some("fr")), (" fr-CA\n", Some("fr-CA")), ("auto", None), ("AUTO\n", None)] {
            files.write("model_language", text);
            assert_eq!(read_language(&files.0).as_deref(), language, "{text:?}");
        }
    }

    #[test]
    fn threads() {
        let files = Files::new("threads");
        for (text, threads) in [("3", Some(3)), (" 1\n", Some(1)), ("0", None), ("-2", None), ("many", None)] {
            files.write("model_threads", text);
            assert_eq!(files.read().threads, threads, "{text:?}");
        }
    }

    /// Another language on the key is no reason to load the model again.
    #[test]
    fn the_language_alone_changes_nothing() {
        let files = Files::new("same");
        files.write("active_model", "a.gguf");
        let before = files.read();
        files.write("model_language", "nl");
        assert_eq!(files.read(), before);
    }

    #[test]
    fn a_model_imported_again_is_another_one() {
        let files = Files::new("again");
        files.write("active_model", "a.gguf\n");
        let gone = files.read();
        assert_eq!((gone.active_model.as_deref(), gone.model_stamp), (Some("a.gguf"), None));

        files.write("models/a.gguf", "one");
        let first = files.read();
        assert_ne!(first, gone);
        assert_eq!(files.read(), first);

        files.write("models/a.gguf", "longer");
        assert_ne!(files.read(), first);

        // As long as the first, but of another time.
        files.write("models/a.gguf", "two");
        let file = std::fs::File::options().write(true).open(files.0.join("models/a.gguf")).unwrap();
        file.set_modified(SystemTime::UNIX_EPOCH + Duration::from_secs(1_000_000_000)).unwrap();
        assert_ne!(files.read(), first);
    }
}
