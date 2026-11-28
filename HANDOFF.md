# Handoff Snapshot - AutoFileMover

- **Status**: `ready-for-handoff`. Permanent signing and GitHub environment/secrets setup completed. Production workflow has not run.
- **Updated**: 2026-11-29.
- **Coordination**: No agent editing after this checkpoint; no pending processes.
- **Quota / Credits**: Unknown. Earlier record mentioned user-reported 17% allowance; not independently visible now.

## Goal, Approval & Constraints
User requested help setting up permanent release signing and GitHub Actions secrets after completing the README release build. User supplied `git@github.com:robertsky/AutoFileMover.git` as the destination. User explicitly prohibited pushing or publishing. Setup acceptance: verify existing key/APK match; configure `release` environment with only `v*` tag deployments; upload all four signing secrets privately; verify remote names and policies without running CI. These criteria passed. No push, tag creation, workflow dispatch, release, or additional commit performed.

## Git & Changed Files
- Project `D:/git/helper-andriod`, branch `master`, parent before this setup-record commit `c47ebd2d1c154b9cafa6706e515b8c9a825d3c1d`.
- `c47ebd2` committed release signing, tag workflow, ignore rules, README and records. API 36 is at `90fdb35`, applicationId at `ae22c9b`, D16 security at `fb5c21c`.
- `7151f07` removed repository plugins after user moved them to global storage. Do not restore repository copies.
- User requested a local commit only on 2026-11-29. This setup-record commit includes `HANDOFF.md` and `DECISIONS.md` only. No application code changed. Inspect its result with `git log -1 --oneline` and `git status --short`.
- No Git remote configured in this checkout. Use the user-confirmed repository above for GitHub operations; do not push without authorization.

## Completed Setup (D19)
- Permanent PKCS12 key already existed outside repository; local settings remain in gitignored `local.properties`, with environment overrides as documented in README.
- Key is 4096-bit RSA, certificate valid through 2054-04-15. Public SHA-256: `15c5555be005dead4585916a4f59e4f831825503ccb601db5b954129a640593c`.
- Existing GitHub CLI at `C:/Program Files/GitHub CLI/gh.exe` uses keyring authentication. It is not on this tool shell's PATH. Approved network execution verified account ADMIN access to the public `robertsky/AutoFileMover` repository.
- Created `release` environment with custom policies enabled, protected-branch mode disabled, and exactly one deployment rule: `v*`, type `tag`.
- Created four environment secrets: `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`.
- Secrets passed from existing local configuration to GitHub CLI via standard input; no values printed, passed in arguments, or saved to new files. No production credentials in records.
- Ignore-only helpers: `app/build/InspectReleaseSigning.java`, `app/build/UploadReleaseSecrets.java`. Environment/policy request JSON in `app/build` contains no secrets.

## Verification
### Passed for permanent setup
- Setup-record commit review: `git diff --check` passed; scope contains only the two documentation files. No build rerun for documentation-only changes.
- SDK 36 `apksigner.bat verify --print-certs app/build/outputs/apk/release/app-release.apk`: valid signature and public fingerprint above.
- JDK 18 source launcher `InspectReleaseSigning.java`: Java Properties parsing consistent with Gradle; key outside repository, private-key password valid, certificate current, and exact APK certificate match. No private data printed.
- `UploadReleaseSecrets.java`: four successful `gh secret set --repo robertsky/AutoFileMover --env release` operations, secret values supplied only on stdin.
- GitHub API GET of environment and deployment-branch-policies: confirmed custom tag-only `v*` policy. `gh secret list --repo robertsky/AutoFileMover --env release --json name,updatedAt`: confirmed exactly the four expected names.
- Read-only API checks: zero releases and zero workflow runs after setup. No push/dispatch commands were executed.

### Previous implementation checkpoint
- JDK18 `testDebugUnitTest assembleRelease --no-daemon`: successful, including lint/R8; cached unit results show 32 tests, seven suites, no failures/errors.
- Disposable-key signing/certificate and workflow failure/cleanup checks passed. Logs and scripts remain ignored under `app/build`; disposable test key removed.
- Prior Pixel 11 Pro smoke/reboot evidence is in earlier committed handoff history. Not rerun during signing setup.

### Not run / resolved access failure
- Initial restricted GitHub request failed on the local network proxy; approved network access confirmed existing keyring login valid. No re-authentication needed.
- GitHub-hosted signing/release workflow not run. Secrets cannot be read back; actual CI consumption remains untested. Key/password backup not independently verified.

## Next Concrete Action
User should securely back up the permanent keystore and passwords outside the repository. Await explicit authorization before any push, tag, workflow dispatch or publication. D18/D19 describe the completed setup; P2 recursive watching remains unapproved.

## Resume Prompt
> Read AGENTS.md, HANDOFF.md and DECISIONS.md, confirm Git, and continue from the verified permanent signing and GitHub release environment setup. Do not push or publish without explicit authorization.
