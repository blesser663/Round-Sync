# PROJECT STATE

Updated 2026-12-17 after the overnight audit-remediation and modernization session.
Branch: `modernization/2026` (single remote development branch; never merge into `master`
without explicit approval; never force-push; do not create remote WIP branches).
Repository: `https://github.com/blesser663/Round-Sync.git`
Authoritative handoff: [`CODEX_HANDOFF.md`](CODEX_HANDOFF.md), with architecture plan in
`docs/architecture-migration.md`, prioritized work in `TODO.md`, validation instructions in
`docs/testing.md`, and session evidence in `OVERNIGHT_REPORT.md`.

## Current state

- Published baseline at recovery: `origin modernization/2026` = `4e089f05` (hosted Maestro
  `49927629566` passed all five flows; Android validation `49927629725` failed only
  `RemoteListDialogsTest` dispatcher isolation, fixed in `94ed3dd6`).
- Integrated overnight code tree: `d31e6396` (`Merge picker and share Compose host cleanup`).
  The documentation reconciliation commit follows it and changes Markdown only.
- The branch is ahead of `4e089f05` with all audit remediations and modernization work below.
  It has not been merged to `master`, force-pushed, or pushed to any WIP remote branch.
- Preserved contracts: app/application identity, signing identity, provider authorities,
  SQLite data/upgrade compatibility, backup compatibility, minSdk 23, compile/targetSdk 34,
  OSS/RS flavors, four ABIs plus universal APK, rclone 1.71.0, and native bundled execution.
  No dependency, Gradle wrapper, `rclone/` build, SDK/ABI, flavor, app identity, or signing
  changes were made since `4e089f05`. The overnight A1 remediation raises Room schema 7→8
  (`MIGRATION_7_8` adds `task_remote_root_mode`, schema `8.json` committed) and extends
  backup export/import plus snapshot handling for explicit root modes and configuration-
  generation consistency while preserving legacy compatibility; older strict backup decoders
  cannot read the new explicit root-mode fields (documented advisory).
  `RoomDatabaseMigrationTest` (10 tests in `:core:data:testDebugUnitTest`) passes.

## Integrated overnight workstreams

### Audit remediations (A1–A6, B1–B4, C1–C5, D1–D2)

- **A1** SFTP root/home ambiguity: `de93f12d` + hash residual `e0404126` (includes
  `11210f7f`/`b5d450cf` schema work); explicit `rootMode`/`startAtRoot` through
  FS/Rclone/Explorer/Picker/Share, legacy queued targets and backup compatibility, structured
  sync catch, `calculateHash` root-mode/directory fix; Room schema 8 with `MIGRATION_7_8`
  adding `task_remote_root_mode`; independent review approved no P0/P1. Advisory: older strict
  backup decoders cannot read the new explicit root-mode fields.
- **A2/A3/A4/B1–B4/C1**: independently verified read-only on current main with tests
  (`TaskEditorReviewFindingsTest`, `Agent3TaskEditorViewModelTest`,
  `TaskFilterFollowupIntegrityTest`, `SharedUploadStagingTest`, `SyncFollowupRuntimeTest`,
  `SyncWorkerPostSyncTest`, `TriggerSchedulingTest`, `TriggerServiceSchedulingTest`,
  `TriggerWorkerTest`, `AndroidRemoteListStoreDeleteTest`, `RemoteListViewModelTest`,
  `RemoteListDialogsTest`, plus runtime guards `63f2d6b4`, `e79f83f9`, `2b0cdb29`); P3 notes in
  `OVERNIGHT_REPORT.md`.
- **A5** restore/config generation: `c6861f9f` (generation gate/snapshot, durable
  crash-consistent marker recovery, fail-closed rollback, process quiesce, startup trigger
  reconciliation) and A5-P2 `6e12e726` (durable reconciliation retry, ephemeral generation
  binding, import cancellation), reviewed approved no P0–P2. Spawn-outside-gate fix in
  `d58562ef`/`6593d091` keeps generation validation and `ProcessOwnership.Lease.beginSpawn()`
  inside `ConfigurationGenerationGate.withLock` while launching rclone outside the gate in
  `EphemeralWorker` and `SyncWorker`; reviewer approved no P1/P2.
- **A6** unavailable managed storage: `6369a496`/`1f503aa0` + A1 structured catch; fail-closed
  VCP/FilePicker/rclone FS with recoverable errors and aliases preserved; independently
  verified.
- **C2** streaming stderr/force-kill: `10793d24`; bounded drain, lossless spool with post-exit
  retention, graceful destroy honoring ProcessWatcher grace/injected killer, direct bounded
  escalation, real SIGKILL/fallback, PID liveness guards, spool release/compaction safety;
  review approved no P0/P1.
- **C3** process ownership recovery: `51580d1f`, `d904034b`, `e3b2293b`, `b7f89956`; reviewed
  approved; `ProcessOwnershipTest`/`SyncWorkerProcessOwnershipTest`.
- **C4** SAF provider hardening: `6180fba5` (includes `0bb80009`); orphan reconciliation, rcd
  generation-bound reservations, stop retry, TTL read reconciliation, token pruning; 186
  targeted tests at integration; re-review approved no P0/P1.
- **C5** picker/sharing async remediation: `716d4295`, `08e83f24`, `126709f4`, `4ccb243a`;
  async catalog/preflight/listing with failure-aware generations and loading/retry UI;
  review approved.
- **D1/D2** reliability harness and WebDAV campaign: `fb33856f`, `c234610a`; host 12+4
  scenarios, 10k, long lock, negative control, 16-combo equal-size matrix; review approved no
  P0/P1; 35 Python tests pass fresh on final tree.

### Modernization

- Compose Material 3 shell/drawer/top bar + `ExplorerChrome` bridge (`074b2d8a`..`3ecbee2b`,
  published baseline `4e089f05`), hidden legacy compatibility chrome preserving test/Maestro
  semantics.
- M-explorer `ec7c4a3b` merged `94f00f7d` (reviewed approved no P0–P2): Compose explorer
  list/rows, per-row anchored `DropdownMenu`, app-context thumbnail cleanup, full filename
  semantics, hoisted scroll retention, `FileItem` equality/hash contract, deterministic
  lifecycle tests, off-main sorting/filtering retained.
- M-theme `3267185e` merged `89196124` (approved no branch P0/P1): shared `RoundSyncHostTheme`
  across 28 hosts, dynamic color disabled, in-app dark setting, contrast fixes, heading/
  disabled semantics + tests. Follow-up `5fd56275`: onboarding `applyTheme`, receiver semantics
  modifier composition, `ExplorerState.syncTarget` single-exit cleanup.
- M-polish (`533b2bc5`, `04c05e6f`, `885f39f5`), M-onboarding (`72e26024`, `e9126a40`,
  `beb794f1`), M-hosts (`23fb18ec`, `4cae189b`, `ac25927c`, `f1700277`): log loading/empty/
  error/retry, settings/filter/list polish, onboarding Compose wizard/restoration fixes,
  Settings/Task/Trigger Compose Material 3 hosts, IME insets.
- Detekt cleanup: `73d66b38`, `d58562ef` merged `6593d091` (all weighted `:app:detekt`
  findings resolved); `b42c5afe` merged `ea94b01c` (all `:core:data:detekt` findings
  resolved). No detekt config/threshold changes and no new baseline entries were added; the
  only baseline change since `4e089f05` is pruning 11 obsolete entries for deleted onboarding
  files in `72e26024`. Edits are narrow behavior-preserving refactors/suppressions only.
- Picker/share Compose host cleanup: `336a6a35` merged `d31e6396` — shared Compose
  `RoundSyncBreadcrumbRow` with heading/selected/current-location/click semantics, Material 3
  pull-to-refresh, obsolete `fragment_remote_folder_picker_list.xml` removal, legacy
  `BreadcrumbView`/`SwipeRefreshLayout` host wiring removed from picker/share/task hosts;
  targeted validation 17 suites / 120 tests passed with detekt/ktlint clean.

## Validation evidence (final integrated code tree `d31e6396`)

### Fresh local results

- Six JVM test tasks with `--rerun-tasks -x :rclone:buildAll`: **BUILD SUCCESSFUL in 4m38s**,
  205/205 actionable tasks executed:
  - `:app:testOssDebugUnitTest`: 196 suites / **1505 tests**, 0 failures, 0 errors, 0 skipped.
  - `:app:testRsDebugUnitTest`: 196 suites / **1505 tests**, 0 failures, 0 errors, 0 skipped.
  - `:core:data:testDebugUnitTest`: 8 suites / **49 tests**, 0 failures/errors/skipped.
  - `:core:process:testDebugUnitTest`: 5 suites / **71 tests**, 0 failures/errors/skipped.
  - `:feature:explorer:testDebugUnitTest`: 4 suites / **32 tests**, 0 failures/errors/skipped.
  - `:safdav:testDebugUnitTest`: 4 suites / **295 tests**, 0 failures/errors/skipped.
- Static/Kover/lint/assemblies combined: **BUILD SUCCESSFUL in 4m08s**, 742 actionable tasks
  (166 executed, 5 from cache, 571 up-to-date):
  - `ktlintChanged` (`KTLINT_BASE=4e089f05`) executed fresh and passed.
  - Detekt: `:app:detekt` was FROM-CACHE and the other module detekt tasks were UP-TO-DATE in
    the combined run; a separate `detekt --rerun-tasks -x :rclone:buildAll` executed all five
    module detekt tasks fresh on the final code tree `d31e6396` and passed in 20s (9/9 tasks
    executed). No config/threshold changes or new baseline entries; only the 11 stale
    onboarding baseline entries were pruned in `72e26024`.
  - `:app:koverVerifyOssDebug` and `:app:koverVerifyRsDebug` executed fresh and passed (existing
    threshold unchanged). Reports measured: `:app` OSS/RS instruction 66.36%, line 70.27%,
    branch 57.11/57.12%; `:core:data` 80.21/84.41/62.18; `:core:process` 87.48/85.81/66.20;
    `:feature:explorer` 92.31/90.15/83.06; `:safdav` 63.37/68.44/56.77 (module instruction/
    line/branch; module gates not configured beyond app).
  - `:app:lintOssDebug` and `:app:lintRsDebug` executed fresh: **0 errors, 472 warnings** each
    (warnings remain).
  - Assemblies succeeded: `:app:assembleOssDebug`, `:app:assembleRsDebug` executed;
    `:app:assembleOssDebugAndroidTest` UP-TO-DATE; `:app:assembleRsDebugAndroidTest`,
    `:app:assembleOssBenchmark` executed; `:benchmark:assembleOssBenchmark` and
    `:benchmark:assembleRsBenchmark` UP-TO-DATE.
- Fresh native/APK packaging:
  - `:rclone:buildAll --rerun-tasks` (Go 1.24.13) **BUILD SUCCESSFUL in 42s**, 8/8 tasks
    executed.
  - Deleted stale `merged_jni_libs`, `merged_native_libs`, `stripped_native_libs`, and debug
    APK outputs; reassembled OSS+RS debug **BUILD SUCCESSFUL in 26s** (9 executed, 173
    up-to-date); `:app:verifyOssNative` reported 16384 for all ABIs.
  - Strict `tools/verify_native.py ... --require-16k` exited 0 for OSS and RS; all four ABIs
    and both universal APKs report minimum PT_LOAD alignment **16384**.
- Local API 34 emulator (`tests34`, x86_64, 4 KB pages):
  - `:app:connectedOssDebugAndroidTest`: **26 tests, 0 failures, 0 errors, 1 skipped**
    (`NativeStartupTest.startsOn16kPages` requires 16 KB image); BUILD SUCCESSFUL in 29s.
  - `:app:connectedRsDebugAndroidTest`: **26 tests, 0 failures, 0 errors, 1 skipped**; BUILD
    SUCCESSFUL in 27s.
- Python/shell checks fresh on final tree: `tools/test_verify_native.py` (7 tests) +
  `tools/sync_reliability/test_harness.py` (28 tests) pass; validation-scope shell tests (19)
  and Maestro host-check shell tests (11) pass; `.maestro/run.sh` `bash -n` passes;
  `git diff --check` clean.

### Hosted CI

- On published baseline `4e089f05`: hosted Maestro `49927629566` passed; Android validation
  `49927629725` failed only `RemoteListDialogsTest` (fixed in `94ed3dd6`).
- Overnight checkpoint push results (Android validation, Maestro UI smoke; dependency
  verification not expected to trigger because no dependency/build/Gradle/workflow path
  changed) are recorded in `OVERNIGHT_REPORT.md` once completed; do not describe pending hosted
  runs as green.

### Pending / blocked

- Release/minified validation blocked by absent `app/.config/android/roundsync.keystore`.
- 16 KB runtime startup test blocked by absence of a 16 KB Android image/device (packaging/ELF
  strict verification passes).
- Local Maestro CLI absent; hosted Maestro result depends on pushed checkpoint run.
- Device macrobenchmarks/traces, real DocumentsProvider SAF scenarios, TalkBack/large-font/
  adaptive review, native-speaker localization review remain pending.
- P3/advisory notes from independent reviews are listed in `OVERNIGHT_REPORT.md` /
  `CODEX_HANDOFF.md` section D; no open P0/P1 regression identified.

## Preserved branches, worktrees, and guardrails

- Preserved `wave3/safdav-verify` (`c77ca9b9`, worktree
  `/var/home/localhost/Documents/Round-Sync-worktrees/safdav-verify`) remains unintegrated per
  `CODEX_HANDOFF.md` section E; `agent6-recovered` and `agentF-perf-arch` remain preserved
  experiments. Preserved branch refs remain intact; some historical
  `/tmp/opencode/phase3/*` and `phase4/*` worktree checkouts are prunable/missing, but their
  branch refs remain. Do not delete or reset preserved refs/worktrees.
- Overnight worktrees also preserved: `ov-picker-host` (`overnight/picker-compose-host`,
  content-identical to integrated `336a6a35`), `ov-picker-final`, `ov-detekt-core`, and earlier
  overnight worktrees.
- `.tmp-mockups/` remains untracked, untouched, and uncommitted (private assets). `.kotlin/`
  is generated and untracked; never commit generated artifacts.
- Never merge to `master`, force-push, rewrite published history, publish WIP branches, commit
  credentials/private assets, or weaken tests/thresholds/signing.

## Recovery and validation commands

Environment used locally: `JAVA_HOME=/var/home/localhost/android-tools/jdk-17.0.20.1+1`,
`ANDROID_HOME=/var/home/localhost/android-tools/sdk`,
`ANDROID_SDK_ROOT=/var/home/localhost/android-tools/sdk`, Go 1.24.13 at
`/tmp/opencode/go/bin/go`; serialize Gradle with
`flock -w 180 /tmp/opencode/gradle-build.lock`. Logs under `/tmp/opencode` are ephemeral; see
`docs/testing.md` and `OVERNIGHT_REPORT.md` for recorded results.

```bash
./gradlew --no-daemon \
  :app:testOssDebugUnitTest :app:testRsDebugUnitTest \
  :core:data:testDebugUnitTest :core:process:testDebugUnitTest \
  :feature:explorer:testDebugUnitTest :safdav:testDebugUnitTest \
  -x :rclone:buildAll

KTLINT_BASE=4e089f05 ./gradlew --no-daemon \
  detekt ktlintChanged \
  :app:koverXmlReportOssDebug :app:koverHtmlReportOssDebug :app:koverVerifyOssDebug \
  :app:koverXmlReportRsDebug :app:koverHtmlReportRsDebug :app:koverVerifyRsDebug \
  :app:lintOssDebug :app:lintRsDebug \
  :app:assembleOssDebug :app:assembleRsDebug \
  :app:assembleOssDebugAndroidTest :app:assembleRsDebugAndroidTest \
  :app:assembleOssBenchmark :benchmark:assembleOssBenchmark :benchmark:assembleRsBenchmark \
  -x :rclone:buildAll

PATH="/tmp/opencode/go/bin:$PATH" ./gradlew --no-daemon \
  :rclone:buildAll :app:assembleOssDebug :app:assembleRsDebug
PYTHONDONTWRITEBYTECODE=1 python3 tools/verify_native.py \
  app/build/outputs/apk/oss/debug --require-16k
PYTHONDONTWRITEBYTECODE=1 python3 tools/verify_native.py \
  app/build/outputs/apk/rs/debug --require-16k
```

After rebuilding native libraries, delete stale `app/build/intermediates/merged_jni_libs`,
`merged_native_libs`, `stripped_native_libs` and old debug APK outputs before reassembling for
strict 16 KB verification. See `CODEX_HANDOFF.md` sections E–G for SAF/sync/UI detailed
handoff notes.
