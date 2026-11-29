# Decisions Log

Active architectural, technical, product, and workflow decisions for **AutoFileMover** (target ≤ 1,500 words).

> **Governance (per `AGENTS.md`)**: Respect confirmed user decisions. Keep **Approved / Confirmed** decisions separate from **Proposals**; flag conflicts rather than silently reversing a choice or treating a predecessor's note as new authorization. Never reuse IDs. Do not store secrets, credentials, or unnecessary personal data. Historical superseded/one-off entries live verbatim in `DECISIONS_ARCHIVE.md`.

**Next available IDs**: `D24` / `P3`.

---

## Consolidated Active Baselines

### File Transfer & Ledger-Only Retention Baseline (`D4, D5, D10, D12, D13, D16, D20`)
- **Status**: **Approved & Committed** (latest: `62b618d`).
- **Decision**:
  - Watch via `FileObserver.CLOSE_WRITE | MOVED_TO` (plus `DELETE_SELF | MOVE_SELF`), ignoring temp/hidden files (`.`, `.tmp`, `.part`, `.crdownload`, `.pending-*`).
  - Move via non-overwriting NIO `Files.move` with auto-renaming (`name (1).ext`) and bounded collision retries; copy fallback uses `CREATE_NEW` + `NOFOLLOW_LINKS` with `BasicFileAttributes` verification and destination rollback if source delete fails. Record ledger before deleting source; notify `MediaScannerConnection`.
  - Auto-delete retention (disabled by default per rule) runs via WorkManager (15m) + FGS timer (60s) and deletes **only** files tracked in `transfer_ledger.json` whose `ruleId`, extension match, `sizeBytes`, `lastModifiedMillis`, and `sha256` content digest all match through a pinned `SecureDirectoryStream` (`NOFOLLOW_LINKS`).
  - Fail closed on ledger corruption: set `isCorrupted = true`, preserve `.corrupt` backup, block overwrites, and pause all auto-deletion.

### Path Validation, Storage Security & CI Integrity Baseline (`D9, D12, D13, D16, D20`)
- **Status**: **Approved & Committed** (latest: `62b618d`; `FLAG_SECURE` from `D13` superseded by `D21`).
- **Decision**:
  - **Path & SAF confinement**: Restrict `SafPathResolver` to `content://com.android.externalstorage.documents/tree/` with strict RFC 3986 percent-decoding and volume validation (rejecting `emulated`, `self`). Enforce canonical external-storage roots, reject symlinks/ancestor symlinks (`hasSymlinkComponent`), block storage roots, `Android` (data/obb/media), `.android_secure`, cross-user `/storage/emulated/<otherUid>`, and app `dataDir` at save, load, watcher attach, and runtime.
  - **Cycles & concurrency**: Enforce polynomial-time cycle detection (`O(K * (V + E))`) on save/load; share `ioLock` between transfer and cleanup; bound watcher with `Channel(512)` + 16 workers; cap ledger at 10,000 entries and rule input lengths (`MAX_NAME_LENGTH = 128`, `MAX_EXTENSIONS = 100`, `MAX_EXTENSION_LENGTH = 32`).
  - **Encrypted local storage**: Encrypt `transfer_ledger.json` (10 MB cap) and `activity_log.json` (2 MB cap) with KeyStore AES-256-GCM (one-time sealed migration; plaintext rejected thereafter). Protect `config.json` and `config.json.bak` with mandatory non-backed-up KeyStore HMAC-SHA256 `.mac` sidecars (except during restore, which immediately disables rules and mints a fresh `.mac`).
  - **Release & CI hardening**: Enable minify/shrink and strip `Log.v/d/i` in release ProGuard; pin Gradle 8.11.1 `distributionSha256Sum`; verify permanent signing cert SHA-256, APK Sig v2/v3, `com.robertsky.autofilemover`, and non-debuggable flag in `.github/workflows/release.yml`.

---

## Active Standalone Decisions

### D1. Target SDKs & App Identity (Includes `D15`)
- **Status**: **Approved & Committed** (`90fdb35`, `ae22c9b`).
- **Decision**: `minSdk = 30`, `compileSdk = 36`, `targetSdk = 36` (AGP 8.9.1, Gradle 8.11.1, edge-to-edge UI, Pixel 4a/7a/11 Pro). `applicationId` is `com.robertsky.autofilemover` (keeping `namespace` and Kotlin packages at `com.personal.autofilemover`).

### D2. Storage Access: `MANAGE_EXTERNAL_STORAGE` + `FileObserver`
- **Status**: **Approved & Committed**.
- **Decision**: Use All Files Access with real filesystem paths and kernel `inotify` (`FileObserver`), paired with `ACTION_OPEN_DOCUMENT_TREE` path resolution and manual path entry (sideloaded personal app; avoids SAF polling).

### D3. Foreground Service Type: `specialUse`
- **Status**: **Approved & Committed**.
- **Decision**: Run `FileWatcherService` with `foregroundServiceType="specialUse"` (`FOREGROUND_SERVICE_SPECIAL_USE`) to avoid Android 15+ `dataSync` 6-hour/24h runtime timeouts.

### D6. Persistence & UI Stack
- **Status**: **Approved & Committed**.
- **Decision**: Kotlin + Jetpack Compose (Material 3) single-activity UI; lightweight `org.json` persistence in `context.filesDir` with atomic temp-file writes and JVM unit-testability (encryption/HMAC added per baseline).

### D7. CLI Build & Testing Strategy
- **Status**: **Approved & Committed**.
- **Decision**: Build and test without Android Studio using `gradlew.bat`, `JAVA_HOME` (JDK 18 locally; Temurin 17 in CI), `local.properties` `sdk.dir`, JUnit 4 unit tests (`testDebugUnitTest`), and sideloadable APKs.

### D8. Transferring Existing Files
- **Status**: **Approved & Committed** (`8a5b79b`).
- **Decision**: Per-rule `transferExistingFiles` toggle (default `false`) using `createdAtMillis` to skip pre-existing files unless enabled, plus on-demand **Move Existing** (per rule) and top-bar **Scan** actions.

### D11. Scoped Encrypted Rule Backup & Post-Restore Pause (Updated by `D13, D16`)
- **Status**: **Approved & Committed** (`92a8d46`, `8f28fb9`, `b5d3e93`, `fb5c21c`).
- **Decision**: Allowlist-only full backup of `config.json` only (excluding ledger, activity log, temp/backup/`.mac` files) with client-side encryption required on API 30 (`backup_rules.xml`) and API 31+ (`data_extraction_rules.xml`). `RuleBackupAgent.onRestoreFinished()` disables monitoring and all rules, mints a fresh local `.mac`, and sets `restore_pending.flag` so `MainActivity` prompts the user to verify/create missing folders before re-enabling.

### D21. Allow Screenshots in `MainActivity` (Supersedes `FLAG_SECURE` in `D13`)
- **Status**: **Approved & Committed** (`3f2a902`; shipped in `v1.0.1`).
- **Decision**: Do not set `WindowManager.LayoutParams.FLAG_SECURE` in `MainActivity.onCreate()` so the user can take screenshots of rules and activity logs.

---

## Authorization Boundaries & Deferrals

### D17. Global Plugin Location
- **Status**: **Approved & Committed** (`7151f07`, 2026-11-28).
- **Decision**: Do not restore repository copies under `.agents/plugins/`; the user moved plugins to the global plugins directory.

### D18. Release Signing & Tag-Triggered Release Workflow (Formerly `P1`)
- **Status**: **Approved & Committed** (`c47ebd2`, 2026-11-28).
- **Decision**: Read signing config from env vars first, then gitignored `local.properties`. Allow unsigned builds when all signing settings are absent; reject partial settings and require signing when `REQUIRE_RELEASE_SIGNING=true`. Release workflow triggers only on pushed `v*` tags in the GitHub `release` environment, running tests before key decoding and cleaning temporary keys with `always()`.
- **Authorization boundary**: Pushing code/tags and publishing releases remain prohibited unless explicitly requested by the user.

### D19. Permanent Signing Identity & GitHub Release Environment
- **Status**: **Configured & Verified** (`d50467f`, 2026-11-29).
- **Decision**: Reuse the user's permanent external 4096-bit RSA PKCS12 key (public cert SHA-256 `15c5555be005dead4585916a4f59e4f831825503ccb601db5b954129a640593c`, valid through 2054-04-15). Configured `robertsky/AutoFileMover` GitHub `release` environment (tag policy `v*`) with secrets `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD` via stdin without printing secret values.
- **Authorization & verification boundary**: GitHub workflow execution and CI signing remain untested until push/tag publication is authorized; user maintains independent key backup.

### D22. Defer F-Droid Submission
- **Status**: **Approved & Committed** (`e619fed`, 2026-11-29).
- **Decision**: Do not pursue F-Droid inclusion for now. Keep the `README.md` privacy and Android backup clarification; remaining F-Droid gaps are reference findings only.

### D23. Decisions Compaction & Archiving Policy
- **Status**: **Approved & Committed** (approved by user on 2026-11-29).
- **Decision**: Keep `DECISIONS.md` under ~1,500 words (active rules, boundaries, proposals, open conflicts). When it exceeds the budget, accumulates multi-step supersession chains, or after a release/milestone, propose moving superseded or settled one-off entries verbatim into `DECISIONS_ARCHIVE.md` and consolidating active chains in `DECISIONS.md`, reconciling stale statuses against Git. Require user confirmation before archiving; never reuse IDs or compact during an emergency handoff / uncommitted decision state.

---

## Proposals & Open Conflicts
- **P2 (Proposed — Not Approved)**: Add recursive subfolder watching for nested source directories. *Do not implement unless explicitly requested.*
- **Open Conflicts**: None currently recorded.

---

## Archive Index
| Archive File | Archived IDs | Date Range | Topics |
| :--- | :--- | :--- | :--- |
| `DECISIONS_ARCHIVE.md` | `D4, D5, D9, D10, D12–D16, D20` | 2026-11-28 – 2026-11-29 | Transfer/retention history, security audit passes (D9–D20), canonical handoff rename (D14), applicationId change (D15) |
