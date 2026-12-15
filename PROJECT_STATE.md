# PROJECT STATE

Updated: 2026-12-15 Wave 2 integrated checkpoint
Branch: `modernization/2026` — single remote development branch. Never merge into `master`
without explicit approval. Do not create remote WIP branches; never force-push.

## 1. SHAs / repository state

- Main worktree: `/var/home/localhost/Documents/Round-Sync` on `modernization/2026`.
- Baseline `master`: `a58699ff`.
- Wave 2 integrated code checkpoint: `9b566220`
  (`Avoid generic export catch and format changed Kotlin`), on top of 16 Wave 2 commits
  `62ad43c0..60dc66b3` above the previously pushed `469a8dc8`.
- Last hosted-verified checkpoint (previous): `469a8dc8` — Android validation `49553192108`
  **passed**; Maestro UI smoke `49553191935` **passed**; dependency verification
  `49553071473` **passed** on identical-code docs commit `d2a06d08`.
- `900c8bda` is NOT fully verified: Android validation/dependency passed, but Maestro
  `49545506732` failed on launcher ANR (fixed later).
- Wave 2 local checkpoint validation on `9b566220` (2026-12-15): all six JVM test tasks
  (`:app` OSS+RS, `:core:data`, `:core:process`, `:feature:explorer`, `:safdav`), `detekt`,
  `ktlintChanged` vs `469a8dc8`, and Kover reports + both app-flavor `koverVerify` passed
  (`BUILD SUCCESSFUL` 1m32s; log `/tmp/opencode/wave3/checkpoint-jvm-static-kover.log`).
  App OSS/RS unit tests executed 356 each; module tests up-to-date from earlier executed runs
  (`:safdav` 126 tests, core:data 15, core:process 5, feature:explorer 18; no failures).
  Actual Kover: `:app` OSS 17.14% instr / 20.43% line / 19.07% branch; RS 17.15/20.43/19.08;
  `:core:data` 74.75/79.94/46.60; `:core:process` 97.57/98.59/65.38;
  `:feature:explorer` 90.95/90.80/73.75; `:safdav` 55.97/56.35/46.90 (combined test tasks).
- Supervisors approved Wave 2 direction and requested follow-ups: InitialSyncCompletionStore
  commit durability, reconnect native writer coordination, preserve Agent 7 architecture report
  in `docs/architecture-migration.md` (integrated `60dc66b3`), suppression audit, coverage
  regeneration, and Phase 3 UI work with one coordinated owner for MainActivity/FileExplorer.
- Hosted CI for the new pushed checkpoint pending; run in progress/queued after push.
- `PROJECT_STATE.md`, `TODO.md`, `MODERNIZATION.md` are tracked documentation.
- Origin: `https://github.com/blesser663/Round-Sync.git`; `gh` authenticated as `blesser663`.

## 1a. Wave 2 integrated commits (above `469a8dc8`, oldest → newest)

- `62ad43c0` Docs correction (verified checkpoint distinction).
- `e2f42f05` Config backup export MIME `application/zip`.
- `9fc38945` MainActivity import/export failure recovery.
- `8ef2520a` Sync transition/DB conditional update/editor 5/6 display + failure recovery.
- `d506e0f9`, `6ce66cba` Remote config submission lifecycle, cancellation, interrupted marker
  and secret omission; `88e86ed9` gate/warning edge cases; `6b184e38` create/update/OAuth
  process mutations wrapped in `ConfigFileCoordinator.withTransaction`.
- `120ac594` Config validation classification, staged atomic decrypt/import, ZIP content
  detection, rollback and coordinator.
- `b25c8456`, `2306ba50` CI scope/E2E/instrumentation/Kover expansion and Maestro failure
  aggregation/backup-state isolation.
- `30c88a6c`, `1821fd5c` SAF staged overwrite/recovery, directory inventory/partial-write
  handling, nested URI translation, collection-target rejection (PUT 405, MOVE 409).
- `daed06e5`, `73ecc030` Benchmark determinism, directory-load benchmark, viewport-safe
  navigation/top-row verification, main-screen assertion, docs.
- `60dc66b3` Repository architecture migration plan (`docs/architecture-migration.md`).
- `9b566220` Avoid generic export catch in MainActivity (specific exception catches) and
  ktlint formatting of changed Kotlin; combined checkpoint gate passed.

## 2. Completed / integrated changes today (oldest → newest)

- `900c8bda` Stabilize SAF transfers, rcd monitoring and smoke validation:
  `PipeTransfer` cancellation fix, exact `RcloneFileSystem` sync flag order
  (`--checksum`, `--delete-excluded`, filters; bisync safety preserved), `RcdService`
  retry/interruption cleanup, `RcdJobMonitor` timeout/cancellation/status hardening,
  `RcdJobLock`, `Rclone.kt` formatting + accurate detekt baseline IDs, smoke waits.
- `f72e9f6b` Handle launcher ANR dialog through Maestro smoke flow (fixes hosted Maestro
  failure where `"Pixel Launcher isn't responding"` covered onboarding).
- `ab1a73c9` Fix sync, trigger, alias and database integrity issues (Agent 4b candidate
  `dc473c14` integration).
- `20d4cd75` Harden alias refresh, workers, triggers and database migration (Agent 4b review
  corrections: alias atomicity/rollback/pin preservation, absent-vs-read-failure handling,
  SyncWorker cancellation propagation, trigger rescheduling/cancellation races, stale-row
  direction transitions, work-policy overlap handling, dangling DB reference normalization,
  `SyncExecutionGate` lock cleanup, regression tests).
- `846c1e5d` Resolve detekt findings in worker, alias and config changes (extracted
  `AliasPreferences`, removed return/throw-count excess in `getConfigOrThrow`, justified
  suppressions at exception boundaries; no gate threshold changes).
- `3e6f12ef`, `0085f327` Agent 8 backup integrity (`agent8-candidate` `17ef8abf` plus review
  corrections): atomic staged config restore, rollback in `NonCancellable`, cancellation
  rethrown after rollback, explicit `rollbackFailed` reporting, DataStore legacy restore
  clearing keys absent from snapshot, full optional preference validation, export null-stream/
  exception propagation and temp ZIP staging, `configUpdate` now runs `config update`.
- `a1e4eaf0` Agent B safdav integrity: bounded/short-read and premature-EOF handling, stream
  ownership, zero/unknown length semantics, write/flush/close failure propagation, partial
  destination cleanup, copy/move/rename verification and API 23 fallback, WebDAV status
  mapping/501, deterministic failure-injection tests + fixtures.
- `a5e35bbd` Agent E CI/testing: hardened `validation-scope.sh` (only root `*.md` + `docs/**`,
  validated SHA/first-parent window, safe errors) with 16-case shell test; Kover applied to
  `core:data`, `core:process`, `feature:explorer`, `safdav`; CI Kover XML/HTML + both app
  flavor verify tasks; explicit emulator/instrumentation skip reporting; RS androidTest
  assembly. (Coverage percentages not yet measured.)
- `f4a18f93` Fix alias preference key references after detekt refactor.
- `11f3c65a` Agent A remote configuration correctness: single create/update command path,
  update preserves existing options (`config update`, no `--obscure` to avoid double-obscuring
  already-obscured edit values), internal metadata filtered, submission gate/duplicate guard,
  suspend setup/update/SAF helpers on IO with `runInterruptible` and cancellation process
  destruction, failure stays on form, OAuth create/update support, regression tests.
  Conflicts resolved by lead: `RcloneConfiguration.configUpdate` chooses Agent A's no-`--obscure`
  behavior; `RcloneCollaboratorsTest` and `RcloneConfigUpdateTest` assertions updated to match.
- `9b7b3fd0` Resolve integrated static-analysis and formatting findings: extracted
  `MainActivityImportError.kt`, `SettingsLegacyWriter.kt`, `AliasPreferences`, reduced return/
  throw counts and nested blocks, formatted changed Kotlin with ktlint 1.8.0, renamed
  `MainActivity.fileExplorerFragmentTag`. Local boundary suppressions added (thresholds
  unchanged): `@Suppress("TooGenericExceptionCaught")` on SyncWorker attempt boundary,
  rollback, and remote-config UI boundary; `InstanceOfCheckForException` on backup commit;
  `LongMethod` on migration 6→7; `LargeClass`/`LongMethod` on migration test class;
  `LargeClass` on MainActivity pending its planned UI split. Revisit/remove as P2 work.

## 3. Outstanding agents (all timebox complete / idle; no agent currently running)

All agents worked in isolated worktrees and did not push or touch `modernization/2026`.
Structured reports are in `/tmp/opencode/reports/` (ephemeral—summarized here):

| Agent | Status | Final branch / commits | Report |
| --- | --- | --- | --- |
| reviewer-arch | completed read-only review | none | `reviewer-arch.md` |
| reviewer-data | completed read-only review | none | `reviewer-data.md` |
| Agent 4b | completed; integrated `5b6c8edf` + `03283a8f` | `agent4b-rebased` (worktree `/tmp/opencode/agent4b-workers-data`); original ref `agent4b-candidate`=`dc473c14` | report missing on disk; summary from final message |
| Agent 8 | completed; integrated `a0ff487b` + `0dc7cea7` | `agent8-rebased` (`/tmp/opencode/agent8-backup-integrity`); original ref `agent8-candidate`=`17ef8abf` | `agent8.md` |
| Agent A | completed; integrated `5a99414a` | `agentA-remote-config` (`/tmp/opencode/agentA-remote-config`) | `agentA.md` |
| Agent B | completed; integrated `8643dd7e` | `agentB-safdav` (`/tmp/opencode/agentB-safdav`) | `agentB.md` |
| Agent E | completed; integrated `61c2a356` (smoke duplicate `7167a371` already superseded by main) | `agentE-ci-testing` (`/tmp/opencode/agentE-ci-testing`) | `agentE.md` |
| Agent 6 | completed recovery/selector fix; NOT integrated (device flows unverified) | branch `agent6-recovered`, commits `6f72d24f` on WIP parent `93a3419b`; worktree `.../7dfa73/agent6-testing-perf` | `agent6.md` |
| Agent F | completed P2 benchmark/plan; NOT integrated (unverified on integrated main) | branch `agentF-perf-arch`, commit `241693cc` (`/tmp/opencode/agentF-perf-arch`) | `agentF.md` |

No other agents are currently active. `/tmp` report copies are informational only; all valuable
commits are referenced by local branches in the main repository object database.

## 4. Unintegrated commits and persistent local branches

Preserved locally (do NOT delete branches/worktrees; never push WIP branches):
- `agent6-recovered` = `6f72d24f` (parent `93a3419b`, base `9f64e36d`): recovered Agent 6
  Maestro flows/fixtures/run.sh, instrumentation tests, `DirectoryBenchmark.kt`, benchmark
  tests. Recovered WIP compile checks: `:app:compileOssDebugAndroidTestKotlin` and
  `:benchmark:compileOssBenchmarkKotlin` passed on original recovery tree; corrected selectors
  committed; emulator/Maestro/instrumentation/benchmark execution NOT run. Review noted
  `DirectoryBenchmark` package/onboarding assumptions and coordinate-based Maestro taps must
  be fixed before enabling; extended flows depend on E2E log string. Do not integrate until
  device/emulator validation and CI wiring are verified.
- `agentF-perf-arch` = `241693cc` (base `9f64e36d`): deterministic benchmark fixtures,
  `ScrollingBenchmark`/`StartupBenchmark` changes, `docs/architecture-migration-plan.md`,
  `docs/benchmark.md`. Compile only: `:benchmark:compileOssBenchmarkKotlin` and
  `:benchmark:compileRsBenchmarkKotlin` passed (log `agentF-benchmark-compile.log`); no device
  measurements, no ktlint/detekt on integrated main. P2.
- `agent8-candidate` = `17ef8abf`, `agent4b-candidate` = `dc473c14`, `agent6-base` = `d7539769`
  preserved refs from earlier recovery (older bases).
- Additional preserved detached worktree commits were given durable local branches so no work
  exists only in `/tmp`/detached worktrees: `preserved/agent1-filepicker-a11y` (`a9119e20`),
  `preserved/agent10-rclone-tests` (`e188e0cb`), `preserved/agent2-remote-a11y` (`5eb8c913`),
  `preserved/agent3-settings-ui` (`74bdbd19`), `preserved/agent4-saf-rcd` (`14124e35`),
  `preserved/agent5-ci-fixes` (`0bb6318b`), `preserved/agent5-native-build-fix` (`d7491ff5`),
  `preserved/agent7-logs-dialogs` (`71c3922d`), `preserved/agent8-remote-dest` (`77a4278b`),
  `preserved/agent1-explorer` (`8f98cc92`), `preserved/agent2-remote-sharing` (`08b07d4b`),
  `preserved/agent3-settings-data` (`bea27589`), `preserved/agent4-core-bg` (`0111b09d`),
  `preserved/agent5-build-ci` (`3a904069`). These are older detached worktree heads not
  ancestors of `modernization/2026`; worktrees left intact. `ci/maestro-e2e` branch
  (`6378f379`, worktree `/var/home/localhost/Documents/Round-Sync-maestro`) is an ancestor of
  main; `agent-main-shell` (`6635a7af`) is also an ancestor of main.
- Duplicate commits still on local agent branches (integrated content): `agent4b-rebased`,
  `agent8-rebased`, `agentA-remote-config`, `agentB-safdav`, `agentE-ci-testing` (including
  `7167a371` duplicate smoke selector commit; main already has lead smoke changes + ANR guard).

## 5. Remaining uncommitted changes

- None at handoff after the final documentation commit (verify with `git status --short`).
- Agent worktrees should be clean; check before resuming.

## 6. Validation evidence

Environment wrapper: `/tmp/opencode/gradle-task.sh` sets
`JAVA_HOME=$HOME/android-tools/jdk-17.0.20.1+1`, `ANDROID_HOME=$HOME/android-tools/sdk` and
serializes Gradle with `flock /tmp/opencode/gradle-build.lock`. Go available via `/tmp/opencode/bin`.

- On stabilization commit `900c8bda` (local fresh):
  `KTLINT_BASE=origin/modernization/2026 /tmp/opencode/gradle-task.sh :app:testOssDebugUnitTest :app:testRsDebugUnitTest detekt ktlintChanged :app:lintOssDebug :app:lintRsDebug -x :rclone:buildAll`
  → **BUILD SUCCESSFUL** (2m 6s; log `lead-stabilization-validation-6.log`).
- Integrated checkpoint local validation:
  - On tree `11f3c65a` + `f4a18f93` (pre-static-analysis-refactor):
    `KTLINT_BASE=origin/modernization/2026 /tmp/opencode/gradle-task.sh :app:testOssDebugUnitTest :app:testRsDebugUnitTest :core:data:testDebugUnitTest :core:process:testDebugUnitTest :feature:explorer:testDebugUnitTest :safdav:testDebugUnitTest detekt ktlintChanged :app:lintOssDebug :app:lintRsDebug -x :rclone:buildAll`
    → **all six unit-test tasks passed** (app OSS, app RS, core:data, core:process,
    feature:explorer, safdav); **:app:detekt failed with 11 findings** in newly integrated code,
    so ktlintChanged/lint did not run in that invocation (log `lead-int-all-2.log`).
  - After static-analysis refactors on final tree `9b7b3fd0`:
    `KTLINT_BASE=origin/modernization/2026 /tmp/opencode/gradle-task.sh :app:compileOssDebugKotlin :app:compileRsDebugKotlin detekt ktlintChanged -x :rclone:buildAll`
    → compile OSS/RS Kotlin **passed**, root **detekt passed** (all modules, no findings),
    then after ktlint import-order format `KTLINT_BASE=origin/modernization/2026
    /tmp/opencode/gradle-task.sh ktlintChanged -x :rclone:buildAll` → **BUILD SUCCESSFUL**
    (logs `lead-int-final-gates-4.log`, `lead-int-ktlint-final.log`).
  - **NOT rerun after `9b7b3fd0` refactors**: unit tests, `:app:lintOssDebug`,
    `:app:lintRsDebug`, APK assemblies, Kover, native `:rclone:buildAll`. The refactors were
    intended behavior-preserving; hosted CI on pushed SHA will cover build/native/lint/tests.
- Pre-integration branch validation:
  - Agent 4b: targeted app/core-data tests passed except pre-existing flag-order failure fixed in
    main `900c8bda`; detekt findings resolved by lead in `846c1e5d`.
  - Agent 8: final pre-corrections targeted run 31 passed; final commit required main rerun
    (covered by integrated validation above); ktlint/detekt rerun in integrated validation above.
  - Agent A: `:app:compileOssDebugKotlin` succeeded; targeted remote-config tests 28/29 passed
    with only pre-existing flag-order failure on its older base.
  - Agent B: `:safdav:testDebugUnitTest --tests ...SafFileAccessTest` passed after fixture fix;
    full integrated `:safdav:testDebugUnitTest` covered above.
  - Agent E: `bash .github/scripts/tests/validation-scope-test.sh` 16/16 passed; `:core:data`
    and `:core:process` tests passed; module Kover tasks discovered.
  - Agent 6: `:app:compileOssDebugAndroidTestKotlin`, `:benchmark:compileOssBenchmarkKotlin`,
    `bash -n .maestro/run.sh` passed (on its branch).
  - Agent F: `:benchmark:compileOssBenchmarkKotlin :benchmark:compileRsBenchmarkKotlin` passed.
- Not run on final integrated SHA `9b7b3fd0`: unit tests rerun, lint both flavors, native
  `:rclone:buildAll`, APK assemblies, full module lint, Kover report/verify execution,
  instrumentation/emulator tests, Maestro flows, release build. Hosted CI starts after push.

## 7. Hosted CI (GitHub Actions)

- `c507b4ec`: Android validation `49533006522` passed; dependency chain `49533006414` passed;
  Maestro `49533006371` failed on obsolete remote-list selectors.
- `900c8bda`: Android validation `49545506712` **passed**; dependency chain `49545506703`
  **passed**; Maestro `49545506732` **failed** because `"Pixel Launcher isn't responding"` ANR
  dialog covered onboarding `Community` assert (artifact inspected; fix `f72e9f6b` on main).
- Final pushed integration SHA `469a8dc8`: Android validation `49553192108` **passed**;
  Maestro UI smoke `49553191935` **passed**; `d2a06d08` dependency chain `49553071473` **passed**.
  Superseded runs `49553071433`/`49553071448` were cancelled by workflow concurrency. Latest
  hosted baseline is green on `469a8dc8`.

## 8. Known failures / unresolved review findings / risks

- Release/minified build blocked: absent `app/.config/android/roundsync.keystore`; do not weaken
  signing or replace identity.
- Hosted Maestro after `f72e9f6b`: not yet confirmed green; verify latest run. If launcher ANR
  fix insufficient, inspect artifact `commands-*.json` hierarchy again/e2e flow.
- Agent A: OAuth create/update direct tests and duplicate-submit/cancellation tests still to be
  added; update no-`--obscure` decision should be verified against real pinned rclone binary
  (`config update` behavior with already-obscured values). `enableSaf` failure paths tested only
  indirectly.
- Agent 8: destination write failure to ContentResolver can still leave partial destination
  stream (exceptions propagate; internal ZIP staged atomically). Export/restore atomicity across
  process death only partially achievable with SAF.
- Agent B: nested PUT into missing parent inherits ancestor behavior but now fails/rolls back on
  verification mismatch; provider auto-rename overwrite surfaces explicit error; strict
  destination-length verification may fail safely when provider reports unknown size as 0.
- Agent 4b: full detekt resolved in main; `SyncExecutionGate` cleanup and alias refresh tests
  added; remeasure/review remaining cancellation/race edge cases on device.
- Static-analysis boundary suppressions in `9b7b3fd0` should be reviewed/removed where
  practical (especially `@Suppress("LargeClass")` on MainActivity until Compose shell split,
  and test/migration `LongMethod` suppressions). Detekt thresholds/models unchanged.
- Agent E: coverage percentages NOT measured; Kover applied to modules and CI wired but need a
  real run on integrated SHA; `validation-scope-test.sh` not yet wired into CI; RS connected
  instrumentation still only compiled, not executed; nightly artifact workflow still OSS-only.
- Agent 6 / F branches unintegrated and device validation pending (see section 4).
- Local emulator/device benchmarks and 16 KB page compatibility still unverified (no local
  emulator running).

## 9. Remaining blockers

- Keystore absent for release/minified validation.
- No device/emulator validation run in this timebox; hosted CI must confirm Maestro/emulator.
- Time-boxed EOD: native `buildAll`, APK assembly, coverage reports, full module lint not run on
  final integrated SHA locally; hosted Android validation workflow covers build/native/lint and
  emulator API 34 and will run from pushed SHA.

## 10. Wave 2 active agents (launched on base 469a8dc8)

All wave-2 worktrees are under `/tmp/opencode/wave2/<name>` and local branches `wave2/<name>`;
agents do not push. Reports go to `/tmp/opencode/wave2/reports/`.

| Agent | Assignment / owned area | Worktree | Session ID |
| --- | --- | --- | --- |
| 1 | Config/backup integrity (config/**, RcloneConfiguration, SettingsStore, tests) | `1-config` | `ses_d856f4340ffdtPRB5j92O5Nq2H` |
| 2 | SAF/WebDAV integrity (safdav/**) | `2-safdav` | `ses_d856f4340ffcAKROud4cvlj3h1` |
| 3 | Sync/DB consistency (SyncWorker, transitions, TaskDao/DB/repo, TaskEditor, RcloneFileSystem) | `3-sync` | `ses_d856f433effeC64YaiMCje5FOz` |
| 4 | Remote config/OAuth validation (RemoteConfig/**, DynamicRemoteConfigScreen, tests) | `4-remoteconfig` | `ses_d856f4337ffdN7LQk0bXxdJyHD` |
| 5 | CI/instrumentation/coverage/agent6-recovered recovery | `5-ci` | `ses_d856f4335ffdhydQq3Qmy20elA` |
| 6 | Performance/benchmarks/agentF-perf-arch recovery | `6-perf` | `ses_d856f4333ffeL5MiNrEG2HOW7C` |
| 7 | MainActivity/FileExplorer architecture analysis (read-only) | `7-architecture` | `ses_d856f4332ffeFFgJHyrLpfNKss` |
| 8 | Independent P0 quality review (read-only) | `8-review` | `ses_d856f4331ffeKaY8wEJthgFFyU` |

Lead owns integration in `/var/home/localhost/Documents/Round-Sync`, cross-module decisions,
combined validation, pushing to `modernization/2026`. Wave-2 goals map to the eight assignments
in the session resumption request; P0 fixes and integration take priority over P2 UI migration.

## 10a. Ordered plan

1. Integrate reviewed wave-2 P0 commits sequentially (1, 2, 3, 4) after Agent 8 review; run
   targeted tests each time and combined validation at checkpoints; push to `modernization/2026`.
2. Integrate Agent 5 CI/coverage/instrumentation and Agent 6 benchmark work where verified;
   record actual per-module coverage and never claim device measurements not executed.
3. Run full local validation on integrated checkpoint: all six JVM test tasks, detekt,
   ktlintChanged, lint both flavors, Kover XML/HTML + both app flavor verify, native
   `:rclone:buildAll` (verify fresh native binary executes at least once), both debug APK and
   androidTest assemblies; monitor hosted CI and resolve failures.
4. After P0 stable, continue P2 roadmap using Agent 7 analysis: MainActivity Compose Material 3
   shell, FileExplorer immutable UI state + Compose, sequential commits with regression tests;
   parallel disjoint share/onboarding/picker/accessibility/consumer work as safe.
5. Complete remaining dependency/toolchain/cleanup/detekt-baseline reduction, native 16 KB
   compatibility review, final independent audit and release-prep documentation.

## 11. Recovery instructions for a fresh session

```bash
cd /var/home/localhost/Documents/Round-Sync
git status --short --branch
git log --oneline origin/modernization/2026 -12
cat PROJECT_STATE.md TODO.md MODERNIZATION.md
gh run list --branch modernization/2026 --limit 10
# Gradle wrapper env + lock:
#   /tmp/opencode/gradle-task.sh <tasks>
# Inspect preserved branches (do not reset/delete):
git branch -vv
git log --oneline -3 agent6-recovered agentF-perf-arch agent4b-rebased agent8-rebased \
  agentA-remote-config agentB-safdav agentE-ci-testing
# Worktrees: /tmp/opencode/agent4b-workers-data, /tmp/opencode/agent8-backup-integrity,
# /tmp/opencode/agentA-remote-config, /tmp/opencode/agentB-safdav,
# /tmp/opencode/agentE-ci-testing, /tmp/opencode/agentF-perf-arch,
# wave2 worktrees under /tmp/opencode/wave2/{1-config,...,8-review},
# and opencode worktree .../7dfa73/agent6-testing-perf
```

Key recovery notes:
- Preserve all listed local branches/commits; never force-push, never merge to `master` without
  explicit approval, never weaken tests/detekt/ktlint/lint/coverage/signing.
- Reconstruct current worktree state only from committed `modernization/2026`; any uncommitted
  changes would be listed in section 5 (expected none).
- If a branch/worktree in `/tmp` is missing after restart, commits are still in the main repo's
  object db under the local branch names; recreate worktree with
  `git worktree add <new-path> <branch>`.
- Reports/logs under `/tmp/opencode` are not durable; all decisions/evidence are summarized here
  and in `TODO.md`/`MODERNIZATION.md`.
