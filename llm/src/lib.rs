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
use once_cell::sync::OnceCell;
use std::num::NonZeroU32;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::Instant;

/// Prompt tokens decoded per batch.
const N_BATCH: usize = 512;
/// Upper bound for the context (prompt + answer); dictations are short.
const MAX_CTX: usize = 4096;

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
}

static BACKEND: OnceCell<LlamaBackend> = OnceCell::new();
static MODEL: Mutex<Option<Loaded>> = Mutex::new(None);
static STATS: Mutex<Stats> = Mutex::new(Stats {
    load_secs: 0.0,
    prompt_tokens: 0.0,
    prompt_secs: 0.0,
    gen_tokens: 0.0,
    gen_secs: 0.0,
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

pub fn generate(system: &str, user: &str, max_tokens: usize, threads: i32) -> Result<String, String> {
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
        .with_n_threads_batch(threads);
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

    // A numeric breakdown shows up as NaN/inf logits right after the prompt;
    // report it with the CPU features llama.cpp was built for.
    let logits = ctx.get_logits_ith(batch.n_tokens() - 1);
    let bad = logits.iter().filter(|v| !v.is_finite()).count();
    if bad > 0 {
        return Err(format!(
            "The language model produced invalid numbers ({bad} of {} values). {}",
            logits.len(),
            system_info()
        ));
    }

    // Answer, greedily: clean-up must be deterministic, not creative.
    let gen_started = Instant::now();
    let vocab = model.vocab();
    let mut sampler = LlamaSampler::greedy();
    let mut out: Vec<u8> = Vec::new();
    let mut n_cur = tokens.len();
    let mut generated = 0usize;
    while generated < max_tokens && n_cur < n_ctx {
        let token = sampler.sample(&ctx, batch.n_tokens() - 1);
        if vocab.is_eog(token) {
            break;
        }
        // Greedy sampling lands on the padding token when the logits are
        // NaN (a numeric breakdown): never hand that on as text.
        if token == vocab.pad() {
            return Err("The language model produced invalid output".into());
        }
        out.extend(vocab.token_to_piece(token, true, None));
        generated += 1;
        batch.clear();
        batch
            .add(token, n_cur as i32, &[0], true)
            .map_err(|e| format!("batch: {e}"))?;
        n_cur += 1;
        ctx.decode(&mut batch).map_err(|e| format!("decode: {e}"))?;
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
    }
    log::info!(
        "prompt {} tok in {:.2}s, answer {} tok in {:.2}s",
        tokens.len(),
        prompt_secs,
        generated,
        gen_secs
    );
    Ok(clean_output(&String::from_utf8_lossy(&out)))
}

/// llama.cpp's build features (NEON, DOTPROD, FP16_VA, …), for diagnostics.
pub fn system_info() -> String {
    // SAFETY: returns a pointer to a static, NUL-terminated string.
    unsafe {
        let ptr = llama_cpp_sys_2::llama_print_system_info();
        if ptr.is_null() {
            return String::new();
        }
        std::ffi::CStr::from_ptr(ptr).to_string_lossy().trim().to_string()
    }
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
        generate(&system, &user, max_tokens.max(1) as usize, threads.max(1))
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

/// Timings of the last load and generation:
/// [loadSecs, promptTokens, promptSecs, answerTokens, answerSecs].
#[no_mangle]
pub extern "system" fn Java_dev_notune_transcribe_LlmEngine_nativeStats(
    env: JNIEnv,
    _class: JClass,
) -> jdoubleArray {
    let s = STATS.lock().map(|s| *s).unwrap_or_default();
    let values = [s.load_secs, s.prompt_tokens, s.prompt_secs, s.gen_tokens, s.gen_secs];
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
    use super::clean_output;

    #[test]
    fn strips_thinking_and_markers() {
        assert_eq!(clean_output("<think>\nhmm\n</think>\n\nHello."), "Hello.");
        assert_eq!(clean_output("<|channel>thought x<channel|>Hi<turn|>"), "Hi");
        assert_eq!(clean_output("Text<|im_end|>"), "Text");
        assert_eq!(clean_output("<think>never closed"), "");
        assert_eq!(clean_output("Done.<pad><pad>"), "Done.");
    }
}
