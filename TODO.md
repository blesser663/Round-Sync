# TODO — Round Sync modernization (prioritized)

Updated 2026-12-16 after final integrated local gate on code tree `f69fd3dc` on
`modernization/2026` (remote was `cc7f4278`; docs commit above `f69fd3dc` carries this state).
Preserve the preserved `wave3/safdav-verify` worktree/branch and the single development branch.
See `PROJECT_STATE.md` and `OVERNIGHT_REPORT.md` for details. Full local gate passed on
`f69fd3dc` (six JVM test tasks fresh 120 suites / 699 app tests per flavor + 295 safdav tests,
root detekt, ktlintChanged, Kover verify, both lint variants, fresh native build + strict 16 KB
verification, so no local code gate remains before fast-forward push; hosted confirmation and
device/release checks remain pending). Hosted on `cc7f4278`: Android validation `49698594120`
passed (instrumentation skipped, no KVM); Maestro `49698594127` failed host task checks despite
all five flows passing, root cause traced to lost local path-alias flags in sync worker
reconstruction and fixed in `f69fd3dc`.

## Next sequence (priority order)

- [ ] **Validate the new UI fixes** in GitHub Actions. Keep all Maestro assertions.
  - [ ] Confirm `bb16c36f` displays "Select destination" before choosing the move target.
    Verify the toolbar title returns after closing search on phone and tablet.
  - [ ] Verify trigger creation, validation, editing, copying and deletion with the single
    "Description" field and the new assertion before keyboard dismissal.
  - [ ] Verify picker root path fix `4c684775` plus path-alias sync reconstruction fix
    `f69fd3dc` end-to-end for `tasks` flow and `/sdcard/roundsync-task-file.txt` host check
    (`aa3a6b7a` failed without `4c684775`; `cc7f4278` still failed because `SyncWorker`
    reconstructed `RemoteItem(remoteId, remoteType, "")` without `isPathAlias`;
    `f69fd3dc` rehydrates local aliases from the rclone catalog and awaits hosted confirmation).
  - [ ] After fixing push: rerun all five hosted Maestro flows, Android validation and dependency
    verification; record exact run IDs/results, distinguishing fresh/skipped/blocked evidence.
  - [x] Hosted Android validation on `cc7f4278` (`49698594120`) succeeded with instrumentation
    skipped because KVM is unavailable; hosted Maestro `49698594127` all five flows passed but
    task host checks failed (root cause fixed in `f69fd3dc`, not yet hosted-verified).
- [x] **Remediate and re-review SAF branch.** Preserved original `wave3/safdav-verify`
  (`c77ca9b9`, worktree `safdav-verify`) remains untouched/unintegrated. Remediation happened on
  `wave4/safdav-remediation` (`5d50b3a1..3e99c2ce`) and was independently re-reviewed twice
  (first re-review blocked on P1 cleanup race; `3e99c2ce` approved after owned-cleanup, fresh
  restore-location reporting and P3 fixes). Cherry-picked onto main as `c8a1191a`, `7c94cf9c`,
  `718befe4`, `9210c6c7`, `bcb4c32d`. Fresh final-tree `:safdav:testDebugUnitTest` (295 tests)
  and lint passed; all section E findings and c2 review findings addressed.
  - [ ] Real DocumentsProvider behavior on emulator/device (API 23 fallback, lying/partial
    providers) still pending device infra. Residual advisory notes only: cosmetic duplicate
    unknown-state phrase, null/throw/auto-renamed copy test-coverage note, pre-existing nested
    missing-parent cleanup edge. Do not delete preserved branch.
- [ ] **Address advisory correctness items** (section D) with tests first:
  - [ ] Verify cancelled single-file validation, partial ZIP import rollback, cleanup and
    retained completion with an unreadable SAF preference on both flavors.
  - [x] Report incomplete import rollback on cancellation instead of resetting to Idle; stronger
    pre-replacement cancellation and production-dispatcher handoff tests (`cce547f2`).
  - [x] Preserve explorer refresh for pre-upgrade WorkManager DELETE/MOVE jobs lacking new path
    keys via persisted FileItem parent fallback + Robolectric tests (`14bacd7a`).
  - [x] Config-import settlement cancellation replay, post-commit SAF enable transaction, and
    single `lifecycle.withResumed` warning/navigation block (`8d42f371`).
  - [ ] Reconnect interactive transaction lock/blocking validation cancellation caveats.
  - [ ] Check restored remote fields with a search active and advanced settings collapsed.
    Test on real providers, including managed options that have no editable field.
  - [x] Deleted-task draft retention, blocked retries until explicit reload, and an identity
    that changes back before the error reread still blocking stale retries are implemented and
    tested (`b1f47c98`, `9149b609`; `TaskEditorSyncIdentityConflictTest`).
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
    until bridge verified; preserve nav/config/back contracts. (`ExplorerChrome` bridge,
    preference observer, listener cleanup and toolbar layout tests integrated in `26f168fd`;
    Compose shell deferred until Share/picker no longer depend on legacy shell views/title.)
  - [ ] Step 3: immutable `ExplorerUiState`/reducer/ViewModel + Compose explorer; fix
    preference-listener/duplicate thumbnail starts/main-thread sorting/loading/stream ownership.
    (Listener leak, preference observer and duplicate thumbnail start guard fixed in
    `26f168fd`; off-main sorting/filtering and thumbnail port setup remain deferred.)
  - [x] Picker root legacy `/UUID` mapping to local alias root (`4c684775`) and local path-alias
    catalog rehydration for sync tasks (`f69fd3dc`) with regression tests; hosted Maestro
    confirmation pending next push.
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
- [x] Full integrated local pre-push gate on final code tree `bcb4c32d`: all six JVM test tasks
  fresh (205/205 tasks, app 695 each flavor, safdav 295), root detekt + ktlintChanged fresh
  (`KTLINT_BASE=1961397e`), Kover reports + both app verify, both lint variants (0 errors / 456
  warnings), debug/androidTest/benchmark assemblies, fresh `:rclone:buildAll --rerun-tasks`,
  strict 16 KB APK verification both flavors (16384 alignment all ABIs + universal).
- [x] Full integrated local pre-push gate on `f69fd3dc` (path-alias sync reconstruction fix):
  six JVM test tasks fresh (205/205 tasks, 2m18s, app 120 suites / 699 tests each flavor,
  `core:data` 3/23, `core:process` 2/8, `feature:explorer` 3/18, `safdav` 4/295), root detekt +
  `ktlintChanged` fresh (10/10, 19s), Kover app reports/verify executed and passed + module
  reports generated, both lint variants fresh (0 errors / 456 warnings), OSS/RS debug APKs
  rebuilt + androidTest/benchmark assemblies, fresh `:rclone:buildAll --rerun-tasks` (8/8, 36s),
  reassembly 22s, strict 16 KB verification both flavors (16384 all ABIs + universal).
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
