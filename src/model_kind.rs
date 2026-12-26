//! What kind of speech model a file is, as far as the language goes: whether
//! its decoding follows the language hint, and whether it writes more than
//! one language. Shared by the engine and the desktop benchmark
//! (tools/transcription-bench); only std here.

use std::path::Path;

/// Model families whose decoding follows the language hint.
pub const LANGUAGE_FAMILIES: &[&str] =
    &["whisper", "canary", "canary_qwen", "cohere", "cohere_v2", "funasr_nano", "qwen3_asr", "sensevoice", "voxtral"];

/// True for a Parakeet model trained with a language prompt (Nemotron 3.5):
/// its file has the `stt.parakeet.prompt.*` settings, near its start.
pub fn parakeet_takes_language(path: &Path) -> bool {
    use std::io::Read;
    let Ok(file) = std::fs::File::open(path) else {
        return false;
    };
    let mut head = Vec::new();
    if file.take(32 << 20).read_to_end(&mut head).is_err() {
        return false;
    }
    let key = b"stt.parakeet.prompt.num_prompts";
    head.windows(key.len()).any(|w| w == key)
}

/// True if a model of family `arch` (the file at `path`) follows the language hint.
pub fn follows_language(arch: &str, path: &Path) -> bool {
    LANGUAGE_FAMILIES.contains(&arch) || (arch == "parakeet" && parakeet_takes_language(path))
}

/// The phrase before short dictations helps: a model that writes several
/// languages (`languages`: how many it lists, 0 = not said) and ignores the hint.
pub fn needs_lead(follows_language: bool, languages: usize) -> bool {
    languages != 1 && !follows_language
}

/// The language code to give a model for `language` (the keyboard's, such
/// as "fr"), from the codes it lists (`model`): the same code, or its first
/// regional one (Nemotron lists "fr-FR", "fr-CA"… and refuses "fr"), or the
/// language alone for "fr-FR" when only "fr" is listed. `language` itself
/// when the model lists none or none fits (it may still take it).
pub fn model_language(language: &str, model: &[String]) -> String {
    if model.is_empty() || model.iter().any(|l| l.eq_ignore_ascii_case(language)) {
        return language.to_string();
    }
    let primary = language.split('-').next().unwrap_or(language);
    let regional = format!("{}-", primary.to_ascii_lowercase());
    model
        .iter()
        .find(|l| l.to_ascii_lowercase().starts_with(&regional))
        .or_else(|| model.iter().find(|l| l.eq_ignore_ascii_case(primary)))
        .cloned()
        .unwrap_or_else(|| language.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn list(codes: &[&str]) -> Vec<String> {
        codes.iter().map(|c| c.to_string()).collect()
    }

    #[test]
    fn who_needs_the_phrase() {
        let none = Path::new("no-such-file.gguf");
        // Cohere Transcribe 2.0 is told its language, so it never gets the phrase.
        assert!(follows_language("cohere_v2", none) && !needs_lead(true, 14));
        assert!(follows_language("whisper", none));
        // Parakeet Ultra guesses it; an English-only Parakeet has nothing to guess.
        assert!(!follows_language("parakeet", none) && needs_lead(false, 25));
        assert!(!needs_lead(false, 1));
    }

    #[test]
    fn language_codes_the_model_knows() {
        let nemotron = list(&["en-US", "en-GB", "es-US", "es-ES", "fr-FR", "fr-CA", "nl-NL", "de-DE"]);
        assert_eq!(model_language("fr", &nemotron), "fr-FR");
        assert_eq!(model_language("en", &nemotron), "en-US");
        assert_eq!(model_language("es", &nemotron), "es-US");
        assert_eq!(model_language("nl", &nemotron), "nl-NL");
        assert_eq!(model_language("fr-CA", &nemotron), "fr-CA");
        // Not listed: as asked (the engine then tries without it).
        assert_eq!(model_language("sw", &nemotron), "sw");
        let whisper = list(&["en", "fr", "nl", "de"]);
        assert_eq!(model_language("fr", &whisper), "fr");
        assert_eq!(model_language("fr-FR", &whisper), "fr");
        assert_eq!(model_language("FR", &whisper), "FR");
        assert_eq!(model_language("fr", &[]), "fr");
    }

    #[test]
    fn lead_only_for_multilingual_models_that_ignore_the_hint() {
        assert!(needs_lead(false, 25));
        assert!(needs_lead(false, 0));
        assert!(!needs_lead(true, 99));
        assert!(!needs_lead(false, 1));
    }
}
