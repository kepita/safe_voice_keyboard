# Safe Voice Keyboard (Android)

An offline, privacy-focused speech-to-text keyboard for Android, built with Rust. Your speech is transcribed entirely on-device and typed into any app with its own big-key keyboard. Nothing leaves your phone.

Safe Voice Keyboard is a fork of [Offline Voice Input](https://github.com/notune/android_transcribe_app) by notune. Download it from this repository's [releases](https://github.com/kepita/safe_voice_keyboard/releases); what changed in each version is in [CHANGELOG.md](CHANGELOG.md).

## Features

- **A keyboard for big fingers and shaky hands:** a big Speak key, quick replies, Read aloud, tall letters that type when the finger lifts, and word suggestions that learn on the phone only. [More](docs/keyboard.md)
- **Personal dictionary:** your own spellings and words never to write, applied to every transcription. [More](docs/dictionary.md)
- **Optional language model:** Auto Fix and editing by voice, fully offline. [More](docs/language-model.md)
- **Export and import** of settings and data, to keep a copy or set up another phone. [More](docs/export-import.md)
- **100% offline and private:** no internet permission, personal files encrypted on the phone, usage metrics that stay on the phone. [More](docs/privacy.md) · [Metrics](docs/metrics.md)
- **25 languages:** Bulgarian, Croatian, Czech, Danish, Dutch, English, Estonian, Finnish, French, German, Greek, Hungarian, Italian, Latvian, Lithuanian, Maltese, Polish, Portuguese, Romanian, Slovak, Slovenian, Spanish, Swedish, Russian, Ukrainian.
- **Custom speech models:** import any [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp) GGUF model (Whisper, Nemotron streaming, Canary, more Parakeet variants…), and an optional English model next to the international one. All models run through transcribe.cpp (ggml), in a Rust core. [More](docs/models.md)

## Screenshots

<p float="left">
  <img src=".screenshots/screenshot_home.png" width="30%" />
</p>

## Set up

1. Open **Safe Voice Keyboard** once. On the home screen, the **Enable keyboard** card asks for the microphone permission and opens your phone's keyboard settings; turn on **Safe Voice Keyboard** there. The card turns green when both are done.
2. In any app, switch to the keyboard from your keyboard switcher (or make it your default keyboard) and tap **Speak**.

By default the recording keeps running even if you switch apps or the keyboard closes (turn off *Record in background* in settings if you don't want that); the text is inserted when you come back. See [the keyboard](docs/keyboard.md) for everything it does.

## Building

The app has two build flavors: `standard` (GitHub releases, Google Play) bundles the Parakeet model, `fdroid` is the same app without it. Prerequisites, signing, versioning and the project structure are in [docs/development.md](docs/development.md).

```bash
./gradlew assembleStandardDebug     # app/build/outputs/apk/standard/debug/
./gradlew assembleStandardRelease   # app/build/outputs/apk/standard/release/
./gradlew bundleStandardRelease     # app/build/outputs/bundle/standardRelease/ (Google Play)
./gradlew assembleFdroidRelease     # app/build/outputs/apk/fdroid/release/ (no bundled model)
```

## Acknowledgments

- **Speech Model:** [Parakeet Ultra](https://huggingface.co/moondream/parakeet-ultra) by moondream, a further-trained [Parakeet TDT 0.6b v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) by NVIDIA (same 25 European languages, more accurate).
    - GGUF conversion by [handy-computer](https://huggingface.co/handy-computer/parakeet-ultra-gguf).
    - Licensed under [CC-BY 4.0](https://creativecommons.org/licenses/by/4.0/).
- **Word lists** (common words, and the words for suggestions): [wordfreq](https://github.com/rspeer/wordfreq) by Robyn Speer and contributors, under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/); word pairs and triples counted from [Tatoeba](https://tatoeba.org)'s sentences, under [CC BY 2.0 FR](https://creativecommons.org/licenses/by/2.0/fr/). See the `NOTICE.txt` files in `app/src/main/assets/`.
- **Inference Backend:** [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp) by CJ Pais / Handy Computer.

## License

[MIT](LICENSE)
