//! On-device language model for Ultra Voice Keyboard (llama.cpp via
//! `llama-cpp-2`), used to clean up dictated text.
//!
//! This is its own shared library (`libultra_llm.so`): llama.cpp bundles a
//! copy of ggml, and so does transcribe.cpp in the speech engine's library.
//! Kept apart, each library resolves ggml to its own copy (rustc's cdylib
//! export list hides everything but the JNI functions below).
//!
//! The Java side is `dev.notune.transcribe.LlmEngine`. All calls come from
//! its single worker thread; the mutex only guards against misuse.

use jni::objects::{JClass, JString};
use jni::sys::{jdoubleArray, jint, jstring};
use jni::JNIEnv;
use llama_cpp_2::context::params::LlamaContextParams;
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

/// Prompt tokens decoded per batch.
const N_BATCH: usize = 512;
/// Upper bound for the context (prompt + answer); dictations are short.
const MAX_CTX: usize = 4096;
/// Most tokens guessed per step (prompt lookup decoding, see `draft`).
const MAX_DRAFT: usize = 8;
/// Tuning knobs for `draft` (max guesses, min n-gram length). The defaults,
/// 3 guesses after a 2-token match, were the fastest on Qwen3.5 2B and
/// Gemma 4 E2B; debug builds can change them (LlmEngine).
static DRAFT_MAX: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(3);
static DRAFT_MIN_N: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(2);

/// Sets the lookup knobs: at most `max_guesses` per step (0 turns guessing
/// off) after a match of at least `min_ngram` tokens.
pub fn set_lookup_params(max_guesses: usize, min_ngram: usize) {
    DRAFT_MAX.store(max_guesses.min(MAX_DRAFT), Ordering::SeqCst);
    DRAFT_MIN_N.store(min_ngram.clamp(1, 3), Ordering::SeqCst);
}

struct Loaded {
    path: String,
    model: LlamaModel,
}

#[derive(Default, Clone, Copy)]
struct Stats {
    load_secs: f64,
    prompt_tokens: f64,
    prompt_secs: f64,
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
    *guard = Some(Loaded { path: path.to_string(), model });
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

/// Prompt lookup: guesses the next tokens by finding the most recent earlier
/// occurrence of the last 3 (else 2, else 1) tokens in `history` (prompt +
/// answer so far) and proposing what followed it. A clean-up mostly copies
/// the dictation, so the guesses are often right; wrong ones only cost a bit
/// of extra work, as every guess is checked against the model's own choice.
fn draft(history: &[LlamaToken], max: usize, min_n: usize) -> Vec<LlamaToken> {
    for n in (min_n.max(1)..=3).rev() {
        if history.len() <= n {
            continue;
        }
        let tail_start = history.len() - n;
        let tail = &history[tail_start..];
        // A single matching token is a weaker hint: guess less after it.
        let limit = if n == 1 { max.min(3) } else { max };
        for i in (0..tail_start).rev() {
            if &history[i..i + n] == tail {
                let start = i + n;
                let stop = (start + limit).min(history.len());
                if start < stop {
                    return history[start..stop].to_vec();
                }
            }
        }
    }
    Vec::new()
}

/// Drops thinking blocks and stray turn markers from the raw answer.
fn clean_output(raw: &str) -> String {
    let mut text = raw.to_string();
    for (open, close) in [("<think>", "</think>"), ("<|channel>", "<channel|>")] {
        while let Some(start) = text.find(open) {
            match text[start..].find(close) {
                Some(rel) => text.replace_range(start..start + rel + close.len(), ""),
                None => text.truncate(start),
            }
        }
    }
    for marker in ["<turn|>", "<|im_end|>", "<end_of_turn>", "<eos>", "</s>", "<pad>"] {
        text = text.replace(marker, "");
    }
    text.trim().to_string()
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
    let guard = MODEL.lock().map_err(|_| "model lock poisoned".to_string())?;
    let loaded = guard.as_ref().ok_or("No language model is loaded")?;
    let model = &loaded.model;

    let prompt = build_prompt(model, system, user);
    let tokens = model.vocab().tokenize(prompt.as_bytes(), true, true);
    if tokens.is_empty() {
        return Err("Empty prompt".into());
    }
    let n_ctx = (tokens.len() + max_tokens + 8).min(MAX_CTX);
    if tokens.len() + 8 >= n_ctx {
        return Err("The text is too long for the language model".into());
    }
    let ctx_params = LlamaContextParams::default()
        .with_n_ctx(NonZeroU32::new(n_ctx as u32))
        .with_n_batch(N_BATCH as u32)
        .with_n_threads(threads)
        .with_n_threads_batch(threads)
        // Hybrid models (Qwen3.5: attention + recurrent layers) can only
        // take back wrong guesses with per-token state snapshots.
        .with_n_rs_seq(MAX_DRAFT as u32 + 1);
    let mut ctx = model
        .new_context(backend, ctx_params)
        .map_err(|e| format!("Couldn't create the model context: {e}"))?;

    CANCEL.store(false, Ordering::SeqCst);
    let started = Instant::now();

    // Prompt, in batches; only the last token's logits are needed.
    let mut batch = LlamaBatch::new(N_BATCH, 1);
    let last = tokens.len() - 1;
    for (chunk_index, chunk) in tokens.chunks(N_BATCH).enumerate() {
        batch.clear();
        for (i, token) in chunk.iter().enumerate() {
            let pos = chunk_index * N_BATCH + i;
            batch
                .add(*token, pos as i32, &[0], pos == last)
                .map_err(|e| format!("batch: {e}"))?;
        }
        ctx.decode(&mut batch).map_err(|e| format!("decode: {e}"))?;
        if CANCEL.load(Ordering::SeqCst) {
            return Err("Cancelled".into());
        }
    }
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
                for (chunk_index, chunk) in history[..kept_end].chunks(N_BATCH).enumerate() {
                    batch.clear();
                    for (i, token) in chunk.iter().enumerate() {
                        let pos = chunk_index * N_BATCH + i;
                        batch
                            .add(*token, pos as i32, &[0], false)
                            .map_err(|e| format!("batch: {e}"))?;
                    }
                    ctx.decode(&mut batch).map_err(|e| format!("decode: {e}"))?;
                }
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
        s.gen_tokens = generated as f64;
        s.gen_secs = gen_secs;
        s.drafted = drafted as f64;
        s.accepted = accepted_total as f64;
    }
    log::info!(
        "prompt {} tok in {:.2}s, answer {} tok in {:.2}s, guesses {}/{} kept",
        tokens.len(),
        prompt_secs,
        generated,
        gen_secs,
        accepted_total,
        drafted
    );
    Ok(clean_output(&String::from_utf8_lossy(&out)))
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
/// promptSecs, answerTokens, answerSecs, guessedTokens, acceptedGuesses].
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
    ];
    match env.new_double_array(values.len() as i32) {
        Ok(array) => {
            let _ = env.set_double_array_region(&array, 0, &values);
            array.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

#[cfg(test)]
mod tests {
    use super::{clean_output, draft};
    use llama_cpp_2::token::LlamaToken;

    fn t(ids: &[i32]) -> Vec<LlamaToken> {
        ids.iter().map(|&i| LlamaToken::new(i)).collect()
    }

    #[test]
    fn draft_follows_the_latest_match() {
        // "1 2 3 4 5 | 9 2 3" -> after "2 3" came "4 5 9 2 3" (capped at 4)
        assert_eq!(draft(&t(&[1, 2, 3, 4, 5, 9, 2, 3]), 4, 2), t(&[4, 5, 9, 2]));
        // the most recent earlier occurrence wins (a single token: at most 3)
        assert_eq!(draft(&t(&[7, 1, 7, 2, 8, 9, 7]), 8, 1), t(&[2, 8, 9]));
        // with a 2-token minimum, a single matching token isn't enough
        assert!(draft(&t(&[7, 1, 7, 2, 8, 7]), 8, 2).is_empty());
    }

    #[test]
    fn draft_prefers_longer_ngrams_and_handles_no_match() {
        // "5 6" matches at the start; "6" alone also matches later on
        assert_eq!(draft(&t(&[5, 6, 1, 6, 2, 5, 6]), 2, 1), t(&[1, 6]));
        assert!(draft(&t(&[1, 2, 3]), 8, 1).is_empty());
        assert!(draft(&t(&[1, 2, 1, 2]), 0, 1).is_empty());
    }

    #[test]
    fn strips_thinking_and_markers() {
        assert_eq!(clean_output("<think>\nhmm\n</think>\n\nHello."), "Hello.");
        assert_eq!(clean_output("<|channel>thought x<channel|>Hi<turn|>"), "Hi");
        assert_eq!(clean_output("Text<|im_end|>"), "Text");
        assert_eq!(clean_output("<think>never closed"), "");
        assert_eq!(clean_output("Done.<pad><pad>"), "Done.");
    }
}
