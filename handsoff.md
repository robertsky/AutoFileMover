# Handoff Document — AutoFileMover Android App

## Current Status
- **Phase**: Security-hardened & backup-safe — Core app implemented, second-pass security audit remedies applied, scoped encrypted cloud backup with post-restore disable & directory verification added, all 24 unit tests passing
- **Last Updated**: 2026-11-28

## Build & Verification Results
- **Unit Tests (`./gradlew.bat testDebugUnitTest`)**: **24 / 24 passed** (0 failures, 0 errors, 0 skipped):
  - `FileMatcherTest` (3 tests): extension parsing, case-insensitivity/wildcard matching, hidden/temp file exclusion
  - `FileTransferEngineTest` (5 tests): moving matching files + ledger recording, collision renaming (`name (1).ext`), `transferExistingFiles` & `forceIncludeExisting` behavior, out-of-directory source file rejection, runtime `allowedRoots` enforcement
  - `RetentionCleanerTest` (5 tests): expired tracked file deletion + unrelated file protection, disabled auto-delete behavior, untracked pre-existing file protection, corrupted-ledger fail-safe pause & non-overwrite, TOCTOU modified/replaced file protection
  - `RuleRepositoryTest` (5 tests): JSON persistence round-trip, partial corruption / unsafe rule filtering on load, `disableAllForRestore()` disabling monitoring & all rules, cyclic rule filtering on load & rejection on `upsertRule()`, fallback to `config.json.bak` on corrupted primary config
  - `SafPathResolverTest` (3 tests): SAF tree URI resolution for primary/home/external volumes, literal `+` preservation, untrusted authority / traversal / null-byte / malformed-encoding / reserved volume (`emulated`, `self`) rejection
  - `TransferRuleSecurityTest` (3 tests): path boundary enforcement (primary & removable storage roots, secondary user roots, `/storage/self`, `Android/data` & `Android/obb` on primary and removable volumes, traversal, app-private paths), direct/transitive/disjoint cycle detection, missing-directory check & safe creation
- **Debug APK (`./gradlew.bat assembleDebug`)**: Rebuild with `assembleDebug` before sideloading to include the latest security & backup-restore changes (`app/build/outputs/apk/debug/app-debug.apk`).

## Local Environment
- **Workspace**: `d:\git\helper-andriod`
- **JDK for builds**: `C:\Program Files\Java\jdk-18.0.1.1` (must be set as `JAVA_HOME` because `java` on PATH is JDK 11)
- **Android SDK**: `C:\Users\robertsky\AppData\Local\Android\Sdk` (`platforms/android-35`, `platform-tools/adb.exe`, `build-tools/34.0.0`, `35.0.1`, `36.0.0`)
- **Gradle Wrapper**: `gradlew.bat` (Gradle 8.9, AGP 8.7.3, Kotlin 2.0.21)

## Implemented Components
- `app/src/main/AndroidManifest.xml` + `res/xml/data_extraction_rules.xml` + `res/xml/backup_rules.xml`: Permissions (`MANAGE_EXTERNAL_STORAGE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`), `FileWatcherService` (`specialUse`), `BootReceiver`, and scoped `RuleBackupAgent` backing up only `config.json` with `disableIfNoEncryptionCapabilities="true"` on cloud backups.
- `backup/RuleBackupAgent.kt`: Post-restore hook (`onRestoreFinished`) that disables monitoring and all restored rules and sets a local-only `restore_pending.flag`.
- `model/TransferRule.kt`: `TransferRule`, `MissingDirectories`, `RetentionUnit` (Minutes/Hours/Days), `AppConfig`, `ActivityLogEntry`, fail-closed canonical path & ancestor-symlink validation (covering primary, secondary-user, and removable volumes), cycle detection (`wouldCreateCycle`), and safe directory verification/creation.
- `data/RuleRepository.kt`, `data/TransferLedger.kt`, `data/ActivityLogRepository.kt`: Atomic JSON storage in app internal storage (`filesDir`) with repository-level validation & cycle enforcement, size/count bounds, `.bak` fallback recovery, structured `LedgerEntry` (`arrivalTimeMillis`, `sizeBytes`, `lastModifiedMillis`) with non-overwriting `.corrupt` protection, and a 10,000-entry ledger cap.
- `engine/FileMatcher.kt`, `engine/FileTransferEngine.kt`, `engine/RetentionCleaner.kt`, `engine/SafPathResolver.kt`: Pure JVM-testable transfer, matching, metadata-verified ledger-only retention cleanup, runtime path/ancestor-symlink validation, `BasicFileAttributes` TOCTOU-guarded NIO moves with rollback on failed source delete, shared `ioLock`, and hardened SAF path resolution.
- `service/FolderWatcherManager.kt`, `service/FileWatcherService.kt`: Kernel `FileObserver` (`CLOSE_WRITE | MOVED_TO | DELETE_SELF | MOVE_SELF`) with in-flight deduplication, bounded `Channel(512)` + 16 fixed worker coroutines, 60-second retention cleanup loop, safe `stopService()` shutdown, and persistent notification.
- `worker/MaintenanceWorker.kt`: 15-minute WorkManager safety-net scan & cleanup.
- `receiver/BootReceiver.kt`: Auto-restarts monitoring after device reboot or app update.
- `ui/MainActivity.kt`: Minimal Jetpack Compose Material 3 UI with permission prompts, post-restore review banner (`RestoreReviewCard`), missing-folder indicators & creation/update prompt (`MissingDirectoriesDialog`), monitoring switch, rule CRUD with path/cycle validation, manual Scan/Clean buttons, and recent activity log.

## Sideloading & Testing on Pixel 4a / 7a / 11 Pro
1. **Option A — Install via ADB over USB** (using local SDK `adb.exe`):
   ```powershell
   & "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r d:\git\helper-andriod\app\build\outputs\apk\debug\app-debug.apk
   ```
2. **Option B — Copy APK directly to phone**:
   - Copy `app/build/outputs/apk/debug/app-debug.apk` to the Pixel phone and open it in the Files app (allow "Install unknown apps" for Files if prompted).
3. **First-run setup on the phone**:
   - Open **AutoFileMover**.
   - Tap **Grant** for **All Files Access** (required for `FileObserver` and file moves).
   - Tap **Allow** for **Notifications** (so the foreground watcher notification is shown).
   - Tap **Allow** for **Unrestricted Battery** (recommended so Pixel Doze mode doesn't suspend the watcher).
   - Tap **+** to create a rule (pick source & destination folders, enter extensions like `pdf, jpg` or `*`, optionally enable auto-delete and set minutes/hours/days).
   - Toggle **Background Monitoring** ON.
   - Test by creating/downloading a matching file in the source folder and checking the **Recent Activity** log.

## Rebuild Commands
```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-18.0.1.1"
.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon
```

## Pending / Future Optional Enhancements
- [ ] On-device smoke testing on Pixel 4a, Pixel 7a, and Pixel 11 Pro (verify instant transfer + auto-delete + reboot persistence).
- [ ] Optional: Add a release signing keystore if you want a release-signed APK (`assembleRelease`) rather than debug-signed for personal sideloading.
- [ ] Optional: Add recursive subfolder watching if nested directories inside a source folder ever need monitoring.
