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
    /// The phrase, the gap, then the recording. `gain` makes the phrase as
    /// loud as the voice in it: after a louder phrase, the model takes a quiet
    /// voice for background noise and writes only the phrase.
    pub fn before(&self, speech: &[f32], gain: f32) -> Vec<f32> {
        let mut out = Vec::with_capacity(self.samples.len() + GAP_SAMPLES + speech.len());
        out.extend(self.samples.iter().map(|s| (s * gain).clamp(-1.0, 1.0)));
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

/// How many leading words of `tokens` are the phrase's last words, when the
/// model wrote only its end ("English. Yes" for "This is a message in
/// English."): the longest end that matches word for word, of 4 letters
/// or more (never a lone "in").
fn end_of_phrase(tokens: &[&str], phrase: &str) -> usize {
    let words: Vec<String> = phrase.split_whitespace().map(norm).filter(|w| !w.is_empty()).collect();
    for m in (1..words.len()).rev() {
        if m > tokens.len() {
            continue;
        }
        let end = &words[words.len() - m..];
        let letters: usize = end.iter().map(|w| w.chars().count()).sum();
        if letters >= 4 && tokens[..m].iter().map(|t| norm(t)).eq(end.iter().cloned()) {
            return m;
        }
    }
    0
}

/// The transcript without the phrase, found by its letters: the phrase's
/// text is known, so the leading words that spell it go. When the model
/// wrote it too differently (a language it hardly knows), by `word_times`
/// (each word's start and end in milliseconds, one per word of `text`, when
/// the model gives them): the words that start before `boundary_ms`. Not
/// their middle: some models stretch the phrase's last word over the
/// silence up to the next one ("English." from 1.28 s to 2.40 s). `found`
/// tells whether the phrase was taken out.
pub fn strip(text: &str, word_times: &[(i64, i64)], boundary_ms: i64, phrase: &str) -> (String, bool) {
    let tokens: Vec<&str> = text.split_whitespace().collect();
    let timed = !word_times.is_empty()
        && word_times.len() == tokens.len()
        && word_times.iter().any(|&(_, t1)| t1 > 0);
    let mut k = words_of_phrase(&tokens, phrase);
    if k == 0 {
        k = end_of_phrase(&tokens, phrase);
    }
    if k == 0 && timed {
        k = word_times.iter().take_while(|&&(t0, _)| t0 < boundary_ms).count();
    }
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
    fn the_phrase_at_the_voices_loudness() {
        let lead = LeadPhrase { samples: vec![0.5, -0.5], text: EN.to_string() };
        let audio = lead.before(&[0.01, 0.02], 0.1);
        assert_eq!(audio.len(), 2 + GAP_SAMPLES + 2);
        assert_eq!(&audio[..3], &[0.05, -0.05, 0.0]);
        assert_eq!(&audio[audio.len() - 2..], &[0.01, 0.02], "the voice stays as it is");
        assert_eq!(&lead.before(&[], 4.0)[..2], &[1.0, -1.0]);
    }

    #[test]
    fn by_timings_when_the_letters_dont_fit() {
        // A phrase the model hardly knows: garbled, so found by when its words start.
        let text = "Hirti es ein boot Hello there.";
        let times = [(0, 200), (200, 350), (350, 900), (900, 1700), (2300, 2700), (2700, 3000)];
        assert_eq!(strip(text, &times, 2000, "Hierdie is 'n boodskap in Afrikaans."), ("Hello there.".to_string(), true));
    }

    #[test]
    fn a_last_word_stretched_over_the_silence_goes_too() {
        // Parakeet Unified EN: "English." timed from 1.28 s to 2.40 s, its middle after the gap's.
        let text = "This is a message in English. Yes";
        let times = [(640, 720), (640, 720), (720, 800), (800, 960), (1200, 1280), (1280, 2400), (2560, 2640)];
        assert_eq!(strip(text, &times, 1809, EN), ("Yes".to_string(), true));
        let text = "Hirti is een boodschap in Afrikaans. Yes";
        assert_eq!(strip(text, &times, 1809, "Hierdie is 'n boodskap in Afrikaans.").0, "Yes");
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
    fn only_the_end_of_the_phrase_written() {
        // No timings: its last words still go.
        assert_eq!(strip("English. Yes.", &[], 2000, EN), ("Yes.".to_string(), true));
        assert_eq!(strip("in English. Yes.", &[], 2000, EN).0, "Yes.");
        assert_eq!(strip("français. Oui.", &[], 2000, "Ceci est un message en français.").0, "Oui.");
        // Your own words that only look like it stay.
        assert_eq!(strip("In the morning.", &[], 2000, EN), ("In the morning.".to_string(), false));
    }

    #[test]
    fn timings_that_dont_match_fall_back_to_letters() {
        let times = [(0, 100)];
        assert_eq!(strip("This is a message in English. Hi.", &times, 2000, EN).0, "Hi.");
    }
}
