# Safe Voice Keyboard (Android)

An offline, privacy-focused speech-to-text keyboard for Android, built with Rust. Your speech is transcribed entirely on-device and typed into any app: with its own big-key keyboard, or from the microphone of the keyboard you already use. Nothing leaves your phone.

Safe Voice Keyboard is a fork of [Offline Voice Input](https://github.com/notune/android_transcribe_app) by notune. Download it from this repository's [releases](https://github.com/kepita/safe_voice_keyboard/releases); what changed in each version is in [CHANGELOG.md](CHANGELOG.md).

## Features

- **Voice input in any app:** the microphone of the keyboard you already use, or a website's voice search, transcribes straight into the text field.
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
  <img src=".screenshots/screenshot_recording.png" width="30%" />
</p>

## Set up

### Voice input in any app (recommended)

1. Open **Offline Voice Input** once and grant the microphone permission. The home screen shows a **Voice input** status — green when you're ready to go.
2. In any app, tap the **microphone** on your keyboard (e.g. Microsoft SwiftKey) or the voice-search mic on a website. A compact panel slides up over the app you're in, you speak, and your words are inserted as text. Tap to stop — or enable *Auto-stop after silence* in the app's settings to have it stop by itself.

The app plugs into Android's speech-to-text in **three** ways, so it works with a wide range of keyboards and apps:

| Path | Who uses it | What happens |
|---|---|---|
| **Voice-input popup** (`RECOGNIZE_SPEECH`) | SwiftKey, website voice search, many apps | The compact bottom panel opens over the current app |
| **System speech service** (`RecognitionService`) | Keyboards/apps using Android's `SpeechRecognizer` | Recognition runs invisibly in the background with automatic endpointing |
| **Voice keyboard (IME)** | Any keyboard, via the keyboard switcher — also HeliBoard/AnySoftKeyboard-style "switch to voice IME" mic keys | The dedicated voice keyboard opens |

Tap **Try voice input** on the home screen to test the whole flow in one tap.

**Keyboard notes** (mic-key behavior verified against each keyboard's source and tested in the emulator):

- **Microsoft SwiftKey** (not open source) opens the compact voice panel directly, like website voice search does. If SwiftKey's own voice typing opens instead, go to SwiftKey Settings → *Rich input* → turn off **Multi-modal voice typing**.
- **AnySoftKeyboard** is the open-source way to get the panel: its mic key fires the standard speech intent as long as no *voice keyboard* is enabled on the system. (If one is enabled — ours or Google's — it switches to that instead.)
- **HeliBoard, FlorisBoard, OpenBoard, Fossify Keyboard, Unexpected Keyboard:** their mic key never opens the panel — it switches to the system *voice input keyboard*. Enable the **Offline Voice Input** keyboard (see below) and it opens automatically; its keyboard-switch key takes you back. **FUTO Keyboard** ships its own built-in voice input.
- **Gboard:** only uses Google's own voice typing, so it can't hand speech to this app at all.
- If Android shows a chooser, pick **Offline Voice Input** and tap **Always**. If another app always opens, clear its default in *Settings → Apps*.

### The keyboard (optional)

Enable **Safe Voice Keyboard** via *Open Keyboard Settings* on the home screen, switch to it from your keyboard switcher, then tap **Speak**. By default the recording keeps running even if you switch apps or the keyboard closes (turn off *Record in background* in settings if you don't want that); the text is inserted when you come back. See [the keyboard](docs/keyboard.md) for everything it does.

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
