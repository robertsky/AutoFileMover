# Handoff Snapshot — AutoFileMover

- **Status**: `complete`
- **Coordination**: No active agent editing after this checkpoint (single-editor workspace note, not an enforced lock).
- **Last Updated**: 2026-11-28
- **Quota / Credits**: unknown (not exposed)

## Git & Workspace State
- **Branch**: `master`
- **Last Verified Code Commit**: `b5d3e93` — *Harden local storage integrity, path boundaries, TOCTOU guards, backup rules, and UI security* (followed by the docs commit adding `AGENTS.md` and aligning `HANDOFF.md` / `DECISIONS.md`)
- **Modified (uncommitted)**:
  - `app/build.gradle.kts` (`compileSdk = 36`, `targetSdk = 36`, `applicationId = "com.robertsky.autofilemover"`)
  - `build.gradle.kts` (AGP `8.7.3` -> `8.9.1`)
  - `gradle/wrapper/gradle-wrapper.properties` (Gradle `8.9` -> `8.11.1`)
  - `app/src/main/java/com/personal/autofilemover/ui/MainActivity.kt` (added `enableEdgeToEdge()`)
  - `app/src/main/java/com/personal/autofilemover/receiver/BootReceiver.kt` (schedule `MaintenanceWorker` first; catch `ForegroundServiceStartNotAllowedException` and log error)
  - `app/src/main/java/com/personal/autofilemover/AutoFileMoverApp.kt` (enforce `requireIntegrityMac` via `hasExistingKey()`; call `sealLegacyMigration()`)
  - `app/src/main/java/com/personal/autofilemover/backup/RuleBackupAgent.kt` (explicit `requireIntegrityMac = false` during restore)
  - `app/src/main/java/com/personal/autofilemover/data/SecureStorageCodec.kt` (one-time legacy migration gated on KeyStore key absence + `sealLegacyMigration()`, `needsReencode()`, `KeyStoreHmacIntegrity.hasExistingKey()`)
  - `app/src/main/java/com/personal/autofilemover/data/RuleRepository.kt` (mandatory `.mac` verification, pre-write MAC computation, no swallowed MAC write errors)
  - `app/src/main/java/com/personal/autofilemover/data/TransferLedger.kt` & `ActivityLogRepository.kt` (immediate re-encode on legacy plaintext load)
  - `app/src/main/java/com/personal/autofilemover/engine/RetentionCleaner.kt` (pinned-FD `SecureDirectoryStream` attribute check before `deleteFile`)
  - `app/src/main/java/com/personal/autofilemover/service/FolderWatcherManager.kt` & `FileWatcherService.kt` (path boundary + ancestor symlink validation before `FileObserver`)
  - `app/src/test/java/com/personal/autofilemover/data/RuleRepositoryTest.kt` & `engine/RetentionCleanerTest.kt` (5 new security regression tests)
  - `DECISIONS.md` (added D15, D16)
- **Untracked**:
  - `LICENSE`
  - `README.md`
  - `app/src/test/java/com/personal/autofilemover/service/FolderWatcherManagerTest.kt`

## Goal
Verify and complete the Android 16 (API 36) target SDK upgrade for **AutoFileMover** (building on the committed OWASP MASVS v2.1.0 security baseline at `b5d3e93`) and produce a verified sideloadable debug APK.

## Acceptance Criteria
1. Unit test suite passes on the current working tree (`./gradlew.bat testDebugUnitTest --no-daemon`).
2. Debug APK builds cleanly on the current working tree (`./gradlew.bat assembleDebug --no-daemon` -> `app/build/outputs/apk/debug/app-debug.apk`).
3. On-device smoke testing on Pixel 4a, Pixel 7a, and/or Pixel 11 Pro confirms instant file transfer, ledger-tracked auto-deletion, and reboot persistence.

## User Constraints
- Personal sideloading only on non-rooted Pixel 4a / 7a / 11 Pro (`minSdk = 30`, `targetSdk = 36`).
- CLI builds without Android Studio: use `gradlew.bat` with JDK 18 set in `JAVA_HOME` (PATH default may be JDK 11) and Android SDK configured in `local.properties` (`sdk.dir`, typically `%LOCALAPPDATA%\Android\Sdk`).
- Preserve all uncommitted and untracked work; do not reset, clean, stash, commit, push, deploy, or publish without explicit user approval.

## Relevant Decisions
See `DECISIONS.md` (D1–D15), especially:
- **D1**: `minSdk = 30`, `compileSdk = 36`, `targetSdk = 36` (API 36 edits currently uncommitted in working tree).
- **D9–D13**: Path/symlink/TOCTOU hardening, KeyStore AES-256-GCM encrypted ledger/log, KeyStore HMAC-SHA256 config sidecars, encrypted backup rules, `FLAG_SECURE` (committed at `b5d3e93`).
- **D14**: Adopted `AGENTS.md` workflow and canonical `HANDOFF.md` / `DECISIONS.md` filenames.
- **D15**: Updated `applicationId` to `com.robertsky.autofilemover` (keeping `namespace` at `com.personal.autofilemover`).
- Proposals P1 (release signing keystore) and P2 (recursive subfolder watching) are **not approved**.

## Verification Evidence
### Passed (Current Working Tree)
- `$env:JAVA_HOME = 'C:\Program Files\Java\jdk-18.0.1.1'; .\gradlew.bat testDebugUnitTest --no-daemon --offline`: **32 / 32 passed** (0 failed, 0 errors, 0 skipped) across `RuleRepositoryTest` (9), `FileMatcherTest` (3), `FileTransferEngineTest` (5), `RetentionCleanerTest` (8), `SafPathResolverTest` (3), `TransferRuleSecurityTest` (3), `FolderWatcherManagerTest` (1).
- `$env:JAVA_HOME = 'C:\Program Files\Java\jdk-18.0.1.1'; .\gradlew.bat assembleDebug --no-daemon --offline`: **BUILD SUCCESSFUL** -> `app/build/outputs/apk/debug/app-debug.apk` (23,679,409 bytes, built 2026-11-28).
- **On-device smoke test on Pixel 11 Pro (Android 17 / API 37)** via Wi-Fi ADB (host/port stored in gitignored `local.properties` as `adb.wifi.host` / `adb.wifi.port`):
  - Installed `app-debug.apk` (`com.robertsky.autofilemover`), granted `MANAGE_EXTERNAL_STORAGE` & `POST_NOTIFICATIONS`, cold-launched `MainActivity` cleanly (no `AndroidRuntime` errors).
  - Verified `FileWatcherService` foreground service (`isForeground=true`, `types=0x40000000` / `specialUse`).
  - Verified instant `FileObserver` transfer of a `.pdf` file from `_afm_smoke_src` to `_afm_smoke_dst`.
  - Verified `transfer_ledger.json` and `activity_log.json` written with `AFM1` KeyStore AES-256-GCM header, `config.json.mac` / `config.json.bak.mac` (32-byte HMAC-SHA256) minted, and `FLAG_SECURE` active on `MainActivity`.
  - Verified ledger-tracked auto-deletion removed expired `instant_smoke.pdf` while preserving untracked `untracked_keep.pdf`; cleaned up temporary smoke folders and config afterward.
  - **User-verified**: Reboot persistence (`BOOT_COMPLETED`) confirmed on Pixel 11 Pro after device restart.
  - **Checkpoint covered**: current working tree on `master` (HEAD `138bb5e` + API 36 / D15 / D16 edits).

### Failed
- None recorded.

### Not Run (Current Working Tree)
- Optional secondary-device checks on Pixel 4a / Pixel 7a.

## Pending Processes & Incomplete / Unverified Items
- **Running processes**: None.
- **Unverified items**: None for current acceptance criteria (optional Pixel 4a / 7a sideload checks remain user-optional).

## Next Concrete Action
Review uncommitted changes (`git status` / `git diff`) and commit when ready (no commit/push performed without explicit user approval).
If deploying via USB after a passing build:
```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Resume Prompt
> Read `AGENTS.md`, `HANDOFF.md`, and `DECISIONS.md`, confirm Git state, then run `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon` with JDK 18 to verify the uncommitted Android 16 (API 36) upgrade and update `HANDOFF.md` with the results.
