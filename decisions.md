# Decisions Log

This document records architectural, technical, and product decisions made while building the **AutoFileMover** Android app.

## D1. Target & Minimum SDK Versions
- **Decision**: `minSdk = 30` (Android 11), `compileSdk = 35` (Android 15), `targetSdk = 35`.
- **Rationale**:
  - Target devices are Google Pixel 4a (final official OS: Android 13 / API 33), Pixel 7a, and Pixel 11 Pro (latest Android versions).
  - `minSdk = 30` covers all three devices while guaranteeing native availability of `MANAGE_EXTERNAL_STORAGE` (API 30+) and `FileObserver(File, Int)` (API 29+).
  - `compileSdk = 35` and `targetSdk = 35` match the locally installed Android SDK (`platforms/android-35`) so the app can be compiled and tested locally without requiring additional SDK platform downloads, while remaining fully compatible with Android 15, 16, and 17.

## D2. Storage Access Strategy: `MANAGE_EXTERNAL_STORAGE` + `FileObserver`
- **Decision**: Use All Files Access (`MANAGE_EXTERNAL_STORAGE`) with real filesystem paths and Android's `FileObserver` (`inotify`), paired with a folder picker (`ACTION_OPEN_DOCUMENT_TREE`) that resolves tree URIs to filesystem paths (plus manual path editing).
- **Rationale**:
  - Storage Access Framework (`DocumentFile`) does not support kernel `inotify` (`FileObserver`), which would force polling and delay file transfers.
  - Because the app is sideloaded for personal use on non-rooted devices, it is not subject to Google Play Store `MANAGE_EXTERNAL_STORAGE` policy restrictions.
  - `FileObserver` provides near-instant detection when files finish writing (`CLOSE_WRITE`) or are renamed into the folder (`MOVED_TO`).

## D3. Foreground Service Type: `specialUse` instead of `dataSync`
- **Decision**: Declare `FileWatcherService` with `android:foregroundServiceType="specialUse"` and `FOREGROUND_SERVICE_SPECIAL_USE`.
- **Rationale**:
  - Starting in Android 15 (`targetSdk = 35`), `dataSync` foreground services are subject to a 6-hour timeout per 24 hours.
  - `specialUse` has no 6-hour runtime timeout, which is required for a continuous personal folder-monitoring service on Pixel 7a and Pixel 11 Pro.

## D4. File Creation Trigger & Safe Transfer Semantics
- **Decision**:
  - Listen for `FileObserver.CLOSE_WRITE` and `FileObserver.MOVED_TO` rather than `CREATE`.
  - Ignore temporary/hidden files (leading `.`, `.tmp`, `.part`, `.crdownload`, `.pending-*`).
  - Transfer via atomic `renameTo` when possible, falling back to stream copy + size verification + delete source.
  - Auto-rename colliding destination filenames (`name (1).ext`, `name (2).ext`, etc.) instead of overwriting.
  - Notify `MediaScannerConnection` after moving or deleting files so system Gallery/Files apps stay updated.
- **Rationale**: `CREATE` fires when a file is newly opened (often 0 bytes and still being written). Waiting for `CLOSE_WRITE` or `MOVED_TO` avoids corrupting or truncating incoming downloads/camera files.

## D5. Destination Folder Auto-Deletion & Retention Tracking
- **Decision**:
  - Each rule supports an optional auto-delete retention period (configurable in minutes, hours, or days via the UI; disabled by default until the user specifies a duration).
  - Track the timestamp when each file is transferred into a destination folder in a local ledger (`transfer_ledger.json`). If a file in a destination folder is not in the ledger (e.g., pre-existing file), fall back to `file.lastModified()`.
  - For safety, auto-deletion only removes files in the destination folder that are either tracked in `transfer_ledger.json` or match the rule's configured file types, preventing accidental deletion of unrelated files if a shared folder is chosen.
  - Run cleanup sweeps both via WorkManager (every 15 minutes, surviving service restarts) and via a coroutine timer inside the active Foreground Service (every 60 seconds) so short retention periods also work promptly.
- **Rationale**: Preserves the file's original modification timestamp while accurately measuring how long the file has been sitting in the destination folder.

## D6. Persistence & UI Stack
- **Decision**:
  - Kotlin + Jetpack Compose (Material 3) for a minimal, single-activity UI.
  - Lightweight JSON persistence in `context.filesDir` (`rules.json`, `transfer_ledger.json`, `activity_log.json`) using standard `org.json` with atomic temp-file replacement.
- **Rationale**: Avoids KSP/KAPT/Room build complexity, keeps APK size small and builds fast, and makes all business logic straightforward to unit-test on the JVM without Android Studio or an emulator.

## D7. Build & Testing Strategy Without Android Studio
- **Decision**:
  - Use Gradle Wrapper (`gradlew.bat`) with local JDK 18 (`C:\Program Files\Java\jdk-18.0.1.1`) and local Android SDK (`C:\Users\robertsky\AppData\Local\Android\Sdk`).
  - Verify core logic with JUnit 4 unit tests (`./gradlew testDebugUnitTest`) on real temporary directories.
  - Build a sideloadable debug APK (`./gradlew assembleDebug`) that can be installed via `adb install` or copied directly to the Pixel phones.

## D8. Transferring Existing Files in Target Folder
- **Decision**:
  - Add a per-rule `transferExistingFiles` toggle (default `false`) and persist `createdAtMillis` on each `TransferRule`.
  - When `transferExistingFiles` is `false`, background safety-net scans only transfer files with `lastModified >= createdAtMillis` so pre-existing files in the source folder are not moved unexpectedly.
  - When `transferExistingFiles` is `true`, existing matching files are transferred immediately on save and during periodic/startup scans.
  - Provide an explicit **Move Existing** action button on each rule card (and a top-bar **Scan** button) so the user can transfer existing matching files on demand at any time.
- **Rationale**: Gives the user full control over whether a rule applies strictly to newly created files or also sweeps pre-existing files, both automatically and on demand.
