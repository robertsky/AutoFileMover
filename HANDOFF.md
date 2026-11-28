# Handoff Snapshot — AutoFileMover

- **Status**: `ready-for-handoff`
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
  - `DECISIONS.md` (added D15 for `applicationId` change)
- **Untracked**:
  - `LICENSE`
  - `README.md`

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
### Passed (Stale)
- `./gradlew.bat testDebugUnitTest --offline`: **26 / 26 passed** (0 failed, 0 errors, 0 skipped) across `FileMatcherTest` (3), `FileTransferEngineTest` (5), `RetentionCleanerTest` (6), `RuleRepositoryTest` (6), `SafPathResolverTest` (3), `TransferRuleSecurityTest` (3).
  - **Checkpoint covered**: commit `b5d3e93` (carried from prior handoff; **stale** due to subsequent Target SDK 36 working-tree edits).

### Failed
- None recorded.

### Not Run (Current Working Tree)
- `./gradlew.bat testDebugUnitTest --no-daemon` (unverified on current API 36 / AGP 8.9.1 / Gradle 8.11.1 working tree).
- `./gradlew.bat assembleDebug --no-daemon` (debug APK needs rebuild to include security + API 36 changes).
- On-device smoke tests on Pixel 4a / 7a / 11 Pro.

## Pending Processes & Incomplete / Unverified Items
- **Running processes**: None.
- **Unverified edits**: API 36 upgrade in `app/build.gradle.kts`, `build.gradle.kts`, `gradle/wrapper/gradle-wrapper.properties`, `MainActivity.kt`, and `BootReceiver.kt`.

## Next Concrete Action
Run unit tests and assemble the debug APK with JDK 18 (`JAVA_HOME` set to JDK 18), then update this file's Verification Evidence with the exact results:
```powershell
.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon
```
If deploying via USB after a passing build:
```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Resume Prompt
> Read `AGENTS.md`, `HANDOFF.md`, and `DECISIONS.md`, confirm Git state, then run `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon` with JDK 18 to verify the uncommitted Android 16 (API 36) upgrade and update `HANDOFF.md` with the results.
