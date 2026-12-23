//! Loads and serves the speech-to-text engine (transcribe.cpp, GGUF models).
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
use std::time::SystemTime;

use jni::objects::{GlobalRef, JObject};
use jni::JNIEnv;

use crate::assets;
use crate::status::Status;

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
    /// prompt ("Gooiland, Revolut."), or as a vocabulary list.
    context_prompt: bool,
    vocabulary: bool,
    /// Your words for the language on the key (see [`apply_language`]).
    words: Vec<String>,
    /// The language codes the model lists ("fr-FR" for Nemotron, "fr" for Whisper).
    languages: Vec<String>,
}


impl Engine {
    fn load(model_path: &Path, language: Option<String>, threads: i32) -> Result<Engine, String> {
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

/// The settings an engine is built from. The language hint isn't one: it
/// changes with the language key and is applied per run ([`apply_language`]).
#[derive(Debug, Clone, PartialEq)]
struct EngineConfig {
    active_model: Option<String>,
    /// Size and mtime of the imported model file, so re-importing a file
    /// under the same name also reloads.
    model_stamp: Option<(u64, Option<SystemTime>)>,
    threads: Option<i32>,
}

impl EngineConfig {
    fn read(files_dir: &Path) -> EngineConfig {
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
fn read_language(files_dir: &Path) -> Option<String> {
    read_config(&files_dir.join(MODEL_LANGUAGE_FILE)).filter(|l| !l.eq_ignore_ascii_case("auto"))
}

/// Loads a model beside the usual engine (transcription A/B's B), with the
/// current language hint, your words and thread count.
pub fn load_other(path: &Path, files_dir: &Path) -> Result<Engine, String> {
    let threads = EngineConfig::read(files_dir).threads.unwrap_or_else(performance_core_count);
    let mut engine = Engine::load(path, read_language(files_dir), threads)?;
    engine.words = WORDS.lock().unwrap().clone();
    Ok(engine)
}

/// Gives a model beside the usual engine the current language hint and your words.
pub fn apply_language_to(engine: &Arc<Mutex<Engine>>, files_dir: &Path) {
    let mut e = engine.lock().unwrap_or_else(|p| p.into_inner());
    e.set_language(read_language(files_dir));
    e.words = WORDS.lock().unwrap().clone();
}

/// [`transcribe_speech`] without the language hint (transcription A/B's
/// "no hint"): the model guesses the language, as with no language chosen.
pub fn transcribe_speech_without_hint(
    engine: &Arc<Mutex<Engine>>,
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
        let language = read_language(&dir);
        let mut engine = engine.lock().unwrap_or_else(|p| p.into_inner());
        engine.set_language(language);
        engine.words = if with_words { WORDS.lock().unwrap().clone() } else { Vec::new() };
    }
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

/// True if the engine is loaded and matches the current settings.
pub fn is_current() -> bool {
    is_loaded() && !config_is_stale()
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

/// Transcribes on the shared engine (the keyboard, the benchmark); see
/// [`transcribe_guarded`].
pub fn transcribe_shared(engine: &Arc<Mutex<Engine>>, samples: Vec<f32>) -> Result<String, String> {
    transcribe_guarded(engine, samples)
}

/// Longest speech the lead phrase goes before (4 s): models mistake the
/// language of a word or two; longer dictations are left as they are, and
/// don't pay for the phrase's extra audio (about 2 s).
const LEAD_MAX_SAMPLES: usize = 4 * 16_000;
/// Room kept around the speech when the lead phrase goes before it.
const LEAD_MARGIN: usize = 16_000 * 3 / 10;

/// [`transcribe_shared`] for a recording: long quiet stretches before and
/// after the speech are left out (see [`crate::endpoint::speech_range`]).
/// With a `lead` phrase, a short dictation is transcribed after it and the
/// phrase taken out again (see [`crate::lead`]).
pub fn transcribe_speech(
    engine: &Arc<Mutex<Engine>>,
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
    let needs_lead = engine.lock().map(|e| e.needs_lead()).unwrap_or(false);
    if let Some(lead) = lead.filter(|_| needs_lead) {
        if let Some(around) = crate::endpoint::short_speech(&samples, LEAD_MAX_SAMPLES, LEAD_MARGIN) {
            log::info!("lead phrase: {:.1}s of speech", around.len() as f64 / 16_000.0);
            if let Some(text) = transcribe_led(engine, &samples[around], lead) {
                return Ok(text);
            }
        }
    }
    transcribe_shared(engine, samples)
}

/// The dictation transcribed after the lead phrase, with the phrase's words
/// taken out (by their timings, else by their letters). None when that
/// didn't work (an error, the phrase not found in the text, or nothing left
/// after it): the dictation is then transcribed on its own.
fn transcribe_led(
    engine: &Arc<Mutex<Engine>>,
    speech: &[f32],
    lead: &crate::lead::LeadPhrase,
) -> Option<String> {
    let audio = lead.before(speech);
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

/// Runs a transcription on the shared engine. Two layers of hardening keep a
/// single bad run from freezing every later one (the symptom would be an IME
/// stuck at "Processing" until its process dies, since notify callbacks stop
/// coming): a panic anywhere in the engine stack is caught and surfaced as a
/// normal error, and a lock poisoned by an earlier panic is recovered instead
/// of propagating the poison forever.
fn transcribe_guarded(engine: &Arc<Mutex<Engine>>, samples: Vec<f32>) -> Result<String, String> {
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

fn is_loaded() -> bool {
    state().engine.lock().unwrap().is_some()
}

/// True while a thread is loading the engine.
pub fn is_loading() -> bool {
    *state().load.0.lock().unwrap() == LoadState::Loading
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

/// Tells the app (the keyboard or a screen) what the engine is doing.
/// `text` is for showing: the app goes by the code.
pub fn notify_status(env: &mut JNIEnv, obj: &JObject, status: Status, text: &str) {
    if let Ok(jtext) = env.new_string(text) {
        let _ = env.call_method(
            obj,
            "onStatusUpdate",
            "(ILjava/lang/String;)V",
            &[status.code().into(), (&jtext).into()],
        );
    }
}

/// Something went wrong: `Error: ` and what.
pub fn notify_error(env: &mut JNIEnv, obj: &JObject, what: &str) {
    notify_status(env, obj, Status::Error, &format!("Error: {}", what));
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

/// Inference thread count: the number of performance cores, capped at 4.
///
/// Phone SoCs are heterogeneous: fast cores paired with slow efficiency
/// cores. ggml synchronizes all threads after each operation, so a thread
/// on a slow core stalls the whole pool, and using every core is slower
/// than using only the fast ones. Cores are classified by their maximum
/// frequency from sysfs: within 70% of the fastest core counts as fast.
/// The count is capped at 4 because grabbing every fast core leaves none
/// for the rest of the system (audio pipeline, the app playing the sound),
/// and any preempted worker stalls the pool at the next op barrier; past
/// 4 threads the matmuls are memory-bound on phone-class SoCs anyway, and
/// more threads mainly build up heat. If sysfs is unreadable, falls back
/// to a conservative 4. The `model_threads` config file (user-settable in
/// Settings › Advanced) overrides the heuristic.
fn performance_core_count() -> i32 {
    let mut freqs: Vec<u64> = Vec::new();
    for i in 0..64 {
        let path = format!("/sys/devices/system/cpu/cpu{i}/cpufreq/cpuinfo_max_freq");
        match std::fs::read_to_string(&path) {
            Ok(s) => match s.trim().parse::<u64>() {
                Ok(f) => freqs.push(f),
                Err(_) => break,
            },
            Err(_) => break,
        }
    }
    match freqs.iter().max() {
        Some(&max) if max > 0 => {
            let fast = freqs.iter().filter(|&&f| f * 10 >= max * 7).count();
            let threads = fast.clamp(1, 4);
            log::info!(
                "cpu clusters {:?} kHz -> {} performance cores -> {} threads",
                freqs,
                fast,
                threads
            );
            threads as i32
        }
        _ => std::thread::available_parallelism()
            .map(|n| n.get())
            .unwrap_or(4)
            .min(4) as i32,
    }
}

/// CPU features this build's ggml kernels require (see GGML_CPU_ARM_ARCH in
/// the gradle build): dot-product and half-precision SIMD, present on arm64
/// cores since ~2018. Without this check, an older CPU would crash with an
/// illegal instruction mid-inference instead of showing an error.
#[cfg(target_arch = "aarch64")]
fn check_cpu_features() -> Result<(), String> {
    const HWCAP_ASIMHP: libc::c_ulong = 1 << 10; // FEAT_FP16 (asimdhp)
    const HWCAP_ASIMDDP: libc::c_ulong = 1 << 20; // FEAT_DotProd (asimddp)
    let hwcap = unsafe { libc::getauxval(libc::AT_HWCAP) };
    if hwcap & HWCAP_ASIMDDP == 0 || hwcap & HWCAP_ASIMHP == 0 {
        return Err(
            "this device's CPU is too old for this app version (needs arm64 \
             dotprod/fp16, available on phones from ~2018 on)"
                .to_string(),
        );
    }
    Ok(())
}

#[cfg(not(target_arch = "aarch64"))]
fn check_cpu_features() -> Result<(), String> {
    Ok(())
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

/// Performs the model load: the selected imported GGUF if any
/// (falling back to the bundled model on failure), otherwise the bundled
/// model.
fn do_load(env: &mut JNIEnv, context: &JObject) -> Result<(), String> {
    if let Err(msg) = check_cpu_features() {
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
    let language = read_language(&files_dir);
    let threads = config.threads.unwrap_or_else(performance_core_count);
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
