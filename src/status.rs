//! What the engine is doing, as the app hears it (`onStatusUpdate`): a code
//! that says what it is, and a text that is only ever shown.
//!
//! The app's side is `EngineStatus.java`: the same names and codes, compared
//! by `EngineStatusTest`. No Android or model types here.

/// What the engine is doing. The code is what the app goes by.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum Status {
    /// Loaded, with nothing to do; also right before a dictation's text.
    Ready = 0,
    /// Loading a model, or unpacking the bundled one.
    Loading = 1,
    /// Something waits for a load that another thread is doing.
    Waiting = 2,
    /// Recording.
    Listening = 3,
    /// A recording is being transcribed.
    Transcribing = 4,
    /// The recording was thrown away.
    Canceled = 5,
    /// There is no model to load: none imported, none bundled (F-Droid).
    NoModel = 6,
    /// Something went wrong; the text says what.
    Error = 7,
}

impl Status {
    /// The number the app gets.
    pub fn code(self) -> i32 {
        self as i32
    }
}

#[cfg(test)]
mod tests {
    use super::Status::*;

    /// Released apps never see another engine's codes (both are in the same
    /// APK), but a code used twice would mix two states up.
    #[test]
    fn each_has_its_own_code() {
        let all = [Ready, Loading, Waiting, Listening, Transcribing, Canceled, NoModel, Error];
        for (i, s) in all.iter().enumerate() {
            assert_eq!(s.code(), i as i32, "{:?}", s);
        }
    }
}
