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

/// Voiced stretches less than this apart (0.3 s) are one.
const JOIN: usize = 15;
/// A finger tapping the screen: a stretch no longer than this (0.16 s; the
/// shortest words, "top" or "ja", take 0.18 s and more, and must not be lost)...
const TAP: usize = 8;
/// ...this near the recording's start or end (0.3 s): the tap that stops it.
const TAP_EDGE: usize = 15;

/// Each frame's energy in dB, smoothed; None for digital silence.
fn levels(samples: &[f32]) -> Vec<Option<f32>> {
    let mut prev: Option<f32> = None;
    samples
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
        .collect()
}

/// The level over which a frame is voiced; None if all is digital silence.
fn voiced_over(levels: &[Option<f32>]) -> Option<f32> {
    let mut live: Vec<f32> = levels.iter().flatten().copied().collect();
    if live.is_empty() {
        return None;
    }
    live.sort_by(|a, b| a.total_cmp(b));
    let floor = live[((live.len() - 1) as f32 * FLOOR_PERCENTILE) as usize];
    Some((floor + SPEECH_DB).max(MIN_SPEECH_DB))
}

/// The voiced stretches, in frames.
fn stretches(levels: &[Option<f32>]) -> Vec<std::ops::Range<usize>> {
    let Some(over) = voiced_over(levels) else { return Vec::new() };
    let mut out: Vec<std::ops::Range<usize>> = Vec::new();
    let mut run = 0;
    for i in 0..=levels.len() {
        if levels.get(i).is_some_and(|l| l.is_some_and(|l| l > over)) {
            run += 1;
            continue;
        }
        if run >= MIN_VOICED_RUN as usize {
            let start = i - run;
            match out.last_mut() {
                Some(last) if start - last.end < JOIN => last.end = i,
                _ => out.push(start..i),
            }
        }
        run = 0;
    }
    out
}

/// From the first of these stretches to the end of the last, in samples.
fn span(stretches: &[std::ops::Range<usize>], samples: usize) -> Option<std::ops::Range<usize>> {
    Some(stretches.first()?.start * FRAME..(stretches.last()?.end * FRAME).min(samples))
}

/// Where the speech is, without any margin: from the first voiced frame
/// to the end of the last, in samples. None if there is no speech to find
/// (digital silence only, or speech too quiet to stand out from the floor).
pub fn voiced_range(samples: &[f32]) -> Option<std::ops::Range<usize>> {
    span(&stretches(&levels(samples)), samples.len())
}

/// The same without the taps that started and stopped the recording: the
/// microphone hears them, and the quiet up to them isn't speech.
fn range_between_taps(samples: &[f32]) -> Option<std::ops::Range<usize>> {
    let levels = levels(samples);
    let mut all = stretches(&levels);
    if all.len() > 1 && all.last().is_some_and(|l| l.len() <= TAP && levels.len() - l.end <= TAP_EDGE) {
        all.pop();
    }
    if all.len() > 1 && all[0].len() <= TAP && all[0].start <= TAP_EDGE {
        all.remove(0);
    }
    span(&all, samples.len())
}

/// A short dictation's speech with `margin` samples around it: Some when
/// the speech itself (the quiet before and after not counted, nor the tap
/// that stops the recording after some thinking) is at most `max` samples.
/// A recording where no speech stands out counts whole.
pub fn short_speech(samples: &[f32], max: usize, margin: usize) -> Option<std::ops::Range<usize>> {
    let Some(voiced) = voiced_range(samples) else {
        return (samples.len() <= max).then(|| 0..samples.len());
    };
    let speech = if voiced.len() <= max { voiced } else { range_between_taps(samples)? };
    (speech.len() <= max).then(|| speech.start.saturating_sub(margin)..(speech.end + margin).min(samples.len()))
}

/// How loud the voice in `samples` is: the middle one of its voiced frames,
/// in dB (of all frames when no speech stands out). None for silence.
fn voice_level(samples: &[f32]) -> Option<f32> {
    let levels = levels(samples);
    let over = voiced_over(&levels)?;
    let live: Vec<f32> = levels.iter().flatten().copied().collect();
    let mut voiced: Vec<f32> = live.iter().copied().filter(|&l| l > over).collect();
    if voiced.is_empty() {
        voiced = live;
    }
    voiced.sort_by(|a, b| a.total_cmp(b));
    Some(voiced[voiced.len() / 2])
}

/// What to multiply `samples` by for its voice to be as loud as the one in `like`.
pub fn gain_to_match(samples: &[f32], like: &[f32]) -> f32 {
    match (voice_level(samples), voice_level(like)) {
        (Some(own), Some(other)) => 10f32.powf((other - own) / 20.0).clamp(0.001, 4.0),
        _ => 1.0,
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

    /// A finger on the glass: a short low thump at `at` seconds.
    fn tap(samples: &mut [f32], at: f32) {
        let from = (at * SR as f32) as usize;
        for (i, s) in samples.iter_mut().skip(from).take(SR / 10).enumerate() {
            let t = i as f32 / SR as f32;
            *s += 0.4 * (-t * 45.0).exp() * (t * 2.0 * std::f32::consts::PI * 140.0).sin();
        }
    }

    #[test]
    fn the_tap_that_stops_it_is_not_speech() {
        // 0.8 s said, then 3.5 s of thinking before the tap.
        let mut samples = recording(5.8, 1.0, 1.8);
        tap(&mut samples, 5.65);
        assert!(voiced_range(&samples).unwrap().len() > 4 * SR, "the tap is heard");
        let r = short_speech(&samples, 4 * SR, 3 * SR / 10).unwrap();
        assert!((r.start as f32 / SR as f32 - 0.7).abs() < 0.05, "{r:?}");
        assert!((r.end as f32 / SR as f32 - 2.1).abs() < 0.05, "{r:?}");
        // The tap that started it too.
        tap(&mut samples, 0.05);
        assert_eq!(short_speech(&samples, 4 * SR, 3 * SR / 10), Some(r));
        // As short, but in the middle: said, not tapped.
        let mut samples = recording(9.0, 1.0, 1.8);
        tap(&mut samples, 6.5);
        assert_eq!(short_speech(&samples, 4 * SR, 0), None);
        // Nothing but a tap: it stays, the model may know better.
        let mut samples = recording(3.0, 9.0, 9.0);
        tap(&mut samples, 2.85);
        assert!(short_speech(&samples, 4 * SR, 0).is_some());
    }

    #[test]
    fn as_loud_as_the_voice() {
        let voice = recording(2.0, 0.5, 1.5);
        let quiet: Vec<f32> = recording(3.0, 1.0, 1.6).iter().map(|s| s * 0.1).collect();
        assert!((gain_to_match(&voice, &quiet) - 0.1).abs() < 0.01, "{}", gain_to_match(&voice, &quiet));
        assert!((gain_to_match(&quiet, &voice) - 4.0).abs() < 0.01, "never more than four times");
        // A loud tap doesn't count as the voice.
        let mut tapped = quiet.clone();
        tap(&mut tapped, 2.85);
        assert!((gain_to_match(&voice, &tapped) - 0.1).abs() < 0.02, "{}", gain_to_match(&voice, &tapped));
        assert_eq!(gain_to_match(&voice, &vec![0.0; SR]), 1.0);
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
