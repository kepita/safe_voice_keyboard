//! Loads and serves the speech-to-text engine (transcribe.cpp, GGUF models).
//!
//! There is one engine per [`Slot`], each a process-wide singleton behind
//! `Arc<Mutex<..>>`: a transcribe.cpp session may only be used by one thread
//! at a time, which the mutex guarantees. The main slot is the international
//! model every feature uses; the optional English slot is a second model the
//! voice input can switch to while recording. Model selection is read from
//! marker files in filesDir (written by `ModelsActivity`): an imported GGUF
//! if one is selected, the bundled model otherwise — with the bundled model
//! as fallback if the imported one fails to load.

use once_cell::sync::Lazy;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Condvar, Mutex};
use std::time::SystemTime;

use jni::objects::{GlobalRef, JObject};
use jni::JNIEnv;

use crate::assets;

/// File in filesDir naming the imported GGUF (a file under `models/`) to use
/// instead of the bundled model. Absent or empty = bundled model.
const ACTIVE_MODEL_FILE: &str = "active_model";
/// File in filesDir with an optional language hint — a locale like `en-US`
/// or `auto`. Absent or empty = let the model autodetect.
const MODEL_LANGUAGE_FILE: &str = "model_language";
/// Optional file in filesDir with the CPU thread count for inference.
/// Absent/invalid/0 = default (all cores).
const MODEL_THREADS_FILE: &str = "model_threads";
/// File in filesDir naming the model of the English slot: an imported GGUF
/// under `models/`, or [`ENGLISH_MODEL_BUILTIN`] for the bundled model.
/// Absent or empty = no English model (voice input uses the main one).
const ENGLISH_MODEL_FILE: &str = "english_model";
/// `english_model` value selecting the bundled model. Never an imported
/// model's name: those always end in `.gguf`.
const ENGLISH_MODEL_BUILTIN: &str = "builtin";
/// Language hint for the English slot.
const ENGLISH_LANGUAGE: &str = "en";

/// Which of the engines to use. Both load independently. After voice input
/// transcribes, the slot it didn't use is unloaded to free its memory (see
/// [`release_other`]); switching to it starts loading it again right away.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Slot {
    /// The international model (`active_model`), used by every feature.
    Main,
    /// The optional English model (`english_model`), picked in voice input.
    English,
}

/// Longest audio passed to the model in one run (60 s). Offline conformer
/// models use full self-attention, whose cost grows quadratically with input
/// length — an unbounded shared audio file would exhaust memory on a phone.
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

/// True if `samples` is long enough that [`next_run_len`] would split it.
pub fn exceeds_one_run(samples: &[f32]) -> bool {
    samples.len() > MAX_RUN_SAMPLES
}

/// A loaded transcribe.cpp session plus the options applied to every run.
pub struct Engine {
    session: transcribe_cpp::Session,
    language: Option<String>,
    /// Family-specific decode options attached to every run; `None` for
    /// models that don't take the whisper run extension.
    run_ext: Option<transcribe_cpp::RunExtension>,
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
        let session = model.session_with(&options).map_err(|e| e.to_string())?;
        Ok(Engine {
            session,
            language,
            run_ext,
        })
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
        loop {
            let opts = transcribe_cpp::RunOptions {
                language: self.language.clone(),
                task: transcribe_cpp::Task::Transcribe,
                family: self.run_ext.clone(),
                ..Default::default()
            };
            match self.session.run(samples, &opts) {
                Ok(t) => return Ok(t.text),
                // Some model families stop a decode that hit its length
                // budget or started repeating itself; the text up to that
                // point is still the best answer, so keep it.
                Err(transcribe_cpp::Error::OutputTruncated { message, partial })
                | Err(transcribe_cpp::Error::OutputRepetition { message, partial }) => {
                    log::warn!("decode stopped early ({}); using the partial text", message);
                    return Ok(partial.map(|t| t.text).unwrap_or_default());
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

/// Everything one slot needs: its engine, the settings it was loaded with,
/// and the load coordination.
struct SlotState {
    /// The loaded engine, if any.
    engine: Mutex<Option<Arc<Mutex<Engine>>>>,
    /// The settings the loaded engine was built from, and where they live.
    /// Comparing against the files on disk before transcribing makes any
    /// user of the engine pick up a changed model or language, whichever
    /// screen changed it, instead of keeping the old one until the process
    /// dies.
    loaded_config: Mutex<Option<(PathBuf, EngineConfig)>>,
    /// Loading coordination state + condvar for waiters.
    load: (Mutex<LoadState>, Condvar),
}

impl SlotState {
    fn new() -> SlotState {
        SlotState {
            engine: Mutex::new(None),
            loaded_config: Mutex::new(None),
            load: (Mutex::new(LoadState::Idle), Condvar::new()),
        }
    }
}

static MAIN_SLOT: Lazy<SlotState> = Lazy::new(SlotState::new);
static ENGLISH_SLOT: Lazy<SlotState> = Lazy::new(SlotState::new);

impl Slot {
    fn state(self) -> &'static SlotState {
        match self {
            Slot::Main => &MAIN_SLOT,
            Slot::English => &ENGLISH_SLOT,
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
struct EngineConfig {
    active_model: Option<String>,
    /// Size and mtime of the imported model file, so re-importing a file
    /// under the same name also reloads.
    model_stamp: Option<(u64, Option<SystemTime>)>,
    language: Option<String>,
    threads: Option<i32>,
}

impl EngineConfig {
    /// The settings of `slot`; `None` if the slot has no model configured
    /// (only possible for the English slot).
    fn read(files_dir: &Path, slot: Slot) -> Option<EngineConfig> {
        let threads = read_config(&files_dir.join(MODEL_THREADS_FILE))
            .and_then(|s| s.parse::<i32>().ok())
            .filter(|&n| n > 0);
        let (active_model, language) = match slot {
            Slot::Main => (
                read_config(&files_dir.join(ACTIVE_MODEL_FILE)),
                // Absent/empty or "auto" = no hint (the model's automatic
                // mode). A tag the model doesn't know is degraded per run
                // (Engine::run).
                read_config(&files_dir.join(MODEL_LANGUAGE_FILE))
                    .filter(|l| !l.eq_ignore_ascii_case("auto")),
            ),
            Slot::English => {
                let name = read_config(&files_dir.join(ENGLISH_MODEL_FILE))?;
                let model = (name != ENGLISH_MODEL_BUILTIN).then_some(name);
                (model, Some(ENGLISH_LANGUAGE.to_string()))
            }
        };
        let model_stamp = active_model.as_ref().and_then(|name| {
            let meta = std::fs::metadata(files_dir.join("models").join(name)).ok()?;
            Some((meta.len(), meta.modified().ok()))
        });
        Some(EngineConfig {
            active_model,
            model_stamp,
            language,
            threads,
        })
    }
}

/// True if an English model is selected. Without one, voice input set to
/// English uses the main model.
pub fn english_configured(env: &mut JNIEnv, context: &JObject) -> bool {
    match assets::files_dir(env, context) {
        Ok(dir) => EngineConfig::read(&dir, Slot::English).is_some(),
        Err(_) => false,
    }
}

/// True if the model settings of `slot` changed since its engine was loaded.
fn config_is_stale(slot: Slot) -> bool {
    match &*slot.state().loaded_config.lock().unwrap() {
        Some((dir, loaded)) => EngineConfig::read(dir, slot).as_ref() != Some(loaded),
        None => false,
    }
}

/// Drops the engine if its settings are outdated, so the next load picks up
/// the current ones. Re-checked under the load lock, so concurrent callers
/// don't throw away a load that already uses the new settings.
fn reset_if_stale(slot: Slot) {
    let st = slot.state();
    let (lock, cvar) = &st.load;
    let mut state = lock.lock().unwrap();
    while *state == LoadState::Loading {
        state = cvar.wait(state).unwrap();
    }
    if config_is_stale(slot) {
        log::info!("{:?} model settings changed; reloading the engine", slot);
        *st.engine.lock().unwrap() = None;
        *st.loaded_config.lock().unwrap() = None;
        *state = LoadState::Idle;
    }
}

/// True if the main engine is loaded and matches the current settings.
pub fn is_current() -> bool {
    is_current_slot(Slot::Main)
}

/// True if the engine of `slot` is loaded and matches the current settings.
pub fn is_current_slot(slot: Slot) -> bool {
    is_slot_loaded(slot) && !config_is_stale(slot)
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

/// The main engine.
pub fn get_engine() -> Option<Arc<Mutex<Engine>>> {
    get_engine_slot(Slot::Main)
}

pub fn get_engine_slot(slot: Slot) -> Option<Arc<Mutex<Engine>>> {
    slot.state().engine.lock().unwrap().clone()
}

/// Transcribes on the shared engine (voice input, a shared file, the
/// benchmark); see [`transcribe_guarded`].
pub fn transcribe_shared(engine: &Arc<Mutex<Engine>>, samples: Vec<f32>) -> Result<String, String> {
    transcribe_guarded(engine, samples)
}

/// [`transcribe_shared`] for a recording or file: long quiet stretches
/// before and after the speech are left out (see
/// [`crate::endpoint::speech_range`]).
pub fn transcribe_speech(engine: &Arc<Mutex<Engine>>, samples: Vec<f32>) -> Result<String, String> {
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
    transcribe_shared(engine, samples)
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

fn is_slot_loaded(slot: Slot) -> bool {
    slot.state().engine.lock().unwrap().is_some()
}

/// True while a thread is loading the engine of `slot`.
pub fn is_loading(slot: Slot) -> bool {
    *slot.state().load.0.lock().unwrap() == LoadState::Loading
}

/// Drops the loaded engine of `slot` and clears its load state so the next
/// `ensure_loaded*` call reloads with the current model selection. Waits for
/// an in-flight load to finish first, so a reload can't race a load of the
/// previous selection. Call from a background thread.
pub fn reset(slot: Slot) {
    let st = slot.state();
    let (lock, cvar) = &st.load;
    let mut state = lock.lock().unwrap();
    while *state == LoadState::Loading {
        state = cvar.wait(state).unwrap();
    }
    *st.engine.lock().unwrap() = None;
    *st.loaded_config.lock().unwrap() = None;
    *state = LoadState::Idle;
}

/// After voice input transcribed with `used`, unloads the other slot's model
/// so only one model sits in memory. Kept while it is loading: someone (e.g.
/// the next recording, switched to that model) just asked for it.
/// Users still holding the engine (a transcription in flight) keep it alive
/// through their `Arc` until they finish; the memory is freed after that.
pub fn release_other(used: Slot) {
    let other = match used {
        Slot::Main => Slot::English,
        Slot::English => Slot::Main,
    };
    let st = other.state();
    let mut state = st.load.0.lock().unwrap();
    if *state == LoadState::Loading || st.engine.lock().unwrap().is_none() {
        return;
    }
    log::info!("unloading the {:?} model (voice input used {:?})", other, used);
    *st.engine.lock().unwrap() = None;
    *st.loaded_config.lock().unwrap() = None;
    *state = LoadState::Idle;
}

fn notify_status(env: &mut JNIEnv, obj: &JObject, msg: &str) {
    if let Ok(jmsg) = env.new_string(msg) {
        let _ = env.call_method(
            obj,
            "onStatusUpdate",
            "(Ljava/lang/String;)V",
            &[(&jmsg).into()],
        );
    }
}

/// Ensures the main engine is loaded. Safe to call from multiple threads
/// concurrently; reports status via the target's `onStatusUpdate` callback.
///
/// Convenience wrapper around [`ensure_loaded_from_thread`] for JNI entry
/// points that already hold an attached `JNIEnv`.
pub fn ensure_loaded(env: &mut JNIEnv, context: &JObject) -> Result<(), String> {
    ensure_loaded_slot(env, context, Slot::Main)
}

/// [`ensure_loaded`] for the engine of `slot`.
pub fn ensure_loaded_slot(env: &mut JNIEnv, context: &JObject, slot: Slot) -> Result<(), String> {
    let jvm = Arc::new(env.get_java_vm().map_err(|e| e.to_string())?);
    let context_ref = env.new_global_ref(context).map_err(|e| e.to_string())?;
    ensure_loaded_slot_from_thread(&jvm, &context_ref, slot)
}

/// Ensures the main engine is loaded; see [`ensure_loaded_slot_from_thread`].
pub fn ensure_loaded_from_thread(
    jvm: &Arc<jni::JavaVM>,
    target_ref: &GlobalRef,
) -> Result<(), String> {
    ensure_loaded_slot_from_thread(jvm, target_ref, Slot::Main)
}

/// Ensures the engine of `slot` is loaded. Safe to call from multiple threads concurrently.
///
/// - If already loaded, returns immediately.
/// - If another thread is loading, waits for it to finish.
/// - If no one is loading, this thread takes ownership of loading.
/// - If a previous load failed, retries.
///
/// Reports status via the target's `onStatusUpdate` JNI callback.
pub fn ensure_loaded_slot_from_thread(
    jvm: &Arc<jni::JavaVM>,
    target_ref: &GlobalRef,
    slot: Slot,
) -> Result<(), String> {
    let notify = |msg: &str| {
        if let Ok(mut env) = jvm.attach_current_thread() {
            notify_status(&mut env, target_ref.as_obj(), msg);
        }
    };

    if config_is_stale(slot) {
        reset_if_stale(slot);
    }

    // Fast path: already loaded
    if is_slot_loaded(slot) {
        notify("Ready");
        return Ok(());
    }

    let (lock, cvar) = &slot.state().load;
    let mut state = lock.lock().unwrap();

    // Re-check under lock
    if is_slot_loaded(slot) {
        notify("Ready");
        return Ok(());
    }

    match &*state {
        LoadState::Loading => {
            // Another thread is loading — wait for it
            notify("Waiting for model...");
            while *state == LoadState::Loading {
                state = cvar.wait(state).unwrap();
            }
            drop(state);

            if is_slot_loaded(slot) {
                notify("Ready");
                Ok(())
            } else {
                let msg = "Model failed to load".to_string();
                notify(&format!("Error: {}", msg));
                Err(msg)
            }
        }
        LoadState::Done => {
            notify("Ready");
            Ok(())
        }
        LoadState::Idle | LoadState::Failed(_) => {
            // We take ownership of loading (retry on previous failure)
            *state = LoadState::Loading;
            drop(state);

            // A panic must not leave the slot "Loading" forever: every later
            // request would wait on it and voice input would hang on
            // "Processing". Turn it into a failed load instead, which the
            // next request retries.
            let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
                if let Ok(mut env) = jvm.attach_current_thread() {
                    do_load(&mut env, target_ref.as_obj(), slot)
                } else {
                    Err("Failed to attach JNI thread".to_string())
                }
            }))
            .unwrap_or_else(|_| {
                log::error!("{:?} model loading panicked; reporting as error", slot);
                let msg = "model loading failed unexpectedly, please try again".to_string();
                notify(&format!("Error: {}", msg));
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
/// the Models screen) overrides the heuristic.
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

/// Status reported when there is nothing to load: no imported model is
/// selected and this build bundles none (F-Droid). The app matches this exact
/// text (`ModelStore.NO_MODEL_STATUS`) to show its translated hint instead.
const NO_MODEL_STATUS: &str = "Error: no speech model installed";

/// Performs the model load of `slot`: the selected imported GGUF if any
/// (falling back to the bundled model on failure), otherwise the bundled
/// model.
fn do_load(env: &mut JNIEnv, context: &JObject, slot: Slot) -> Result<(), String> {
    if let Err(msg) = check_cpu_features() {
        notify_status(env, context, &format!("Error: {}", msg));
        return Err(msg);
    }

    let files_dir = assets::files_dir(env, context).map_err(|e| {
        let msg = format!("Failed to resolve filesDir: {}", e);
        notify_status(env, context, &format!("Error: {}", msg));
        msg
    })?;
    let Some(config) = EngineConfig::read(&files_dir, slot) else {
        let msg = "no English model selected".to_string();
        notify_status(env, context, &format!("Error: {}", msg));
        return Err(msg);
    };
    let st = slot.state();
    let language = config.language.clone();
    let threads = config.threads.unwrap_or_else(performance_core_count);
    let has_builtin = assets::has_builtin_model(env, context);

    if let Some(name) = config.active_model.clone() {
        let path = files_dir.join("models").join(&name);
        notify_status(env, context, &format!("Loading model {}...", name));
        match Engine::load(&path, language.clone(), threads) {
            Ok(engine) => {
                *st.engine.lock().unwrap() = Some(Arc::new(Mutex::new(engine)));
                *st.loaded_config.lock().unwrap() = Some((files_dir, config));
                notify_status(env, context, "Ready");
                return Ok(());
            }
            Err(e) => {
                log::error!("Imported model {} failed to load: {}", path.display(), e);
                if !has_builtin {
                    let msg = format!("Error loading {}: {}", name, e);
                    notify_status(env, context, &msg);
                    return Err(msg);
                }
                notify_status(
                    env,
                    context,
                    &format!("Error loading {}: {} — using built-in model", name, e),
                );
                // fall through to the bundled model
            }
        }
    }

    if !has_builtin {
        notify_status(env, context, NO_MODEL_STATUS);
        return Err(NO_MODEL_STATUS.trim_start_matches("Error: ").to_string());
    }

    notify_status(env, context, "Checking assets...");

    let path = assets::extract_builtin_model(env, context).map_err(|e| {
        let msg = format!("Asset error: {}", e);
        notify_status(env, context, &format!("Error: {}", msg));
        msg
    })?;

    notify_status(env, context, "Loading model...");

    match Engine::load(&path, language, threads) {
        Ok(engine) => {
            *st.engine.lock().unwrap() = Some(Arc::new(Mutex::new(engine)));
            *st.loaded_config.lock().unwrap() = Some((files_dir, config));
            notify_status(env, context, "Ready");
            Ok(())
        }
        Err(e) => {
            // Load failed — likely corrupt/incomplete extraction. Invalidate
            // it so the next attempt re-extracts from the APK.
            assets::invalidate_builtin_model(&path);
            let msg = format!("Model error: {}", e);
            notify_status(env, context, &format!("Error: {}", msg));
            Err(msg)
        }
    }
}
