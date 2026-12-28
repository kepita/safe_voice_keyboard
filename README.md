# Safe Voice Keyboard (Android)

An offline, privacy-focused speech-to-text keyboard for Android, built with Rust. Your speech is transcribed entirely on-device and typed into any app with its own big-key keyboard. Nothing leaves your phone.

Safe Voice Keyboard is a fork of [Offline Voice Input](https://github.com/notune/android_transcribe_app) by notune. Download it from this repository's [releases](https://github.com/kepita/safe_voice_keyboard/releases); what changed in each version is in [CHANGELOG.md](CHANGELOG.md).

## Features

- **A state-of-the-art speech model, running on the phone:** [Parakeet Ultra](https://huggingface.co/moondream/parakeet-ultra), a further-trained NVIDIA Parakeet TDT 0.6B v3, is built in. You can import any other [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp) GGUF model (Whisper, Nemotron streaming, Canary, more Parakeet variants…) and give each of your languages its own model (an English-only one for English, say). Every model runs on the phone, through transcribe.cpp (ggml) in a Rust core. [More](docs/models.md)
- **100 languages:** the built-in model covers 25 European languages (Bulgarian, Croatian, Czech, Danish, Dutch, English, Estonian, Finnish, French, German, Greek, Hungarian, Italian, Latvian, Lithuanian, Maltese, Polish, Portuguese, Romanian, Slovak, Slovenian, Spanish, Swedish, Russian, Ukrainian); Whisper large-v3 turbo covers 100, Nemotron 32 including Chinese, Japanese, Korean, Arabic and Hindi. Choose the languages you speak: a language key switches between them, each with its own model and letters, and short dictations start with a phrase in their language so the model doesn't mistake it. [More](docs/models.md#your-languages)
- **100% offline and private:** no internet permission, personal files encrypted on the phone, usage metrics that stay on the phone. [More](docs/privacy.md) · [Metrics](docs/metrics.md)
- **Tap and say it again:** tap a word, or the first and last of several, and what you say next takes their place. [More](docs/keyboard.md#tapping-words-to-select-them)
- **Auto Fix and Voice Edit:** an optional language model, also fully offline, fixes punctuation and slips in a dictation, and changes the text when you say how ("replace Monday with Tuesday", "make it more formal"). [More](docs/language-model.md)
- **Personal dictionary:** your own spellings and words never to write, applied to every transcription; the keyboard offers to add a word when you fix it. [More](docs/dictionary.md)
- **A keyboard for big fingers and shaky hands:** a big Speak key, quick replies, Read aloud, tall letters that type when the finger lifts, and word suggestions that learn on the phone only; held sideways, a wide layout with half the letters under each thumb. [More](docs/keyboard.md)

## Set up

1. Open **Safe Voice Keyboard**. The first start takes you through it, one step per screen, in big type: whether you used it before (a backup from your other phone brings back your languages, words and settings), your languages, the microphone, switching the keyboard on in your phone's settings and choosing it, then a first dictation to try it. It also offers, optionally, the language model for Auto Fix and voice edit (Gemma 4 E2B on phones with 8 GB of memory or more, Qwen3.5 2B below), downloaded while you do the other steps. Without a built-in speech model (the F-Droid build), it also recommends one for your languages (the most accurate version: Parakeet Ultra Best, 740 MB, for European languages), has your browser download it while you do the other steps, then imports and checks the file. *Set up later* skips it; the home screen's **Enable keyboard** card does the same steps.
2. In any app, the keyboard opens when you write (or switch to it from your keyboard switcher) and you tap **Speak**.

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
