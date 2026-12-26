pub mod ab;
pub mod ab_config;
pub mod assets;
pub mod audio;
pub mod callbacks;
pub mod config;
pub mod cpu;
pub mod endpoint;
pub mod engine;
pub mod ime;
pub mod lead;
pub mod loader;
pub mod model_kind;
pub mod main_activity;
pub mod models;
pub mod status;
pub mod voice_session;
pub mod words;

/// The log, set up by whichever part of the app comes first.
pub(crate) fn init_logging() {
    android_logger::init_once(
        android_logger::Config::default().with_max_level(log::LevelFilter::Info),
    );
}
