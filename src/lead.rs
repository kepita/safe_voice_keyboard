//! The lead phrase: a short recorded sentence in the language on the
//! keyboard's language key ("Ceci est un message en français."), put before
//! the recording so models that guess the language by themselves (Parakeet)
//! hear that language first. Its words are taken out of the transcript again.
//!
//! No Android or model types here, so it can be tested on a computer.

/// Silence between the phrase and the recording.
pub const GAP_SAMPLES: usize = 16_000 * 2 / 5;

/// The phrase's audio (16 kHz mono) and what it says.
#[derive(Clone)]
pub struct LeadPhrase {
    pub samples: Vec<f32>,
    pub text: String,
}

impl LeadPhrase {
    /// The phrase, the gap, then the recording.
    pub fn before(&self, speech: &[f32]) -> Vec<f32> {
        let mut out = Vec::with_capacity(self.samples.len() + GAP_SAMPLES + speech.len());
        out.extend_from_slice(&self.samples);
        out.resize(self.samples.len() + GAP_SAMPLES, 0.0);
        out.extend_from_slice(speech);
        out
    }

    /// Where the recording starts in [`before`]'s audio, in milliseconds,
    /// less half the gap: a word timed before it belongs to the phrase.
    pub fn boundary_ms(&self) -> i64 {
        ((self.samples.len() + GAP_SAMPLES / 2) as i64) * 1000 / 16_000
    }
}

/// Lower case letters and digits only: "English." → "english".
fn norm(word: &str) -> String {
    word.chars().filter(|c| c.is_alphanumeric()).flat_map(|c| c.to_lowercase()).collect()
}

fn edit_distance(a: &[char], b: &[char]) -> usize {
    let mut prev: Vec<usize> = (0..=b.len()).collect();
    for (i, ca) in a.iter().enumerate() {
        let mut cur = vec![i + 1; b.len() + 1];
        for (j, cb) in b.iter().enumerate() {
            let cost = if ca == cb { 0 } else { 1 };
            cur[j + 1] = (prev[j] + cost).min(prev[j + 1] + 1).min(cur[j] + 1);
        }
        prev = cur;
    }
    prev[b.len()]
}

/// How many leading words of `tokens` are the phrase, by their letters: the
/// count whose letters come closest to the phrase's, if close enough (a
/// model may write it a little differently: "This is a message in English"
/// / "this is a message in english,"). 0 when nothing fits.
fn words_of_phrase(tokens: &[&str], phrase: &str) -> usize {
    let target: Vec<char> = phrase.split_whitespace().map(norm).collect::<String>().chars().collect();
    if target.is_empty() {
        return 0;
    }
    let mut best = (usize::MAX, 0);
    let mut joined = String::new();
    for (k, t) in tokens.iter().enumerate().take(phrase.split_whitespace().count() + 3) {
        joined.push_str(&norm(t));
        let have: Vec<char> = joined.chars().collect();
        let d = edit_distance(&have, &target);
        if d < best.0 {
            best = (d, k + 1);
        }
    }
    // Up to a third of the phrase's letters may differ.
    if best.0 * 3 <= target.len() {
        best.1
    } else {
        0
    }
}

/// The transcript without the phrase. `word_times`: each word's start and
/// end in milliseconds, when the model gives them (one per word of `text`);
/// the words timed before `boundary_ms` are the phrase's. Without timings,
/// or when they don't match the text's words, the phrase is found by its
/// letters. `found` tells whether the phrase was taken out.
pub fn strip(text: &str, word_times: &[(i64, i64)], boundary_ms: i64, phrase: &str) -> (String, bool) {
    let tokens: Vec<&str> = text.split_whitespace().collect();
    let timed = !word_times.is_empty()
        && word_times.len() == tokens.len()
        && word_times.iter().any(|&(_, t1)| t1 > 0);
    let k = if timed {
        word_times.iter().take_while(|&&(t0, t1)| (t0 + t1) / 2 < boundary_ms).count()
    } else {
        words_of_phrase(&tokens, phrase)
    };
    if k == 0 {
        return (text.trim().to_string(), false);
    }
    let rest = tokens[k..].join(" ");
    // What the phrase's last word may leave: "English. Hello" → "Hello".
    let rest = rest.trim_start_matches(|c: char| !c.is_alphanumeric() && c != '¿' && c != '¡' && c != '"' && c != '«');
    (rest.trim().to_string(), true)
}

#[cfg(test)]
mod tests {
    use super::*;

    const EN: &str = "This is a message in English.";

    #[test]
    fn by_timings() {
        let text = "This is a message in English. Hello there.";
        let times = [(0, 200), (200, 350), (350, 400), (400, 900), (900, 1100), (1100, 1700), (2300, 2700), (2700, 3000)];
        assert_eq!(strip(text, &times, 2000, EN), ("Hello there.".to_string(), true));
    }

    #[test]
    fn by_letters() {
        assert_eq!(strip("This is a message in English. Hello there.", &[], 2000, EN).0, "Hello there.");
        assert_eq!(strip("this is a message in english, hello there", &[], 2000, EN).0, "hello there");
        assert_eq!(strip("This is a massage in English. Yes.", &[], 2000, EN).0, "Yes.");
        assert_eq!(strip("Ceci est un message en français. Oui.", &[], 2000, "Ceci est un message en français.").0, "Oui.");
        // Not there: nothing taken.
        assert_eq!(strip("Hello there.", &[], 2000, EN), ("Hello there.".to_string(), false));
    }

    #[test]
    fn timings_that_dont_match_fall_back_to_letters() {
        let times = [(0, 100)];
        assert_eq!(strip("This is a message in English. Hi.", &times, 2000, EN).0, "Hi.");
    }
}
