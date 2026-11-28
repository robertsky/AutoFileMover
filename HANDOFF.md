# Handoff Snapshot — AutoFileMover

- **Status**: `ready-for-handoff`
- **Updated**: 2026-11-29
- **Project**: `D:/git/helper-andriod`; branch `master` (pushing `v1.0.1` release with D21 `FLAG_SECURE` removal to `origin` `git@github.com:robertsky/AutoFileMover.git`)
- **Coordination**: No active agent editing after this checkpoint (single-editor workspace note, not an enforced lock).
- **Quota / Credits**: Unknown (not exposed).

## Git & Workspace State
- **Committed & pushed on `master`**:
  - `62b618d` — D20 security remediations (`TransferLedger`, `FileTransferEngine`, `RetentionCleaner`, `TransferRule`, `.github/workflows/release.yml`, `gradle-wrapper.properties`, `app/proguard-rules.pro`, regression tests, `DECISIONS.md`)
  - `23fce84` — CI fix invoking `$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager` on `ubuntu-24.04`
- **Modified (uncommitted)**: None after `v1.0.1` release commit.

## Goal & Constraints
- Remediate all 5 findings (AFM-2026-007 through AFM-2026-011) from the post-D18/D19 OWASP MASVS v2.1.0 security review and verify via JVM unit tests.
- Do not commit, push, publish, dispatch CI, or expose signing secrets without explicit user approval. Preserve D1–D20; P2 remains unapproved.

## Verification Evidence
### Passed (Current Working Tree)
- `$env:JAVA_HOME = 'C:\Program Files\Java\jdk-18.0.1.1'; .\gradlew.bat testDebugUnitTest --no-daemon --offline`: **36 / 36 passed** (0 failed, 0 errors, 0 skipped) across `RuleRepositoryTest` (9), `FileMatcherTest` (3), `FileTransferEngineTest` (5), `RetentionCleanerTest` (11), `SafPathResolverTest` (3), `TransferRuleSecurityTest` (4), `FolderWatcherManagerTest` (1).
- `$env:JAVA_HOME = 'C:\Program Files\Java\jdk-18.0.1.1'; $env:REQUIRE_RELEASE_SIGNING = 'true'; .\gradlew.bat assembleRelease assembleDebug --no-daemon --offline`: **BUILD SUCCESSFUL** (59s; includes `lintVitalRelease` & R8 shrinking):
  - `app/build/outputs/apk/release/app-release.apk` (2,219,359 bytes)
  - `app/build/outputs/apk/debug/app-debug.apk` (23,737,993 bytes)
- **Release APK verification (`apksigner` + `aapt dump badging`)**:
  - `Verified using v2 scheme (APK Signature Scheme v2): true`, 4096-bit RSA, SHA-256 `15c5555be005dead4585916a4f59e4f831825503ccb601db5b954129a640593c` (matches D19 & `release.yml`).
  - `package: name='com.robertsky.autofilemover' versionCode='1' versionName='1.0.0'`, `application-debuggable` absent.
- **GitHub Actions Release (`v1.0.0`)**:
  - Workflow run `46166120086` (`release.yml` on tag `v1.0.0` / commit `23fce84`) **passed** in 3m2s (tests, keystore decode, signed release build, pinned cert/package/non-debuggable verification, release publication, and temp keystore cleanup).
  - Published: `https://github.com/robertsky/AutoFileMover/releases/tag/v1.0.0` (`app-release.apk` 2,219,359 bytes, SHA-256 `c0e394f63dd3ad191afb9508acf2c660d61adc8624de0ccd88d0771c72172152`, + `SHA256SUMS.txt`).
- **On-device smoke test on Pixel 11 Pro (Android 17 / API 37)** via updated Wi-Fi ADB in `local.properties`:
  - Installed D20-hardened `app-debug.apk` in-place (`adb install -r`) preserving existing user `config.json` + `.mac` and encrypted `transfer_ledger.json` / `activity_log.json`.
  - Cold-launched `MainActivity` cleanly (`TotalTime: 448ms`, PID running, `FLAG_SECURE` active, zero `AndroidRuntime` crashes).
  - **Checkpoint covered**: `23fce84` (`v1.0.0`).

### Failed / Not Run
- **Failed**: Run `46165960674` failed on `sdkmanager: command not found` on `ubuntu-24.04` (fixed in `23fce84`, superseded by passing run `46166120086`).
- **Not Run**: Installing the signed `app-release.apk` on Pixel 11 Pro (held back intentionally because the phone currently has the debug build with saved user rules; switching requires a one-time uninstall).

## Pending Processes & Next Concrete Action
- **Running processes**: None.
- **Next concrete action**: Whenever ready to switch Pixel 11 Pro from debug to the signed `v1.0.0` release build, note your rules, uninstall `com.robertsky.autofilemover`, and install `app/build/outputs/apk/release/app-release.apk` (or download from GitHub Releases `v1.0.0`).

## Resume Prompt
> Read `AGENTS.md`, `HANDOFF.md`, and `DECISIONS.md`, confirm Git state, then build/verify the D20 security remediations (`assembleRelease` / `testDebugUnitTest`) and commit once approved.
