# Handoff Snapshot - AutoFileMover

- **Status**: `ready-for-handoff`; assessment and README clarification complete. User deferred F-Droid submission (D22, 2026-11-29); no active inclusion work.
- **Project**: `D:/git/helper-andriod`, `master`. App checkpoint `3f2a902` (v1.0.1); documentation delivery `e619fed` committed and pushed to `origin/master`. No other agent editing; no pending processes. Quota unknown.
- **Goal / acceptance**: Assess license/assets, dependencies, public source, build/signing, privacy and quality/history against https://f-droid.org/en/docs/Inclusion_Policy/; report gaps and verification limits. Completed as a qualified assessment, not F-Droid certification.
- **Scope**: User authorized committing and pushing the Markdown files on 2026-11-29. No product code changes or F-Droid submission. Preserve D1-D22 and unapproved P2 (recursive watching).

## Findings at 3f2a902
- **Overall**: Appears technically suitable; inclusion eligibility not established. Main gap: first visible commit `4f34ef7` is dated 2026-11-28. Three-month history absent. Policy exceptions need evidence of users, other maintained F-Droid apps, or event scope. Historical handoff documents author device testing only.
- **License/assets**: GPLv3 LICENSE; README grants GPLv3-or-later. XML launcher shapes/vectors; no bundled font/media binaries found. Third-party rights/original authorship not independently certified.
- **Dependencies**: Current release runtime graph resolves offline: AndroidX/Compose/WorkManager, Kotlin/coroutines, JetBrains annotations, Guava listenablefuture. Cached POMs declare Apache 2.0 (Guava inherits it from cached guava-parent 26.0-android, inspected). No proprietary SDK identified. Only tracked JAR is Gradle wrapper; no app JAR/AAR/SO/APK tracked. Google Maven/Maven Central plus plugin portal for plugins.
- **Privacy**: Source manifest lacks INTERNET. Targeted source search found no ads/analytics/proprietary SDK/updater/executable downloader. Android backup can export config.json through platform backup. README now distinguishes local file operations from platform backup, including folder paths, encryption, and excluded file/history/log data. Backup does not establish a required proprietary dependency. No obvious Anti-Features found; scanner review outstanding.
- **Build**: SDK 36/minSdk 30; unsigned release supported when all signing settings absent. CI uses Temurin 17. Local JDK 18 identifies Oracle Corporation; a compliant F-Droid build with a free JDK remains to be verified.
- **Identity/quality**: applicationId `com.robertsky.autofilemover`, versionCode 2/versionName 1.0.1; useful native utility. Maintenance commitment, unique-value comparison, ID collisions/domain ownership not independently verified.
- **Public source**: Git origin is GitHub robertsky/AutoFileMover. Anonymous access unverified: web fetch cache misses and REST connection refusal. These failures do not establish repository privacy.

## Verification
- **Passed**: Git branch/HEAD/status/history inspection and source/config/tracked-file review at current HEAD.
- **Passed**: `$env:JAVA_HOME = 'C:\Program Files\Java\jdk-18.0.1.1'; .\gradlew.bat :app:dependencies --configuration releaseRuntimeClasspath --no-daemon --offline` (15s, exit 0); graph at `app/build/fdroid-dependencies.txt` (ignored), reviewed with cached POM licenses. Dependencies resolved; compilation not tested.
- **Passed**: `git diff --check` after final handoff update.
- **Access failures, superseded**: First log redirect outside workspace denied; first Gradle attempt denied cache lock access. Workspace log plus approved broader cache access succeeded.
- **Not run**: Fresh build/tests/device test; F-Droid scanner/Linux build/reproducibility; external legal/asset provenance verification. Existing generated manifest is v1.0.0. Prior handoff's 36-test/build/device evidence covers `23fce84`, not HEAD.
- Read AGENTS.md, HANDOFF.md, DECISIONS.md. D20's uncommitted status in DECISIONS.md is stale: history records commit `62b618d`; left unchanged in this assessment.

## Changes / next action
- Follow-up request: "just fix the readme". Completed the privacy/backup clarification in README.md against both backup XML allowlists. No broader submission work requested.
- Delivered files: README.md, HANDOFF.md assessment notes, and DECISIONS.md (D22: user deferred F-Droid submission), committed in `e619fed`.
- Verification for README edit: reviewed `git diff -- README.md` against `backup_rules.xml` and `data_extraction_rules.xml`; `git diff --check` passed. Tests not run for this documentation-only change.
- Delivery verified: `git diff --cached --check` passed; `git commit -m "docs: clarify backup privacy and defer F-Droid submission"` created `e619fed`; `git push origin master` succeeded (`3f2a902..e619fed`). Initial Git write was denied; approved broader access succeeded. This receipt is saved in a follow-up documentation commit; if interrupted, inspect `git log -2`, `git status --short`, and `git ls-remote origin refs/heads/master` to verify its delivery.
- User is not pursuing F-Droid for now. Keep the README clarification; remaining F-Droid gaps are reference findings only.
- Resume prompt: Read AGENTS.md, HANDOFF.md and DECISIONS.md, confirm Git state and documentation delivery status.
