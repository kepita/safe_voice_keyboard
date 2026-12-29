# Safe Voice Keyboard

**The Android keyboard for people who keep hitting the wrong key.** Speak your message, or type it on big keys. It works without internet, so it can't send your words to anyone.

- 🎤 **Speak first.** The keyboard opens on one big Speak key. Tap, talk, tap: the text is in your message.
- 👆 **Forgiving keys.** Tall letters that type when the finger *lifts*: land on the wrong one, slide to the right one, let go.
- 🔒 **Private because it can't be otherwise.** The app has no internet permission. No account, no ads, no subscription.

Free and open source, for Android 8 and later on phones from about 2018.

## Is it for you, or for someone you help?

It is made for someone who gave up on typing: big fingers, small keys, reading glasses in the other room. Often the person installing it is a son or daughter. It takes one visit:

1. Install the app on their phone and open it. The first start goes one step per screen, in big type: languages, microphone, switching the keyboard on, a first dictation.
2. Together, change the five quick replies to what they really send (*On my way*, *I'll call you*, *Bisous*) and pick their four emoji.
3. Send one real message before you leave.

Android shows a warning when any keyboard is switched on, saying it may collect what you type. This one has no internet permission, so it has no way to send it.

## What it does

| | |
|---|---|
| **Speak** | Dictation on the phone itself, in 25 European languages out of the box, up to 100 with [other models](docs/models.md). Each of your languages can have its own |
| **Quick replies** | *Yes*, *No*, *Thanks*… and favourite emoji, one tap each |
| **Big letters, numbers, symbols, emoji** | AZERTY, QWERTY or QWERTZ for each language. One corner key goes round the layouts |
| **Read** | Says the message aloud before it is sent |
| **Say it again** | Tap a wrong word, speak, and the new words take its place |
| **Undo** | Steps back through every change, dictations included |
| **Word suggestions** | In English and French; they learn on the phone only |
| **Edit by voice** *(optional)* | "Replace Monday with Tuesday", with a [language model](docs/language-model.md) that also runs on the phone. It can fix punctuation and slips too |

The keyboard's own words are in English, French, German, Spanish, Italian, Portuguese and Russian. Everything it does: [the keyboard](docs/keyboard.md).

## Install

| | Who it's for | Speech model |
|---|---|---|
| **Google Play** *(planned)* | Anyone, and any phone you set up for someone else | Included |
| **[GitHub releases](https://github.com/kepita/safe_voice_keyboard/releases)**, or Obtainium | People who install apps themselves | Included in the standard APK (about 460 MB) |
| **F-Droid** *(planned)* | People who want everything built from source | Downloaded in your browser, then imported |

## First start

The first start takes you through it, one step per screen: whether you used the app before (a backup from your other phone brings back your languages, words and settings), your languages, the microphone, switching the keyboard on and choosing it, then a first dictation. It also offers the optional language model (Gemma 4 E2B on phones with 8 GB of memory or more, Qwen3.5 2B below), which your browser downloads while you do the other steps. Without a built-in speech model, it recommends one for your languages and has your browser download it in the same way.

*Set up later* skips it; the home screen's **Enable keyboard** card does the same steps.

If you switch apps while recording, the recording goes on and the text is inserted when you come back. Turn off *Record in background* in the settings if you don't want that.

## Private, and you can check it

The app asks Android for the microphone, and for the right to keep recording if you leave the app mid-sentence. That is the whole list:

```bash
aapt2 dump permissions safe_voice_keyboard.apk
# RECORD_AUDIO, FOREGROUND_SERVICE, FOREGROUND_SERVICE_MICROPHONE
# (and Android's own DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION, internal to the app)
```

Without `INTERNET`, Android blocks every connection, whatever the code tries. A build that gains a network permission fails. What is kept on the phone, and the one feature that uses another app (Read): [privacy policy](PRIVACY.md). The checks behind it: [privacy and security](docs/privacy.md).

## For developers

A Java keyboard with a Rust speech core on [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp) (ggml). The built-in model is [Parakeet Ultra](https://huggingface.co/moondream/parakeet-ultra), a further-trained NVIDIA Parakeet TDT 0.6B v3; any other transcribe.cpp GGUF model can be imported (Whisper, Nemotron, Canary…).

[The keyboard](docs/keyboard.md) · [Speech models](docs/models.md) · [Language model](docs/language-model.md) · [Dictionary](docs/dictionary.md) · [Export and import](docs/export-import.md) · [Metrics](docs/metrics.md) · [Development](docs/development.md) · [Changelog](CHANGELOG.md)

## Building

The app has two build flavors: `standard` (GitHub releases, Google Play) bundles the Parakeet model, `fdroid` is the same app without it. Prerequisites, signing, versioning and the project structure are in [docs/development.md](docs/development.md).

```bash
./gradlew assembleStandardDebug     # app/build/outputs/apk/standard/debug/
./gradlew assembleStandardRelease   # app/build/outputs/apk/standard/release/
./gradlew bundleStandardRelease     # app/build/outputs/bundle/standardRelease/ (Google Play)
./gradlew assembleFdroidRelease     # app/build/outputs/apk/fdroid/release/ (no bundled model)
```

## Acknowledgments

Safe Voice Keyboard is a fork of [Offline Voice Input](https://github.com/notune/android_transcribe_app) by notune, which made the offline speech part possible.

- **Speech Model:** [Parakeet Ultra](https://huggingface.co/moondream/parakeet-ultra) by moondream, a further-trained [Parakeet TDT 0.6b v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) by NVIDIA (same 25 European languages, more accurate).
    - GGUF conversion by [handy-computer](https://huggingface.co/handy-computer/parakeet-ultra-gguf).
    - Licensed under [CC-BY 4.0](https://creativecommons.org/licenses/by/4.0/).
- **Word lists** (common words, and the words for suggestions): [wordfreq](https://github.com/rspeer/wordfreq) by Robyn Speer and contributors, under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/); word pairs and triples counted from [Tatoeba](https://tatoeba.org)'s sentences, under [CC BY 2.0 FR](https://creativecommons.org/licenses/by/2.0/fr/). See the `NOTICE.txt` files in `app/src/main/assets/`.
- **Inference Backend:** [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp) by CJ Pais / Handy Computer.

## License

[MIT](LICENSE)
