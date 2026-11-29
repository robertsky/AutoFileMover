# AutoFileMover

A lightweight Android utility that automatically monitors chosen folders and moves matching files to destination folders, with optional timed auto-deletion.

> [!WARNING]
> **Use at Your Own Risk:** This app moves—and, if configured, automatically deletes—files on your device. It is provided **"as is"**, with **no warranties or guarantees of any kind** (express or implied). You are solely responsible for backing up important files and verifying your rules before enabling background monitoring or auto-deletion.

---

## Purpose

**AutoFileMover** watches one or more source directories on your Android device and automatically moves files matching specific extensions (for example, `dng`, `jpg`, `pdf`, or `*` for all files) to a designated destination folder.

Key capabilities include:
- **Real-time folder monitoring** via a foreground service (`FileObserver`) with a periodic WorkManager safety-net scan.
- **Extension-based filtering** (e.g., move only `.dng` files while leaving `.jpg` files untouched).
- **Optional retention cleanup** to automatically delete moved files after a configured number of minutes, hours, or days (only files moved and tracked by the app are eligible for cleanup).
- **Reboot persistence** to resume monitoring automatically after your phone restarts.
- **Recent activity log** to see what was moved or cleaned up.

## Motivation

This app was built to solve a specific personal workflow: **syncing only RAW photos taken on a Google Pixel phone to [Immich](https://immich.app/)**.

By automatically moving RAW image files (such as `.dng`) into a dedicated folder as soon as they are captured, Immich's backup album selection can be pointed strictly at that folder—allowing only RAW photos to be backed up to Immich without pulling in regular JPEGs, screenshots, or other media. Combined with optional auto-deletion, it can also help keep local phone storage tidy after photos have had time to sync.

## Screenshots

| Main Screen | Edit Transfer Rule | Folder Picker (`Pictures/Raw`) |
| :---: | :---: | :---: |
| <img src="docs/screenshots/main-screen.png" alt="Main screen showing background monitoring and active transfer rule" width="260" /> | <img src="docs/screenshots/edit-rule.png" alt="Edit Transfer Rule dialog" width="260" /> | <img src="docs/screenshots/raw-folder-picker.png" alt="Folder picker showing Pictures/Raw with DNG files" width="260" /> |

## Requirements

- **Minimum Android Version:** **Android 11** (*Red Velvet Cake*, API level 30)
- **Target Android Version:** Defined in [`app/build.gradle.kts`](app/build.gradle.kts) (currently Android 16, API level 36)
- **Required / Recommended Permissions:**
  - **All Files Access** (`MANAGE_EXTERNAL_STORAGE`) — required to watch folders and move files across shared storage.
  - **Notifications** (`POST_NOTIFICATIONS`) — required on Android 13+ to display the foreground monitoring notification.
  - **Unrestricted Battery Usage** — recommended so Android Doze mode does not suspend background monitoring.

## Installation (Sideloading Only)

For now, **AutoFileMover is not available on the Google Play Store** and **can only be sideloaded**.

### Option 1: Install an APK directly on your device
1. Obtain the APK (from a release or by building it yourself below).
2. Transfer the APK to your Android device and open it using the **Files** app.
3. If prompted, allow **Install unknown apps** for your file manager and confirm the installation.

### Option 2: Build and install via ADB
Requires JDK 18 (preferred; JDK 17+ supported) and the Android SDK (`adb`).

```bash
# Build the debug APK
./gradlew assembleDebug

# Install onto a connected device with USB debugging enabled
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows PowerShell, use `.\gradlew.bat` instead of `./gradlew`.

### Signed release builds

Create a permanent signing key **outside this repository**, and back it up securely.
For example, run this once, supplying passwords interactively:

```powershell
keytool -genkeypair -keystore "$env:USERPROFILE\.android\autofilemover-release.jks" -storetype PKCS12 -alias autofilemover -keyalg RSA -keysize 4096 -validity 10000
```

Ensure the parent directory exists first. In gitignored `local.properties`, add:

```properties
release.storeFile=C:/Users/YOUR_USER/.android/autofilemover-release.jks
release.storePassword=YOUR_STORE_PASSWORD
release.keyAlias=autofilemover
release.keyPassword=YOUR_KEY_PASSWORD
```

Use forward slashes in Windows paths and Java properties escaping for special
characters in passwords. Alternatively, set `RELEASE_STORE_FILE`,
`RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` in the
environment; each environment value takes precedence over its local property.
Relative keystore paths are resolved from the repository root.

Run `./gradlew assembleRelease --no-daemon`. With complete signing settings, the
APK is `app/build/outputs/apk/release/app-release.apk`. With no settings, release
builds remain unsigned for contributors. Partial settings fail with a configuration
error. Set `REQUIRE_RELEASE_SIGNING=true` to reject missing signing settings (CI
does this). Debug builds keep their debug signing key.

Verify the release certificate with the Android SDK's `apksigner verify
--print-certs app/build/outputs/apk/release/app-release.apk`. Keep using the same
permanent key for updates. Switching from an existing debug-signed installation
requires uninstalling that build first, which removes its app data; record your
rules before switching.

### GitHub tag releases

Create a GitHub environment named **release**, restrict its deployment tags to
`v*`, and configure these four environment secrets:

| Secret | Value |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | Base64 encoding of the permanent keystore file |
| `RELEASE_STORE_PASSWORD` | Keystore password |
| `RELEASE_KEY_ALIAS` | Signing key alias |
| `RELEASE_KEY_PASSWORD` | Signing key password |

Use a local tool to encode the keystore, and paste the result directly into the
GitHub secret; never add it to a tracked file. These secrets are needed before
the first release workflow can succeed.

For each release, increase `versionCode` and update `versionName` in
`app/build.gradle.kts`, commit the changes, then push a matching tag such as
`v1.0.0` for `versionName = "1.0.0"`. Only pushed `v*` tags trigger
`.github/workflows/release.yml`; branches and pull requests do not.
The workflow runs unit tests, builds the signed and shrunk release APK, verifies
its signature and tag/version match, and publishes `app-release.apk` and
`SHA256SUMS.txt` to GitHub Releases. It removes the temporary keystore even after
a failed step. Rerunning an already published tag fails rather than replacing
its assets; use a new version and tag for a new release.

See the official [Android signing guide](https://developer.android.com/studio/publish/app-signing)
and [GitHub environment secrets guide](https://docs.github.com/en/actions/how-tos/write-workflows/choose-what-workflows-do/use-secrets)
for key management and secret configuration.

### First-Run Setup
1. Open **AutoFileMover** and grant **All Files Access**, **Notifications**, and (recommended) **Unrestricted Battery**.
2. Tap **+** to add a transfer rule: choose your source folder, destination folder, file extensions (e.g., `dng`), and optional auto-delete retention period.
3. Toggle **Background Monitoring** **ON**.

## Example Setup: Pixel RAW → Immich

1. Create a dedicated destination folder on your phone (for example, `Pictures/Immich-RAW`).
2. In **AutoFileMover**, add a new rule:
   - **Source folder:** `DCIM/Camera` *(or your Pixel camera's RAW folder)*
   - **Destination folder:** `Pictures/Immich-RAW`
   - **File extensions:** `dng`
   - **Auto-delete (optional):** Leave off initially, or set a retention period long enough for Immich to finish uploading (e.g., 7 days).
3. Toggle **Background Monitoring** **ON**.
4. In the **Immich** mobile app, open **Backup** → **Select Albums** and enable only `Immich-RAW`.

## Privacy & Safety

Because **All Files Access** (`MANAGE_EXTERNAL_STORAGE`) is a broad permission, AutoFileMover includes these privacy and safety protections:
- **Offline file operations:** The app moves and deletes files locally, does not request the `INTERNET` permission, and contains no analytics or telemetry. Android may back up rule settings as described below.
- **Non-destructive defaults:** Auto-delete is disabled by default. Filename collisions are auto-renamed (`name (1).ext`) rather than overwritten, and temporary/in-progress files (`.tmp`, `.part`, `.crdownload`, `.pending-*`, hidden dotfiles) are ignored.
- **Ledger-only retention cleanup:** When auto-delete is enabled, only files that AutoFileMover itself moved and recorded in its local ledger (with matching size and modification metadata) are eligible for deletion—unrelated files in the destination folder are left alone.
- **Path & cycle protection:** System/app-private directories (`Android/data`, `Android/obb`) and cyclic rule loops (e.g., A → B → A) are blocked.
- **Safe backup & restore:** Depending on your device's backup settings, Android may send your rule configuration (including folder paths) to your configured backup provider or transfer it to another device. Cloud backup requires client-side encryption. The app's backup rules exclude moved files, transfer history, and activity logs. After a restore on a new device, monitoring and all restored rules start disabled until you review them and verify the folders exist.

## Known Limitations

- **Non-recursive watching:** Rules watch only the selected source folder itself, not nested subfolders.
- **OEM battery management:** On non-Pixel devices with aggressive background killers, you may need to manually exempt AutoFileMover from battery optimization for reliable real-time watching.
- **Sideload signing key:** Updating a sideloaded APK requires an APK signed with the same key; otherwise, Android requires uninstalling the previous build first.

## AI Disclosure

This project was created with the assistance of AI coding tools, guided and directed by the author. Specifically, AI tools were used for:
- **Architecture & design:** Evaluating Android storage, background service, and backup APIs and documenting design decisions.
- **Code generation:** Implementing the Kotlin application code, Jetpack Compose UI, foreground file-watcher service, WorkManager safety-net worker, and JSON persistence layer.
- **Security review & hardening:** Identifying and addressing edge cases such as path-boundary validation, symlink/TOCTOU protections, cyclic rule detection, and fail-safe retention cleanup.
- **Testing & documentation:** Writing the JUnit unit test suite and project documentation (including this README).

All requirements, feature direction, and on-device testing decisions are driven by the author. Because much of the code is AI-generated, please review the source code if you have security concerns and always keep backups of important files.

## Running Tests & Contributing

Contributions are welcome! Before opening a pull request, please run the unit test suite (JDK 18 preferred; JDK 17+ supported):

```bash
# Run JVM unit tests
./gradlew testDebugUnitTest --no-daemon

# Build a debug APK
./gradlew assembleDebug --no-daemon
```

On Windows PowerShell, use `.\gradlew.bat` instead of `./gradlew`.

When contributing:
- Keep changes focused and add or update unit tests for any logic or security-related changes.
- Avoid committing signing keys, passwords, or `local.properties`.

## Bug Reports & Feature Requests

Bug reports, suggestions, and feature requests are very welcome! If you run into an issue or have an idea for an improvement, please open an issue in this repository with:
- Your device model and Android version
- Steps to reproduce the issue (or a description of the feature you'd like to see)
- Any relevant screenshots or details from the in-app **Recent Activity** log

## Disclaimer

This software is provided "as is", without warranty of any kind, express or implied, including but not limited to the warranties of merchantability, fitness for a particular purpose, and non-infringement. In no event shall the author be liable for any claim, damages, data loss, or other liability arising from, out of, or in connection with the software or the use or other dealings in the software. Use entirely at your own risk.

## License

Copyright (C) 2026 Robert Sim (robertsky)

This program is free software: you can redistribute it and/or modify it under the terms of the **GNU General Public License v3.0** as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.

See the [LICENSE](LICENSE) file for the full license text.
