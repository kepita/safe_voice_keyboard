//! The phone's processor: how many cores to use, and whether it can run the
//! engine at all. Only the standard library here (but for asking Android),
//! so the tests run on a computer.

use std::path::Path;

/// Each core's highest frequency in kHz, from sysfs; empty if unreadable.
pub fn core_frequencies() -> Vec<u64> {
    frequencies_in(Path::new("/sys/devices/system/cpu"))
}

fn frequencies_in(cpus: &Path) -> Vec<u64> {
    let frequency = |i| {
        let file = cpus.join(format!("cpu{i}/cpufreq/cpuinfo_max_freq"));
        std::fs::read_to_string(file).ok()?.trim().parse().ok()
    };
    (0..64).map_while(frequency).collect()
}

/// How many of the cores are fast ones: within 70% of the fastest. None if
/// the frequencies aren't known.
pub fn performance_cores(khz: &[u64]) -> Option<usize> {
    let max = khz.iter().copied().max().filter(|&max| max > 0)?;
    Some(khz.iter().filter(|&&f| f * 10 >= max * 7).count())
}

/// Inference thread count: the number of performance cores, capped at 4.
///
/// Phone SoCs are heterogeneous: fast cores paired with slow efficiency
/// cores. ggml synchronizes all threads after each operation, so a thread
/// on a slow core stalls the whole pool, and using every core is slower
/// than using only the fast ones ([`performance_cores`]).
/// The count is capped at 4 because grabbing every fast core leaves none
/// for the rest of the system (audio pipeline, the app playing the sound),
/// and any preempted worker stalls the pool at the next op barrier; past
/// 4 threads the matmuls are memory-bound on phone-class SoCs anyway, and
/// more threads mainly build up heat. If the frequencies aren't known, falls back
/// to a conservative 4. The `model_threads` config file (user-settable in
/// Settings › Advanced) overrides the heuristic.
pub fn inference_threads(khz: &[u64]) -> i32 {
    match performance_cores(khz) {
        Some(fast) => fast.clamp(1, 4) as i32,
        None => std::thread::available_parallelism().map_or(4, |n| n.get()).min(4) as i32,
    }
}

const HWCAP_ASIMDHP: u64 = 1 << 10; // FEAT_FP16
const HWCAP_ASIMDDP: u64 = 1 << 20; // FEAT_DotProd

/// CPU features this build's ggml kernels require (see GGML_CPU_ARM_ARCH in
/// the gradle build): dot-product and half-precision SIMD, present on arm64
/// cores since ~2018. Without this check, an older CPU would crash with an
/// illegal instruction mid-inference instead of showing an error.
pub fn check_features() -> Result<(), String> {
    if has_features(hwcap()) {
        return Ok(());
    }
    Err("this device's CPU is too old for this app version (needs arm64 \
         dotprod/fp16, available on phones from ~2018 on)"
        .to_string())
}

fn has_features(hwcap: u64) -> bool {
    hwcap & HWCAP_ASIMDDP != 0 && hwcap & HWCAP_ASIMDHP != 0
}

/// What the processor can do, as Android says it.
#[cfg(all(target_os = "android", target_arch = "aarch64"))]
fn hwcap() -> u64 {
    unsafe { libc::getauxval(libc::AT_HWCAP) }
}

/// Another processor (the emulator's): nothing to check.
#[cfg(not(all(target_os = "android", target_arch = "aarch64")))]
fn hwcap() -> u64 {
    HWCAP_ASIMDHP | HWCAP_ASIMDDP
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Threads for cores of these frequencies, in MHz.
    fn threads(mhz: &[u64]) -> i32 {
        inference_threads(&mhz.iter().map(|m| m * 1000).collect::<Vec<_>>())
    }

    #[test]
    fn only_the_fast_cores_and_four_at_most() {
        // Four slow, three fast, one faster (Pixel 9 Pro).
        assert_eq!(threads(&[1950, 1950, 1950, 1950, 2600, 2600, 2600, 3105]), 4);
        // Six slow, two fast.
        assert_eq!(threads(&[1500, 1500, 1500, 1500, 1500, 1500, 2400, 2400]), 2);
        // One far ahead of the others.
        assert_eq!(threads(&[1800, 1800, 1800, 3000]), 1);
        // All the same: not all eight.
        assert_eq!(threads(&[2000; 8]), 4);
    }

    #[test]
    fn within_70_percent_is_fast() {
        assert_eq!(performance_cores(&[2_100_000, 3_000_000]), Some(2));
        assert_eq!(performance_cores(&[2_099_999, 3_000_000]), Some(1));
    }

    #[test]
    fn frequencies_not_known() {
        for khz in [&[][..], &[0, 0]] {
            assert_eq!(performance_cores(khz), None);
            assert!((1..=4).contains(&inference_threads(khz)));
        }
    }

    #[test]
    fn read_core_by_core() {
        let dir = std::env::temp_dir().join(format!("cpu-test-{}", std::process::id()));
        assert!(frequencies_in(&dir).is_empty());
        // The third says nothing: as before, the ones after it aren't read either.
        for (i, says) in [(0, "1800000\n"), (1, "2400000"), (2, "?"), (3, "2400000")] {
            let core = dir.join(format!("cpu{i}/cpufreq"));
            std::fs::create_dir_all(&core).unwrap();
            std::fs::write(core.join("cpuinfo_max_freq"), says).unwrap();
        }
        let read = frequencies_in(&dir);
        std::fs::remove_dir_all(&dir).unwrap();
        assert_eq!(read, [1_800_000, 2_400_000]);
    }

    #[test]
    fn both_features_are_needed() {
        assert!(has_features(HWCAP_ASIMDHP | HWCAP_ASIMDDP | 1));
        assert!(!has_features(HWCAP_ASIMDHP));
        assert!(!has_features(HWCAP_ASIMDDP));
        assert!(!has_features(0));
        assert!(check_features().is_ok(), "a computer isn't refused");
    }
}
