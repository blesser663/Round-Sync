# TODO — Round Sync modernization (prioritized)

Updated: 2026-12-15 Wave 2 integrated checkpoint. Branch: `modernization/2026`
(never merge to `master` without explicit approval). Verify current state in `PROJECT_STATE.md`
before starting. Wave 2 code through `9b566220` is integrated and locally passed all six JVM
test tasks, detekt, ktlintChanged and Kover reports/verify; hosted CI is pending after push.
Latest fully verified hosted checkpoint: `469a8dc8` (Android validation `49553192108`, Maestro
`49553191935` passed; dependency verification `49553071473` passed on `d2a06d08`).
`900c8bda` is NOT fully verified because Maestro failed there.

## Wave 2 follow-ups (supervisor priorities)

- [ ] InitialSyncCompletionStore durability: handle failed `commit()` explicitly; add
  failure-injection tests (agent worktree `wave3/sync-durability`, in progress).
- [ ] Coordinate `RemotePropertiesDialog.reconnectRemote()`/native config writers with
  `ConfigFileCoordinator` (agent commit `0844efa2` on `wave3/reconnect-config`, pending review
  and integration; audit remaining writers).
- [x] Preserve Agent 7 architecture analysis as repository doc `docs/architecture-migration.md`
  (`60dc66b3`).
- [ ] Suppression audit: classify 31 → 47 increase, refactor unnecessary suppressions
  (agent worktree `wave3/suppressions`, in progress; no new unjustified suppressions).
- [ ] Re-run integrated hosted validation after push; verify fresh native `:rclone:buildAll`
  and packaged APK/lint/androidTest assemblies (local combined JVM/static/Kover passed).
- [ ] Phase 3 UI launch after P0 stable: one coordinated MainActivity/FileExplorer owner plus
  disjoint agents for shell/explorer tests, Share, picker, SettingsStore consumers,
  accessibility/adaptive, performance/instrumentation, independent review.

## P0 — Data loss, synchronization and correctness

- [ ] **Config backup atomicity/rollback/export** — `ConfigBackupManager.kt`,
  `ConfigBackupState.kt`, `ConfigBackupValidator.kt`, `SharedPreferencesBackup.kt`,
  `SettingsStore.kt`, `RcloneConfiguration.kt`.
  Status: Integrated into `modernization/2026` (`3e6f12ef`, `0085f327`); final integrated
  tests/detekt/ktlint pending hosted CI confirmation. See `PROJECT_STATE.md`.
  Remaining: stage/validate all backup content before replacing live data; explicit rollback
  failure reporting; rethrow cancellation; clear DataStore keys added by failed import;
  validate all current SettingsStore fields; propagate export/null-stream errors; preserve
  legacy backup compatibility. Acceptance: failure/cancellation/corrupt-archive tests pass;
  DB/config/prefs remain consistent after partial failures; export errors reach UI caller.
- [ ] **Remote configuration create/update/OAuth correctness** — `DynamicRemoteConfigFragment.kt`,
  `RemoteConfigHelper.kt`, `RemoteConfigFormState.kt`, `RemoteConfigFormValues.kt`,
  `OauthHelper.kt`, `RcloneConfiguration.kt`, `RcloneCollaboratorsTest.kt`.
  Status: Integrated (`11f3c65a`); add OAuth create/update + duplicate-submit/cancellation
  tests and verify `config update` no-`--obscure` against pinned rclone binary.
  Remaining: exact one operation per submit (update must call `config update`, not `config create`);
  verify bundled rclone 1.71.0 argument structure; no main-thread native waits; lifecycle cancellation;
  duplicate-submit guard; failure must not dismiss UI. Acceptance: create/edit/OAuth/failure/
  cancellation/exact-command regression tests pass.
- [ ] **Sync/trigger/alias/database integrity** — `TriggerService.kt`, `TriggerViewModel.kt`,
  `LocalAliasManager.kt`, `SyncManager.kt`, `SyncWorker.kt`, `EphemeralTaskManager.kt`,
  `DatabaseHandler.kt`, `DatabaseMigrations.kt`, `RcloneFileSystem.kt` and tests.
  Status: Integrated (`ab1a73c9`, `20d4cd75`, `846c1e5d` + key-reference fix); detekt resolved
  in main; remaining edge-case/device review tracked in `PROJECT_STATE.md`.
  Remaining: alias refresh atomicity/rollback/custom pin preservation; absent remote vs config-read
  failure handling; cancellation propagation in SyncWorker/trigger rescheduling; stale-row
  direction transitions; `ExistingWorkPolicy.KEEP` overlap behavior; dangling trigger/followup
  normalization; preserve persisted direction values 5/6 without silently showing wrong UI.
  Acceptance: migration/trigger/sync/alias regression tests pass; no silent data/config loss.
- [ ] **SAF/WebDAV file integrity** — `safdav/.../SafFileAccess.java`,
  `DocumentsContractAccess.java`, `SafDAVServer.java`, `ItemAccess.java`, `SafDirectServer.java`.
  Status: Integrated (`a1e4eaf0`); full safdav suite covered by integrated local validation;
  nested PUT/overwrite edge cases and device verification remain.
  Remaining: detect short reads/premature EOF against expected length; bounded reads;
  zero/unknown-length semantics; explicit stream ownership; never delete source after incomplete
  copy; handle write/flush/close failures; implement/verify rename and move return semantics;
  WebDAV responses reflect result; API 23 compatible. Acceptance: deterministic failure-injection
  tests with disposable fixtures pass.
- [ ] **Remote database migration/dangling reference review** — `DatabaseMigrations.kt`,
  `DatabaseHandler.kt`, `RoomDatabaseMigrationTest.kt`. Ensure dangling trigger/followup handling
  matches sentinel conventions (`0L`/`-1L`) and does not drop valid config silently.

## P1 — Build, CI and regression failures

- [ ] **Hosted Maestro smoke stability** — `.maestro/smoke.yaml`, `.maestro/run.sh`.
  Status: lead commit `f72e9f6b` handles `"Pixel Launcher isn't responding"` dialog throughout
  onboarding/restart after run `49545506732` failed on onboarding `Community` due to ANR dialog.
  Remaining: verify hosted Maestro run on pushed integration SHA; reconcile/review Agent 6
  recovered flows (branch `agent6-recovered`, commit `6f72d24f`) on device before enabling
  extended `run.sh` suites.
- [ ] **CI validation scope and variant/module coverage** — `.github/scripts/validation-scope.sh`,
  `.github/workflows/*.yml`, module `build.gradle` files.
  Status: Integrated (`a5e35bbd`). Remaining: wire `validation-scope-test.sh` into CI; run
  Kover XML/HTML + both app flavor verify tasks and record real per-module numbers before any
  threshold changes; confirm RS connected instrumentation/device reporting policy.
- [ ] **Static analysis/compile/ktlint gates** — main worktree clean on `900c8bda`
  (`detekt`, `ktlintChanged`, app unit tests and lint both flavors passed); re-run after each
  integration. Never weaken gates; update baseline only for signature-rendering changes.
- [ ] **Native rclone buildAll validation** — run full supported ABI build (`:rclone:buildAll`)
  on integrated checkpoint; hosted Android validation includes native preparation/full build.
- [ ] **Agent 6 recovered testing work** — local branch `agent6-recovered` (`6f72d24f`,
  WIP parent `93a3419b`), NOT integrated. Maestro flows/fixtures/run.sh, instrumentation tests,
  `DirectoryBenchmark.kt`. Compiled `:app:compileOssDebugAndroidTestKotlin` +
  `:benchmark:compileOssBenchmarkKotlin` on recovery tree. Remaining: fix
  `DirectoryBenchmark` package/onboarding assumptions and coordinate Maestro taps; device/
  emulator execution, CI wiring before enabling; never delete branch.

## P2 — Architecture and UI modernization (after stabilization green)

- [ ] **MainActivity Compose shell migration** — replace legacy XML/AppCompat shell; preserve nav,
  import/export, permissions, deep links and state restoration. Acceptance: behavior parity tests,
  lint/detekt/ktlint, both flavors, accessibility review.
- [ ] **FileExplorer Compose migration** — explicit immutable UI state/StateFlow/events; preserve
  sorting, navigation, actions, SAF/local/remote behaviors. Acceptance: explorer regression and
  accessibility tests; no legacy adapter/layout leftovers.
- [ ] **Remaining legacy UI/accessibility** — share/onboarding/pickers/dialogs/settings fragment
  containers; adaptive layouts and accessibility semantics review.
- [ ] **VirtualContentProvider / RcloneRcd decomposition** — further split provider operations and
  public RC API while preserving contracts and adding behavior tests.
- [ ] **Settings compatibility reader migration** — migrate remaining SharedPreferences consumers
  to `SettingsStore`/DataStore, preserve compatibility mirror until consumers/backup flows verified.
- [ ] **Toolchain/dependency modernization** — treat target SDK/NDK/rclone upgrades as isolated
  compatibility migrations; keep Gradle wrapper/checksum/dependency verification synced.

## P3 — Performance, cleanup and technical debt

- [ ] **Deterministic benchmark infrastructure** — `benchmark/` (Agent F commit `241693cc`
  on branch `agentF-perf-arch`, NOT integrated): compile-only verified; verify device
  measurements on KVM/device, review `docs/architecture-migration-plan.md` and
  `docs/benchmark.md`, then integrate if still applicable.
- [ ] **Real transfer/backup/sync/SAF validation** — execute on packaged app/emulator or device.
- [ ] **Main-thread/IO/process ownership audit** — inspect `ProcessExecutor`, `RcloneRcd`,
  `VirtualContentProvider`, directory loading/thumbnails/streaming; fix confirmed issues with tests.
- [ ] **Cleanup** — remove obsolete XML/adapters/preferences only after consumer verification;
  keep compatibility code until migration behavior verified.

## P4 — Final validation and release preparation

- [ ] **Full final SHA validation** — both flavors, four ABIs + universal APK, module tests,
  detekt, ktlintChanged, coverage verification + actual report, Android lint, native `buildAll`,
  hosted Android validation, dependency chain, Maestro smoke, instrumentation.
- [ ] **Release/minified build & 16 KB page-size compatibility** — blocked on absent
  `app/.config/android/roundsync.keystore` (do not weaken signing identity); verify on dedicated
  infrastructure.
- [ ] **Device performance/native compatibility** — macrobenchmark startup/scrolling/memory/native
  process counts on real device/KVM runner; record actual measurements only.
- [ ] **Independent final architecture/regression/data-integrity audit** and release notes.
