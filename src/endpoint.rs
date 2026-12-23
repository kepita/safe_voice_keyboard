//! Trimming of quiet stretches around finished recordings before they are
//! transcribed, by frame energy.
//!
//! Works on fixed 20 ms frames and compares each frame's energy to the
//! recording's noise floor: a low percentile of its frames. Because the floor
//! follows the quiet parts of whatever is recorded, it adapts to loud steady
//! background noise (fan, car, café) as well as to quiet or loud microphones,
//! instead of relying on absolute thresholds that some devices never cross.

/// 20 ms frames.
const FRAME: usize = 320;
/// Percentile of the window used as the floor (robust to dropout frames).
const FLOOR_PERCENTILE: f32 = 0.1;
/// A frame is voiced this far above the noise floor.
const SPEECH_DB: f32 = 10.0;
/// ...and above this absolute level (ignores near-silent hiss).
const MIN_SPEECH_DB: f32 = -55.0;
/// Consecutive voiced frames (60 ms) that count as speech, not a click.
const MIN_VOICED_RUN: u32 = 3;
/// Frames below this are digital silence (many devices deliver zeros while
/// the input stream warms up); they would drag the noise floor far below the
/// real background, so they are skipped.
const DIGITAL_SILENCE_DB: f32 = -90.0;

/// Audio kept before the first and after the last speech when trimming.
const TRIM_MARGIN: usize = 16_000;
/// Quiet stretches shorter than this are left alone.
const MIN_TRIM: usize = 2 * 16_000;

/// Where the speech is, without any margin: from the first voiced frame
/// to the end of the last, in samples. None if there is no speech to find
/// (digital silence only, or speech too quiet to stand out from the floor).
pub fn voiced_range(samples: &[f32]) -> Option<std::ops::Range<usize>> {
    let mut prev: Option<f32> = None;
    let smoothed: Vec<Option<f32>> = samples
        .chunks(FRAME)
        .map(|frame| {
            let energy = frame.iter().map(|x| x * x).sum::<f32>() / frame.len() as f32;
            let db = 10.0 * (energy + 1e-10).log10();
            if db < DIGITAL_SILENCE_DB {
                prev = None;
                return None;
            }
            let s = prev.map_or(db, |p| 0.5 * p + 0.5 * db);
            prev = Some(s);
            Some(s)
        })
        .collect();

    let mut live: Vec<f32> = smoothed.iter().flatten().copied().collect();
    if live.is_empty() {
        return None;
    }
    live.sort_by(|a, b| a.total_cmp(b));
    let floor = live[((live.len() - 1) as f32 * FLOOR_PERCENTILE) as usize];

    let (mut first, mut last, mut run) = (None, 0, 0);
    for (i, s) in smoothed.iter().enumerate() {
        let voiced = s.is_some_and(|s| s > floor + SPEECH_DB && s > MIN_SPEECH_DB);
        run = if voiced { run + 1 } else { 0 };
        if run >= MIN_VOICED_RUN as usize {
            first.get_or_insert(i + 1 - run);
            last = i + 1;
        }
    }
    first.map(|first| first * FRAME..(last * FRAME).min(samples.len()))
}

/// A short dictation's speech with `margin` samples around it: Some when
/// the speech itself (the quiet before and after not counted) is at most
/// `max` samples. A recording where no speech stands out counts whole.
pub fn short_speech(samples: &[f32], max: usize, margin: usize) -> Option<std::ops::Range<usize>> {
    match voiced_range(samples) {
        Some(v) if v.len() <= max => Some(v.start.saturating_sub(margin)..(v.end + margin).min(samples.len())),
        Some(_) => None,
        None => (samples.len() <= max).then(|| 0..samples.len()),
    }
}

/// True if a recording holds speech at all (not digital silence only).
fn has_signal(samples: &[f32]) -> bool {
    samples.chunks(FRAME).any(|frame| {
        let energy = frame.iter().map(|x| x * x).sum::<f32>() / frame.len() as f32;
        10.0 * (energy + 1e-10).log10() >= DIGITAL_SILENCE_DB
    })
}

/// The part of a finished recording worth transcribing. Long quiet stretches
/// before the first and after the last speech are cut, keeping a margin:
/// after ~10 s of quiet the model drops or garbles a short phrase, and it
/// invents sentences in long trailing silence (the user paused before
/// speaking, or forgot to stop). The noise floor is taken over the whole
/// recording, so speech right at the start still stands out. Empty if the
/// recording is digital silence only; the whole recording if no speech is
/// found (very quiet speech is left to the model).
pub fn speech_range(samples: &[f32]) -> std::ops::Range<usize> {
    if !has_signal(samples) {
        return 0..0;
    }
    let Some(voiced) = voiced_range(samples) else {
        return 0..samples.len();
    };
    let mut start = voiced.start.saturating_sub(TRIM_MARGIN);
    let mut end = (voiced.end + TRIM_MARGIN).min(samples.len());
    if start < MIN_TRIM {
        start = 0;
    }
    if samples.len() - end < MIN_TRIM {
        end = samples.len();
    }
    start..end
}

#[cfg(test)]
mod tests {
    use super::*;

    const SR: usize = 16_000;

    /// Quiet background noise, with a loud tone from `from` to `to` seconds.
    fn recording(total: f32, from: f32, to: f32) -> Vec<f32> {
        let mut seed = 12345u32;
        (0..(total * SR as f32) as usize)
            .map(|i| {
                seed = seed.wrapping_mul(1_103_515_245).wrapping_add(12345);
                let noise = ((seed >> 16) as f32 / 32768.0 - 1.0) * 0.002;
                let t = i as f32 / SR as f32;
                let tone = if t >= from && t < to { 0.3 * (t * 2.0 * std::f32::consts::PI * 220.0).sin() } else { 0.0 };
                noise + tone
            })
            .collect()
    }

    #[test]
    fn the_speech_alone() {
        // "How are you?" said after 2.5 s, 0.8 s long, then 2.5 s before stop.
        let r = voiced_range(&recording(5.8, 2.5, 3.3)).unwrap();
        let (from, to) = (r.start as f32 / SR as f32, r.end as f32 / SR as f32);
        assert!((from - 2.5).abs() < 0.05, "starts at {from}");
        assert!((to - 3.3).abs() < 0.05, "ends at {to}");
        assert!(r.len() < 4 * SR);
    }

    #[test]
    fn short_quiet_stretches_stay_in_what_is_transcribed() {
        // Under 2 s of quiet on each side: nothing is trimmed, though the speech is short.
        let samples = recording(5.8, 2.5, 3.3);
        let kept = speech_range(&samples);
        assert_eq!(kept, 0..samples.len());
        // The whole recording is over 4 s: measuring it, not the speech, left the phrase out.
        assert!(kept.len() > 4 * SR);
    }

    #[test]
    fn long_quiet_stretches_are_trimmed_with_a_margin() {
        let samples = recording(12.0, 5.0, 6.0);
        let kept = speech_range(&samples);
        // A second of margin; the smoothing over frames carries the end a few frames on.
        assert!((kept.start as f32 / SR as f32 - 4.0).abs() < 0.1, "{kept:?}");
        assert!((kept.end as f32 / SR as f32 - 7.0).abs() < 0.1, "{kept:?}");
    }

    #[test]
    fn a_short_dictation_in_a_long_recording_is_short() {
        // 0.8 s said in a 5.8 s recording: short, kept with 0.3 s around it.
        let r = short_speech(&recording(5.8, 2.5, 3.3), 4 * SR, 3 * SR / 10).unwrap();
        assert!((r.start as f32 / SR as f32 - 2.2).abs() < 0.05);
        assert!((r.end as f32 / SR as f32 - 3.6).abs() < 0.05);
        // 5 s said: not short, however it is recorded.
        assert_eq!(short_speech(&recording(7.0, 1.0, 6.0), 4 * SR, 3 * SR / 10), None);
        // Speech at the very start or end: the margin stops at the recording's edges.
        let r = short_speech(&recording(2.0, 0.0, 1.9), 4 * SR, 3 * SR / 10).unwrap();
        assert_eq!(r.start, 0);
        assert_eq!(r.end, 2 * SR);
        // No speech found: the whole recording, if it is short.
        let noise = recording(3.0, 9.0, 9.0);
        assert_eq!(short_speech(&noise, 4 * SR, 0), Some(0..noise.len()));
        assert_eq!(short_speech(&recording(6.0, 9.0, 9.0), 4 * SR, 0), None);
    }

    #[test]
    fn silence_and_no_speech() {
        assert_eq!(speech_range(&vec![0.0; 3 * SR]), 0..0);
        assert_eq!(voiced_range(&vec![0.0; 3 * SR]), None);
        // Only steady noise: no speech found, everything is left to the model.
        let noise = recording(3.0, 9.0, 9.0);
        assert_eq!(voiced_range(&noise), None);
        assert_eq!(speech_range(&noise), 0..noise.len());
    }
}
