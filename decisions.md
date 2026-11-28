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

## D9. Security Hardening: Path Validation, Symlink/TOCTOU Protection & Cycle Detection
- **Decision**:
  - **SAF & Path Boundaries**: Restrict `SafPathResolver` to `content://com.android.externalstorage.documents/tree/`, replace `URLDecoder` with strict RFC 3986 percent-decoding (preserving `+` literally), validate volume names (`^[A-Za-z0-9_-]+$`), and reject `.` / `..` / `\` / null bytes. Enforce external storage root boundaries in `TransferRule.validate()` (and on load in `RuleRepository`), blocking storage roots (`/storage/emulated/0`), `Android/data`, `Android/obb`, traversal segments, and app-private `filesDir`.
  - **Cycle Prevention**: Reject rules that would create direct or transitive transfer loops for overlapping extensions (`TransferRule.wouldCreateCycle()`).
  - **Symlink & TOCTOU Hardening**: Reject symbolic links in `FileTransferEngine`, `RetentionCleaner`, and `FolderWatcherManager`; verify source files reside directly inside `rule.sourceDir`; replace `renameTo` with non-overwriting `Files.move` + bounded collision retries (`MAX_COLLISION_ATTEMPTS`, `MAX_RACE_RETRIES`); use `CREATE_NEW` + `NOFOLLOW_LINKS` for the copy fallback; record ledger entries before deleting the source file.
  - **Concurrency & Resource Limits**: Share a single `ioLock` between `FileTransferEngine` and `RetentionCleaner` in `AutoFileMoverApp` to prevent move-vs-delete races; deduplicate in-flight `FileObserver` events and cap concurrent transfers (`Semaphore(16)`) in `FolderWatcherManager`; cap `TransferLedger` at `10,000` entries with automatic pruning/eviction; enable `isMinifyEnabled = true` and `isShrinkResources = true` for release builds.
- **Rationale**: Because the app holds `MANAGE_EXTERNAL_STORAGE` and automates file moves and deletions, strict path confinement, symlink/TOCTOU defense, and bounded concurrency minimize the blast radius of misconfiguration or adversarial files in shared folders like `Download`.

## D10. Ledger-Only Retention Cleanup & Corruption Fail-Safe (Updates D5)
- **Decision**:
  - Restrict `RetentionCleaner` to delete **only** files explicitly tracked in `transfer_ledger.json` (removing the fallback to `file.lastModified()` for untracked files).
  - If `transfer_ledger.json` fails to parse, mark the ledger corrupted (`isCorrupted = true`), preserve a `.corrupt` backup, and pause all auto-deletion instead of silently resetting to an empty map.
  - Isolate per-rule JSON parsing in `RuleRepository` and write a `config.json.bak` backup before overwriting.
- **Rationale**: Prevents accidental deletion of pre-existing user files in shared destination folders (such as `Documents`) and avoids immediate deletion of recently moved files if the ledger is ever corrupted.

## D11. Scoped Rule Backup & Safe Post-Restore Review
- **Decision**:
  - Keep `android:allowBackup="true"` with `android:fullBackupOnly="true"` and allowlist-only XML rules (`data_extraction_rules.xml` for API 31+, `backup_rules.xml` for API 30) that back up **only** `config.json` (excluding `transfer_ledger.json`, `activity_log.json`, and temp/backup files).
  - Register `RuleBackupAgent` (`android:backupAgent=".backup.RuleBackupAgent"`). In `onRestoreFinished()`, disable `monitoringEnabled` and every restored rule (`RuleRepository.disableAllForRestore()`), and write a local-only `restore_pending.flag`.
  - In `MainActivity`, display a **Backup Restored — Rules Paused** banner when `restore_pending.flag` is present, check whether each rule's source and destination directories exist on the device (`TransferRule.checkMissingDirectories()`), highlight missing folders on `RuleCard`, and prompt the user via `MissingDirectoriesDialog` to either **Create Folder(s)** (safely validated via `createMissingDirectories()`) or **Update Rule** before enabling any rule with missing folders.
- **Rationale**: Preserves user convenience for migrating rules across devices without leaking personal file history into cloud backups or allowing restored rules to silently move/delete files on an unverified directory layout.

## D12. Second-Pass Security Audit Remedies (Updates D9–D11)
- **Decision**:
  - **Strict Canonical & Volume Validation**: Remove the `|| isSameOrChild(normalizedRaw, rawRoot)` symlink bypass in `TransferRule.validateFolderPath()`, fail closed on canonicalization failure (`canonicalizePathOrNull()`), reject ancestor symlinks (`hasSymlinkComponent()`), block `/storage/self`, removable volume roots (`/storage/<volume>`), secondary-user roots (`/storage/emulated/<uid>`), and `Android/data` + `Android/obb` on removable volumes. Reject reserved SAF volume names (`emulated`, `self`) in `SafPathResolver`. Expand `forbiddenPaths` from `filesDir` to the full app `dataDir`.
  - **Runtime & Repository Defense-in-Depth**: Re-validate `allowedRoots`, `forbiddenPaths`, and ancestor symlinks at runtime in `FileTransferEngine` and `RetentionCleaner` (failing closed on canonicalization errors). Enforce both `validate()` and `wouldCreateCycle()` inside `RuleRepository.upsertRule()` and `loadInternal()`, with config size/count bounds and fallback to `config.json.bak` on primary corruption (without overwriting `.bak` with a corrupted file).
  - **TOCTOU & Ledger Integrity**: Store `sizeBytes` and `lastModifiedMillis` in `TransferLedger` (`LedgerEntry`, backward-compatible with legacy numeric entries) so `RetentionCleaner` skips and un-tracks files modified or replaced after transfer; prevent `TransferLedger` from overwriting `transfer_ledger.json` while `isCorrupted` is `true`. In `FileTransferEngine.moveFileSafely()`, verify `BasicFileAttributes` before and after copying, roll back the destination copy if `source.delete()` fails, and remove the duplicate ledger write.
  - **Bounded Watcher, Safe Service Stop & Encrypted Cloud Backup**: Replace unbounded per-event coroutine launching in `FolderWatcherManager` with a bounded `Channel(512)` + 16 fixed workers and handle `DELETE_SELF | MOVE_SELF`; switch `FileWatcherService.stop()` to `context.stopService(...)`; add `disableIfNoEncryptionCapabilities="true"` to `<cloud-backup>` in `data_extraction_rules.xml`.
- **Rationale**: Closes symlink/volume path-validation edge cases, prevents TOCTOU deletion of replaced files or infinite loop DoS from restored cyclic configs, bounds memory under burst file-creation loads, and ensures cloud backups of rule metadata require client-side encryption.
