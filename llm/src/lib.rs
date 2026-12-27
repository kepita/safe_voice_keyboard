//! On-device language model for Safe Voice Keyboard (llama.cpp via
//! `llama-cpp-2`), used to clean up dictated text.
//!
//! This is its own shared library (`libultra_llm.so`): llama.cpp bundles a
//! copy of ggml, and so does transcribe.cpp in the speech engine's library.
//! Kept apart, each library resolves ggml to its own copy (rustc's cdylib
//! export list hides everything but the JNI functions below).
//!
//! The Java side is `dev.notune.transcribe.LlmEngine`. All calls come from
//! its single worker thread; the mutex only guards against misuse.

mod text;

use jni::objects::{JClass, JString};
use jni::sys::{jdoubleArray, jint, jstring};
use jni::JNIEnv;
use llama_cpp_2::context::params::LlamaContextParams;
use llama_cpp_2::context::session::{LlamaStateSeqFlags, SeqState};
use llama_cpp_2::context::LlamaContext;
use llama_cpp_2::llama_backend::LlamaBackend;
use llama_cpp_2::llama_batch::LlamaBatch;
use llama_cpp_2::model::params::LlamaModelParams;
use llama_cpp_2::model::{LlamaChatMessage, LlamaModel};
use llama_cpp_2::sampling::LlamaSampler;
use llama_cpp_2::token::LlamaToken;
use once_cell::sync::OnceCell;
use std::num::NonZeroU32;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::Instant;

use text::{clean_output, common_start, draft, longest_start};

/// Prompt tokens decoded per batch.
const N_BATCH: usize = 512;
/// Upper bound for the context (prompt + answer); dictations are short.
const MAX_CTX: usize = 4096;
/// Most tokens guessed per step (prompt lookup decoding, see `draft`).
const MAX_DRAFT: usize = 8;
/// Tuning knobs for `draft` (max guesses, min n-gram length). The defaults,
/// 3 guesses after a 2-token match, were the fastest on Qwen3.5 2B and
/// Gemma 4 E2B; developer mode can change them (LlmEngine).
static DRAFT_MAX: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(3);
static DRAFT_MIN_N: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(2);

/// Sets the lookup knobs: at most `max_guesses` per step (0 turns guessing
/// off) after a match of at least `min_ngram` tokens.
pub fn set_lookup_params(max_guesses: usize, min_ngram: usize) {
    DRAFT_MAX.store(max_guesses.min(MAX_DRAFT), Ordering::SeqCst);
    DRAFT_MIN_N.store(min_ngram.clamp(1, 3), Ordering::SeqCst);
}

/// Most instruction prefixes kept read (Auto Fix, voice edit's commands and
/// its rewriting, and Auto Fix's second instructions in developer mode).
const MAX_PREFIXES: usize = 4;
/// Most texts kept read ahead (a voice edit's, for its commands and for a rewrite).
const MAX_TEXTS: usize = 2;
/// Prompt tokens read at once when reading a text ahead: few, so that it can
/// stop soon when the instruction is there.
const N_AHEAD: usize = 64;
/// A shorter shared start isn't worth a snapshot.
const MIN_PREFIX_TOKENS: usize = 16;
/// Whether read instructions are reused (examples/ can turn it off to compare).
static PREFIX_CACHE: AtomicBool = AtomicBool::new(true);

/// Turns reusing read instructions on or off (for examples/).
pub fn set_prefix_cache(enabled: bool) {
    PREFIX_CACHE.store(enabled, Ordering::SeqCst);
}

/// The model's memory after reading a prompt's start (the chat markers and
/// the instructions, which are the same for every request), so the next
/// request with that start only reads the user's text.
struct Prefix {
    tokens: Vec<LlamaToken>,
    state: SeqState,
}

struct Loaded {
    path: String,
    model: LlamaModel,
    /// Most recently used first; freed with the model.
    prefixes: Vec<Prefix>,
    /// As much as was read ahead of a request's own text (see [`read_ahead`]),
    /// the latest first: forgotten after the request.
    texts: Vec<Prefix>,
}

#[derive(Default, Clone, Copy)]
struct Stats {
    load_secs: f64,
    prompt_tokens: f64,
    prompt_secs: f64,
    cached_tokens: f64,
    gen_tokens: f64,
    gen_secs: f64,
    drafted: f64,
    accepted: f64,
}

static BACKEND: OnceCell<LlamaBackend> = OnceCell::new();
static MODEL: Mutex<Option<Loaded>> = Mutex::new(None);
static STATS: Mutex<Stats> = Mutex::new(Stats {
    load_secs: 0.0,
    prompt_tokens: 0.0,
    prompt_secs: 0.0,
    cached_tokens: 0.0,
    gen_tokens: 0.0,
    gen_secs: 0.0,
    drafted: 0.0,
    accepted: 0.0,
});
static CANCEL: AtomicBool = AtomicBool::new(false);

fn backend() -> Result<&'static LlamaBackend, String> {
    BACKEND.get_or_try_init(|| {
        android_logger::init_once(
            android_logger::Config::default()
                .with_max_level(log::LevelFilter::Info)
                .with_tag("ultra_llm"),
        );
        LlamaBackend::init().map_err(|e| format!("llama.cpp init failed: {e}"))
    })
}

/// Loads the model at `path` unless it is already the loaded one.
pub fn load(path: &str) -> Result<(), String> {
    let backend = backend()?;
    let mut guard = MODEL.lock().map_err(|_| "model lock poisoned".to_string())?;
    if guard.as_ref().is_some_and(|l| l.path == path) {
        if let Ok(mut s) = STATS.lock() {
            s.load_secs = 0.0; // already loaded: nothing was loaded this time
        }
        return Ok(());
    }
    *guard = None; // free the old model before loading the new one
    let started = Instant::now();
    // mmap: the weights stay file-backed pages Android can drop under memory
    // pressure instead of counting as the keyboard's private memory.
    let params = LlamaModelParams::default().with_use_mmap(true);
    let model = LlamaModel::load_from_file(backend, path, &params)
        .map_err(|e| format!("Couldn't load the language model: {e}"))?;
    let secs = started.elapsed().as_secs_f64();
    log::info!("loaded {path} in {secs:.1}s");
    if let Ok(mut s) = STATS.lock() {
        s.load_secs = secs;
    }
    *guard = Some(Loaded { path: path.to_string(), model, prefixes: Vec::new(), texts: Vec::new() });
    Ok(())
}

/// The prompt in the model's own chat format, ready to generate the answer.
fn build_prompt(model: &LlamaModel, system: &str, user: &str) -> String {
    let template = model.chat_template(None).ok();
    let template_text = template
        .as_ref()
        .and_then(|t| t.to_str().ok())
        .unwrap_or("")
        .to_string();

    // Gemma 4 uses <|turn>…<turn|>, which llama.cpp's built-in templates
    // (used below) don't know yet. Instructions go in the user turn, which
    // every Gemma version understands; no thinking is requested.
    if template_text.contains("<|turn>") {
        return format!("<|turn>user\n{system}\n\n{user}<turn|>\n<|turn>model\n");
    }

    let messages = [
        LlamaChatMessage::new("system".into(), system.into()),
        LlamaChatMessage::new("user".into(), user.into()),
    ];
    let applied = match (template, messages) {
        (Some(t), [Ok(s), Ok(u)]) => model.apply_chat_template(&t, &[s, u], true).ok(),
        _ => None,
    };
    match applied {
        Some(mut prompt) => {
            // Qwen3-style templates think before answering unless the
            // assistant turn starts with an empty thought.
            if template_text.contains("<think>") && !prompt.trim_end().ends_with("</think>") {
                prompt.push_str("<think>\n\n</think>\n\n");
            }
            prompt
        }
        // Unknown template: ChatML is the most widely understood format.
        None => format!(
            "<|im_start|>system\n{system}<|im_end|>\n<|im_start|>user\n{user}<|im_end|>\n<|im_start|>assistant\n"
        ),
    }
}

/// How many of `tokens` (the prompt for `system` and some text) are the
/// part every text shares: the prompt up to where the text begins. Found by
/// comparing the prompts for two different texts. Always leaves at least
/// one token to read, whose result picks the answer's first token.
fn shared_start(model: &LlamaModel, system: &str, tokens: &[LlamaToken]) -> usize {
    let vocab = model.vocab();
    let a = vocab.tokenize(build_prompt(model, system, "A").as_bytes(), true, true);
    let b = vocab.tokenize(build_prompt(model, system, "B").as_bytes(), true, true);
    common_start(&a, &b)
        .min(common_start(&a, tokens))
        .min(tokens.len().saturating_sub(1))
}

/// Reads `tokens[from..to]` at their positions, in batches; with
/// `logits_last`, the last one's result is kept to pick the next token.
fn read_tokens(
    ctx: &mut LlamaContext<'_>,
    batch: &mut LlamaBatch,
    tokens: &[LlamaToken],
    from: usize,
    to: usize,
    logits_last: bool,
) -> Result<(), String> {
    let mut start = from;
    while start < to {
        let end = (start + N_BATCH).min(to);
        decode_batch(ctx, batch, tokens, start, end, logits_last && end == to)?;
        if CANCEL.load(Ordering::SeqCst) {
            return Err("Cancelled".into());
        }
        start = end;
    }
    Ok(())
}

/// Reads `tokens[from..to]` at once; see [`read_tokens`].
fn decode_batch(
    ctx: &mut LlamaContext<'_>,
    batch: &mut LlamaBatch,
    tokens: &[LlamaToken],
    from: usize,
    to: usize,
    logits_last: bool,
) -> Result<(), String> {
    batch.clear();
    for (pos, token) in tokens.iter().enumerate().take(to).skip(from) {
        batch
            .add(*token, pos as i32, &[0], logits_last && pos == to - 1)
            .map_err(|e| format!("batch: {e}"))?;
    }
    ctx.decode(batch).map_err(|e| format!("decode: {e}"))
}

/// Keeps the model's memory of `tokens[..len]` (already read into `ctx`)
/// for later requests that start the same way, at most `max` of them.
fn save_prefix(ctx: &LlamaContext<'_>, prefixes: &mut Vec<Prefix>, max: usize, tokens: &[LlamaToken], len: usize) {
    match ctx.state_seq_get(0, LlamaStateSeqFlags::empty()) {
        Ok(state) => {
            prefixes.retain(|p| p.tokens[..] != tokens[..len]);
            prefixes.insert(0, Prefix { tokens: tokens[..len].to_vec(), state });
            prefixes.truncate(max);
        }
        Err(e) => log::warn!("couldn't keep the read instructions: {e}"),
    }
}

/// Reads the start of the prompt for `system` (the instructions) ahead of
/// time and keeps it, so the next request with them only reads its text.
/// This also brings the model's weights into memory. Free when it is kept
/// already.
pub fn prefill(system: &str, threads: i32) -> Result<(), String> {
    let backend = backend()?;
    let mut guard = MODEL.lock().map_err(|_| "model lock poisoned".to_string())?;
    let loaded = guard.as_mut().ok_or("No language model is loaded")?;
    let Loaded { model, prefixes, .. } = loaded;
    let model: &LlamaModel = model;
    let tokens = model.vocab().tokenize(build_prompt(model, system, "A").as_bytes(), true, true);
    let len = shared_start(model, system, &tokens);
    if len < MIN_PREFIX_TOKENS || prefixes.iter().any(|p| p.tokens[..] == tokens[..len]) {
        return Ok(());
    }
    let ctx_params = context_params(len + 8, threads);
    let mut ctx = model
        .new_context(backend, ctx_params)
        .map_err(|e| format!("Couldn't create the model context: {e}"))?;
    CANCEL.store(false, Ordering::SeqCst);
    let started = Instant::now();
    let mut batch = LlamaBatch::new(N_BATCH, 1);
    read_tokens(&mut ctx, &mut batch, &tokens, 0, len, false)?;
    save_prefix(&ctx, prefixes, MAX_PREFIXES, &tokens, len);
    log::info!("read {len} instruction tokens ahead in {:.2}s", started.elapsed().as_secs_f64());
    Ok(())
}

/// Reads the start of a request ahead of time: the instructions `system` and
/// `user`, the part of the message that is known already (the text of a voice
/// edit, while its instruction is being spoken). The request then only reads
/// the rest. `nativeCancel` stops it; what it had
/// read by then still counts.
pub fn read_ahead(system: &str, user: &str, threads: i32) -> Result<(), String> {
    let backend = backend()?;
    CANCEL.store(false, Ordering::SeqCst);
    // The instructions first, kept for later requests too.
    prefill(system, threads)?;
    let mut guard = MODEL.lock().map_err(|_| "model lock poisoned".to_string())?;
    let loaded = guard.as_mut().ok_or("No language model is loaded")?;
    let Loaded { model, prefixes, texts, .. } = loaded;
    let model: &LlamaModel = model;

    // Up to where the message goes on, whatever follows.
    let vocab = model.vocab();
    let read = |rest: &str| vocab.tokenize(build_prompt(model, system, &format!("{user}{rest}")).as_bytes(), true, true);
    let tokens = read(" A");
    let len = common_start(&tokens, &read(" 7"));
    if len + 8 >= MAX_CTX {
        return Err("The text is too long for the language model".into());
    }
    let mut ctx = model
        .new_context(backend, context_params(len + 8, threads))
        .map_err(|e| format!("Couldn't create the model context: {e}"))?;
    let started = Instant::now();
    let kept = longest_start(prefixes.iter().map(|p| &p.tokens[..]), &tokens[..len]);
    let from = match kept.map(|i| (&prefixes[i], ctx.state_seq_set(&prefixes[i].state, 0))) {
        Some((p, Ok(()))) => p.tokens.len(),
        Some((_, Err(e))) => return Err(format!("couldn't restore the read instructions: {e}")),
        None => 0,
    };
    let mut batch = LlamaBatch::new(N_AHEAD, 1);
    let mut done = from;
    while done < len && !CANCEL.load(Ordering::SeqCst) {
        let end = (done + N_AHEAD).min(len);
        decode_batch(&mut ctx, &mut batch, &tokens, done, end, false)?;
        done = end;
    }
    if done > from {
        save_prefix(&ctx, texts, MAX_TEXTS, &tokens, done);
    }
    log::info!("read {} text tokens ahead in {:.2}s", done - from, started.elapsed().as_secs_f64());
    Ok(())
}

/// Forgets the texts read ahead.
pub fn forget_texts() {
    if let Ok(mut guard) = MODEL.lock() {
        if let Some(loaded) = guard.as_mut() {
            loaded.texts.clear();
        }
    }
}

fn context_params(n_ctx: usize, threads: i32) -> LlamaContextParams {
    LlamaContextParams::default()
        .with_n_ctx(NonZeroU32::new(n_ctx as u32))
        .with_n_batch(N_BATCH as u32)
        .with_n_threads(threads)
        .with_n_threads_batch(threads)
        // Hybrid models (Qwen3.5: attention + recurrent layers) can only
        // take back wrong guesses with per-token state snapshots.
        .with_n_rs_seq(MAX_DRAFT as u32 + 1)
}

enum Emit {
    /// End of the answer.
    End,
    /// A piece of text, appended to `out`.
    Text,
}

/// Appends a sampled token's text to `out`, or reports the end of the answer.
fn emit(
    vocab: &llama_cpp_2::vocab::LlamaVocab<'_>,
    token: LlamaToken,
    out: &mut Vec<u8>,
) -> Result<Emit, String> {
    if vocab.is_eog(token) {
        return Ok(Emit::End);
    }
    // A padding token means the model broke down (e.g. a damaged model
    // file): never hand that on as text.
    if token == vocab.pad() {
        return Err("The language model produced invalid output".into());
    }
    out.extend(vocab.token_to_piece(token, true, None));
    Ok(Emit::Text)
}

/// Cleans up `user` following `system`. With `lookup`, tokens are guessed
/// from the text so far and checked several at a time (same answer, as
/// sampling is greedy, but faster); without it, one token per step.
pub fn generate(
    system: &str,
    user: &str,
    max_tokens: usize,
    threads: i32,
    lookup: bool,
) -> Result<String, String> {
    let backend = backend()?;
    let mut guard = MODEL.lock().map_err(|_| "model lock poisoned".to_string())?;
    let loaded = guard.as_mut().ok_or("No language model is loaded")?;
    let Loaded { model, prefixes, texts, .. } = loaded;
    let model: &LlamaModel = model;

    let prompt = build_prompt(model, system, user);
    let tokens = model.vocab().tokenize(prompt.as_bytes(), true, true);
    if tokens.is_empty() {
        return Err("Empty prompt".into());
    }
    let n_ctx = (tokens.len() + max_tokens + 8).min(MAX_CTX);
    if tokens.len() + 8 >= n_ctx {
        return Err("The text is too long for the language model".into());
    }
    let mut ctx = model
        .new_context(backend, context_params(n_ctx, threads))
        .map_err(|e| format!("Couldn't create the model context: {e}"))?;

    CANCEL.store(false, Ordering::SeqCst);
    let started = Instant::now();
    let cache = PREFIX_CACHE.load(Ordering::SeqCst);

    // What was read before (same tokens at the start), the longest there is:
    // this request's own text, or else the instructions. Restore the model's
    // memory of it instead of reading it again.
    let mut cached = 0usize;
    if cache {
        let text = longest_start(texts.iter().map(|p| &p.tokens[..]), &tokens);
        let kept = if text.is_some() { &mut *texts } else { &mut *prefixes };
        if let Some(i) = longest_start(kept.iter().map(|p| &p.tokens[..]), &tokens) {
            match ctx.state_seq_set(&kept[i].state, 0) {
                Ok(()) => {
                    cached = kept[i].tokens.len();
                    let p = kept.remove(i);
                    kept.insert(0, p);
                }
                Err(e) => {
                    log::warn!("couldn't restore what was read before: {e}");
                    kept.remove(i);
                    ctx.clear_kv_cache();
                }
            }
        }
    }

    // The rest of the prompt; only the last token's result is needed. Read
    // fresh, the instructions are kept on the way for the next request.
    let mut batch = LlamaBatch::new(N_BATCH, 1);
    let mut from = cached;
    if cache && cached == 0 {
        let shared = shared_start(model, system, &tokens);
        if shared >= MIN_PREFIX_TOKENS {
            read_tokens(&mut ctx, &mut batch, &tokens, 0, shared, false)?;
            save_prefix(&ctx, prefixes, MAX_PREFIXES, &tokens, shared);
            from = shared;
        }
    }
    read_tokens(&mut ctx, &mut batch, &tokens, from, tokens.len(), true)?;
    let prompt_secs = started.elapsed().as_secs_f64();

    // Answer, greedily: clean-up must be deterministic, not creative.
    let gen_started = Instant::now();
    let vocab = model.vocab();
    let mut sampler = LlamaSampler::greedy();
    let mut out: Vec<u8> = Vec::new();
    let mut history: Vec<LlamaToken> = tokens.clone();
    let mut generated = 0usize;
    let mut drafted = 0usize;
    let mut accepted_total = 0usize;
    let mut lookup = lookup;

    // `pending`: the newest answer token, chosen but not yet decoded (its
    // position is `n_cur`). Each step decodes it together with the guesses
    // that follow it and keeps the guesses the model agrees with.
    let mut pending = sampler.sample(&ctx, batch.n_tokens() - 1);
    let mut n_cur = tokens.len();
    let mut done = false;
    match emit(&vocab, pending, &mut out)? {
        Emit::End => done = true,
        Emit::Text => {
            generated += 1;
            history.push(pending);
        }
    }

    while !done && generated < max_tokens && n_cur + 1 < n_ctx {
        let room = (max_tokens - generated).min(n_ctx - n_cur - 1);
        let guesses = if lookup {
            draft(
                &history,
                DRAFT_MAX.load(Ordering::SeqCst).min(room.saturating_sub(1)),
                DRAFT_MIN_N.load(Ordering::SeqCst),
            )
        } else {
            Vec::new()
        };
        batch.clear();
        batch
            .add(pending, n_cur as i32, &[0], true)
            .map_err(|e| format!("batch: {e}"))?;
        for (i, guess) in guesses.iter().enumerate() {
            batch
                .add(*guess, (n_cur + 1 + i) as i32, &[0], true)
                .map_err(|e| format!("batch: {e}"))?;
        }
        ctx.decode(&mut batch).map_err(|e| format!("decode: {e}"))?;
        drafted += guesses.len();

        // Check the guesses in order: each is kept while it is exactly the
        // token the model picks; the first pick that differs (or the pick
        // after the last guess) becomes the next pending token.
        let mut accepted = 0usize;
        let mut next = None;
        for i in 0..=guesses.len() {
            let token = sampler.sample(&ctx, i as i32);
            match emit(&vocab, token, &mut out)? {
                Emit::End => {
                    done = true;
                    break;
                }
                Emit::Text => {
                    generated += 1;
                    history.push(token);
                }
            }
            if i < guesses.len() && token == guesses[i] && generated < max_tokens {
                accepted += 1;
            } else {
                next = Some(token);
                break;
            }
        }
        accepted_total += accepted;

        // Take back the decoded guesses that were not kept.
        let kept_end = n_cur + 1 + accepted;
        if done {
            break;
        }
        if accepted < guesses.len() {
            let rewound = ctx
                .clear_kv_cache_seq(Some(0), Some(kept_end as u32), None)
                .unwrap_or(false);
            if !rewound {
                // This model can't take tokens back: replay the text so far
                // (at reading speed) and continue without guessing.
                log::warn!("rewind failed; replaying {} tokens without lookup", kept_end);
                lookup = false;
                let _ = ctx.clear_kv_cache_seq(Some(0), None, None);
                read_tokens(&mut ctx, &mut batch, &history, 0, kept_end, false)?;
            }
        }
        n_cur = kept_end;
        match next {
            Some(token) => pending = token,
            None => break,
        }
        if CANCEL.load(Ordering::SeqCst) {
            return Err("Cancelled".into());
        }
    }
    let gen_secs = gen_started.elapsed().as_secs_f64();

    if let Ok(mut s) = STATS.lock() {
        s.prompt_tokens = tokens.len() as f64;
        s.prompt_secs = prompt_secs;
        s.cached_tokens = cached as f64;
        s.gen_tokens = generated as f64;
        s.gen_secs = gen_secs;
        s.drafted = drafted as f64;
        s.accepted = accepted_total as f64;
    }
    log::info!(
        "prompt {} tok ({} kept from before) in {:.2}s, answer {} tok in {:.2}s, guesses {}/{} kept",
        tokens.len(),
        cached,
        prompt_secs,
        generated,
        gen_secs,
        accepted_total,
        drafted
    );
    Ok(clean_output(&String::from_utf8_lossy(&out)))
}

/// The last generation's reading: (prompt tokens, of which kept from
/// before, seconds). For examples/.
pub fn last_prompt_stats() -> (usize, usize, f64) {
    STATS
        .lock()
        .map(|s| (s.prompt_tokens as usize, s.cached_tokens as usize, s.prompt_secs))
        .unwrap_or((0, 0, 0.0))
}

/// The last generation's writing: (tokens, seconds, guesses kept, guesses
/// made). For examples/.
pub fn last_answer_stats() -> (usize, f64, usize, usize) {
    STATS
        .lock()
        .map(|s| (s.gen_tokens as usize, s.gen_secs, s.accepted as usize, s.drafted as usize))
        .unwrap_or((0, 0.0, 0, 0))
}

fn throw(env: &mut JNIEnv, message: &str) {
    let _ = env.throw_new("java/lang/IllegalStateException", message);
}

fn java_string(env: &mut JNIEnv, s: &JString) -> Option<String> {
    env.get_string(s).ok().map(|s| s.into())
}

/// Loads the model file (no-op if it is already loaded). Throws on failure.
#[no_mangle]
pub extern "system" fn Java_dev_notune_transcribe_LlmEngine_nativeLoad(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) {
    let Some(path) = java_string(&mut env, &path) else {
        return throw(&mut env, "bad path");
    };
    if let Err(e) = load(&path) {
        throw(&mut env, &e);
    }
}

/// Runs one prompt and returns the answer. Throws on failure or cancel.
#[no_mangle]
pub extern "system" fn Java_dev_notune_transcribe_LlmEngine_nativeGenerate(
    mut env: JNIEnv,
    _class: JClass,
    system: JString,
    user: JString,
    max_tokens: jint,
    threads: jint,
) -> jstring {
    let (Some(system), Some(user)) = (java_string(&mut env, &system), java_string(&mut env, &user))
    else {
        throw(&mut env, "bad text");
        return std::ptr::null_mut();
    };
    let result = std::panic::catch_unwind(|| {
        let lookup = DRAFT_MAX.load(Ordering::SeqCst) > 0;
        generate(&system, &user, max_tokens.max(1) as usize, threads.max(1), lookup)
    })
    .unwrap_or_else(|_| Err("The language model crashed".into()));
    match result {
        Ok(text) => match env.new_string(text) {
            Ok(s) => s.into_raw(),
            Err(_) => std::ptr::null_mut(),
        },
        Err(e) => {
            throw(&mut env, &e);
            std::ptr::null_mut()
        }
    }
}

/// Reads the instructions ahead of time (see `prefill`). Never throws: it
/// only saves time later.
#[no_mangle]
pub extern "system" fn Java_dev_notune_transcribe_LlmEngine_nativePrefill(
    mut env: JNIEnv,
    _class: JClass,
    system: JString,
    threads: jint,
) {
    let Some(system) = java_string(&mut env, &system) else {
        return;
    };
    let result = std::panic::catch_unwind(|| prefill(&system, threads.max(1)))
        .unwrap_or_else(|_| Err("The language model crashed".into()));
    if let Err(e) = result {
        log::warn!("reading the instructions ahead failed: {e}");
    }
}

/// Reads the start of a request ahead of time (see `read_ahead`). Never
/// throws: it only saves time later.
#[no_mangle]
pub extern "system" fn Java_dev_notune_transcribe_LlmEngine_nativeReadAhead(
    mut env: JNIEnv,
    _class: JClass,
    system: JString,
    user: JString,
    threads: jint,
) {
    let (Some(system), Some(user)) = (java_string(&mut env, &system), java_string(&mut env, &user)) else {
        return;
    };
    let result = std::panic::catch_unwind(|| read_ahead(&system, &user, threads.max(1)))
        .unwrap_or_else(|_| Err("The language model crashed".into()));
    if let Err(e) = result {
        log::warn!("reading the text ahead failed: {e}");
    }
}

/// Forgets the texts read ahead.
#[no_mangle]
pub extern "system" fn Java_dev_notune_transcribe_LlmEngine_nativeForgetTexts(_env: JNIEnv, _class: JClass) {
    forget_texts();
}

/// Lookup knobs: at most `max_guesses` per step (0 = off) after a match of
/// at least `min_ngram` tokens.
#[no_mangle]
pub extern "system" fn Java_dev_notune_transcribe_LlmEngine_nativeSetLookup(
    _env: JNIEnv,
    _class: JClass,
    max_guesses: jint,
    min_ngram: jint,
) {
    set_lookup_params(max_guesses.max(0) as usize, min_ngram.max(1) as usize);
}

/// Stops a running generation as soon as possible (any thread).
#[no_mangle]
pub extern "system" fn Java_dev_notune_transcribe_LlmEngine_nativeCancel(_env: JNIEnv, _class: JClass) {
    CANCEL.store(true, Ordering::SeqCst);
}

/// Frees the model.
#[no_mangle]
pub extern "system" fn Java_dev_notune_transcribe_LlmEngine_nativeUnload(_env: JNIEnv, _class: JClass) {
    if let Ok(mut guard) = MODEL.lock() {
        *guard = None;
    }
}

/// Timings of the last load and generation: [loadSecs, promptTokens,
/// promptSecs, answerTokens, answerSecs, guessedTokens, acceptedGuesses,
/// cachedTokens (prompt tokens kept from before, not read again)].
#[no_mangle]
pub extern "system" fn Java_dev_notune_transcribe_LlmEngine_nativeStats(
    env: JNIEnv,
    _class: JClass,
) -> jdoubleArray {
    let s = STATS.lock().map(|s| *s).unwrap_or_default();
    let values = [
        s.load_secs,
        s.prompt_tokens,
        s.prompt_secs,
        s.gen_tokens,
        s.gen_secs,
        s.drafted,
        s.accepted,
        s.cached_tokens,
    ];
    match env.new_double_array(values.len() as i32) {
        Ok(array) => {
            let _ = env.set_double_array_region(&array, 0, &values);
            array.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}
