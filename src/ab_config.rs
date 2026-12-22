//! What transcription A/B's B is, from the app's `ab_transcribe` file (see
//! [`crate::ab`]). No Android or model types here, so it can be tested on a
//! computer.

/// What B is.
#[derive(Debug, Clone, PartialEq)]
pub enum B {
    /// Another model: an imported file, or None for the bundled one.
    Model(Option<String>),
    /// A's model without the phrase before short dictations.
    NoPhrase,
    /// A's model without the language hint.
    NoHint,
}

/// What `ab_transcribe` says, or None when the test is off.
pub fn parse(text: &str) -> Option<B> {
    let mut lines = text.lines().map(str::trim).filter(|l| !l.is_empty());
    match lines.next()? {
        "no_phrase" => Some(B::NoPhrase),
        "no_hint" => Some(B::NoHint),
        "model" => {
            let name = lines.next()?;
            Some(B::Model(if name == "builtin" { None } else { Some(name.to_string()) }))
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn what_b_is() {
        assert_eq!(parse("no_phrase"), Some(B::NoPhrase));
        assert_eq!(parse("no_hint\n"), Some(B::NoHint));
        assert_eq!(parse("model\nbuiltin"), Some(B::Model(None)));
        assert_eq!(parse("model\nwhisper-small-Q8_0.gguf\n"), Some(B::Model(Some("whisper-small-Q8_0.gguf".into()))));
        assert_eq!(parse(" model \n  nemotron.gguf  "), Some(B::Model(Some("nemotron.gguf".into()))));
    }

    #[test]
    fn off_or_unreadable() {
        assert_eq!(parse(""), None);
        assert_eq!(parse("model"), None);
        assert_eq!(parse("something else"), None);
    }
}
