# Decisions Log

This document records durable architectural, technical, product, and workflow decisions for the **AutoFileMover** Android app.

> **Governance (per `AGENTS.md`)**: Respect confirmed user decisions. Keep **Approved / Confirmed** decisions separate from **Proposals**; flag conflicts here rather than silently reversing a choice or treating a predecessor's note as new authorization. Do not store secrets, credentials, or unnecessary personal data.

## Status Legend
- **Approved & Committed**: Confirmed and committed in Git history.
- **Implemented (Uncommitted)**: Applied in the current working tree; pending verification and/or commit.
- **Partially Superseded**: Still foundational, with specific clauses updated by later decisions (linked inline).
- **Proposed**: Not yet approved by the user; do not implement without confirmation.

---

## Approved & Implemented Decisions

### D1. Target & Minimum SDK Versions
- **Status**: `minSdk = 30` **Approved & Committed**; API 36 upgrade **Approved & Committed** (`90fdb35`); prior verification recorded in `HANDOFF.md`.
- **Decision**: `minSdk = 30` (Android 11), `compileSdk = 36` (Android 16), `targetSdk = 36`.
- **Rationale**:
  - Target devices are Google Pixel 4a (final official OS: Android 13 / API 33), Pixel 7a, and Pixel 11 Pro (latest Android versions).
  - `minSdk = 30` covers all three devices while guaranteeing native availability of `MANAGE_EXTERNAL_STORAGE` (API 30+) and `FileObserver(File, Int)` (API 29+).
  - `compileSdk = 36` and `targetSdk = 36` align with Android 16 (API 36) requirements, using AGP 8.9.1, Gradle 8.11.1, explicit `enableEdgeToEdge()` in `MainActivity`, and graceful `ForegroundServiceStartNotAllowedException` handling in `BootReceiver`.

### D2. Storage Access Strategy: `MANAGE_EXTERNAL_STORAGE` + `FileObserver`
- **Status**: **Approved & Committed**.
- **Decision**: Use All Files Access (`MANAGE_EXTERNAL_STORAGE`) with real filesystem paths and Android's `FileObserver` (`inotify`), paired with a folder picker (`ACTION_OPEN_DOCUMENT_TREE`) that resolves tree URIs to filesystem paths (plus manual path editing).
- **Rationale**:
  - Storage Access Framework (`DocumentFile`) does not support kernel `inotify` (`FileObserver`), which would force polling and delay file transfers.
  - Because the app is sideloaded for personal use on non-rooted devices, it is not subject to Google Play Store `MANAGE_EXTERNAL_STORAGE` policy restrictions.
  - `FileObserver` provides near-instant detection when files finish writing (`CLOSE_WRITE`) or are renamed into the folder (`MOVED_TO`).

### D3. Foreground Service Type: `specialUse` instead of `dataSync`
- **Status**: **Approved & Committed**.
- **Decision**: Declare `FileWatcherService` with `android:foregroundServiceType="specialUse"` and `FOREGROUND_SERVICE_SPECIAL_USE`.
- **Rationale**:
  - Starting in Android 15 (`targetSdk = 35`), `dataSync` foreground services are subject to a 6-hour timeout per 24 hours.
  - `specialUse` has no 6-hour runtime timeout, which is required for a continuous personal folder-monitoring service on Pixel 7a and Pixel 11 Pro.

### D4. File Creation Trigger & Safe Transfer Semantics
- **Status**: **Partially Superseded** (transfer mechanics hardened in D9, D12, D13).
- **Decision**:
  - Listen for `FileObserver.CLOSE_WRITE` and `FileObserver.MOVED_TO` rather than `CREATE`.
  - Ignore temporary/hidden files (leading `.`, `.tmp`, `.part`, `.crdownload`, `.pending-*`).
  - Transfer via non-overwriting atomic move when possible, falling back to stream copy + verification + delete source (updated from `renameTo` to NIO `Files.move` / `CREATE_NEW` in D9/D12).
  - Auto-rename colliding destination filenames (`name (1).ext`, `name (2).ext`, etc.) instead of overwriting.
  - Notify `MediaScannerConnection` after moving or deleting files so system Gallery/Files apps stay updated.
- **Rationale**: `CREATE` fires when a file is newly opened (often 0 bytes and still being written). Waiting for `CLOSE_WRITE` or `MOVED_TO` avoids corrupting or truncating incoming downloads/camera files.

### D5. Destination Folder Auto-Deletion & Retention Tracking
- **Status**: **Partially Superseded** (updated by D10, D12, D13 — ledger-only deletion with strict metadata verification; `file.lastModified()` fallback for untracked files removed).
- **Decision**:
  - Each rule supports an optional auto-delete retention period (configurable in minutes, hours, or days via the UI; disabled by default until the user specifies a duration).
  - Track the arrival timestamp (plus `sizeBytes` and `lastModifiedMillis` per D12/D13) when each file is transferred into a destination folder in `transfer_ledger.json`.
  - Run cleanup sweeps both via WorkManager (every 15 minutes, surviving service restarts) and via a coroutine timer inside the active Foreground Service (every 60 seconds) so short retention periods also work promptly.
- **Rationale**: Preserves the file's original modification timestamp while accurately measuring how long the file has been sitting in the destination folder.

### D6. Persistence & UI Stack
- **Status**: **Approved & Committed** (storage encryption/integrity added in D13).
- **Decision**:
  - Kotlin + Jetpack Compose (Material 3) for a minimal, single-activity UI.
  - Lightweight JSON persistence in `context.filesDir` (`config.json`, `transfer_ledger.json`, `activity_log.json`) using standard `org.json` with atomic temp-file replacement.
- **Rationale**: Avoids KSP/KAPT/Room build complexity, keeps APK size small and builds fast, and makes all business logic straightforward to unit-test on the JVM without Android Studio or an emulator.

### D7. Build & Testing Strategy Without Android Studio
- **Status**: **Approved & Committed**.
- **Decision**:
  - Use Gradle Wrapper (`gradlew.bat`) with JDK 18 configured via `JAVA_HOME` (e.g., `C:\Program Files\Java\jdk-18.0.1.1`) and local Android SDK configured in `local.properties` (`sdk.dir`, typically `%LOCALAPPDATA%\Android\Sdk`).
  - Verify core logic with JUnit 4 unit tests (`./gradlew.bat testDebugUnitTest`) on real temporary directories.
  - Build a sideloadable debug APK (`./gradlew.bat assembleDebug`) that can be installed via `adb install` or copied directly to the Pixel phones.
- **Rationale**: Keeps builds reproducible from CLI without requiring Android Studio.

### D8. Transferring Existing Files in Target Folder
- **Status**: **Approved & Committed**.
- **Decision**:
  - Add a per-rule `transferExistingFiles` toggle (default `false`) and persist `createdAtMillis` on each `TransferRule`.
  - When `transferExistingFiles` is `false`, background safety-net scans only transfer files with `lastModified >= createdAtMillis` so pre-existing files in the source folder are not moved unexpectedly.
  - When `transferExistingFiles` is `true`, existing matching files are transferred immediately on save and during periodic/startup scans.
  - Provide an explicit **Move Existing** action button on each rule card (and a top-bar **Scan** button) so the user can transfer existing matching files on demand at any time.
- **Rationale**: Gives the user full control over whether a rule applies strictly to newly created files or also sweeps pre-existing files, both automatically and on demand.

### D9. Security Hardening: Path Validation, Symlink/TOCTOU Protection & Cycle Detection
- **Status**: **Approved & Committed** (further hardened by D12 and D13).
- **Decision**:
  - **SAF & Path Boundaries**: Restrict `SafPathResolver` to `content://com.android.externalstorage.documents/tree/`, replace `URLDecoder` with strict RFC 3986 percent-decoding (preserving `+` literally), validate volume names (`^[A-Za-z0-9_-]+$`), and reject `.` / `..` / `\` / null bytes. Enforce external storage root boundaries in `TransferRule.validate()` (and on load in `RuleRepository`), blocking storage roots (`/storage/emulated/0`), `Android/data`, `Android/obb`, traversal segments, and app-private storage.
  - **Cycle Prevention**: Reject rules that would create direct or transitive transfer loops for overlapping extensions (`TransferRule.wouldCreateCycle()`).
  - **Symlink & TOCTOU Hardening**: Reject symbolic links in `FileTransferEngine`, `RetentionCleaner`, and `FolderWatcherManager`; verify source files reside directly inside `rule.sourceDir`; replace `renameTo` with non-overwriting `Files.move` + bounded collision retries (`MAX_COLLISION_ATTEMPTS`, `MAX_RACE_RETRIES`); use `CREATE_NEW` + `NOFOLLOW_LINKS` for the copy fallback; record ledger entries before deleting the source file.
  - **Concurrency & Resource Limits**: Share a single `ioLock` between `FileTransferEngine` and `RetentionCleaner` in `AutoFileMoverApp` to prevent move-vs-delete races; deduplicate in-flight `FileObserver` events and cap concurrent transfers (`Semaphore(16)`) in `FolderWatcherManager`; cap `TransferLedger` at `10,000` entries with automatic pruning/eviction; enable `isMinifyEnabled = true` and `isShrinkResources = true` for release builds.
- **Rationale**: Because the app holds `MANAGE_EXTERNAL_STORAGE` and automates file moves and deletions, strict path confinement, symlink/TOCTOU defense, and bounded concurrency minimize the blast radius of misconfiguration or adversarial files in shared folders like `Download`.

### D10. Ledger-Only Retention Cleanup & Corruption Fail-Safe (Updates D5)
- **Status**: **Approved & Committed**.
- **Decision**:
  - Restrict `RetentionCleaner` to delete **only** files explicitly tracked in `transfer_ledger.json` (removing the fallback to `file.lastModified()` for untracked files).
  - If `transfer_ledger.json` fails to parse, mark the ledger corrupted (`isCorrupted = true`), preserve a `.corrupt` backup, and pause all auto-deletion instead of silently resetting to an empty map.
  - Isolate per-rule JSON parsing in `RuleRepository` and write a `config.json.bak` backup before overwriting.
- **Rationale**: Prevents accidental deletion of pre-existing user files in shared destination folders (such as `Documents`) and avoids immediate deletion of recently moved files if the ledger is ever corrupted.

### D11. Scoped Rule Backup & Safe Post-Restore Review
- **Status**: **Approved & Committed** (API 30 encryption parity added in D13).
- **Decision**:
  - Keep `android:allowBackup="true"` with `android:fullBackupOnly="true"` and allowlist-only XML rules (`data_extraction_rules.xml` for API 31+, `backup_rules.xml` for API 30) that back up **only** `config.json` (excluding `transfer_ledger.json`, `activity_log.json`, and temp/backup files).
  - Register `RuleBackupAgent` (`android:backupAgent=".backup.RuleBackupAgent"`). In `onRestoreFinished()`, disable `monitoringEnabled` and every restored rule (`RuleRepository.disableAllForRestore()`), and write a local-only `restore_pending.flag`.
  - In `MainActivity`, display a **Backup Restored — Rules Paused** banner when `restore_pending.flag` is present, check whether each rule's source and destination directories exist on the device (`TransferRule.checkMissingDirectories()`), highlight missing folders on `RuleCard`, and prompt the user via `MissingDirectoriesDialog` to either **Create Folder(s)** (safely validated via `createMissingDirectories()`) or **Update Rule** before enabling any rule with missing folders.
- **Rationale**: Preserves user convenience for migrating rules across devices without leaking personal file history into cloud backups or allowing restored rules to silently move/delete files on an unverified directory layout.

### D12. Second-Pass Security Audit Remedies (Updates D9–D11)
- **Status**: **Approved & Committed**.
- **Decision**:
  - **Strict Canonical & Volume Validation**: Remove the `|| isSameOrChild(normalizedRaw, rawRoot)` symlink bypass in `TransferRule.validateFolderPath()`, fail closed on canonicalization failure (`canonicalizePathOrNull()`), reject ancestor symlinks (`hasSymlinkComponent()`), block `/storage/self`, removable volume roots (`/storage/<volume>`), secondary-user roots (`/storage/emulated/<uid>`), and `Android/data` + `Android/obb` on removable volumes. Reject reserved SAF volume names (`emulated`, `self`) in `SafPathResolver`. Expand `forbiddenPaths` from `filesDir` to the full app `dataDir`.
  - **Runtime & Repository Defense-in-Depth**: Re-validate `allowedRoots`, `forbiddenPaths`, and ancestor symlinks at runtime in `FileTransferEngine` and `RetentionCleaner` (failing closed on canonicalization errors). Enforce both `validate()` and `wouldCreateCycle()` inside `RuleRepository.upsertRule()` and `loadInternal()`, with config size/count bounds and fallback to `config.json.bak` on primary corruption (without overwriting `.bak` with a corrupted file).
  - **TOCTOU & Ledger Integrity**: Store `sizeBytes` and `lastModifiedMillis` in `TransferLedger` (`LedgerEntry`, backward-compatible with legacy numeric entries) so `RetentionCleaner` skips and un-tracks files modified or replaced after transfer; prevent `TransferLedger` from overwriting `transfer_ledger.json` while `isCorrupted` is `true`. In `FileTransferEngine.moveFileSafely()`, verify `BasicFileAttributes` before and after copying, roll back the destination copy if `source.delete()` fails, and remove the duplicate ledger write.
  - **Bounded Watcher, Safe Service Stop & Encrypted Cloud Backup**: Replace unbounded per-event coroutine launching in `FolderWatcherManager` with a bounded `Channel(512)` + 16 fixed workers and handle `DELETE_SELF | MOVE_SELF`; switch `FileWatcherService.stop()` to `context.stopService(...)`; add `disableIfNoEncryptionCapabilities="true"` to `<cloud-backup>` in `data_extraction_rules.xml`.
- **Rationale**: Closes symlink/volume path-validation edge cases, prevents TOCTOU deletion of replaced files or infinite loop DoS from restored cyclic configs, bounds memory under burst file-creation loads, and ensures cloud backups of rule metadata require client-side encryption.

### D13. OWASP MASVS v2.1.0 Security Audit Remediations (Updates D9–D12)
- **Status**: **Approved & Committed** (`b5d3e93`).
- **Decision**:
  - **Local Storage Encryption & Integrity (`SecureStorageCodec.kt`)**: Encrypt and authenticate `transfer_ledger.json` and `activity_log.json` at rest using Android KeyStore AES-256-GCM (`KeyStoreAeadStorageCodec`, with one-time migration from legacy plaintext JSON and byte-size load caps: 10 MB ledger / 2 MB activity log). Protect `config.json` and `config.json.bak` locally with non-backed-up KeyStore HMAC-SHA256 `.mac` sidecars (`KeyStoreHmacIntegrity`) so local tampering is detected without breaking cross-device backup restore (where `RuleBackupAgent.onRestoreFinished()` re-saves and mints a fresh local `.mac`).
  - **Strict Ledger Metadata & TOCTOU Hardening**: Require non-null `sizeBytes` and `lastModifiedMillis` in `RetentionCleaner` before permitting auto-deletion (refusing legacy numeric-only entries). Re-verify parent-directory symlinks and `BasicFileAttributes` (`LinkOption.NOFOLLOW_LINKS`) immediately prior to deletion/move, preferring `SecureDirectoryStream.deleteFile(...)` when supported by the OS/filesystem.
  - **Expanded Protected Paths & Current-User Emulated Scoping**: Block `Android` (including `Android/data`, `Android/obb`, `Android/media`) and `.android_secure` on primary and removable volumes in `TransferRule.PROTECTED_SUBPATHS`. Derive primary storage root dynamically via `AutoFileMoverApp.resolveAllowedRoots()` and reject cross-user `/storage/emulated/<otherUid>/...` paths.
  - **API 30 Backup Encryption, UI Snapshot & Input Bounds**: Add `requireFlags="clientSideEncryption"` to `backup_rules.xml` for API 30 parity with `data_extraction_rules.xml`; enable `WindowManager.LayoutParams.FLAG_SECURE` in `MainActivity.onCreate()`; enforce `MAX_NAME_LENGTH = 128`, `MAX_EXTENSIONS = 100`, `MAX_EXTENSION_LENGTH = 32` in `TransferRule.validate()`; wrap `upsertRule` in `runCatching` in `MainActivity` so `MAX_RULES` or validation errors display cleanly in the dialog instead of crashing.
- **Rationale**: Addresses all 3 MEDIUM and 3 LOW findings from the OWASP MASVS v2.1.0 code review while maintaining JVM unit-testability (`PlaintextStorageCodec` default in tests) and cross-device config restore compatibility.

### D14. Shared Agent Instructions & Canonical Handoff Files
- **Status**: **Approved & Committed** (requested by user on 2026-11-28).
- **Decision**: Adopt `AGENTS.md` at the repository root and standardize the handoff and decision log filenames to `HANDOFF.md` (renamed from `handsoff.md`) and `DECISIONS.md` (renamed from `decisions.md`).
- **Rationale**: Ensures every agent session follows consistent resume, verification, recoverability, and handoff rules without relying on chat history.

### D15. Application ID Update
- **Status**: **Approved & Committed** (`ae22c9b`; requested by user on 2026-11-28).
- **Decision**: Change `applicationId` in `app/build.gradle.kts` from `com.personal.autofilemover` to `com.robertsky.autofilemover`, keeping `namespace` and Kotlin source packages at `com.personal.autofilemover`.
- **Rationale**: Uses the author's personal reverse-domain identifier for the installed Android app while avoiding unnecessary source-package churn. Note that Android treats the new `applicationId` as a separate app from any prior `com.personal.autofilemover` installation.

### D16. Follow-Up OWASP MASVS v2.1.0 Audit Remediations (Updates D13)
- **Status**: **Approved & Committed** (`fb5c21c`; approved by user on 2026-11-28).
- **Decision**:
  - **One-Time AEAD Migration & Plaintext Rejection (`SecureStorageCodec.kt`, `TransferLedger.kt`, `ActivityLogRepository.kt`, `AutoFileMoverApp.kt`)**: Gate legacy plaintext JSON decoding in `KeyStoreAeadStorageCodec` on KeyStore key absence (`!hasExistingKey()`), immediately re-encode legacy plaintext ledger/log files on load (`StorageCodec.needsReencode`), and seal the migration flag (`sealLegacyMigration()`) after startup so forged plaintext cannot bypass AES-256-GCM authentication.
  - **Mandatory Local HMAC Sidecar (`RuleRepository.kt`, `RuleBackupAgent.kt`, `AutoFileMoverApp.kt`)**: Require `config.json.mac` by default whenever `integrityMac != null` (gated on `KeyStoreHmacIntegrity.hasExistingKey()` at startup for seamless upgrade), compute HMAC before overwriting `config.json` without swallowing write errors, and permit missing `.mac` only during `RuleBackupAgent.onRestoreFinished()` (`requireIntegrityMac = false`), which immediately disables rules and mints a fresh local `.mac`.
  - **Pinned-FD `SecureDirectoryStream` Verification (`RetentionCleaner.kt`)**: Inside `deleteFileSafely()`, open `SecureDirectoryStream` first and verify `BasicFileAttributeView` (`LinkOption.NOFOLLOW_LINKS`) directly through the pinned directory FD before calling `dirStream.deleteFile(...)`.
  - **Watcher Path & Ancestor Symlink Validation (`FolderWatcherManager.kt`, `FileWatcherService.kt`)**: Pass `allowedRoots` and `forbiddenPaths` into `FolderWatcherManager` and validate each watched directory with `TransferRule.validateFolderPath(...)` and `hasSymlinkComponent(...)` before starting `FileObserver`.
- **Rationale**: Closes MAC-stripping and plaintext-downgrade bypasses in local storage, eliminates the residual TOCTOU window prior to `SecureDirectoryStream` deletion, and enforces path/symlink defense-in-depth before attaching `inotify` watchers.

### D17. Global Plugin Location
- **Status**: User-confirmed and committed as `7151f07` (2026-11-28).
- **Decision**: Remove the 529 tracked files under `.agents/plugins/` because the user moved them to the global plugins directory. Do not restore repository copies.
- **Scope**: This commit removes repository copies only; global location and contents were not independently inspected.

### D18. Release Signing and Tag Releases (Formerly P1)
- **Status**: Approved and implemented; user approved the implementation and documentation commit on 2026-11-28. Included in the release-signing delivery commit.
- **Decision**: Read release signing settings from environment variables first, with gitignored local.properties fallback. Allow unsigned contributor builds when all settings are absent; reject partial settings and require signing when REQUIRE_RELEASE_SIGNING=true (release CI).
- **Workflow**: Only pushed v* tags; release environment; pinned checkout/Java actions; tests before key decoding; signed and shrunk release; signature and tag/version verification; APK/checksum publication; temporary key removal with always(). No PR trigger or persisted checkout credential.
- **Rationale**: Keep a stable permanent identity for in-place sideload updates without storing key material in source control or publishing unsigned artifacts.
- **Authorization boundary**: Implementation and documentation were committed at `c47ebd2`. User subsequently approved permanent signing and GitHub environment/secret setup for `robertsky/AutoFileMover`, completed as recorded in D19. Pushing tags or code and publishing remain prohibited until requested.

### D19. Permanent Signing Identity and GitHub Release Environment
- **Status**: Configured and verified on 2026-11-28; user approved this setup-record commit on 2026-11-29. Pushing remains prohibited.
- **Decision**: Reuse the permanent 4096-bit RSA PKCS12 key created by the user outside this repository. Its public certificate SHA-256 is `15c5555be005dead4585916a4f59e4f831825503ccb601db5b954129a640593c`, valid through 2054-04-15. The configured key matches the locally built release APK and its private-key password was verified without displaying it.
- **Destination**: User specified `git@github.com:robertsky/AutoFileMover.git`. Created the GitHub `release` environment with custom deployment policies allowing only tags matching `v*`, and configured `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` as environment secrets.
- **Handling**: Existing local settings were read in memory and sent to GitHub CLI on standard input. No secret values were printed, added to command arguments, or written into new files. GitHub readback confirmed names and policy only; secret values cannot be read back.
- **Verification boundary**: APK signature, certificate match, key access, and remote configuration verified. GitHub workflow execution and production CI signing remain untested because no push, dispatch, or publication is authorized. User must keep a secure independent backup of the permanent key and passwords; backup not independently verified.

### D20. Post-Release-Signing Security Audit Remediations (Updates D13, D16, D18)
- **Status**: **Implemented (Uncommitted)** (approved by user on 2026-11-29).
- **Decision**:
  - **Rule-Scoped Ledger & SHA-256 File Identity (`TransferLedger.kt`, `FileTransferEngine.kt`, `RetentionCleaner.kt`)**: Persist `ruleId` and `sha256` content digest in `LedgerEntry`. In `RetentionCleaner`, require `entry.ruleId == rule.id`, `FileMatcher.matches(file.name, rule.extensions)`, and non-null `ruleId`/`sizeBytes`/`lastModifiedMillis`/`sha256` (untracking incomplete legacy entries while leaving other rules' entries untouched). Verify the SHA-256 content digest through the pinned `SecureDirectoryStream` (`newByteChannel(..., READ, NOFOLLOW_LINKS)`) before unlinking so same-size/preserved-`mtime` file substitutions are rejected.
  - **Polynomial-Time Cycle Detection (`TransferRule.kt`)**: Replace subset-carrying DFS in `wouldCreateCycle()` with per-extension directory reachability checks, bounding worst-case complexity to `O(K * (V + E))`.
  - **Pinned CI Release Verification & Wrapper Checksum (`.github/workflows/release.yml`, `gradle-wrapper.properties`, `app/proguard-rules.pro`)**: Assert the expected permanent signing certificate SHA-256 (`15c5555be005dead4585916a4f59e4f831825503ccb601db5b954129a640593c`), APK Signature Scheme v2/v3, package name `com.robertsky.autofilemover`, and absence of `application-debuggable` before publishing GitHub Releases; pin Gradle 8.11.1 `distributionSha256Sum`; strip `android.util.Log.v/d/i` in release ProGuard rules.
- **Rationale**: Prevents cross-rule premature deletion when multiple rules share a destination directory, prevents deletion of same-size/preserved-`mtime` substituted files, eliminates exponential cycle-check DoS, and hardens CI release verification and build integrity.

### D21. Allow Screenshots in `MainActivity` (Supersedes `FLAG_SECURE` in D13)
- **Status**: **Approved & Committed** (requested by user on 2026-11-29; shipped in `v1.0.1`).
- **Decision**: Remove `WindowManager.LayoutParams.FLAG_SECURE` from `MainActivity.onCreate()`.
- **Rationale**: User prefers to allow screenshots of rule configurations and activity logs (e.g., for recording rules or sharing bug reports) over blocking screen capture/Recents thumbnails.

---

### D22. Defer F-Droid Submission
- **Status**: User-confirmed on 2026-11-29; included in the documentation delivery.
- **Decision**: Do not pursue F-Droid inclusion for now. Keep the README privacy and Android backup clarification.
- **Rationale**: User explicitly deferred F-Droid after the assessment. Remaining inclusion checks are reference findings, not active tasks.

## Proposals & Open Conflicts
- **P2 (Proposed — Not Approved)**: Add recursive subfolder watching for nested source directories. *Do not implement unless explicitly requested.*
- **Open Conflicts**: None currently recorded.
