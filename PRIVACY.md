# Privacy policy: Safe Voice Keyboard

**Last updated:** 29 December 2026 · **Contact:** [CONTACT ADDRESS, to fill in before merging]

**In short:** the app has no internet permission, so it can't send what you say or type to anyone, including its author. There is no account, no advertising and no tracking.

## What the app may do

| Android permission | Why |
|---|---|
| `RECORD_AUDIO` | To hear you after you tap Speak (or when the keyboard opens, only if you switch *Auto-start recording* on) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` | To finish a recording you started if you switch apps. *Record in background* in Settings turns this off |

It doesn't have `INTERNET`, and doesn't use Android's Accessibility Service, so it can't read your screen. Like every keyboard, it can read the text field you are writing in.

## What happens to your voice and text

- **Your voice** is turned into text on the phone, in memory. The recording isn't saved.
- **Your text** goes into the field you are writing in, and nowhere else.
- **Password fields:** the keyboard opens on the letters, suggests nothing and learns nothing there. Speak is still one key away; it is your choice to use it.

## What is kept on the phone

| What | How |
|---|---|
| Your dictionary, e-mail addresses, clipboard list and learned words | Encrypted, with a key that never leaves the phone. Learned words are counts, never sentences |
| Settings and quick replies | In the app's private storage |
| Usage counts | On by default: numbers, times and lengths, never any text or app names. Settings › Advanced turns them off or deletes them |

Uninstalling the app deletes all of it. A file you make with *Settings and data* (export) or *Copy summary* leaves the app only because you asked for it. The export is readable by whoever has the file, so keep it private.

## Two things that involve another app

- **Read** hands the message to your phone's own text-to-speech app, chosen in Android's settings. That app has its own privacy policy and may have internet access. If you never tap Read, it never gets your text.
- **Downloading a model** opens your browser, on a website such as Hugging Face. The keyboard only opens the page and imports the file.

## Check it yourself

```bash
aapt2 dump permissions safe_voice_keyboard.apk
```

The list has no `INTERNET`. The source code is in this repository, and the checks that run on every build are in [Privacy and security](docs/privacy.md).
