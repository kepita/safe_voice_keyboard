# Safe Voice Keyboard: how we work

An offline Android voice keyboard (Java IME + Rust speech engine over JNI,
transcribe.cpp). Built for people who dictate more than they type: older
users, big fingers, AZERTY or QWERTY, voice first. Details of the build,
signing, releases and versions are in [docs/development.md](docs/development.md);
this file is the rules and habits on top.

## Hard rules
- **No network code.** The app has no internet permission. `bash .github/audit/scan-sources.sh` must print "No network code found".
- **Metrics never hold personal data:** no text (typed, said or picked), no app names, no addresses. Only counts, times, lengths and names the app chose (a model's label). See [docs/metrics.md](docs/metrics.md).
- **Every change to a text field goes through `FieldEditor`** (`change`, `step`), which keeps it for Undo and counts it; the field itself is a `TextField`, never Android's `InputConnection`.
- **Dictionary words are never written unencrypted** to a file (`SecureStore`).
- **The signing keystore never comes into a session.** It lives on the owner's computer and in the repository secrets.
- **Methods the Rust code calls by name** (`"onTextTranscribed"`…, all in `src/callbacks.rs`) must be in `app/proguard-rules.pro` with the same parameters, or release builds drop them silently. `JniCallbacksTest` checks this. The engine's status is a code (`src/status.rs`, `EngineStatus`): its text is only for showing, never to look for words in.

## A new feature
1. **Prototype first.** A new screen or anything visible starts as an HTML prototype (an artifact) for the owner to try. Build only when the owner says "build it". Small fixes or changes the owner describes exactly are built directly.
2. **One feature per branch, cut from the latest `origin/main`**, never stacked on an unmerged branch. If the open feature isn't merged yet, wait, or make the change a patch of the open feature.
3. **Version:** a new feature takes the next minor (`x.y.0`); each build sent to the owner takes the next patch. Set in `app/build.gradle.kts` (`appVersion`).
4. **CHANGELOG.md:** each build adds its lines under the feature's newest heading (`## x.y.z – date`, then `_Builds x.y.0 to x.y.z._`). The README and `docs/` change when the behaviour they describe changes.
5. **Tests:** JVM unit tests in `app/src/test/java/dev/notune/transcribe/` (JUnit 4, real word lists from the assets). Logic goes in plain classes that can be tested without Android (`TextRules`, `FieldKind`, `TypingFix`, `SpaceFix`…); Rust logic that needs no Android goes in its own file (`src/lead.rs`, `src/config.rs`, `src/cpu.rs`, `llm/src/text.rs`), using only the standard library, with `#[cfg(test)]` tests; `tools/rust-tests.sh` finds and runs them.
6. **Settings** that are a file each go in `AppSettings` (name, default) and in its test's list. A released file name or default never changes: phones and backups have them.
7. **The keys:** each panel is a class of its own (`SpeakScreen`, `KeyBoard`, `EmojiPanel`…), and `BigKeysView` only shows and hides them. Colours, corners and sizes come from `KeyStyle`, the keys of each layout from `KeyboardLayouts`, the places on the Speak screen from `SpeakPlaces`. On a phone held sideways (`Sideways`, `KeyStyle.sideways`) each panel has a wide shape too: check a change both ways.
8. **The home screen and the first start:** each card is a `HomeCard` with a layout file of its own, each step an `OnboardingPage`; `MainActivity` and `OnboardingActivity` only put them together.
9. **Importing a model** (speech or language, on any screen) goes through `ModelImport`; a screen only says what it shows (`ModelImport.Screen`).
10. **UI text** goes in `res/values/strings.xml` and the translations (7 languages); developer-only text is `translatable="false"`.

## Checks before every push
```bash
ANDROID_HOME=/opt/android-sdk ANDROID_NDK_HOME=/opt/android-sdk/ndk/28.0.13004108 ./gradlew --max-workers=2 -q assembleFdroidDebug lintFdroidDebug auditDependencies testFdroidDebugUnitTest
```
- `bash tools/rust-tests.sh` ends with "All Rust tests passed" (a second or two; GitHub's build runs it too).
- Lint (`app/build/reports/lint-results-fdroidDebug.xml`) may only report `AndroidGradlePluginVersion`.
- `bash .github/audit/scan-sources.sh` prints "No network code found".
- `aapt2 dump badging` on the APK shows the expected versionName and versionCode.
- Debug builds don't shrink. A change to what Rust calls in Java, or to keep rules, is worth one `assembleFdroidRelease` and a look at the dex.

## Test builds and releases
- Every push of a branch other than `main` publishes a signed test build (no speech model inside) on the pre-release https://github.com/kepita/safe_voice_keyboard/releases/tag/test-build, as one file named with its version: `safe_voice_keyboard_test_v<version>.apk`. Once the branch's "Build Android App" run has finished, give the owner its direct link, with the version in it, e.g. https://github.com/kepita/safe_voice_keyboard/releases/download/test-build/safe_voice_keyboard_test_v0.29.0.apk, and check it answers with a real download (`curl -sL -o x.apk -w '%{http_code}'` gives 200; a HEAD request, `curl -I`, gets 401 from GitHub's file storage even when the link works). Never a debug APK. The owner follows test builds in Obtainium (settings in docs/development.md "Test builds").
- **No pull request, merge, tag or release unless the owner asks.**
- **"Open and merge"**: open the PR against `main`, wait until every check run passes and it is mergeable, then merge it pinned to its head commit (`merge_method=merge`).
- **Releasing** (only when asked): add the `release` label to the PR before merging; the merge then signs, tags `v<version>` and publishes. Sessions can't push tags.
- The owner deletes merged branches.

## The to-do list
The owner's to-do list for the app is the Todoist project "Keyboard", with a section per area (Typing, Auto Fix, Dictionary…; refactoring goes in "Tech Debt"). `.claude/hooks/todoist_keyboard_section.py` approves listing, adding, editing, rescheduling, completing and reopening tasks anywhere in that project; list its tasks or sections first, so their IDs are known. Close a task there when its feature is merged.

## Tools
- `tools/transcription-bench`: compares speech models on a computer over clips with known text, with the app's own rules (see its README). Use it before claiming one model or setting is better than another.
