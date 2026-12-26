//! Runs the speech-to-text model (transcribe.cpp, GGUF models) over a
//! recording. Which model is loaded, and when, is [`crate::loader`]'s.

use once_cell::sync::Lazy;
use std::path::Path;
use std::sync::{Arc, Mutex};

use crate::config;

/// Longest audio passed to the model in one run (60 s). Offline conformer
/// models use full self-attention, whose cost grows quadratically with input
/// length — a very long recording would exhaust memory on a phone.
/// Longer input is split at quiet points and the texts joined.
const MAX_RUN_SAMPLES: usize = 60 * 16_000;
/// When splitting, search this far back from the hard boundary for the
/// quietest point so words aren't cut mid-syllable.
const SPLIT_SEARCH_SAMPLES: usize = 10 * 16_000;

/// Length of the next piece of `samples` to transcribe in one model run:
/// everything if it fits, otherwise up to the quietest point near the limit.
pub fn next_run_len(samples: &[f32]) -> usize {
    if samples.len() <= MAX_RUN_SAMPLES {
        samples.len()
    } else {
        crate::audio::find_quietest_split(
            samples,
            MAX_RUN_SAMPLES - SPLIT_SEARCH_SAMPLES,
            MAX_RUN_SAMPLES,
        )
    }
}

/// The engine as everyone holds it: one run at a time.
pub type SharedEngine = Arc<Mutex<Engine>>;

/// A loaded transcribe.cpp session plus the options applied to every run.
pub struct Engine {
    session: transcribe_cpp::Session,
    /// The hint asked for (the `model_language` file at the last run).
    requested: Option<String>,
    /// The hint passed to the model: `requested`, or what is left of it
    /// after the model rejected it (see [`Engine::run`]).
    language: Option<String>,
    /// Family-specific decode options attached to every run; `None` for
    /// models that don't take the whisper run extension.
    run_ext: Option<transcribe_cpp::RunExtension>,
    /// The model writes the language it is told (Whisper, Nemotron…): the
    /// lead phrase isn't needed. False when it ignores the hint (Parakeet
    /// Ultra and TDT v3 guess the language themselves).
    steers_language: bool,
    /// It writes more than one language (an English-only model never needs
    /// the lead phrase).
    multilingual: bool,
    /// How the dictionary's words reach the model, if it takes them: as a
    /// prompt ("Gooiland, Revolut."), or as a vocabulary list (Parakeet: a
    /// word it has begun to write gets a better chance of being finished so).
    context_prompt: bool,
    vocabulary: bool,
    /// Your words for the language on the key (see [`apply_language`]).
    words: Vec<String>,
    /// The language codes the model lists ("fr-FR" for Nemotron, "fr" for Whisper).
    languages: Vec<String>,
    /// The model's family ("parakeet", "whisper"…).
    arch: String,
}


impl Engine {
    pub(crate) fn load(model_path: &Path, language: Option<String>, threads: i32) -> Result<Engine, String> {
        if !model_path.is_file() {
            return Err(format!("model file not found: {}", model_path.display()));
        }
        let model = transcribe_cpp::Model::load(model_path).map_err(|e| e.to_string())?;
        // Whisper's stock recipe re-decodes a chunk at up to five higher
        // temperatures when its quality gates fail, so one noisy chunk can
        // cost several full decodes. For an interactive app a single greedy
        // pass is the better trade: worst case is a worse line of text, not
        // a multiplied wait. temperature_inc = 0 turns the retry ladder off;
        // models that don't take the whisper run extension are unaffected.
        let run_ext = if model.accepts_ext(
            transcribe_cpp::ExtSlot::Run,
            transcribe_cpp::sys::TRANSCRIBE_EXT_KIND_WHISPER_RUN,
        ) {
            Some(transcribe_cpp::RunExtension::Whisper(
                transcribe_cpp::WhisperRunOptions {
                    temperature_inc: Some(0.0),
                    ..Default::default()
                },
            ))
        } else {
            None
        };

        log::info!(
            "engine: {} threads, single-pass decode: {}",
            threads,
            run_ext.is_some()
        );
        let options = transcribe_cpp::SessionOptions {
            n_threads: threads,
            ..Default::default()
        };
        let arch = model.arch();
        let steers_language = crate::model_kind::follows_language(&arch, model_path);
        let languages = model.capabilities().map(|c| c.languages).unwrap_or_default();
        let multilingual = languages.len() != 1;
        let context_prompt = model.supports(transcribe_cpp::Feature::ContextPrompt);
        let vocabulary = model.supports(transcribe_cpp::Feature::Vocabulary);
        log::info!(
            "model: {} · follows the language hint: {} · multilingual: {} · takes your words: {}",
            arch,
            steers_language,
            multilingual,
            context_prompt || vocabulary
        );
        let session = model.session_with(&options).map_err(|e| e.to_string())?;
        let given = language.as_deref().map(|l| crate::model_kind::model_language(l, &languages));
        Ok(Engine {
            session,
            requested: language.clone(),
            language: given,
            run_ext,
            steers_language,
            multilingual,
            context_prompt,
            vocabulary,
            words: Vec::new(),
            languages,
            arch,
        })
    }

    /// The lead phrase helps: a multilingual model that ignores the language
    /// hint. With one that follows it (Whisper), the hint is enough.
    pub fn needs_lead(&self) -> bool {
        crate::model_kind::needs_lead(self.steers_language, if self.multilingual { 0 } else { 1 })
    }

    /// Uses `language` as the hint from the next run on (a new language on
    /// the key). The same hint as before keeps what the model accepted of it.
    fn set_language(&mut self, language: Option<String>) {
        if language != self.requested {
            // In the model's own code: "fr" is "fr-FR" for Nemotron.
            let given = language.as_deref().map(|l| crate::model_kind::model_language(l, &self.languages));
            log::info!("language hint: {:?} (to the model: {:?})", language, given);
            self.requested = language;
            self.language = given;
        }
    }

    /// Transcribes 16 kHz mono f32 samples to text. Input longer than
    /// [`MAX_RUN_SAMPLES`] is transcribed in quiet-point chunks.
    pub fn transcribe(&mut self, samples: Vec<f32>) -> Result<String, String> {
        if samples.len() <= MAX_RUN_SAMPLES {
            return self.run(&samples);
        }

        let mut text = String::new();
        let mut rest: &[f32] = &samples;
        while !rest.is_empty() {
            let take = next_run_len(rest);
            let piece = self.run(&rest[..take])?;
            let piece = piece.trim();
            if !piece.is_empty() {
                if !text.is_empty() {
                    text.push(' ');
                }
                text.push_str(piece);
            }
            rest = &rest[take..];
        }
        Ok(text)
    }

    /// One model run. A rejected language hint is degraded instead of
    /// failing the transcription: `de-DE` retries as `de`, then as no hint
    /// (each model knows a different set of tags — e.g. Parakeet v3 takes
    /// locales/short codes, English-only models take none). The degraded
    /// value is kept so later runs skip the rejected attempts.
    fn run(&mut self, samples: &[f32]) -> Result<String, String> {
        self.run_timed(samples, transcribe_cpp::TimestampKind::None).map(|t| t.text)
    }

    /// [`run`] with the timestamps asked for: the whole transcript.
    fn run_timed(
        &mut self,
        samples: &[f32],
        timestamps: transcribe_cpp::TimestampKind,
    ) -> Result<transcribe_cpp::Transcript, String> {
        loop {
            // Your words, to the models that take them: a prompt the
            // transcription leans on, or a vocabulary list.
            let words = !self.words.is_empty();
            let opts = transcribe_cpp::RunOptions {
                language: self.language.clone(),
                task: transcribe_cpp::Task::Transcribe,
                family: self.run_ext.clone(),
                timestamps,
                prompt: (words && self.context_prompt).then(|| self.words.join(", ") + "."),
                vocabulary: if words && !self.context_prompt && self.vocabulary {
                    self.words.clone()
                } else {
                    Vec::new()
                },
                ..Default::default()
            };
            match self.session.run(samples, &opts) {
                Ok(t) => return Ok(t),
                // Some model families stop a decode that hit its length
                // budget or started repeating itself; the text up to that
                // point is still the best answer, so keep it.
                Err(transcribe_cpp::Error::OutputTruncated { message, partial })
                | Err(transcribe_cpp::Error::OutputRepetition { message, partial }) => {
                    log::warn!("decode stopped early ({}); using the partial text", message);
                    return Ok(partial.map(|t| *t).unwrap_or_default());
                }
                Err(transcribe_cpp::Error::Unsupported(msg)) if self.language.is_some() => {
                    let lang = self.language.take().unwrap();
                    self.language = lang.split_once('-').map(|(primary, _)| primary.to_string());
                    log::warn!(
                        "language hint '{}' rejected ({}); retrying with {:?}",
                        lang,
                        msg,
                        self.language
                    );
                }
                Err(e) => return Err(e.to_string()),
            }
        }
    }
}

/// [`transcribe_speech`] without the language hint (transcription A/B's
/// "no hint"): the model guesses the language, as with no language chosen.
pub fn transcribe_speech_without_hint(
    engine: &SharedEngine,
    samples: Vec<f32>,
    lead: Option<&crate::lead::LeadPhrase>,
) -> Result<String, String> {
    let saved = {
        let mut e = engine.lock().unwrap_or_else(|p| p.into_inner());
        let saved = e.requested.clone();
        e.set_language(None);
        saved
    };
    let out = transcribe_speech(engine, samples, lead);
    engine.lock().unwrap_or_else(|p| p.into_inner()).set_language(saved);
    out
}

/// Your dictionary's words for the language on the key, set by the keyboard
/// before each recording; kept in memory only.
static WORDS: Lazy<Mutex<Vec<String>>> = Lazy::new(|| Mutex::new(Vec::new()));

/// The dictionary hint: your words for the language on the key (most recent
/// first, already capped by the app). Empty: none.
pub fn set_dictionary_words(words: Vec<String>) {
    *WORDS.lock().unwrap() = words;
}

/// Gives an engine the current language hint (the language on the key) and,
/// with `with_words`, your words, right before a transcription. No reload:
/// both are run options. The benchmark goes without your words, so its
/// results stay comparable.
pub fn apply_language(engine: &SharedEngine, files_dir: &Path, with_words: bool) {
    let language = config::read_language(files_dir);
    let mut engine = engine.lock().unwrap_or_else(|p| p.into_inner());
    engine.set_language(language);
    engine.words = if with_words { crate::words::for_model(&engine.arch, &WORDS.lock().unwrap()) } else { Vec::new() };
}

/// Longest speech the lead phrase goes before (4 s): models mistake the
/// language of a word or two; longer dictations are left as they are, and
/// don't pay for the phrase's extra audio (about 2 s).
const LEAD_MAX_SAMPLES: usize = 4 * 16_000;
/// Room kept around the speech when the lead phrase goes before it.
const LEAD_MARGIN: usize = 16_000 * 3 / 10;
/// The same for a second try, when the model wrote nothing after the phrase:
/// with more room it hears some of the words it skipped.
const LEAD_MARGIN_AGAIN: usize = 16_000 * 8 / 10;

/// [`transcribe_guarded`] for a recording: long quiet stretches before and
/// after the speech are left out (see [`crate::endpoint::speech_range`]).
/// With a `lead` phrase, a short dictation is transcribed after it and the
/// phrase taken out again (see [`crate::lead`]).
pub fn transcribe_speech(
    engine: &SharedEngine,
    samples: Vec<f32>,
    lead: Option<&crate::lead::LeadPhrase>,
) -> Result<String, String> {
    let speech = crate::endpoint::speech_range(&samples);
    if speech.is_empty() {
        log::info!("only digital silence recorded; nothing to transcribe");
        return Ok(String::new());
    }
    let samples = if speech.len() < samples.len() {
        log::info!(
            "transcribing {:.1}-{:.1}s of {:.1}s (quiet start/end left out)",
            speech.start as f64 / 16_000.0,
            speech.end as f64 / 16_000.0,
            samples.len() as f64 / 16_000.0
        );
        samples[speech].to_vec()
    } else {
        samples
    };
    // Only for a model that ignores the language hint, and only for a short
    // dictation: the speech itself, not the quiet kept around it, counts.
    let needs_lead = engine.lock().unwrap_or_else(|p| p.into_inner()).needs_lead();
    if let Some(lead) = lead.filter(|_| needs_lead) {
        for margin in [LEAD_MARGIN, LEAD_MARGIN_AGAIN] {
            let Some(around) = crate::endpoint::short_speech(&samples, LEAD_MAX_SAMPLES, margin) else { break };
            log::info!("lead phrase: {:.1}s of speech", around.len() as f64 / 16_000.0);
            if let Some(text) = transcribe_led(engine, &samples[around], lead) {
                return Ok(text);
            }
        }
    }
    transcribe_guarded(engine, samples)
}

/// The dictation transcribed after the lead phrase, with the phrase's words
/// taken out (by their timings, else by their letters). None when that
/// didn't work (an error, the phrase not found in the text, or nothing left
/// after it): the dictation is then transcribed on its own.
fn transcribe_led(
    engine: &SharedEngine,
    speech: &[f32],
    lead: &crate::lead::LeadPhrase,
) -> Option<String> {
    let audio = lead.before(speech, crate::endpoint::gain_to_match(&lead.samples, speech));
    let started = std::time::Instant::now();
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let mut guard = engine.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        guard.run_timed(&audio, transcribe_cpp::TimestampKind::Word)
    }))
    .ok()?;
    let transcript = match result {
        Ok(t) => t,
        Err(e) => {
            log::warn!("lead phrase: transcription failed ({}); without it", e);
            return None;
        }
    };
    let times: Vec<(i64, i64)> = transcript.words.iter().map(|w| (w.t0_ms, w.t1_ms)).collect();
    let (text, found) = crate::lead::strip(&transcript.text, &times, lead.boundary_ms(), &lead.text);
    log::info!(
        "lead phrase: {:.1}s speech in {:.2}s, phrase {} ({} timed words)",
        speech.len() as f64 / 16_000.0,
        started.elapsed().as_secs_f64(),
        if found { "taken out" } else { "not found" },
        times.len()
    );
    // Nothing left: the model may have let a short word go with the phrase.
    (found && !text.trim().is_empty()).then_some(text)
}

/// Runs a transcription on the shared engine (the benchmark as it is, a
/// dictation through [`transcribe_speech`]). Two layers of hardening keep a
/// single bad run from freezing every later one (the symptom would be an IME
/// stuck at "Processing" until its process dies, since notify callbacks stop
/// coming): a panic anywhere in the engine stack is caught and surfaced as a
/// normal error, and a lock poisoned by an earlier panic is recovered instead
/// of propagating the poison forever.
pub fn transcribe_guarded(engine: &SharedEngine, samples: Vec<f32>) -> Result<String, String> {
    let audio_secs = samples.len() as f64 / 16_000.0;
    let started = std::time::Instant::now();
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let mut guard = engine.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        guard.transcribe(samples)
    }))
    .unwrap_or_else(|_| {
        log::error!("transcription panicked; reporting as error");
        Err("transcription failed unexpectedly, please try again".to_string())
    });
    log::info!(
        "transcribed {:.1}s audio in {:.2}s",
        audio_secs,
        started.elapsed().as_secs_f64()
    );
    result
}
