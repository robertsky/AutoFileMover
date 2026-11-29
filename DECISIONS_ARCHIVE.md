# Decisions Archive

Append-only verbatim archive of superseded, consolidated, and settled one-off decisions moved from `DECISIONS.md`.

> **Governance (per `AGENTS.md`)**: Read this file only when working on a related historical area or verifying prior rationale. Active rules, authorization boundaries, proposals, and open conflicts live in `DECISIONS.md`. Never reuse archived decision IDs.

---

## Archive Batch 1 (2026-11-29 — Compacted after v1.0.1 / `ef85450`)

Archived IDs: `D4`, `D5`, `D9`, `D10`, `D12`, `D13`, `D14`, `D15`, `D16`, `D20`.
Git reconciliation at archive time: `D14` committed at `138bb5e`; `D20` committed at `62b618d` (was marked `Implemented (Uncommitted)` in `DECISIONS.md`).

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
- **Status**: **Approved & Committed** (`138bb5e`; requested by user on 2026-11-28).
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

### D20. Post-Release-Signing Security Audit Remediations (Updates D13, D16, D18)
- **Status**: **Approved & Committed** (`62b618d`; approved by user on 2026-11-29; reconciled from `Implemented (Uncommitted)` at archive time).
- **Decision**:
  - **Rule-Scoped Ledger & SHA-256 File Identity (`TransferLedger.kt`, `FileTransferEngine.kt`, `RetentionCleaner.kt`)**: Persist `ruleId` and `sha256` content digest in `LedgerEntry`. In `RetentionCleaner`, require `entry.ruleId == rule.id`, `FileMatcher.matches(file.name, rule.extensions)`, and non-null `ruleId`/`sizeBytes`/`lastModifiedMillis`/`sha256` (untracking incomplete legacy entries while leaving other rules' entries untouched). Verify the SHA-256 content digest through the pinned `SecureDirectoryStream` (`newByteChannel(..., READ, NOFOLLOW_LINKS)`) before unlinking so same-size/preserved-`mtime` file substitutions are rejected.
  - **Polynomial-Time Cycle Detection (`TransferRule.kt`)**: Replace subset-carrying DFS in `wouldCreateCycle()` with per-extension directory reachability checks, bounding worst-case complexity to `O(K * (V + E))`.
  - **Pinned CI Release Verification & Wrapper Checksum (`.github/workflows/release.yml`, `gradle-wrapper.properties`, `app/proguard-rules.pro`)**: Assert the expected permanent signing certificate SHA-256 (`15c5555be005dead4585916a4f59e4f831825503ccb601db5b954129a640593c`), APK Signature Scheme v2/v3, package name `com.robertsky.autofilemover`, and absence of `application-debuggable` before publishing GitHub Releases; pin Gradle 8.11.1 `distributionSha256Sum`; strip `android.util.Log.v/d/i` in release ProGuard rules.
- **Rationale**: Prevents cross-rule premature deletion when multiple rules share a destination directory, prevents deletion of same-size/preserved-`mtime` substituted files, eliminates exponential cycle-check DoS, and hardens CI release verification and build integrity.
