# Handoff Snapshot — AutoFileMover

- **Status**: `ready-for-handoff`
- **Updated**: 2026-11-29
- **Project**: `D:/git/helper-andriod`; branch `master` at `d50467f`
- **Coordination**: No active agent editing after this checkpoint (single-editor workspace note, not an enforced lock).
- **Quota / Credits**: Unknown (not exposed).

## Git & Workspace State
- **Modified (uncommitted — D20 security remediations)**:
  - `app/src/main/java/com/personal/autofilemover/data/TransferLedger.kt` (added `ruleId` and `sha256` to `LedgerEntry` + streaming `computeSha256` helpers)
  - `app/src/main/java/com/personal/autofilemover/engine/FileTransferEngine.kt` (records `rule.id` and destination `sha256` on move)
  - `app/src/main/java/com/personal/autofilemover/engine/RetentionCleaner.kt` (enforces `entry.ruleId == rule.id`, `FileMatcher.matches(...)`, and pinned-FD SHA-256 verification before deletion)
  - `app/src/main/java/com/personal/autofilemover/model/TransferRule.kt` (replaced exponential subset DFS in `wouldCreateCycle()` with polynomial per-extension reachability)
  - `.github/workflows/release.yml` (pinned expected cert SHA-256, v2/v3 scheme, package name, and non-debuggable assertion)
  - `gradle/wrapper/gradle-wrapper.properties` (pinned Gradle 8.11.1 `distributionSha256Sum`)
  - `app/proguard-rules.pro` (strip library `Log.v/d/i` in release builds)
  - `app/src/test/java/com/personal/autofilemover/engine/RetentionCleanerTest.kt` (3 new regression tests)
  - `app/src/test/java/com/personal/autofilemover/model/TransferRuleSecurityTest.kt` (1 new diamond-graph polynomial complexity test)
  - `DECISIONS.md` (added D20)
  - `HANDOFF.md` (this snapshot)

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
  - **Checkpoint covered**: `d50467f` + uncommitted D20 security remediations.

### Failed / Not Run
- **Failed**: None.
- **Not Run**:
  - On-device smoke test on Pixel 11 Pro (`192.168.50.230:43589` refused connection after the earlier reboot; needs the new Wireless Debugging port).
  - GitHub Actions release workflow execution (no Git remote configured yet, D20 uncommitted, and pushing/publishing tag `v1.0.0` requires explicit user authorization).

## Pending Processes & Next Concrete Action
- **Running processes**: None.
- **Next concrete action**: If approved by the user, build and smoke-test the updated release APK (`assembleRelease`) and commit the D20 remediations.

## Resume Prompt
> Read `AGENTS.md`, `HANDOFF.md`, and `DECISIONS.md`, confirm Git state, then build/verify the D20 security remediations (`assembleRelease` / `testDebugUnitTest`) and commit once approved.
