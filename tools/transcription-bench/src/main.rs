//! Transcription bench: the heavy test of the speech models, on a computer.
//!
//! Runs every model given over a set of clips with known text, the way the
//! keyboard does (the language on the key as hint; the phrase before short
//! dictations for models that ignore the hint, then taken out), and prints,
//! per model, how often it wrote the text exactly, its word error rate and
//! its time, then each pair's head-to-head (the one closer to the text wins
//! a clip). The same rules as the app: src/lead.rs and src/model_kind.rs.
//!
//!   transcription-bench --clips clips/list.tsv --models a.gguf,b.gguf [--lead DIR] [--threads 4] [--pad-ms 500] [--no-hint]
//!
//! list.tsv: one clip per line, `file.wav<TAB>language<TAB>what was said`,
//! files relative to the list; 16 kHz mono 16-bit WAV. make-clips.sh makes
//! a set with Piper voices.

#[path = "../../../src/lead.rs"]
mod lead;
#[path = "../../../src/model_kind.rs"]
mod model_kind;
#[path = "../../../src/endpoint.rs"]
#[allow(dead_code)]
mod endpoint;

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::time::Instant;
use transcribe_cpp::{Model, RunOptions, SessionOptions, Task, TimestampKind};

struct Clip {
    name: String,
    language: String,
    said: String,
    samples: Vec<f32>,
}

/// One model's result on one clip.
struct Done {
    exact: bool,
    wer: f64,
    secs: f64,
}

fn read_wav(path: &Path) -> Vec<f32> {
    let mut r = hound::WavReader::open(path).unwrap_or_else(|e| panic!("{}: {}", path.display(), e));
    r.samples::<i16>().map(|s| s.unwrap() as f32 / 32768.0).collect()
}

/// The app's lead phrases: 16 kHz mono 4-bit IMA ADPCM WAV (as LeadPhrase.java decodes them).
fn read_adpcm(path: &Path) -> Option<Vec<f32>> {
    const STEPS: [i32; 89] = [
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97,
        107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724,
        796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026,
        4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500,
        20350, 22385, 24623, 27086, 29794, 32767,
    ];
    const INDEX: [i32; 8] = [-1, -1, -1, -1, 2, 4, 6, 8];
    let b = std::fs::read(path).ok()?;
    let u16at = |i: usize| u16::from_le_bytes([b[i], b[i + 1]]) as usize;
    let u32at = |i: usize| u32::from_le_bytes([b[i], b[i + 1], b[i + 2], b[i + 3]]) as usize;
    let (mut at, mut align, mut frames) = (12, 0usize, usize::MAX);
    while at + 8 <= b.len() {
        let (id, size) = (&b[at..at + 4], u32at(at + 4));
        let body = at + 8;
        match id {
            b"fmt " => align = u16at(body + 12),
            b"fact" => frames = u32at(body),
            b"data" => {
                let end = (body + size).min(b.len());
                let mut out = Vec::new();
                let mut block = body;
                while block + 4 <= end && out.len() < frames {
                    let mut pred = i16::from_le_bytes([b[block], b[block + 1]]) as i32;
                    let mut index = (b[block + 2] as i32).clamp(0, 88);
                    out.push(pred as f32 / 32768.0);
                    for &byte in &b[block + 4..(block + align).min(end)] {
                        for nib in [byte & 0x0f, byte >> 4] {
                            if out.len() >= frames {
                                break;
                            }
                            let n = nib as i32;
                            let diff = ((2 * (n & 7) + 1) * STEPS[index as usize]) >> 3;
                            pred = (if n & 8 != 0 { pred - diff } else { pred + diff }).clamp(-32768, 32767);
                            index = (index + INDEX[(n & 7) as usize]).clamp(0, 88);
                            out.push(pred as f32 / 32768.0);
                        }
                    }
                    block += align;
                }
                return Some(out);
            }
            _ => {}
        }
        at = body + size + (size & 1);
    }
    None
}

/// The lead phrases' texts, from LeadPhrase.java (one place for them).
fn lead_texts(java: &Path) -> HashMap<String, String> {
    let mut out = HashMap::new();
    let Ok(src) = std::fs::read_to_string(java) else { return out };
    for line in src.lines() {
        let l = line.trim();
        if let Some(rest) = l.strip_prefix("TEXTS.put(\"") {
            if let Some((lang, tail)) = rest.split_once("\", \"") {
                if let Some(text) = tail.strip_suffix("\");") {
                    out.insert(lang.to_string(), text.replace("\\\"", "\""));
                }
            }
        }
    }
    out
}

/// Lower case words, without punctuation: what "the same text" compares.
fn words(text: &str) -> Vec<String> {
    text.to_lowercase()
        .chars()
        .map(|c| if c.is_alphanumeric() || c == '\'' { c } else { ' ' })
        .collect::<String>()
        .split_whitespace()
        .map(str::to_string)
        .collect()
}

/// Word error rate: word edits to turn `got` into `said`, over the words said.
fn wer(said: &[String], got: &[String]) -> f64 {
    let mut prev: Vec<usize> = (0..=got.len()).collect();
    for (i, s) in said.iter().enumerate() {
        let mut cur = vec![i + 1; got.len() + 1];
        for (j, g) in got.iter().enumerate() {
            cur[j + 1] = (prev[j] + usize::from(s != g)).min(prev[j + 1] + 1).min(cur[j] + 1);
        }
        prev = cur;
    }
    prev[got.len()] as f64 / said.len().max(1) as f64
}

fn median(mut v: Vec<f64>) -> f64 {
    if v.is_empty() {
        return f64::NAN;
    }
    v.sort_by(|a, b| a.partial_cmp(b).unwrap());
    let n = v.len();
    if n % 2 == 1 { v[n / 2] } else { (v[n / 2 - 1] + v[n / 2]) / 2.0 }
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let arg = |name: &str| args.iter().position(|a| a == name).and_then(|i| args.get(i + 1)).cloned();
    let list = PathBuf::from(arg("--clips").expect("--clips list.tsv"));
    let models: Vec<PathBuf> = arg("--models").expect("--models a.gguf,b.gguf").split(',').map(PathBuf::from).collect();
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../..");
    let lead_dir = arg("--lead").map(PathBuf::from).unwrap_or_else(|| root.join("app/src/main/assets/lead_phrase"));
    let threads: i32 = arg("--threads").and_then(|t| t.parse().ok()).unwrap_or(4);
    // Silence around each clip, as a recording has before the first word and
    // until stop is tapped (synthetic clips have none; streaming models such
    // as Nemotron miss a last word that ends the audio).
    // Without the language hint: what the model writes when it guesses the language.
    let no_hint = args.iter().any(|a| a == "--no-hint");
    let pad_ms: usize = arg("--pad-ms").and_then(|t| t.parse().ok()).unwrap_or(500);
    let texts = lead_texts(&root.join("app/src/main/java/dev/notune/transcribe/LeadPhrase.java"));

    let dir = list.parent().unwrap_or(Path::new(".")).to_path_buf();
    let clips: Vec<Clip> = std::fs::read_to_string(&list)
        .expect("clips list")
        .lines()
        .filter(|l| !l.trim().is_empty() && !l.starts_with('#'))
        .map(|l| {
            let f: Vec<&str> = l.splitn(3, '\t').collect();
            let pad = vec![0.0f32; pad_ms * 16];
            let samples = [pad.clone(), read_wav(&dir.join(f[0])), pad].concat();
            Clip { name: f[0].to_string(), language: f[1].to_string(), said: f[2].to_string(), samples }
        })
        .collect();
    let leads: HashMap<String, lead::LeadPhrase> = texts
        .iter()
        .filter_map(|(lang, text)| {
            read_adpcm(&lead_dir.join(format!("{}.wav", lang))).map(|s| (lang.clone(), lead::LeadPhrase { samples: s, text: text.clone() }))
        })
        .collect();
    eprintln!("{} clips, {} lead phrases, {} models", clips.len(), leads.len(), models.len());

    let mut names = Vec::new();
    let mut results: Vec<HashMap<String, Done>> = Vec::new();
    for path in &models {
        let name = path.file_stem().unwrap().to_string_lossy().to_string();
        let model = Model::load(path).unwrap_or_else(|e| panic!("{}: {}", path.display(), e));
        let arch = model.arch();
        let languages = model.capabilities().map(|c| c.languages).unwrap_or_default();
        let follows = model_kind::follows_language(&arch, path);
        let needs_lead = model_kind::needs_lead(follows, languages.len());
        eprintln!("{}: {} · follows the hint: {} · {} languages · phrase: {}", name, arch, follows, languages.len(), needs_lead);
        let mut session = model.session_with(&SessionOptions { n_threads: threads, ..Default::default() }).unwrap();
        let mut done = HashMap::new();
        for clip in &clips {
            // A model that doesn't write the clip's language isn't tried on it.
            if !languages.is_empty() && !languages.iter().any(|l| l == &clip.language || l.starts_with(&format!("{}-", clip.language))) {
                continue;
            }
            let language = model_kind::model_language(&clip.language, &languages);
            let opts = RunOptions { task: Task::Transcribe, language: (!no_hint).then_some(language), ..Default::default() };
            let started = Instant::now();
            let mut text = None;
            // As the app: long quiet stretches trimmed, then the phrase before a
            // short dictation (its speech alone counted), as loud as the voice and
            // close around the speech, then with more room if nothing came of it.
            let kept = &clip.samples[endpoint::speech_range(&clip.samples)];
            for margin in [16_000 * 3 / 10, 16_000 * 8 / 10] {
                let short = endpoint::short_speech(kept, 4 * 16_000, margin);
                let (true, Some(around), Some(l)) = (needs_lead, short, leads.get(&clip.language)) else { break };
                let timed = RunOptions { timestamps: TimestampKind::Word, ..opts.clone() };
                let speech = &kept[around];
                let gain = endpoint::gain_to_match(&l.samples, speech);
                if let Ok(t) = session.run(&l.before(speech, gain), &timed) {
                    let times: Vec<(i64, i64)> = t.words.iter().map(|w| (w.t0_ms, w.t1_ms)).collect();
                    let (out, found) = lead::strip(&t.text, &times, l.boundary_ms(), &l.text);
                    if found && !out.trim().is_empty() {
                        text = Some(out);
                        break;
                    }
                }
            }
            let text = text.unwrap_or_else(|| match session.run(kept, &opts) {
                Ok(t) => t.text,
                Err(e) => {
                    eprintln!("  {} failed on {}: {}", name, clip.name, e);
                    String::new()
                }
            });
            let secs = started.elapsed().as_secs_f64();
            let (said, got) = (words(&clip.said), words(&text));
            done.insert(clip.name.clone(), Done { exact: said == got, wer: wer(&said, &got), secs });
            if std::env::var_os("BENCH_VERBOSE").is_some() {
                eprintln!("  {} {:?} → {:?}", clip.name, clip.said, text.trim());
            }
        }
        names.push(name);
        results.push(done);
    }

    println!("| Model | Clips | Exact | Word error rate | Median time | Average time |");
    println!("|---|---|---|---|---|---|");
    for (name, done) in names.iter().zip(&results) {
        let n = done.len().max(1) as f64;
        let exact = done.values().filter(|d| d.exact).count();
        let wer: f64 = done.values().map(|d| d.wer).sum::<f64>() / n;
        let secs: Vec<f64> = done.values().map(|d| d.secs).collect();
        let avg = secs.iter().sum::<f64>() / n;
        println!("| {} | {} | {} ({:.0}%) | {:.1}% | {:.2} s | {:.2} s |", name, done.len(), exact,
            100.0 * exact as f64 / n, 100.0 * wer, median(secs), avg);
    }
    println!();
    println!("| Head to head (clips both wrote) | Wins | Same | Wins |");
    println!("|---|---|---|---|");
    for i in 0..names.len() {
        for j in i + 1..names.len() {
            let (mut wi, mut wj, mut same) = (0, 0, 0);
            for (clip, a) in &results[i] {
                let Some(b) = results[j].get(clip) else { continue };
                if (a.wer - b.wer).abs() < 1e-9 { same += 1 } else if a.wer < b.wer { wi += 1 } else { wj += 1 }
            }
            println!("| {} vs {} | {} | {} | {} |", names[i], names[j], wi, same, wj);
        }
    }
}
