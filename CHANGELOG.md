# Changelog

What changed in each version, newest first. A feature's test builds are grouped under its last version. Earlier versions (`0.2.3-ultra.N`, then `0.2.3-svk.N`): see the merged pull requests up to #54.

## 0.34.1 – 2026-12-28
_Builds 0.34.0 to 0.34.1._

- A layout for the phone held sideways. The keyboard squeezed its six rows in there, as flat strips without their names, over 56 % of the screen; now the same keys lie in three rows, nearly square, over 45 %. Speak stays in the middle, Undo and the layout key are under the left thumb, Delete and Send under the right one, and the full stop is next to the comma, both under ! and ?. It follows the *Keyboard height* setting; tablets and open foldables keep the usual layouts.
- Sideways, the letters are in two halves, one under each thumb, with the suggested words between them (your first quick replies where there is nothing to suggest at the start of a sentence). Numbers and symbols share one board with all their keys, and the letters, the numbers and the emoji have a Speak key.
- In an e-mail address field sideways, your addresses are between the letters, those that start with what you type, then the endings (*@gmail.com*…), and the bottom row has @ - _ . .com .fr.
- Sideways you always see the app you write in: Android could put a full-screen text box over it.
- Turning the phone keeps the layout you were on (the letters stay the letters).
- Changing language in an e-mail address field no longer loses the e-mail keys.
- *Ajouter* (Add) no longer breaks in two when the keyboard offers to add a word over the letters.

## 0.33.0 – 2026-12-27
- Voice edit is much faster with Gemma 4: the model writes only what changes, not your whole text again, and reads your text while you are still speaking the instruction. On a computer, the wait after you stop talking went from 2.3 to 1.1 s for a text of six sentences and from 4.7 to 1.4 s for one of twelve; a change of the whole text (*make it more formal*) gains least, as all of it is still written again.
- What you don't mention stays exactly as it was: the model used to lose a sentence now and then while writing the text again. When its answer doesn't fit your text, it writes the whole text as before.
- With Qwen3.5 2B, which isn't good at the short way, a voice edit gains the reading only.

## 0.32.0 – 2026-12-26
- Parakeet (the built-in model) now uses the words of your dictionary while it listens, up to the 1000 newest: a name it hears nearly right comes out your way (*Albert Egne* → *Albert Heijn*). Before, only Whisper and a few others could; they still get the 40 newest.
- The newest speech engine (transcribe.cpp 0.6.0): a model takes less than half the memory of its own, so Android has less reason to close the keyboard, and loads faster. The texts and the speed stay the same.
- *Where to get models* › *International* has two new models for 14 languages, French, Dutch, English and German among them: *Cohere Transcribe 2* (1.4 GB; about half the word errors of Parakeet in long dictations, but slower) and *Cohere Transcribe 2 Nano* (335 MB; faster, nearly as accurate). They can't use your dictionary's words while listening; the *heard as* spellings still apply.
- After importing a model, a language you leave unticked no longer gets it anyway when it is the best one installed.

## 0.31.1 – 2026-12-25
_Builds 0.31.0 to 0.31.1._

- On the Speak screen, tap a word of your text to select it, then another one: everything from the first to the second is selected, in either direction. What you say next takes its place; Edit, Fix and Delete work on it too. Another word still moves the end, a tap inside the selection keeps only that word, once more puts the cursor there, and a tap after the text puts the cursor at its end. On by default: *Tap a word to select it* in Settings › Speak screen.
- The Speak key says what your words will replace (*replaces “Monday at six”*), whatever selected it, and the quick replies make room meanwhile, so none takes its place by mistake.
- Speaking over selected words leaves no two spaces, no space before a full stop, and no full stop in the middle of the text. A name keeps its capital there (*Monday* → *Tuesday*, but *tomorrow*). A dictation put in before a space doesn't add a second one either.
- Delete on the Speak screen takes one of the two spaces around the selected words with them.
- Metrics: speaking over selected words counts as a correction of what was there, as deleting them does.
- The Speak key no longer says "The @ is missing" in the field after an e-mail address.
- The phrase before short dictations was still left out, or of no use, in many of them, mostly when you say a word or two again: when you speak more softly than the phrase (Parakeet Ultra then wrote only the phrase, and the dictation was done again without it), and when you wait a few seconds before tapping stop (the tap was heard as speech, which made the dictation longer than 4 seconds). The phrase is now played to the model as loud as your voice, the tap doesn't count, and if nothing comes after the phrase, a second try with more room around your words comes before going without.

## 0.30.19 – 2026-12-25
_Builds 0.30.0 to 0.30.19. The last release was 0.24.5: also new since then is all of [0.25 to 0.29](https://github.com/kepita/safe_voice_keyboard/blob/main/CHANGELOG.md#0290--2026-12-22), such as word suggestions in more apps and in the middle of a sentence._

**A guided first start**

- First start: one step per screen, in big type, with Back and a progress bar: what the app is, your languages (the phone's first; each with its letters), the microphone, switching the keyboard on and choosing it (each step comes back to the app), a first dictation with the real keyboard, and three tips. Shown on a fresh install only; *Set up later* skips it.
- Without a built-in model (F-Droid, test builds): the first start recommends a speech model for your languages, Best version first (Parakeet Ultra Best, 740 MB, for European languages; Parakeet Unified EN Best for English alone; SenseVoice or Whisper beyond), with the others a tap away. Your browser downloads it while you do the microphone and keyboard steps; then you pick the file, and the app copies it and checks it against the published one.
- First start: right after the welcome, "Used Safe Voice Keyboard before?": *I'm new here*, or *Bring back my backup*, which shows what the backup holds (when it was made, your languages, My words, Never write, learned words, settings) before changing anything, restores it, and carries on with the steps a backup can't do. A file that isn't a backup changes nothing. Whether the first start is done is no longer in backups, so a new phone always gets its own.
- First start: an optional step for Auto Fix and voice edit, right after the speech model: what the two keys do, with examples, and the language model recommended for this phone's memory (Gemma 4 E2B from 8 GB, Qwen3.5 2B below; the other one a tap away). Your browser downloads it during the microphone and keyboard steps, and you pick its file at the import step (or add it later). *Try it* and the tips then mention the ✨ and voice edit keys.
- The first start stays on its step when the phone is turned, or when Android closed the app meanwhile. Near the end, with a model just added, it could jump ahead and skip the first dictation.

**Better**

- The models screen's *Download recommended model* now gets Parakeet Ultra Best (740 MB) instead of Light (486 MB).
- Language model › Where to get models: the model for this phone's memory comes first, marked *Recommended for this phone (8 GB of memory)*.
- Language model › Test: the load time no longer says 0 s after a long wait. Opening the page (or the keyboard, to type in the Test box) loads the model in the background; a test tapped meanwhile waited for that load, which wasn't counted. It now counts as loading.
- The phrase before short dictations is used whenever the speech itself is short: "How are you?" between two pauses of a few seconds made a recording of about 6 s, over the 4 s limit, so the phrase was left out and Parakeet Ultra could write it in another alphabet ("Хаю"). The 4 s now count from the first word to the last, and the phrase is followed by the speech with 0.3 s around it, not seconds of quiet.
- The keyboard says so when a call or another app has the microphone. It showed "Listening…" while nothing was recorded, and then "No speech recognized".
  - While recording, 2 seconds without any sound at all turn the Speak key's "Listening…" into "No sound", with the reason. The recording goes on, and so does "Listening…" once the sound is back.
  - A microphone that can't be opened at all (Android 9 and older, mostly) no longer starts a recording.

**Fixed: dictation**

- A dictation is no longer lost ("Error: model not loaded") when the model is loaded again at the moment you stop speaking, such as after importing a model or changing the number of threads.
- A dictation after a voice edit that recorded nothing (stopped too soon) is typed. It was taken for the instruction, and changed your text.
- Asking for the other keyboard during a voice edit no longer switches to it after a later dictation.
- With *Auto-start recording* on: a text (or nothing heard) arriving from the last recording no longer makes the Speak key look idle while the new one records.
- A dictation made in one app never goes into another, also when a new recording has started there.
- A transcription A/B picked while something else is recorded no longer ends that recording's display.
- The Speak key no longer looks busy because of an imported model with a word such as "Waiting" in its file name.
- In a word's *Also heard as* field, a spelling dictated after a space no longer makes Undo forget the ones before it.

**Fixed: the keys**

- A suggestion always gets the text size that fits it. A long word after a short one was cut off ("immédi…"), and a short one after a long one stayed small.
- Holding *.com* or the full stop in an e-mail address field shows every choice in a place of its own (*.org*, *.net* and *.be* were on top of each other), and lifting without sliding always types the lit one.
- NordPass's filter box opens on the letters, without a capital, as do its other one-line fields.

**Fixed: importing a model**

- Leaving the screen while a model is copied no longer closes the app when the copy is done. A good model is still added; a damaged one is deleted, as there is no screen left to ask on.
- What an import that broke off left behind (up to several GB) is deleted when a models screen or the first start opens.
- Turning the phone on the language model screen no longer takes the dot away from the model in use.
- In the first start, a language model needs 256 MB of free storage besides itself, as on its own screen (it was 64 MB).

**Under the hood**

- The keyboard, its keys, the home screen, the first start, importing models and the speech engine are in smaller parts, most of them with tests of their own, and every build runs the Rust tests too. Settings, backups and learned words stay as they are.

## 0.29.0 – 2026-12-22
- Nemotron 3.5 in *Where to get models* as Best (751 MB, new) and Light (496 MB; the list said 473 MB), like Parakeet Ultra; Best is checked on import and comes before Light. On English and French clips, Best wrote 29 of 36 exactly, Light 26.
- tools/transcription-bench: `--no-hint`, to measure what the language hint changes.

## 0.28.1 – 2026-12-22
_Builds 0.28.0 to 0.28.1._
- Transcription A/B (developer mode): each dictation through A (what the language on the key uses) and B (another model, or the same one without the phrase or the language hint), both kept in memory; both texts over the keys with their model and time, tap the better one (Auto Fix then on it only). Results per model, whichever side and app version: kept, won, lost, neither, short dictations, median and average time, and each pair's head-to-head; also in Copy summary.
- Nemotron 3.5 now gets the language on the key: it takes regional codes only ("fr-FR"), so "fr" was refused and it ran without a language. The language is now given in the model's own code (the first one it lists for that language).
- Transcription A/B showed nothing in release builds: the shrinker removed the method the engine calls with both texts, and the dictation was lost. It is kept now, a test checks that every method the engine calls by name is kept, and if the A/B call ever fails, A's text goes in as a usual dictation.
- tools/transcription-bench: the same comparison on a computer, over a set of clips with known text (exact matches, word error rate, time per model, head-to-head), with the app's rules.

## 0.27.0 – 2026-12-21
- Your dictionary words go to speech models that take a prompt (Whisper and a few others) before each dictation, for the language on the key: they lean towards your spellings (Whisper: *Revlet* → *Revolut*). Kept in memory only; Parakeet keeps relying on heard-as spellings.
- The phrase before short dictations only goes to models that ignore the language hint (Parakeet Ultra, TDT v3): Whisper, Nemotron, SenseVoice and the like follow the language on the key and no longer get it.

## 0.26.0 – 2026-12-21
- Typing in the middle of a sentence (editing a dictation): the suggestions also weigh the word after the cursor. A word being typed is ordered by it among the words your letters fit ("I wa| to go" → *want* first), and a word put in between fits both sides ("I | to go" → *want*, *wanted*, *need*). Fix on space weighs it the same, so the space bar writes what the middle key shows.

## 0.25.5 – 2026-12-21
_Builds 0.25.0 to 0.25.5._
- Developer mode's field info has its own switch, *Show field info* in Settings › Advanced, off by default.
- Word suggestions in apps whose text field says "no suggestions" for ordinary text, such as Gemini's prompt box (it was the reason they were missing there), and in web address fields such as Chrome's address bar, where people type search words (nothing typed there is learned or offered for My words). Fix on space works wherever suggestions show. Passwords, e-mail addresses and number fields still get none.
- Developer mode shows, when a field gets the keyboard (in the strip over the keys, with Copy and OK), what the field asks of keyboards (text, short message, multi-line, no suggestions, its action…) and whether the letters suggest words there, or why not. Shown only, never stored.
- Developer mode: seven taps on the version at the bottom of the home screen turn it on, as in Android's settings (from the third tap it counts down), in any build, the signed release included. It has what debug builds' Debug mode had (the language model's instructions and guessing setting, Auto Fix A/B); its switch in Settings › Advanced turns it off again.

## 0.24.5 – 2026-12-21
_Builds 0.24.0 to 0.24.5._
- The phrase before short dictations no longer leaves “English.” at the start: it is taken out by its letters (also when the model wrote only its end), and by when its words start only as a last resort. It is used only up to 4 seconds of speech (8 before), so longer dictations are as fast as without it.
- The phrase before short dictations exists in 39 languages (Dutch, German, Spanish, Italian… made with freely licensed Piper voices), stored in 4-bit ADPCM: 0.54 MB for all. When nothing is left once the phrase is taken out, the dictation is transcribed on its own. Documented in Speech models › A phrase before short dictations.
- Test: short dictations (up to 8 s) in English or French start with a short recorded phrase in that language ("Ceci est un message en français."), taken out of the text again, so Parakeet doesn't write a short "Bisous" as "Бизу". On by default; *Start short dictations with a phrase in their language* in *Your languages* turns it off.
- Only my languages also checks short dictations: a word in an alphabet none of your languages uses (Cyrillic, Greek, Chinese…) asks first even alone or inside a sentence of yours, and a two- or three-word phrase asks when every word is common in one other language and none in yours (*Danke schön*). Before, under four words went straight in.
- Each language has its own letters: AZERTY, QWERTY or QWERTZ, set by tapping it in *Your languages*. A language starts on its usual one (AZERTY for French, QWERTZ for German and Central Europe, QWERTY otherwise); the languages you had keep the AZERTY or QWERTY chosen before. Slips of the finger are judged on the language's own letters. Settings › Keyboard shows each language's letters. Hold N for ñ and S for ß.
- Your languages: the home screen's new card lists the languages you speak (at first your phone's own), in your order. With more than one, a language key (FR, EN, NL…) takes EN / MULTI's place on the Speak screen: a tap for your next language, hold for another keyboard. No language is special, English included.
- Each language has its own speech model: the best installed one for it, or the one you choose in *Your languages*. The Speech models list says which languages use each model; an import asks which languages it is for. The language hint setting is gone: the language on the key is the hint.
- The keys, quick replies (each language has its own), word suggestions (English and French) and dictionary words follow the language on the key; the dictionary's filter shows your languages.
- Only my languages (on by default): a dictation that comes out in a language that isn't one of yours asks first, *Type it anyway* or *Speak again*. Checked on the phone from the letters and the most common words (a Dutch list added).
- EN / MULTI becomes your languages on update: MULTI's language with the main model, and English with the English model.

## 0.23.1 – 2026-12-21
_Builds 0.23.0 to 0.23.1._
- Fix on space: the space bar writes the middle suggestion, and never a word that doesn't exist unless you choose it: a word you're typing is finished (bonj → bonjour) or fixed (thnak → thank). Your letters as typed stay on the far-left key; picking them offers the word for My words.

## 0.22.0 – 2026-12-20
- A code copied in the last five minutes is one tap away until used: the main suggestion on the letters, a Paste key in the space key's place on the number pad. A password manager's copy shows as 📋 ***.
- In e-mail fields, a freshly copied e-mail address comes first.

## 0.21.0 – 2026-12-19
- A capital at every sentence's start: a dictation after a full stop (or ! ? … an emoji, a new line) starts with one even if the speech model wrote none; shift turns on with a word selected right after a full stop; the suggestions for a tapped or selected word there start with a capital.

## 0.20.0 – 2026-12-19
- The app is the keyboard only: voice input for other apps is gone (the voice input popup for other keyboards and websites, the speech service other keyboards called, transcribing a shared audio file), with its setup card, the *Try voice input* button and the *Auto-stop after silence* setting. Nothing in the app is offered to other apps any more.
- The home screen's keyboard card also asks for the microphone.
- The F-Droid store listing describes Safe Voice Keyboard (it still was upstream's Offline Voice Input); the outdated screenshots are gone.

## 0.19.0 – 2026-12-19
- Emoji are spaced like a full stop: a space after, none between two emoji in a row, and the next word (typed or dictated) starts with a capital.

## 0.18.0 – 2026-12-19
- A + on the number pad: hold 0 for + (its corner shows it), and in phone fields the comma key is a + key.

## 0.17.1 – 2026-12-19
_Builds 0.17.0 to 0.17.1._
- Tap a word (or select it) and the suggestion keys offer other words for that word, on the Speak screen and over the letters: chosen by how it sounds and is spelled and by the words around it. Its other forms come first (*switch* → *switched*, *switches*). A tap replaces the whole word; a dictated word replaced may be added to My words.

## 0.16.0 – 2026-12-19
- *Fix on space* works: it is worked out when the space is pressed, fixes swapped, doubled and missing letters (*teh*, *realy*, *bonjoir*), puts back accents (*apres* → *après*), and leaves real words, your words and names alone.
- "Add to my words?" comes again after fixing dictated words: also after holding Delete, and after a Speak-screen suggestion finishes a half-deleted word.
- New words typed on the letters (not in the word list or My words) are offered for My words; one that looks like a slip, once typed twice.
- JVM tests for these, run in CI.

## 0.15.0 – 2026-12-18
- Export and import of settings and data (Settings › Advanced): one file to keep or to set up another phone; the clipboard, models and metrics are left out.

## 0.14.5 – 2026-12-17
_Builds 0.14.0 to 0.14.5._
- Word suggestions on the letters: finish the word, fix a slip onto a nearby key, next words after a space; *Fix on space* (off by default).
- On the Speak screen, mid-sentence: the reply keys offer suggestions, and other words for a misheard last word.
- Suggestions learn your words on the phone only (counts, never sentences; encrypted; fade after a month). Hold a suggestion to hide it.
- The "Add to my words?" offer sits inside the keyboard, so the keyboard never grows.

## 0.13.0 – 2026-12-17
- Personal files (dictionary, e-mail addresses, clipboard) are encrypted on the phone.

## 0.12.1 – 2026-12-16
_Builds 0.12.0 to 0.12.1._
- Search and filter boxes, web addresses and passwords open on the letters.

## 0.11.3 – 2026-12-15
_Builds 0.11.2 to 0.11.3._
- The keyboard's own Undo and Redo, the same in every app.
- Caps lock on a shift double-tap; automatic capitals at a sentence start.
- Hold Delete to delete word by word on every layout.
- Fix: a word fixed by typing no longer joins the next word in the dictionary offer.

## 0.11.1 – 2026-12-14
_Builds 0.10.5 to 0.11.1._
- E-mail address fields: your addresses on the reply keys, @ . .com keys, endings after the @, addresses by voice.
- Hold a key of the top row for its number.
- Hold Delete to delete word by word, at a speed set in Settings.
- Auto Fix keeps to the text it was given.

## 0.10.4 – 2026-12-14
_Builds 0.10.0 to 0.10.4._
- One keyboard (the compact one is gone) and a new Settings screen.
- Clipboard list, Auto Fix A/B panel and a voice level glow on the Speak key.
- Undo after holding Delete.

## 0.9.3 – 2026-12-14
_Builds 0.8.0 to 0.9.3._
- Add a fixed word to the dictionary after correcting a dictation, also after deleting letters; new heard-as spellings; the app's own Send counts.
- Punctuation keys, Fix and Select all on the big keys.

## 0.7.0 – 2026-12-13
- Keyboard height slider; the bottom rows rearranged.

## 0.5.1 – 2026-12-13
_Builds 0.5.0 to 0.5.1._
- One layout key that goes round, a layout menu on hold, emoji by category.
- Delete is Cancel while recording.

## 0.4.6 – 2026-12-13
- Big keys: a keyboard for big fingers and shaky hands, in the voice model's language, with Read aloud and a delete hold.

## 0.3.2 – 2026-12-11
- Dictionary export and import, Auto Fix A/B, Auto Fix answers used as written.
