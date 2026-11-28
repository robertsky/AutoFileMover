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

## Requirements

- **Minimum Android Version:** **Android 11** (*Red Velvet Cake*, API level 30)
- **Target Android Version:** Android 16 (API level 36)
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
Requires JDK 17+ and the Android SDK (`adb`).

```bash
# Build the debug APK
./gradlew assembleDebug

# Install onto a connected device with USB debugging enabled
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows PowerShell, use `.\gradlew.bat` instead of `./gradlew`.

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

Because **All Files Access** (`MANAGE_EXTERNAL_STORAGE`) is a broad permission, AutoFileMover is designed with strict local-only safety guardrails:
- **100% offline:** The app does not request the `INTERNET` permission, contains no analytics or telemetry, and never sends data off your device.
- **Non-destructive defaults:** Auto-delete is disabled by default. Filename collisions are auto-renamed (`name (1).ext`) rather than overwritten, and temporary/in-progress files (`.tmp`, `.part`, `.crdownload`, `.pending-*`, hidden dotfiles) are ignored.
- **Ledger-only retention cleanup:** When auto-delete is enabled, only files that AutoFileMover itself moved and recorded in its local ledger (with matching size and modification metadata) are eligible for deletion—unrelated files in the destination folder are left alone.
- **Path & cycle protection:** System/app-private directories (`Android/data`, `Android/obb`) and cyclic rule loops (e.g., A → B → A) are blocked.
- **Safe backup & restore:** Only your rule configuration is eligible for encrypted Android cloud backup; after a restore on a new device, monitoring and all restored rules start disabled until you review them and verify the folders exist.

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
