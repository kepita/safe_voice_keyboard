# Safe Voice Keyboard (Android)

An offline, privacy-focused speech-to-text keyboard for Android, built with Rust. Your speech is transcribed entirely on-device and typed into any app: with its own voice keyboard, or from the microphone of the keyboard you already use. Optional on-device language model for Auto Fix and editing by voice, and a personal dictionary. Nothing leaves your phone.

Safe Voice Keyboard is a fork of [Offline Voice Input](https://github.com/notune/android_transcribe_app) by notune. Download it from this repository's [releases](https://github.com/kepita/safe_voice_keyboard/releases).

## Features

- **Voice input in any app:** Tap the microphone on the keyboard you already use (SwiftKey, etc.) or a website's voice search, and your speech is transcribed straight into the text field. The app registers as your device's speech-to-text provider.
- **100% offline & private:** The Parakeet model runs entirely on-device — no audio ever leaves your phone, and no network is required.
- **Optional voice keyboard:** A built-in keyboard you can switch to, made for big fingers and shaky hands: a big Speak key, quick replies, Read aloud, and tall letters that type when the finger lifts.
- **Supported Languages:** Bulgarian, Croatian, Czech, Danish, Dutch, English, Estonian, Finnish, French, German, Greek, Hungarian, Italian, Latvian, Lithuanian, Maltese, Polish, Portuguese, Romanian, Slovak, Slovenian, Spanish, Swedish, Russian, Ukrainian.
- **Custom models:** Import any [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp) GGUF model (Whisper, Nemotron streaming, Canary, more Parakeet variants, …) from a downloaded file — the app stays fully offline; downloads happen in your browser.
- **Efficient native backend:** All models run through [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp) (ggml), wrapped in a safe Rust core.

## Screenshots

<p float="left">
  <img src=".screenshots/screenshot_home.png" width="30%" />
  <img src=".screenshots/screenshot_recording.png" width="30%" />
</p>

## Usage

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

### Dedicated voice keyboard (optional)

Prefer voice input as its own keyboard? Enable the **Safe Voice Keyboard** via *Open Keyboard Settings* on the home screen, switch to it from your keyboard switcher, then tap **Speak**. By default the recording keeps running even if you switch apps or the keyboard closes (turn off *Record in background* in settings if you don't want that) — the text is inserted when you come back.

The keyboard is made for big fingers and shaky hands. It opens on the **Speak screen**, a grid of big keys: five quick replies at the top, then EN / MULTI (the speech model, while both are installed; hold it to switch keyboard) and **Read** (says the message in the phone's own voice, offline, in the keys' language; tap again to stop). In the middle, **Speak** (tap to record, tap again to stop and write; a glow behind its icon follows your voice, and while it records, Delete becomes Cancel), with four favourite emoji on its left and Clipboard, Paste, Fix (Auto Fix, with a language model) and Select all on its right. Below: Undo and Redo (they step through the keyboard's own changes, the same in every app: each dictation, typed word, delete hold, paste, Fix or Edit is one step; after the text was changed some other way, they use the app's own undo), ! and ?, Edit (voice edit, with a language model) and Delete (tap for a letter; hold to delete word by word, back from the cursor, on every layout, never what follows it, one word every 0.25 s by default, set in Settings › Keyboard). The bottom row has the layout key, comma, space, a full stop that offers ! ? ; : and more when held (the "!?" in its corner) and Send. The layout key goes round **ABC** (letters, AZERTY or QWERTY, with **word suggestions** above them (below); shift turns on by itself at the start of the text and of each sentence; double-tap shift for caps lock; hold a key of the top row for its number, shown in its corner, 1 to 0; hold A, E, I, O or U for accents such as é, è, à, ö, ü, and C for ç), **123** (number pad: 1 to 9 in a 3 × 3 block, 0 under 8), **@#€** (symbols, on two pages), 😊 (emoji, in eight categories) and back to Speak; holding it shows every layout in big tiles, with another keyboard. With *Type when the finger lifts* on, a key types when the finger lifts and a bubble shows the key under it, so a near miss becomes a slide instead of a delete. Hold the space bar for the settings. A dictation that continues a sentence (the text before the cursor doesn't end with . ! ? or … or a new line) starts in lower case: "Hello world" + "How are you" gives "Hello world how are you". Its first word keeps its capital when it is *I* (*I'm*…), has other capitals (*PDF*, *iPhone*), or is one of your dictionary words (*Coolblue*); add names you use to the dictionary to keep theirs. Dictations end without a full stop, and so does an Auto Fix of the whole field or of a selection at its end, unless the text already ended with one (turn on *Full stop at the end of dictations* in settings to keep it); the full stop key types one with a space after it (turn off *Space after punctuation* in settings for a bare full stop), taking the place of a space right before it and leaving out its own space when one already follows the cursor, so tapping it after a dictation gives "Hello world. " and tapping it three times gives "..." with no spaces in between (web address, e-mail and password fields get a bare full stop). The comma key on the Speak screen and the letters works the same way: "Hello world" + , gives "Hello world, ". So do ! ? ; : and … from the held full stop ("Really" + ? gives "Really? ", and "?!" types with no space in between), with French's narrow space before ? and ! when the keyboard speaks French; ' " and - go in bare, as does everything on the symbols layout. Number and phone fields open on the number pad; search and filter boxes (the app list, a contact list), web addresses, passwords and the dictionary's fields open on letters (except *Also heard as*, on voice), and a search box gets automatic capitals only if it asks for them.

**E-mail address fields** (a mail app's To field, a sign-in form): the quick replies' keys show your addresses, the ones set in Settings › Speak screen first (until one is set, the first key says *Set your e-mail* and opens that card), then the ones typed before (remembered on the phone only, left out of backups, never in the metrics; this can be turned off or forgotten there), and a tap writes one. The emoji keys become **@ . .com .fr**, and ? ! become - _. Saying an address writes it: "jean point dupont arobase gmail point com" gives jean.dupont@gmail.com (French, English and Dutch words for @ . _ -; spelled letters join; lower case, no spaces, no dictionary or Auto Fix). On the letters, the bottom row has **@ . .com** (hold .com for .fr .nl .be .org .net) instead of comma and space, and after the @ a strip offers common endings (gmail.com, outlook.com, orange.fr…) in one tap; the Speak key and the strip say whether the address is complete.

**Settings** on the home screen: the **Speak screen** card shows the quick replies and emoji in use and opens their page (five replies for each speech model, in its language, four favourite emoji, and the keys' language with MULTI). Below it, *Keyboard* (letters AZERTY or QWERTY, type when the finger lifts, start on speaking, height, delete speed when held), *Dictation*, *Appearance* and *Advanced*.

### Custom speech models

The built-in Parakeet model works out of the box. (The F-Droid build has no built-in model, since F-Droid builds everything from source: on first start, the app shows how to download the same model in your browser and import it. The F-Droid build is reproducible and carries the same signature as the GitHub releases, which also include it as `…_fdroid.apk`, so you can switch between the GitHub/Obtainium and F-Droid versions without reinstalling.) Under **Manage speech models** you can additionally import any [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp) GGUF model: download a `.gguf` file in your browser (the in-app *Where to get models* dialog opens on two big buttons, **English only** and **International**, then lists direct links: each Parakeet in a **Best** (Q8_0) and a **Light** (Q4_K_M, less memory, nearly the same accuracy) version, Parakeet Unified EN and Parakeet Ultra first, the number of languages on every line, plus e.g. a tiny 135 MB English-only Parakeet, the Nemotron 3.5 streaming model with punctuation, or Whisper large-v3-turbo for languages Parakeet doesn't cover), then import it via the system file picker and select it. Each listed download shows the site it comes from, and importing a listed model checks its SHA-256 against the published one (`KnownModels.java`), so a broken download is caught right away instead of giving wrong results later. The app itself needs no internet permission — model files are simply copied into the app's private storage. An optional language hint (e.g. `en-US`, or `auto`) can be set for imported models.

#### English + international model

Besides the main (international) model, you can pick an optional **English model** under *Manage speech models* — e.g. the English-only Parakeet Unified EN 0.6B (the most accurate for English, under the NVIDIA Open Model License; listed under *Where to get models*), or the built-in model if your main model is another one. Each model in the list has **International** and **English** chips to set its role, and after importing a model the app asks which role it takes. With an English model set, the voice keyboard and the voice-input panel show an **International / English** switch. You can flip it any time until you stop the recording: the model selected at that moment transcribes, and the choice is remembered for the next recording. The other model starts loading as soon as you switch, so it's usually ready when you stop speaking. Shared files and the system speech service always use the international model. To save memory, only one model stays loaded: after each dictation the other one is unloaded, so the first dictation after switching takes a moment longer.

### Dictionary

**Word suggestions:** on the letters, three keys above the board offer the word you're typing, best in the middle. They come from about 50,000 words per language (English with EN, French with MULTI when its language is French; see `app/src/main/assets/suggest/NOTICE.txt`) and your dictionary's own words. They finish the word (accents and apostrophes optional: *ca* gives *ça*, *jai* gives *j'ai*, *dont* gives *don't*) or fix a slip of the finger: a key next to the right one costs less than one far away (AZERTY or QWERTY, as set), so *bonjoir* gives *bonjour*, with a line under a key that fixes a slip. A tap writes the word and a space, in one Undo step; a word typed with a capital, or in capitals, keeps them. The keys take room from the board, so the keyboard keeps its height, and they don't show in address, password, number or e-mail fields, or where the app asks for no suggestions. **Fix on space** (Settings › Keyboard, off by default) lets the space bar put in the best suggestion when it clearly fixes a slip in a word the list doesn't know; Delete right after puts back what you typed. After a space (or at the start), the keys offer the **next word**: words that often follow the last one or two (*s'il te* → *plaît*, *see you* → *again*, *tomorrow*), from about 40,000 word pairs and 80,000 triples per language counted from Tatoeba's everyday sentences (leaving out its stock characters, Tom, Mary, Layla…), so a sentence can be built by tapping. **Hold a suggestion** to stop it coming back ("Don't suggest «word»?" Remove · Keep); hidden words are listed under *Hidden words* in Settings › Keyboard, where they can be brought back.

**On the Speak screen**, the quick replies (Oui, Non, Merci…) show at the start of a message or a sentence. Mid-sentence, the same keys show five suggestions instead, best first in the top-left key (six without the EN / MULTI key: Read then takes one cell and a 6th key sits beside it): right after a dictation, other words for its last word when it looks misheard (a red line under them), chosen mostly by the words before it, since a misheard word can be wrong in every letter: a real word is only swapped for one that sounds like it (*méson* → *maison* after *à la*, *voie* → *voit* after *on se*, *whey* → *way* after *on my*); while you delete letters to correct a word (or right after a word without a space), ways to finish or fix it, as on the letters; otherwise the next words. Tapping a replacement swaps the word in one Undo step and offers to add it to My words with the heard spelling, as when you type over a dictated word; holding a key hides the word ("Don't suggest"). The "Add to my words?" offer now sits inside the keyboard (over the Speak screen's two top rows, or in the suggestion keys' place over the letters), so the keyboard never grows.

**Learning (on the phone only):** with *Learn from my typing* on (Settings › Keyboard, on by default), the suggestions learn your words and the order you write them in, from typing and from dictations. Only counters are kept: a word and how often you wrote it, a pair (*à la → maison: 7*) and a triple (*je rentre → à: 4*), never sentences, and nothing records their order, dates or apps. A word with a digit or @ is never kept (codes, phone numbers, times, addresses); a pair or triple only links known words (in the list, in My words, or written twice already), so a one-off name isn't linked to its neighbours; every month all counts are halved and those below 1 dropped, so what was written once is gone within a month; at most 5,000 words, 20,000 pairs and 20,000 triples per language. Nothing is learned in password, e-mail, web address and number fields, or where the app asks for no learning (incognito). The counters are encrypted in `suggestions.json` (see *Personal files are encrypted* below), left out of backups, and *Forget what was learned* deletes them with the hidden words. The metrics count suggestion taps by kind (a word finished, a slip fixed, a next word, a misheard word replaced; Copy summary shows them per version), never the word. When a dictated word is replaced, the count it got from the dictation is taken back. Suggestions are worked out in the background, so typing never waits for them, and TalkBack reads each key as "Suggestion: word" (or "Fix: word"), with "Don't suggest" as its hold action.

The main screen's **Dictionary** card opens your own list, kept on the phone only (left out of backups). **My words** are spelled exactly as you type them, capitals included; under *Also heard as*, add how the speech model writes them instead (e.g. *Gooiland*, heard as *hoy land*): dictate the word there to catch it (that field opens on voice and keeps the dictation as transcribed, without the space and punctuation after it; each new dictation is added after a comma), or type it, separated by commas (a spelling that only differs in spaces, such as *cool blue* for *Coolblue*, is matched anyway, but can be added to see it in the list and give it to the language model). The other fields open on letters. **Never write** holds words or phrases that are removed, or replaced by your text. After every transcription (voice keyboard, voice-input popup, system speech service and shared files), one find-and-replace fixes the text, without a message: matching ignores capitals and the spaces or hyphens inside a word ("Hoy land", "Hoy-land" and "Hoyland" are the same), takes whole words only, and the longest spelling first. A word typed in lower case gets a capital at the start of a sentence; one with capitals (*iPhone*) is kept exactly. Removing a phrase also tidies the spaces and commas around it. The ⋮ menu exports the dictionary to a JSON file saved where you choose (to keep a copy, or move it to a new phone) and imports one: added to your dictionary (new entries, and new *Also heard as* spellings for words you have; nothing removed) or replacing it, with Undo. Android's file picker does the saving and opening, so the app still needs no storage or internet permission.

**Add a fixed word:** when you fix a dictated word with the letter keys (select it and type over it, delete it and retype it, or just delete wrong letters, as in *Revolute* → *Revolut*), a strip above the keys offers, once the new word is finished, to add it to My words with the dictated spelling as *heard as* ("Add *Gooiland* · French? Heard *Hoy land*"), in the language of the voice model that misheard it (English with EN, the *Language with MULTI* setting with MULTI). A common word is never saved as *heard as*, since every dictation would then change it: heard as a common word, the typed word is offered as a word to keep (*mars* → *Marc*); both common, nothing is offered (*mer* → *mère*). Common means among the ~10,000 most frequent words of that language (bundled, offline). A word already in My words is offered again only for a new misheard spelling ("Add to *Gooiland*? Heard *Hoy lend*"), which goes in as one more *heard as*. A word you say no to goes to the **Exclusion list** under My words, where a switch still adds it. The offer also comes when the message is sent right after the fix, with the keyboard's Send key or the app's own. The words stay on the phone and are left out of backups.

Each entry has its languages (*All languages* by default). Until voice input gets a language choice, the **EN / MULTI** switch picks the entries: EN uses those for all languages and for English, MULTI those for all languages and any entry that isn't English-only. Shared files and the system speech service use MULTI. The list can be filtered the same way (*All*, *English*, *International*) and searched; tap an entry to edit it, ✕ to delete it (with Undo). **Auto Fix** and **voice edit** use it too: the language model gets your words (with how they were heard) and never-write phrases in its instructions, for the current EN / MULTI position, and its answer then gets the same fixes as a dictation. Up to 100 entries, the whole list goes in and is read ahead with the instructions, so it costs nothing per request (only after the dictionary or the EN / MULTI switch changes); above 100, only the entries found in the text go in. The benchmark runs without it, so results stay comparable. The usage metrics only count how many words the dictionary fixed (`dict_fixes`, in dictations, Auto Fix and voice edits), never the words.

### Language model (optional): Auto Fix for dictations

The main screen's **Language model** card opens a page for an optional, fully offline language model that powers **Auto Fix**, which fixes dictations: punctuation, capitalization, grammar, filler words (*um*, *euh*, …), stutters and obvious transcription mistakes (including a real word written for a similar-sounding one: *the plain was delayed* becomes *the plane was delayed*; near sound-alikes such as *her noise* for *her nose* are still beyond the small models), and turns spoken punctuation ("comma", "question mark", "new line") into symbols, keeping the original language, wording and spelling (British or American). Like the speech models, you download a GGUF file in your browser (the in-app list links Q4_0 files: Gemma 4 E2B, 2.8 GB, recommended as the most accurate; Qwen3.5 2B, 1.2 GB, which needs less memory but makes more mistakes; and the llama.cpp team's models on huggingface.co/ggml-org) and import it. Dictations are inserted as transcribed: fixing every dictation automatically is turned off for now, because it makes each dictation wait several seconds on a phone. Use the keyboard's Auto Fix key (✨) on demand instead (below). A **Test** box shows the result on your own text, and a **Benchmark** times the main use case from a cold start (model load, then six typical dictations in English and French, short, 30 s and 60 s), with a plain-text report to share or copy. The keyboard also gets a **voice edit** key under the undo and redo keys (while a language model is selected): tap it, say how to change the text ("replace Monday with Tuesday", "remove the last sentence", "make it more formal"), and the model applies that to the field, or to the selection, replacing it only if the text hasn't changed meanwhile. A panel across the top of the keys shows the instruction as it was understood, in full, while the model works and for a reading time after the text changes (2 s plus 0.3 s a word, 4 to 10 s, with a line running down along its bottom); hold it to keep it while you read, tap it or any key to close it. If the edit fails, it stays with the reason until your next tap. The instruction is only shown, never kept. The Auto Fix key (✨) beside it fixes the selected text (or the whole field) on demand (a selection that continues a sentence keeps its lower-case start, as dictations do, and with voice edit the final full stop follows the same setting as dictations); if the model fails or gives no answer, or the text changed meanwhile, the text is left as it is. Any other answer goes in as the model wrote it, with no check on what it left out or added: the model decides, and Undo brings your text back. The instructions ask it to keep every sentence, and each part in the language it was said in. The key is greyed out while that text is already an Auto Fix result (right after an Auto Fix, or after undoing back to one). Debug builds have a **Debug mode** switch in the main screen's **Advanced** section (on by default): while it's on, the Auto Fix and voice edit instructions and the guessing setting can be edited; switched off, the debug build behaves like the release version. Debug mode also has **Auto Fix A/B**, to compare two sets of instructions: with its switch on, the ✨ key runs the Auto Fix instructions (A) and second, editable instructions (B; built in: reword and summarize, each part kept in its own language) on the same text, one after the other, and shows both answers in a panel over the keys. Each card shows the final text, exactly as it would go into the field (dictionary spellings, the final full stop setting, a lower-case start that continues a sentence), and the model's time without loading the model; long answers show about four lines and **Show all**. When both final texts are the same, they show as one card with both times; when both are your text as it already is, one grey card says so, with nothing to pick, and a card whose answer alone is your text says *No change* (tapping it keeps your text). Nothing goes into the field until you tap one (Undo works as after any Auto Fix); the panel stays until you choose, and a tap elsewhere or a key closes it without changing anything. The metrics keep, for each run, both times, the text's length and the outcome (A, B, same answer, no edit or neither), never the text; the dashboard shows how often each was picked and its average time, and the CSV export has every run. The model loads in the background as soon as the keyboard or the voice popup opens, and again when a recording starts if it was freed meanwhile (memory-mapped, so loading is quick), and is freed after five minutes without use. While loading, it also reads the Auto Fix and voice edit instructions ahead and keeps the model's memory of them (which brings the weights into memory too), and again right after the instructions or the model change, so an Auto Fix or a voice edit only reads the text itself. The answer is the same, and reading a short dictation takes a fraction of the time. The speech model is separate: it starts loading when the keyboard opens and stays loaded; recording doesn't wait for it, only the transcription does. Writing is sped up with prompt lookup decoding: the engine guesses the next few tokens from the dictation itself (an Auto Fix mostly copies it) and checks them in one step, which keeps the text identical but writes about 1.8–1.9× faster on a Pixel 9 Pro: Gemma 4 E2B then fixes a 30-second dictation in about 7 s. It runs on [llama.cpp](https://github.com/ggml-org/llama.cpp) in its own native library (`llm/`, built with the app), separate from the speech engine; language model files are excluded from backups.

To try models and prompts on a computer: `cargo run --release -p ultra_llm --example cleanup -- model.gguf "um so the text"`.

### Export and import

**Settings › Advanced › Settings and data** makes one file (`safe-voice-keyboard-<date>.zip`) with every setting and your personal data: the dictionary and its exclusion list, the e-mail addresses, the words learned for suggestions and hidden words, and the language model's instructions. Use it to keep a copy or to set up another phone. The file holds personal data in readable form (the encryption key never leaves the phone), so keep it private. Left out: the clipboard list (codes, copied texts), the speech and language models and which ones are picked (download them again on the other phone), and the usage metrics with their install ID. **Import** asks first, then replaces this phone's settings and data with the file's (a setting on here but off in the file ends up off), encrypts the personal files again, and restarts the app. A file that isn't this app's backup, or is damaged, changes nothing. Android's file picker does the saving and opening, so the app still needs no storage or internet permission.

### Usage metrics (on the phone only)

To measure how well the keyboard works, it counts how each step goes, and whether its text is then **kept** (success: no corrections afterwards, whether it is sent or the field is left) or corrected:

- **Transcription**: each dictation is inserted, nothing heard, cancelled or failed; then success means it was kept. Kept: length (characters and words), recording time, wait for the text, and how many words the dictionary fixed.
- **Auto Fix**: each tap is applied, unchanged, nothing to fix, too long, failed, rejected (the answer looked wrong) or left out because the text changed meanwhile; success means the fixed text was kept. Kept: length, the model's time (load, read, write) and writing speed (tokens/s).
- **Voice edit**: the same, plus the instruction's word count and recording time, and which voice edit it was on that text; success means the **first** voice edit on a text was enough (kept).
- **Switches**: each time the keyboard changes what it shows (voice, letters, numbers, symbols, emoji, the clipboard list) or hands over to another keyboard, with where it came from and whether a key was tapped or it switched by itself (a number field, a new field, a recording starting). Which other keyboard is never kept.

Each event also keeps the edits the keyboard made afterwards (typing, deleting, undo, paste, Auto Fix, voice edit), the speech model, the app version and build, and the date. It never keeps any text, nor which app you were in.

A **correction** is deleting the step's text, undoing it, or a voice edit afterwards; for an Auto Fix or voice edit, another Auto Fix too. Typing more, a new line, a paste or another dictation only add to the text, and Auto Fix after a dictation is the usual clean-up, so none of these is a correction; neither is deleting what you typed or dictated after the step, or the space the keyboard adds after a dictation (to tell, the keyboard looks at the character before the cursor at that moment, without keeping it). So when one dictation follows another, the first stays a success even if you then delete or undo the second. An undo takes back the latest step first, so it corrects that one only (the next undo in a row, the one before it); a redo corrects nothing. Events from before this count (`corrections` column) use their deletes, undos and voice edits instead. The stricter number, sent with no edits of any kind (`perfect` column), is still in the summary.

For that strict number, "sent" means the keyboard's Enter key sent, searched or went (or submitted a single-line field), or the field emptied itself right after, as chat apps do when you tap their own send button. Sending with an app's button in a field that doesn't empty itself can't be seen, so that counts as leaving the field.

The metrics are on by default, also in release builds, and stay in the app's private storage for years (up to 100,000 events, then the oldest go; excluded from backups); the app has no internet access. In **Advanced**, a small dashboard shows the last 7 days' uses (all versions), average length, success rate and average time per step (a cancelled recording is neither a use nor a failure), and the layout switches: how many were made with a key and how many by the keyboard itself, as a split bar, then both counts per layout switched to; a switch turns the metrics off; **Copy summary** copies each version's numbers; **Export CSV** saves every stored event to a file of your choice (one row per event, for a spreadsheet); and **Reset** deletes them. A random install ID, made on first use and not tied to the phone, tells exports from different installs apart; it stays the same through app updates (uninstalling, clearing the app's data or Reset makes a new one).

## Prerequisites

| Dependency | Installation |
|---|---|
| **JDK 17** | Android Studio (bundled) or `sudo pacman -S jdk17-openjdk` |
| **Android SDK** | Via Android Studio or `sdkmanager` |
| **Android NDK** | `sdkmanager "ndk;28.0.13004108"` |
| **Rust** | [rustup.rs](https://rustup.rs) + `rustup target add aarch64-linux-android` |
| **cargo-ndk** | `cargo install cargo-ndk` |

### Local Configuration

Create a `local.properties` file in the project root (this file is gitignored):

```properties
sdk.dir=/path/to/your/Android/Sdk
```

Gradle uses `JAVA_HOME`. If your default Java is not JDK 17 (Gradle 8.9 can't run on JDK 22+), point Gradle at one in your user-level `~/.gradle/gradle.properties` instead of the project file:

```properties
org.gradle.java.home=/path/to/jdk17
# Examples:
#   /opt/android-studio/jbr          (Android Studio bundled JBR, if it is JDK 17/21)
#   /usr/lib/jvm/java-17-openjdk     (System JDK 17)
```

## Building

The app has two build flavors: `standard` (GitHub releases, Google Play) bundles the Parakeet model, `fdroid` is the same app without it.

### Debug APK
```bash
./gradlew assembleStandardDebug
# Output: app/build/outputs/apk/standard/debug/app-standard-debug.apk
```

### Release APK
```bash
./gradlew assembleStandardRelease
# Output: app/build/outputs/apk/standard/release/app-standard-release.apk
```

### Release AAB (Google Play)
```bash
./gradlew bundleStandardRelease
# Output: app/build/outputs/bundle/standardRelease/app-standard-release.aab
```

### F-Droid flavor (no bundled model)
```bash
./gradlew assembleFdroidRelease
# Output: app/build/outputs/apk/fdroid/release/app-fdroid-release.apk
```

### Signing

Release builds are signed with `release.keystore` in the project root. Without it (or with an empty file), release APKs are built **unsigned** instead of failing. The keystore and its password are never committed (`release.keystore` is in `.gitignore`).

**Create the key once, on your own computer.** `keytool` comes with any JDK (Android Studio: `jbr/bin`):

```bash
keytool -genkeypair -v -keystore release.keystore -alias release -keyalg RSA -keysize 4096 -validity 10000
```

Back up the file and its password. Without them, installed copies can't be updated any more.

**Local release builds:** put the keystore in the project root and set:

```bash
export KEY_ALIAS=release
export KEY_PASS=yourpassword
export STORE_PASS=yourpassword
```

**GitHub Actions** reads the key from repository secrets (Settings → Secrets and variables → Actions):

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | the keystore, base64-encoded (`base64 -w0 release.keystore` on Linux, `base64 -i release.keystore` on macOS) |
| `KEY_ALIAS` | `release` |
| `STORE_PASS` | the keystore password |
| `KEY_PASS` | the key password |

Without these secrets, branch builds still succeed with unsigned APKs, but a release tag (`v*`) fails on purpose, so an unsigned release is never published. The F-Droid job only runs in the upstream repository.

### Model Assets

The built-in Parakeet Ultra GGUF model (~486 MB) is automatically downloaded from HuggingFace during the first `standard` build via a Gradle task. The checksum is verified with SHA-256. No manual download is needed. `fdroid` builds never download it.

### Versioning

The version is set by hand in `app/build.gradle.kts` (`appVersion`):

- **Every new feature gets the next MINOR**: 0.4, 0.5, … up to 0.99.
- **Every build of that feature gets the next PATCH**: 0.4.0, 0.4.1, … Raise it for each build that goes to the phone, in its own "Version x.y.z" commit.

**Current version: 0.15.0** (export and import of settings and data). Earlier versions followed upstream: `0.2.3-ultra.N` up to `ultra.96`, then `0.2.3-svk.N` after the rename to Safe Voice Keyboard. From 0.3.1 the app has its own numbers.

- Debug builds add `-debug`. The app shows its version at the bottom of the home screen.
- The `versionCode` is computed from the name: `((MAJOR*100 + MINOR)*100 + PATCH)*100`, so `0.4.0` → `40000`, above the earlier builds, so updates always install. MINOR and PATCH go up to 99.
- A release is a tag `v<version>` on a commit with that version, e.g. `git tag v0.4.0 && git push origin v0.4.0`. Pushing the tag builds the release on GitHub, and the build fails if the tag and the version differ.
- `./gradlew -q printVersionName` and `./gradlew -q printVersionCode` print what a build will use.

### Privacy and security checks

The app works fully offline and has no `INTERNET` permission, so Android blocks every network connection, from its own code, from libraries and from native code alike. These checks keep it that way:

- **Permission gate, on every build:** every APK or bundle build compares the merged manifest (the app's plus every library's) with [`.github/audit/allowed-permissions.txt`](.github/audit/allowed-permissions.txt) and fails on anything else, naming the library that added it. A library that adds `INTERNET` or another network permission can't be built into the app. Run it on its own with `./gradlew verifyFdroidReleasePermissions`.
- **Security audit workflow** ([`.github/workflows/security_audit.yml`](.github/workflows/security_audit.yml)), on every push, pull request and weekly:
  - builds the fdroid release APK and checks the permissions of the APK itself;
  - runs Android lint, including its security checks;
  - compares the app's Java libraries with the reviewed list in [`.github/audit/allowed-dependencies.txt`](.github/audit/allowed-dependencies.txt), so a new library (and what it brings along) always shows up in review;
  - checks the Rust crates with [cargo-deny](https://github.com/EmbarkStudios/cargo-deny) ([`deny.toml`](deny.toml)): known vulnerabilities, banned network crates (HTTP, TLS, sockets), crates.io only;
  - scans the app's source for network code (`java.net`, OkHttp, WebView, `std::net`, sockets).
- **CodeQL** ([`.github/workflows/codeql.yml`](.github/workflows/codeql.yml)) scans the Java code and the workflows; results are under the repository's Security tab.

**Personal files are encrypted on the phone.** The dictionary, its exclusion list, the e-mail addresses, the clipboard list and the words learned for suggestions are stored with AES-256-GCM, under a key made once in the Android Keystore (the phone's secure hardware). The key can't be read out of the phone, so a copied file, a backup or a USB extraction is unreadable anywhere else; typing never asks for a password or fingerprint. Older plain files are encrypted the first time they're read after the update. A file that can't be decrypted is set aside (`*.unreadable`) and the app starts that list empty instead of crashing; if the Keystore can't be used at all, the file is kept plain rather than lost. This doesn't keep out someone using the unlocked phone itself: the screen lock does that (and Android's own storage encryption, which covers all app data while the phone is locked). These files are also left out of Android backups and device transfer.

To add a permission on purpose, add it to `allowed-permissions.txt` and say why in the pull request; network permissions are never accepted. After reviewing a new library, update the list with `./gradlew auditDependencies -PwriteAuditAllowlist` and commit it. To block merging when a check fails, make **Security audit** a required status check for `main` (Settings → Branches).

## Project Structure

```
├── app/
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/dev/notune/transcribe/   # Android Java code
│       ├── res/                          # Resources (layouts, drawables, etc.)
│       ├── assets/                       # Model files (downloaded at build time)
│       └── jniLibs/                      # Native .so files (built by cargo-ndk)
├── src/                                  # Rust source code (cdylib): speech engine
├── llm/                                  # Rust: on-device language model (llama.cpp, own cdylib)
├── Cargo.toml                            # Rust workspace and speech engine manifest
├── build.gradle.kts                      # Root Gradle config
├── app/build.gradle.kts                  # App module config (AGP 8.13.2)
├── settings.gradle.kts
├── gradle.properties
└── fastlane/metadata/android/            # F-Droid store listing
```

## Acknowledgments

- **Speech Model:** [Parakeet Ultra](https://huggingface.co/moondream/parakeet-ultra) by moondream, a further-trained [Parakeet TDT 0.6b v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) by NVIDIA (same 25 European languages, more accurate).
    - GGUF conversion by [handy-computer](https://huggingface.co/handy-computer/parakeet-ultra-gguf).
    - Licensed under [CC-BY 4.0](https://creativecommons.org/licenses/by/4.0/).
- **Common words** (for *Add a fixed word*): the 10,000 most common words per language from [wordfreq](https://github.com/rspeer/wordfreq) by Robyn Speer and contributors; its data is licensed under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/), and so are the lists adapted from it (`app/src/main/assets/common_words/`, see its `NOTICE.txt`).
- **Inference Backend:** [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp) by CJ Pais / Handy Computer.

## License

[MIT](LICENSE)
