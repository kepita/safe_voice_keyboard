//! How many of your words (the dictionary's) a speech model gets; only std here.

/// For a model that reads them as a prompt before it listens (Whisper…): its
/// room for a prompt is small, and a long one slows it down.
const PROMPT_WORDS: usize = 40;
const PROMPT_LETTERS: usize = 400;

/// The words for a model of family `arch`, from yours (the newest first).
/// Parakeet gets them all: a word it has begun to write only gets a better
/// chance of being finished so, and 1000 words cost it neither time nor
/// mistakes (docs/models.md). The others get the newest few.
pub fn for_model(arch: &str, words: &[String]) -> Vec<String> {
    if arch == "parakeet" {
        return words.to_vec();
    }
    let mut letters = 0;
    let mut out = Vec::new();
    for word in words.iter().take(PROMPT_WORDS) {
        let length = word.chars().count();
        if letters + length > PROMPT_LETTERS {
            break;
        }
        letters += length + 2; // and ", " between them
        out.push(word.clone());
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn list(n: usize, word: &str) -> Vec<String> {
        (0..n).map(|i| format!("{word}{i}")).collect()
    }

    #[test]
    fn parakeet_gets_them_all() {
        let words = list(1000, "Hilversum");
        assert_eq!(for_model("parakeet", &words), words);
    }

    #[test]
    fn a_prompt_stays_short() {
        let words = list(100, "Word");
        assert_eq!(for_model("whisper", &words), words[..PROMPT_WORDS]);
        let long = for_model("whisper", &list(100, "Supercalifragilistic"));
        assert!(long.join(", ").chars().count() <= PROMPT_LETTERS);
        assert!(long.len() > 10);
        // Letters, not bytes: "é" counts once.
        assert_eq!(for_model("whisper", &list(100, "éééé")).len(), PROMPT_WORDS);
        assert!(for_model("whisper", &[]).is_empty());
    }
}
