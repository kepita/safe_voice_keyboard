# Development

## Prerequisites

| Dependency | Installation |
|---|---|
| **JDK 17** | Android Studio (bundled) or `sudo pacman -S jdk17-openjdk` |
| **Android SDK** | Via Android Studio or `sdkmanager` |
| **Android NDK** | `sdkmanager "ndk;28.0.13004108"` |
| **Rust** | [rustup.rs](https://rustup.rs) + `rustup target add aarch64-linux-android` |
| **cargo-ndk** | `cargo install cargo-ndk` |

### Local configuration

Create a `local.properties` file in the project root (this file is gitignored):

```properties
sdk.dir=/path/to/your/Android/Sdk
```

Gradle uses `JAVA_HOME`. If your default Java isn't JDK 17 to 24 (Gradle 8.14 can't run on newer ones), point Gradle at one in your user-level `~/.gradle/gradle.properties` instead of the project file:

```properties
org.gradle.java.home=/path/to/jdk17
# Examples:
#   /opt/android-studio/jbr          (Android Studio bundled JBR, if it is JDK 17/21)
#   /usr/lib/jvm/java-17-openjdk     (System JDK 17)
```

## Building

The build commands are in the [README](../README.md#building).

## Tests

```bash
./gradlew testFdroidDebugUnitTest   # Java, on the app's own word lists
tools/rust-tests.sh                 # Rust, in a second or two
```

Both run on the computer, without a phone, and in the **Build Android App** workflow, which stops if one fails. The Rust script compiles each source file that has tests on its own, so it needs neither the NDK nor the speech and language model engines; those files may use only the standard library.

## Signing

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

Without these secrets, branch builds still succeed with unsigned APKs, but a release fails on purpose, so an unsigned release is never published. The F-Droid job only runs in the upstream repository.

## Releases

A release is published by the **Build Android App** workflow, in one of two ways:

- **The `release` label (the usual way):** label a pull request `release` before merging it. When the merge lands on `main`, the build signs the APK and app bundle, creates the tag `v<version>` (the version in `app/build.gradle.kts`) on the merge commit and publishes the GitHub release, with that version's section of `CHANGELOG.md` as its notes. Pull requests without the label are merged without a release. A version that has a tag already isn't released twice (the build warns: raise the version first).
- **A tag pushed by hand:** `git tag -a v0.21.0 -m "…" && git push origin v0.21.0` publishes the same way; the tag must match the version in the code.

Either way, a release needs the signing secrets above.

## Test builds

Every push of a branch other than `main` also puts a **test build** on one pre-release, always at the same page:

https://github.com/kepita/safe_voice_keyboard/releases/tag/test-build

It holds one file, named with its version: `safe_voice_keyboard_test_v<version>.apk` (for example `safe_voice_keyboard_test_v0.29.0.apk`, at `https://github.com/kepita/safe_voice_keyboard/releases/download/test-build/safe_voice_keyboard_test_v0.29.0.apk`). Each test build replaces the file before it, except a push of main's own commit (a branch reset to main after a merge), which leaves it as it is. The pre-release's title and notes say which version, branch and commit it is (its `test-build` tag isn't moved: the build's token may not move a tag onto a commit that changes a workflow file); it is never marked as the latest release.

It is the `fdroid` flavor's release APK: signed with the release key, so it installs over the releases and over earlier test builds as an update (settings, dictionary and learned words stay), and without a speech model inside, so it stays small. A phone moving to it from a release keeps working once a model is imported in the app (*Manage speech models*; the app shows how). It needs the signing secrets; without them there is no test build.

**Obtainium** follows it with the repository's URL and these settings: *Include prereleases* on, *Filter release titles by regex* `^Test build`, *Use latest asset upload as release date* on, *Filter links by regex* `safe_voice_keyboard_test_v.*\.apk$`, and *Version detection* set to *Use release date as version* (the tag, `test-build`, never changes, but each test build is a new upload). An entry made for the earlier fixed name (`safe_voice_keyboard_test.apk`) needs only the new link filter.

## Model assets

The built-in Parakeet Ultra GGUF model (~486 MB) is automatically downloaded from HuggingFace during the first `standard` build via a Gradle task. The checksum is verified with SHA-256. No manual download is needed. `fdroid` builds never download it.


## Versioning

The version is set by hand in `app/build.gradle.kts` (`appVersion`):

- **Every new feature gets the next MINOR**: 0.4, 0.5, … up to 0.99.
- **Every build of that feature gets the next PATCH**: 0.4.0, 0.4.1, … Raise it for each build that goes to the phone, with that build's changes.

What changed in each version is in [CHANGELOG.md](../CHANGELOG.md): each build adds its lines there, under its feature's newest version. Earlier versions followed upstream: `0.2.3-ultra.N` up to `ultra.96`, then `0.2.3-svk.N` after the rename to Safe Voice Keyboard. From 0.3.1 the app has its own numbers.

- Debug builds add `-debug`. The app shows its version at the bottom of the home screen; seven taps on it turn **developer mode** on (`DeveloperMode.java`; debug builds start with it on), which shows the features for trying things out (see [Language model](language-model.md)), and, with its *Show field info* switch on (off by default), when a field gets the keyboard, a strip over the keys (with Copy and OK) with what the field asks of keyboards (its type, "no suggestions", its action, the raw input type) and whether the letters suggest words there or why not (`FieldInfo.java`; shown only, never stored). The metrics' `debug_mode` field records whether it was on.
- The `versionCode` is computed from the name: `((MAJOR*100 + MINOR)*100 + PATCH)*100`, so `0.4.0` → `40000`, above the earlier builds, so updates always install. MINOR and PATCH go up to 99.
- A release is a tag `v<version>` on a commit with that version, e.g. `git tag v0.4.0 && git push origin v0.4.0`. Pushing the tag builds the release on GitHub, and the build fails if the tag and the version differ.
- `./gradlew -q printVersionName` and `./gradlew -q printVersionCode` print what a build will use.
- A release's notes on GitHub are its section of `CHANGELOG.md` (the commit message if it has none).

## Project structure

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
├── tools/                                # Rust test runner, speech model bench, suggestion data
├── Cargo.toml                            # Rust workspace and speech engine manifest
├── build.gradle.kts                      # Root Gradle config
├── app/build.gradle.kts                  # App module config (AGP 8.13.2)
├── settings.gradle.kts
├── gradle.properties
└── fastlane/metadata/android/            # F-Droid store listing
```

[← Back to the README](../README.md)
