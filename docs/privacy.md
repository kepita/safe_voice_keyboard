# Privacy and security

The app works fully offline and has no `INTERNET` permission, so Android blocks every network connection, from its own code, from libraries and from native code alike. These checks keep it that way:

- **Permission gate, on every build:** every APK or bundle build compares the merged manifest (the app's plus every library's) with [`.github/audit/allowed-permissions.txt`](../.github/audit/allowed-permissions.txt) and fails on anything else, naming the library that added it. A library that adds `INTERNET` or another network permission can't be built into the app. Run it on its own with `./gradlew verifyFdroidReleasePermissions`.
- **Security audit workflow** ([`.github/workflows/security_audit.yml`](../.github/workflows/security_audit.yml)), on every push, pull request and weekly:
  - builds the fdroid release APK and checks the permissions of the APK itself;
  - runs Android lint, including its security checks;
  - compares the app's Java libraries with the reviewed list in [`.github/audit/allowed-dependencies.txt`](../.github/audit/allowed-dependencies.txt), so a new library (and what it brings along) always shows up in review;
  - checks the Rust crates with [cargo-deny](https://github.com/EmbarkStudios/cargo-deny) ([`deny.toml`](../deny.toml)): known vulnerabilities, banned network crates (HTTP, TLS, sockets), crates.io only;
  - scans the app's source for network code (`java.net`, OkHttp, WebView, `std::net`, sockets).
- **CodeQL** ([`.github/workflows/codeql.yml`](../.github/workflows/codeql.yml)) scans the Java code and the workflows; results are under the repository's Security tab.

**Personal files are encrypted on the phone.** The dictionary, its exclusion list, the e-mail addresses, the clipboard list and the words learned for suggestions are stored with AES-256-GCM, under a key made once in the Android Keystore (the phone's secure hardware). The key can't be read out of the phone, so a copied file, a backup or a USB extraction is unreadable anywhere else; typing never asks for a password or fingerprint. Older plain files are encrypted the first time they're read after the update. A file that can't be decrypted is set aside (`*.unreadable`) and the app starts that list empty instead of crashing; if the Keystore can't be used at all, the file is kept plain rather than lost. This doesn't keep out someone using the unlocked phone itself: the screen lock does that (and Android's own storage encryption, which covers all app data while the phone is locked). These files are also left out of Android backups and device transfer.

To add a permission on purpose, add it to `allowed-permissions.txt` and say why in the pull request; network permissions are never accepted. After reviewing a new library, update the list with `./gradlew auditDependencies -PwriteAuditAllowlist` and commit it. To block merging when a check fails, make **Security audit** a required status check for `main` (Settings → Branches).

[← Back to the README](../README.md)
