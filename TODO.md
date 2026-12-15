# TODO — Round Sync modernization (prioritized)

Updated: 2026-12-16 — final controlled handoff. Branch: `modernization/2026` (never merge to
`master` without explicit approval; never force-push; no remote WIP branches). Read
`CODEX_HANDOFF.md` (sections A–K) and `PROJECT_STATE.md` before resuming. Implementation is
stopped until explicit resume instruction.

Current state: code checkpoint `4bdf9d26` plus docs-only handoff commit above it. Local
integrated validation on `4bdf9d26` passed all gates (details/labels in `PROJECT_STATE.md`).
Hosted `62017b12` Android validation/dependency passed; Maestro failed. Latest fully
hosted-green baseline: `469a8dc8` (runs `49553192108`, `49553191935`, `49553071473`).

## Next sequence (priority order)

- [ ] **Fix hosted Maestro failures** on `modernization/2026` (no assertion weakening):
  - [ ] Legacy toolbar title layout/visibility in `app/src/main/res/layout/app_bar_main.xml` so
    `"Select destination"` is visible (`local-files` flow).
  - [ ] Trigger editor duplicate/ambiguous `R.string.trigger_name` = `"Description"` used as
    section header and field label in `TriggerBasicsSection`/`TriggerEditorScreen.kt`; resolve
    unambiguous label/semantics and verify `Save Trigger` validation/edit/copy/delete flow.
  - [ ] Verify picker path fix `c2bc145a` end-to-end for `tasks` flow and
    `/sdcard/roundsync-task-file.txt` host check (integrated, not hosted-verified).
  - [ ] After fixes: rerun all five hosted Maestro flows, Android validation and dependency
    verification; record exact run IDs/results, distinguishing fresh/skipped/blocked evidence.
- [ ] **Remediate and re-review `wave3/safdav-verify`** (preserved at `c77ca9b9`,
  worktree `/var/home/localhost/Documents/Round-Sync-worktrees/safdav-verify`; not integrated).
  Exact residual findings are in `CODEX_HANDOFF.md` section E:
  - [ ] Retain/report source content backup when source restoration is not verified
    (`DocumentsContractAccess` finally blocks).
  - [ ] Report backup presence explicitly as PRESENT/ABSENT/UNKNOWN in
    `SafDAVServer.rollbackNewMove`; never conflate UNKNOWN with absent.
  - [ ] Post-probe replacement backup deletion in `SafFileAccess` instead of trusting
    `delete()` return.
  - [ ] Do not delete staging copy after failed/inconclusive rollback; retain/report it.
  - [ ] Make `stageBackupRename` partial-copy/rename location/probe reporting unambiguous.
  - [ ] Remove/reconcile dead duplicate rollback branch in `rollbackRenameReplacement`.
  - [ ] Make directory/type detection tri-state (UNKNOWN on probe failure), failing safely.
  - [ ] Add focused failure-injection tests, validate real DocumentsProvider behavior on
    emulator/device (API 23 fallback), rerun `:safdav:testDebugUnitTest`, `:safdav:lintDebug`
    (not rerun after final DCA patch), detekt/ktlint as configured, relevant Android gates, and
    independent review before fast-forward integration. Do not delete preserved branch.
- [ ] **Address advisory correctness items** (section D) with tests first:
  - [ ] `ConfigTransferCoordinator`/`ConfigImportViewModel` cancellation/decision-return edge
    around committed import; `preferencesCleanupFailed` reporting.
  - [ ] Reconnect interactive transaction lock/blocking validation cancellation caveats.
  - [ ] Remote-secret hidden-field/provider behavior (heuristic detection may require re-entry
    for a hidden secret with no visible field); review on device.
  - [ ] Task edit conflict generic `operation_failed` edge; conflict string localization.
  - [ ] SharedPreferences compatibility mirror removal after remaining readers migrate.
- [ ] **Device/platform validation** on KVM/device infrastructure:
  - [ ] Instrumentation both flavors (`connectedOssDebugAndroidTest`/`connectedRsDebugAndroidTest`);
    hosted self-hosted runner skips instrumentation without KVM.
  - [ ] Maestro extended flows locally/hosted; Share/picker/remote-config rotation and pending
    upload saved-state coverage.
  - [ ] Device macrobenchmarks/traces (startup/directory-load/scroll/memory); no numbers claimed.
  - [ ] `NativeStartupTest.startsOn16kPages` on 16 KB page-size Android image (packaging/ELF
    alignment already verified 16384 for both flavors).
  - [ ] Native-speaker review and TalkBack/large-font/adaptive device review for accessibility.
  - [ ] Release/minified build validation when `app/.config/android/roundsync.keystore` is
    provided; do not weaken signing identity.
- [ ] **Continue UI/architecture migration** per `docs/architecture-migration.md`:
  - [ ] Step 2: Compose Material 3 shell/drawer/scaffold + `ExplorerChrome` bridge; keep XML
    until bridge verified; preserve nav/config/back contracts.
  - [ ] Step 3: immutable `ExplorerUiState`/reducer/ViewModel + Compose explorer; fix
    preference-listener/duplicate thumbnail starts/main-thread sorting/loading/stream ownership.
  - [ ] Steps 4–6: finish Share/RemoteFolderPicker restoration and picker new-folder IO;
    SAF/VCP/RCD ownership follow-ups with contract tests; remove obsolete layouts/adapters/
    preferences/resources after reference verification; reduce detekt boundary suppressions.
  - [ ] Do not add Navigation Compose or `ui-test-junit4` without dependency-verification
    review; keep one coordinated shell/explorer owner.

## Integrated and verified (do not redo; preserve contracts)

- [x] Wave 2 P0 correctness: config backup atomicity/rollback/export, SAF/WebDAV staged
  overwrite/integrity, sync transition/durability, remote config lifecycle/commands/OAuth
  coordination, task/trigger/alias/database integrity, remote-config metadata/secret omission.
- [x] Wave 2/3 CI scope, Kover wiring/reports, validation-scope shell tests, Android lint both
  flavors, benchmark fixture hardening, Maestro harness ANR/port/crash checks (`62017b12`).
- [x] Settings consumer v2 backup compatibility and suppression/decrypt hardening.
- [x] Sync durability fail-closed unreadable markers, marker replacement preservation, sync
  identity CAS (seven fields), direction 6→5 reset, failed-save non-closing, conflict/reload
  persistence (`wave3/sync-identity-cas`).
- [x] Remote secrets re-entry model and async off-main cancellable edit-target loading with
  rotation retry (`wave3/remote-secrets-v2`, `1c0991d4`, `4bdf9d26`).
- [x] Reconnect/alias cancellable config transactions, lock-order separation and shell import
  cleanup fixes (`wave3/reconnect-config-v2`, `wave3/shell-explorer-p2`, `4bdf9d26`).
- [x] Share destination UI state/events/rotation fixes; remote folder picker immutable
  state/restoration/path contract (`wave3/share-ui-v2`, `wave3/picker-ui`).
- [x] Accessibility/adaptive P2 fixes and localized `a11y_*` strings
  (`wave3/a11y-adaptive-v2`).
- [x] Native 16 KB `CGO_LDFLAGS` (`-Wl,-z,max-page-size=16384`), fresh native rebuild and strict
  packaged APK alignment verification for OSS/RS.
- [x] Full integrated local gate on `4bdf9d26`: all six JVM test tasks, detekt, ktlintChanged vs
  `62017b12`, both lint variants, Kover reports + app verify, both debug/androidTest/benchmark
  assemblies.
- [x] Preserved all local branches/worktrees; no merges to `master`, no force-push, no branch
  deletions, no credentials/generated artifacts committed.
- [x] Handoff documentation: `CODEX_HANDOFF.md` A–K and reconciled `PROJECT_STATE.md`,
  `TODO.md`, `MODERNIZATION.md`, `docs/architecture-migration.md`, `docs/testing.md`.

## Preserved unintegrated experiments (do not delete)

- [ ] `agent6-recovered` (`6f72d24f`, worktree under opencode worktree dir): recovered Maestro
  flows/fixtures/run.sh, instrumentation tests, `DirectoryBenchmark.kt`. Compile-only verified;
  device/Maestro execution unverified; coordinate-based taps and package/onboarding assumptions
  need fixes before enabling. Do not integrate without device validation/review.
- [ ] `agentF-perf-arch` (`241693cc`): benchmark determinism/plan docs; compile-only verified;
  P2. No device measurements.

See `CODEX_HANDOFF.md` section A for full preserved branch/worktree inventory.

## Guardrails

- Never merge to `master` without explicit approval; never force-push; push only validated
  fast-forward commits to `origin modernization/2026`; never create remote WIP branches.
- Never delete preserved branches/worktrees; never commit credentials/generated artifacts;
  never publish releases/sensitive files.
- Never weaken tests, assertions, thresholds, gates, or signing; preserve app identity,
  provider authorities, DB/backup compatibility, minSdk 23, both flavors, 4 ABIs + universal APK.
- Never claim unexecuted checks passed; label fresh/cached/up-to-date/local/CI/skipped/device
  evidence. Logs under `/tmp/opencode` are ephemeral.
