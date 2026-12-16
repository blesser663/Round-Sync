# PROJECT STATE

Updated 2026-12-16 after work resumed from the controlled handoff.
Branch: `modernization/2026` (single remote development branch; never merge into `master`
without explicit approval; never force-push; do not create remote WIP branches)
Repository: `https://github.com/blesser663/Round-Sync.git`
Authoritative self-contained handoff: [`CODEX_HANDOFF.md`](CODEX_HANDOFF.md) (sections A–K).

## Current state after resumed work (on top of handoff `1961397e`)

- Remote `origin/modernization/2026` was at `cc7f4278` (code tree `bcb4c32d`; 18 code commits
  above `aa3a6b7a`, including SAF remediation integration and rollback/worker review fixes).
  Local `modernization/2026` now has code commit `f69fd3dc` directly above it, fixing local
  path-alias sync reconstruction. Tracked docs commit directly above `f69fd3dc` records this
  state without code changes; both are pushed together fast-forward-only if not yet remote.
- Hosted runs on `aa3a6b7a`: Android validation `49684929068` passed (instrumentation skipped,
  no KVM); Maestro `49684928995` failed only host task checks (`/sdcard/roundsync-task-file.txt`
  missing even though all five flows passed). Initial picker-root contract fix `4c684775`
  mapped `/UUID` to the alias root; hosted runs on `cc7f4278` below showed a second root cause
  remained.
- Hosted runs on `cc7f4278` (code tree `bcb4c32d`): Android validation `49698594120` **passed**
  (instrumentation skipped, no KVM); Maestro `49698594127` **failed** with all five flows
  passing but task host checks missing `/sdcard/roundsync-task-file.txt`. Root cause: the sync
  worker reconstructed `RemoteItem(mTask.remoteId, mTask.remoteType, "")`, losing the catalog
  `isPathAlias` flag that `TaskEditorViewModel` only persisted as `remoteType = LOCAL`;
  `RclonePaths.localRemotePathPrefix` then used the managed app external-files prefix, so the
  copy landed under a wrong nested path under `/storage/emulated/0`. Fixed in `f69fd3dc`:
  `resolveTaskRemoteItem` rehydrates `LOCAL` task remotes from the rclone catalog (retaining
  alias/path-alias flags) with stored-item fallback and no schema migration; added
  `TaskSyncRemoteResolutionTest` covering the flagless reconstruction path, `UUID:/` sync
  destination, non-local skip, managed local remote prefix, and missing-alias fallback.
- Local pre-push gate on `f69fd3dc` passed:
  - Six JVM test tasks fresh (`--rerun-tasks --no-build-cache`): 205/205 tasks executed,
    BUILD SUCCESSFUL 2m18s. App OSS and RS each **120 suites / 699 tests**; `core:data` 3/23,
    `core:process` 2/8, `feature:explorer` 3/18, `safdav` 4/295; all 0 failures/errors/skipped.
  - Root `detekt` + `ktlintChanged` (`KTLINT_BASE=1961397e`) fresh: 10/10 tasks executed,
    passed (19s).
  - Kover reports + app verify: app OSS/RS XML/HTML reports and both `:app:koverVerify*Debug`
    executed and passed (thresholds unchanged); module reports generated (feature/safdav
    report tasks UP-TO-DATE); 16 executed / 226 up-to-date (20s).
  - Android lint both debug flavors: executed fresh, **0 errors / 456 warnings** each. OSS/RS
    debug APKs rebuilt; androidTest Kotlin compiled, androidTest APK packaging UP-TO-DATE on
    unchanged test sources; app benchmark assembly succeeded; benchmark module OSS/RS
    assemblies UP-TO-DATE (60 executed / 580 up-to-date, 2m19s).
  - Fresh native `:rclone:buildAll --rerun-tasks`: 8/8 tasks executed, 36s. After clearing stale
    merged JNI intermediates and debug APK outputs, debug reassembly succeeded (9 executed /
    177 up-to-date, 22s) and strict `tools/verify_native.py ... --require-16k` exited 0 for OSS
    and RS; all four split ABIs and both universal APKs report minimum PT_LOAD alignment 16384.
- Hosted runs on `d13a1b14` (code tree `f69fd3dc`): Android validation `49704084526`
  **passed** (full scope; instrumentation skipped, no KVM); Maestro UI smoke `49704084363`
  **passed** — all five flows passed and task host checks verified
  `/sdcard/roundsync-task-file.txt` matched the fixture
  (`checks/task-output.txt` = `task source fixture`, `cmp` passed; `sync.log` recorded
  `RS E2E Copy Task Edited sync successful`). Dependency verification was not triggered
  because no dependency/build/Gradle/workflow path changed; last pass remains `49653745756`
  on `62017b12`.
- Integrated work since push: serve process ownership/request races (`e14f3b53`, `b9ab305d`);
  share/picker rotation/path + remote-config reveals (`a88577f9`); explorer shell bridge,
  preference observer/listener cleanup/search (`26f168fd`, `f05850a9`, `7b581db2`);
  config-import settlement cancellation replay (`8d42f371`); picker root path (`4c684775`);
  incomplete-rollback reporting on cancellation/root-level legacy refresh fixes and stronger
  tests (`cce547f2`, `14bacd7a`, `2b91c51b`, `a08d5b89`).
- SAF remediation remediated and independently re-reviewed twice; integrated by cherry-pick
  as `c8a1191a`, `7c94cf9c`, `718befe4`, `9210c6c7`, `bcb4c32d` (all under `safdav/`).
  Preserved `wave3/safdav-verify` (`c77ca9b9`) and its worktree remain untouched and
  unintegrated. Re-review approved `3e99c2ce` (integrated as `bcb4c32d`) after the P1
  owned-cleanup race, P2 fresh restore-location reporting, and P3 cases were fixed; residual
  advisory notes are cosmetic/coverage/pre-existing nested-parent cleanup.
- Final local pre-push gate on code tree `bcb4c32d` passed:
  - Six JVM test tasks: fresh with `--rerun-tasks --no-build-cache`, 205/205 tasks executed,
    BUILD SUCCESSFUL 2m22s. App OSS and RS each 119 suites / 695 tests; `core:data` 3/23,
    `core:process` 2/8, `feature:explorer` 3/18, `safdav` 4/295; all 0 failures/errors/skipped.
  - Root `detekt` + `ktlintChanged` (`KTLINT_BASE=1961397e`): fresh with `--rerun-tasks
    --no-build-cache`, 10/10 tasks executed, passed.
  - Kover reports + app verify: all module XML/HTML reports generated, both
    `:app:koverVerifyOssDebug` and `:app:koverVerifyRsDebug` executed/passed, thresholds
    unchanged.
  - Android lint both debug flavors: executed, 0 errors / 456 warnings each. Debug APKs,
    androidTest APKs, and app/benchmark benchmark assemblies succeeded (androidTest and benchmark
    module assemblies UP-TO-DATE on unchanged test/benchmark sources; OSS/RS debug APKs rebuilt).
  - Fresh native `:rclone:buildAll --rerun-tasks`: 8/8 tasks executed, 37s. After clearing stale
    merged JNI intermediates and debug APK outputs, debug reassembly succeeded (OSS package
    retried alone after a transient incremental-splitter failure) and strict
    `tools/verify_native.py ... --require-16k` exited 0 for OSS and RS; all four split ABIs and
    both universal APKs report minimum PT_LOAD alignment 16384.
- Not available locally: emulator/KVM/device tests, release signing keystore, 16 KB runtime
  image. Hosted confirmation of `f69fd3dc` requires the next push.

## Follow-up since `1961397e` (handoff context)

- `bb16c36f` restores space for toolbar titles on both layouts and separates the trigger
  heading from its editable description. Verify the task file and success log on the host
  even if the Maestro task flow itself passes.
- `998603ab` adds pre-commit cancellation checks, retains the import decision across
  dispatcher changes and reports preference failures without treating a committed restore
  as unsuccessful. Also includes translations for the import warning and task conflicts.
- `b1f47c98` keeps the draft and blocks retries if the task was deleted while being edited.
- Remote configuration validation now reveals missing inputs, including advanced credentials
  omitted from saved state, without clearing the search or hiding an input on its first edit.
- Source review, XML parsing, diff checks and isolated SQLite conditional-update checks ran.
  The new Android and JVM tests have not run locally in this workspace. Check GitHub Actions
  for the latest branch tip and run the full local gate before release. The earlier build and
  coverage figures below apply only to the specified earlier commits.
- The local-only SAF worktree remains separate. Resolve the findings in section E of
  `CODEX_HANDOFF.md` there before integration.

## 1. SHAs and repository state at handoff

- Main worktree: `/var/home/localhost/Documents/Round-Sync`, branch `modernization/2026`.
- Baseline `master`: `a58699ff`.
- Final validated code checkpoint: `4bdf9d26` (`Resolve integrated handoff review findings and
  detekt limits`), 20 commits above previously pushed `62017b12`.
- Final handoff documentation commit: the docs-only commit directly above `4bdf9d26` that adds
  `CODEX_HANDOFF.md` and reconciles `PROJECT_STATE.md`, `TODO.md`, `MODERNIZATION.md`,
  `docs/architecture-migration.md`, and `docs/testing.md`. Code is identical to `4bdf9d26`.
  The documentation commit was `1961397e`.
- Previously pushed remote checkpoint: `62017b12`
  (`Stabilize Maestro harness against emulator ANRs and driver port collisions`).
- Latest fully hosted-green checkpoint remains `469a8dc8` (code identical to docs commit
  `d2a06d08`): Android validation `49553192108` passed, Maestro UI smoke `49553191935` passed,
  dependency verification `49553071473` passed on `d2a06d08`.
- No commit has been merged to `master`; no remote WIP branch was created; no branch or
  worktree was deleted. The previous session stopped with no active agents or background writers.
- Handoff worktrees are clean at final handoff. Preserved branches and worktrees remain intact;
  see `CODEX_HANDOFF.md` section A for the complete path/ref inventory.

### 1a. Code commits above `62017b12` (oldest → newest)

`9d9635ae` Share destination Compose state/events · `c30fd71b` Share rotation
recovery/relative paths · `82429874` Shell explorer startup/config contract tests ·
`d586baf4` Drop stale import-error shell contract test · `f7fd5554` Picker state/restoration ·
`c2bc145a` Picker result path/restore argument contract · `9845c9d1` Protect task editor saves
from stale sync identity overwrites · `ba71fb74` Preserve task edit conflict reload state ·
`91e6eb92` Accessibility/adaptive layout · `6dd1be13` Accessibility/adaptive review findings ·
`40122a5c` Remote config credential re-entry · `2d62fc52` Remote config secret restoration/
validation state · `3270865e` Async edit config load and managed credential exemption ·
`1c0991d4` Async remote edit-target load · `3049aad7` Serialize reconnect config transactions ·
`05eabee9` Harden reconnect/alias config transactions · `767aa0d7` Cancellation-aware alias
config reads · `21f0d68b` Cancellation-aware config transactions · `c22b3075` Shell explorer
lock ordering/import cancellation review findings · `4bdf9d26` Integrated handoff review
findings and detekt limits.

Earlier history includes Wave 2 (`62ad43c0..9b566220`) and Wave 3 stability work
(`bc90b148..f7f5b3e2`, `b27b0e14`, `f0b8cb76`, `6f627c29`, `bf8809f5`, `2bdff16c`,
`62017b12`). Integrated workstreams map to commits in `CODEX_HANDOFF.md` section A.

## 2. Integrated workstreams (content on `modernization/2026`)

- Config/file coordinator serialization, cancellation-aware reconnect/alias transactions, and
  atomic import/rollback/cleanup semantics (`wave3/reconnect-config-v2`,
  `wave3/shell-explorer-p2`, plus `4bdf9d26` review fixes).
- Remote config secret re-entry model and asynchronous off-main cancellable edit-target loading
  with rotation retry (`wave3/remote-secrets-v2`, main `1c0991d4`, `4bdf9d26`).
- Sync identity CAS (seven identity fields), incremental bisync direction 6→5 reset on identity
  change, failed-save non-closing semantics, and persisted conflict/reload state
  (`wave3/sync-identity-cas`).
- Share destination Compose state/events and rotation/path fixes (`wave3/share-ui-v2`);
  remote folder picker state/restoration/result-path/nested `syncRemoteSection()` mapping
  (`wave3/picker-ui`).
- Accessibility/adaptive P2 fixes and localized `a11y_*` strings (`wave3/a11y-adaptive-v2`).
- Shell/startup/config coordinator extraction and contract tests (`wave3/shell-explorer-v2`,
  `wave3/shell-explorer-p2`, `phase3/shell-tests`).
- Settings consumer v2 backup compatibility, suppression/decrypt hardening, benchmark
  fixture/instrumentation hardening, native 16 KB `CGO_LDFLAGS`
  (`-Wl,-z,max-page-size=16384`), and Maestro harness stability (`hide_error_dialogs 1`,
  target-app crash/ANR checks, `--driver-host-port 7001`).
- Earlier Wave 2/3 correctness work listed in `MODERNIZATION.md` and `CODEX_HANDOFF.md`.

## 3. Unintegrated / preserved work

- **Preserved original SAF branch:** `wave3/safdav-verify` at `c77ca9b9`
  (`Harden SAF rollback verification and recovery reporting`, parent `8b4207dd`, base
  `f7f5b3e2`), clean worktree
  `/var/home/localhost/Documents/Round-Sync-worktrees/safdav-verify`. Still untouched and not
  pushed/integrated; its earlier branch-local validation (206 tests) is historical. Remediation
  was done on `wave4/safdav-remediation` in
  `/var/home/localhost/Documents/Round-Sync-worktrees/safdav-remediation-w4` (5 commits ending
  `3e99c2ce`), independently re-reviewed twice, and cherry-picked onto main as `c8a1191a`,
  `7c94cf9c`, `718befe4`, `9210c6c7`, `bcb4c32d`. Fresh safdav validation on final tree:
  295 tests, 0 failures/errors/skipped + lint passed. Residual advisory notes only: cosmetic
  duplicate unknown-state phrase, null/throw/auto-renamed copy test coverage note, and
  pre-existing nested missing-parent cleanup edge. Real provider/device validation still pending
  (no emulator/KVM).
- **Preserved compile-only experiments:** `agent6-recovered` (`6f72d24f`, recovered
  Maestro/instrumentation/benchmark work) and `agentF-perf-arch` (`241693cc`, benchmark
  determinism/plan). Do not integrate without device validation and review.
- All older `agent*`, `preserved/*`, `phase3/*`, `phase4/*`, and `wave2/*` refs/worktrees
  remain preserved locally. Several source branches are not ancestors of main because their
  content was cherry-picked with conflicts resolved on main; inspect main content/commit table
  before assuming work is missing. Do not delete branches/worktrees or reset main.

## 4. Validation evidence (code tree `4bdf9d26`)

Full local integrated gate (2026-12-16; `/tmp/opencode/gradle-task.sh` wrapper with JDK
17.0.20.1+1, Android SDK, Gradle lock; `KTLINT_BASE=62017b12`; log
`/tmp/opencode/final-validation.log`):

- Command covered all six JVM test tasks, root `detekt`, `ktlintChanged`, Kover XML/HTML reports
  plus both app flavor `koverVerify`, both debug APK/AndroidTest/benchmark assemblies, both
  Android lint variants, excluding `:rclone:buildAll`.
- **BUILD SUCCESSFUL in 6m 7s** — 742 actionable tasks: 319 executed, 136 from cache,
  287 up-to-date.
- App unit tests: `:app:testOssDebugUnitTest` and `:app:testRsDebugUnitTest` executed fresh —
  **108 suites / 616 tests each**, 0 failures, 0 errors, 0 skipped.
- Module tests: UP-TO-DATE on unchanged module sources (result files from earlier successful
  runs) — `:core:data` 3 suites/23 tests, `:core:process` 2/6, `:feature:explorer` 3/18,
  `:safdav` 4/126; all 0 failures/errors/skipped.
- `ktlintChanged` against `62017b12`: executed fresh, passed.
- Root `detekt`: tasks were UP-TO-DATE in the combined run; the post-`4bdf9d26` targeted run
  (`/tmp/opencode/targeted-fix-validation.log`, **BUILD SUCCESSFUL in 39s**, 128 tasks:
  7 executed/121 up-to-date) executed fresh and passed `:app:detekt` plus affected OSS test
  classes and `ktlintChanged`.
- Kover reports generated; `:app:koverVerifyOssDebug` and `:app:koverVerifyRsDebug` executed
  and passed (existing minValue 4 threshold, not lowered). Measured XML coverage
  instruction/line/branch: `:app` OSS and RS 23.54% / 29.03% / 25.77%; `:core:data`
  72.95/79.57/45.09; `:core:process` 97.98/98.82/65.38; `:feature:explorer`
  90.95/90.80/73.75; `:safdav` 55.97/56.35/46.90. Module reports are evidence only (no verify
  gates configured beyond app).
- Android lint both flavors: executed fresh, passed — **0 errors / 463 warnings** each
  (`app/build/reports/lint-results-ossDebug.txt` and `lint-results-rsDebug.txt`, identical).
- Assemblies: OSS/RS debug APK, OSS/RS androidTest, and `:app:assembleOssBenchmark`,
  `:benchmark:assembleOssBenchmark`, `:benchmark:assembleRsBenchmark` all succeeded.

Fresh native and strict 16 KB packaging verification (final tree):

- `:rclone:buildAll --rerun-tasks` (Go 1.24.13): **BUILD SUCCESSFUL in 41s**, 8 tasks executed;
  regenerated all four `app/lib/<abi>/librclone.so` at PT_LOAD alignment 16384.
- After deleting stale generated intermediates (`app/build/intermediates/merged_jni_libs`,
  `merged_native_libs`, `stripped_native_libs`) and old debug APK outputs, reassembling
  `:app:assembleOssDebug :app:assembleRsDebug` succeeded in 29s (186 tasks: 9
  executed/177 up-to-date). `:app:verifyOssNative` reported 16384 for all ABIs.
- `PYTHONDONTWRITEBYTECODE=1 python3 tools/verify_native.py
  app/build/outputs/apk/oss/debug --require-16k` and the same for `rs` both exited 0; every
  split ABI (`armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`) and both universal APKs report
  minimum PT_LOAD alignment **16384**.
- Operational note: after rebuilding native `.so` files, Gradle may reuse stale
  `merged_jni_libs`/`merged_native_libs`/`stripped_native_libs` intermediates and package old
  4096-aligned binaries. Remove those intermediates/APK outputs (or clean) before final strict
  packaging verification. Generated `.so`/APK/build artifacts are gitignored and never committed.

Not run / blocked:

- Local instrumentation/Maestro/device benchmarks: no AVD/KVM. Hosted Android validation skips
  instrumentation on the self-hosted runner because `/dev/kvm` is unavailable.
- 16 KB runtime startup (`NativeStartupTest.startsOn16kPages`): no 16 KB system image/device;
  packaging/ELF verification passed.
- Release/minified build validation: absent `app/.config/android/roundsync.keystore`; do not
  weaken signing or change identity.
- SAF branch has only its branch-local JVM/lint results above; no integrated or device proof.

## 5. Hosted CI

At pushed checkpoint `62017b12` (2026-12-15):

- Verify dependency chain `49653745756`: success.
- Android validation `49653745671`: success (self-hosted; instrumentation skipped, no KVM).
- Maestro UI smoke `49653745705`: **failure** — 4 validation steps failed (inspect artifact:
  `smoke` passed; `remotes` passed; `local-files` failed `"Select destination" is visible`;
  `tasks` flow passed but host file/sync-log check failed; `triggers` failed `Save Trigger`
  not found). Root causes and status are detailed in `CODEX_HANDOFF.md` section I:
  legacy toolbar title layout/visibility, duplicate `trigger_name` = `"Description"` section/
  field labels in `TriggerBasicsSection`, and old picker `initialPath` path bug (fixed on main
  by `c2bc145a`, not yet hosted-verified).
- Hosted CI for the final handoff docs commit is triggered by the push; retrieve exact run
  IDs/results with:
  `gh run list --branch modernization/2026 --limit 5 --json databaseId,name,headSha,status,conclusion,url`.
  Do not claim the final docs commit is hosted-green until those runs pass.

## 6. Open items recorded at handoff (see follow-up above)

Critical/blocking:

1. Verify the toolbar, trigger and task picker fixes in hosted Maestro and its host checks.
2. `wave3/safdav-verify` itself remains unintegrated; its remediation on
   `wave4/safdav-remediation` was independently re-reviewed and integrated in
   `c8a1191a..bcb4c32d` (see current state above). Real provider/device validation remains
   pending.
3. No device/emulator runtime validation (instrumentation, Maestro local, benchmarks, 16 KB
   runtime startup).
4. Release/minified builds blocked by absent keystore.

Advisories (detailed in `CODEX_HANDOFF.md` section D):

- `ConfigTransferCoordinator` cancellation window around return from a committed import;
  preference cleanup failure reports `preferencesCleanupFailed` without rollback.
- Reconnect holds the config transaction for interactive/OAuth lifetime; config-copy validation
  runs blocking process validation on IO under the lock; blocks must remain cancellation-
  cooperative.
- Remote-secret detection heuristic (key patterns + provider `isPassword`); hidden secret key
  with no visible option could block submission until provider behavior is reviewed on device.
- Task conflict generic `operation_failed` edge if row deleted/identity changed back between
  update and re-read; conflict strings default-English only.
- SharedPreferences compatibility mirror remains for unmigrated readers.
- Accessibility translations/tests cover locale keys and semantics; native-speaker/TalkBack/
  large-font device review pending; no Compose `ui-test-junit4` dependency added.
- Share restoration verified at ViewModel/saved-state level (no instrumented rotation test;
  pending-upload saved-state test absent); picker/remote-config rotation lacks device coverage.
- Android lint warnings (463 per flavor) remain; detekt boundary suppressions remain on large
  legacy classes/migrations with thresholds unchanged.
- Preserved `agent6-recovered`/`agentF-perf-arch` experiments unintegrated.

## 7. Recovery instructions

```bash
cd /var/home/localhost/Documents/Round-Sync
git status --short --branch
git log --oneline origin/modernization/2026 -25
cat CODEX_HANDOFF.md PROJECT_STATE.md TODO.md MODERNIZATION.md \
    docs/architecture-migration.md docs/testing.md
gh run list --branch modernization/2026 --limit 10
git worktree list
git branch -vv
# Validation wrapper (JDK/SDK/flock):
#   KTLINT_BASE=62017b12 /tmp/opencode/gradle-task.sh <tasks>
```

(If `/tmp/opencode/gradle-task.sh` is missing after restart, construct the equivalent wrapper
with `JAVA_HOME=$HOME/android-tools/jdk-17.0.20.1+1`, `ANDROID_HOME=$HOME/android-tools/sdk`,
and Go via `/tmp/opencode/go/bin` for native builds; serialize Gradle invocations.)

Key rules: preserve all local branches/commits/worktrees; never force-push; never merge to
`master` without explicit approval; never create remote WIP branches; never delete preserved
branches/worktrees; never commit credentials/generated artifacts; never weaken gates,
assertions, thresholds, or signing. Only fast-forward push validated commits to
`origin modernization/2026`. Reports/logs under `/tmp/opencode` are ephemeral; durable facts
are in tracked docs and git refs. Before resuming locally, review the remote changes and
fast-forward the clean development worktree without resetting any preserved local work.
