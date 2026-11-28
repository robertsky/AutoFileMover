# Handoff Document — AutoFileMover Android App

## Current Status
- **Phase**: Complete — Core app implemented, unit tests passing, debug APK built and ready to sideload
- **Last Updated**: 2026-11-28

## Build & Verification Results
- **Unit Tests (`./gradlew.bat testDebugUnitTest`)**: **10 / 10 passed** (0 failures, 0 errors, 0 skipped):
  - `FileMatcherTest` (3 tests): extension parsing, case-insensitivity/wildcard matching, hidden/temp file exclusion
  - `FileTransferEngineTest` (3 tests): moving matching files + ledger recording, collision renaming (`name (1).ext`), `transferExistingFiles` & `forceIncludeExisting` behavior
  - `RetentionCleanerTest` (2 tests): expired file deletion using ledger arrival time + unrelated file protection, disabled auto-delete behavior
  - `RuleRepositoryTest` (1 test): JSON persistence round-trip (`upsert`, `toggle`, `delete`, `monitoringEnabled`, `transferExistingFiles`, `createdAtMillis`)
  - `SafPathResolverTest` (1 test): SAF tree URI resolution for primary, home, and external volumes
- **Debug APK (`./gradlew.bat assembleDebug`)**: Built cleanly at `app/build/outputs/apk/debug/app-debug.apk` (~23.5 MB)

## Local Environment
- **Workspace**: `d:\git\helper-andriod`
- **JDK for builds**: `C:\Program Files\Java\jdk-18.0.1.1` (must be set as `JAVA_HOME` because `java` on PATH is JDK 11)
- **Android SDK**: `C:\Users\robertsky\AppData\Local\Android\Sdk` (`platforms/android-35`, `platform-tools/adb.exe`, `build-tools/34.0.0`, `35.0.1`, `36.0.0`)
- **Gradle Wrapper**: `gradlew.bat` (Gradle 8.9, AGP 8.7.3, Kotlin 2.0.21)

## Implemented Components
- `app/src/main/AndroidManifest.xml`: Permissions (`MANAGE_EXTERNAL_STORAGE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`), `FileWatcherService` (`specialUse`), `BootReceiver`.
- `model/TransferRule.kt`: `TransferRule`, `RetentionUnit` (Minutes/Hours/Days), `AppConfig`, `ActivityLogEntry`.
- `data/RuleRepository.kt`, `data/TransferLedger.kt`, `data/ActivityLogRepository.kt`: Atomic JSON storage in app internal storage (`filesDir`).
- `engine/FileMatcher.kt`, `engine/FileTransferEngine.kt`, `engine/RetentionCleaner.kt`, `engine/SafPathResolver.kt`: Pure JVM-testable transfer, matching, retention cleanup, and SAF path resolution logic.
- `service/FolderWatcherManager.kt`, `service/FileWatcherService.kt`: Kernel `FileObserver` (`CLOSE_WRITE | MOVED_TO`) + 60-second retention cleanup loop + persistent notification.
- `worker/MaintenanceWorker.kt`: 15-minute WorkManager safety-net scan & cleanup.
- `receiver/BootReceiver.kt`: Auto-restarts monitoring after device reboot or app update.
- `ui/MainActivity.kt`: Minimal Jetpack Compose Material 3 UI with permission prompts, monitoring switch, rule CRUD + folder picker + retention controls, manual Scan/Clean buttons, and recent activity log.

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
