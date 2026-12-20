# TODO — Round Sync modernization (prioritized)

Updated 2026-12-20 after the Wave14 modernization checkpoint on `modernization/2026`.
Preserve the `wave3/safdav-verify` worktree/branch, the `s13/*` slice worktrees/branches, and
the single development branch. See `PROJECT_STATE.md`, `MODERNIZATION.md`, `docs/testing.md`,
`CODEX_HANDOFF.md`, and `OVERNIGHT_REPORT.md` for current evidence. The pre-overnight baseline
`4e089f05` was hosted verified for Maestro (`49927629566` passed) and had one local
`RemoteListDialogsTest` failure (dispatcher isolation) fixed in `94ed3dd6`.

## Session state (2026-12-20 Wave14; do not redo below)

- [x] Log filtered-empty focus crash fixed (`13a7dd7c`): static log controls keep search focus
  stable while the empty/content area scrolls; Clear filters and compact large-font
  reachability preserved; device Maestro filter/clear flows pass.
- [x] Wave14 slices independently reviewed **mergeable** (no P1/P2/P3) and integrated:
  `eb689ad8` shell `ShellPinnedRemoteCoordinator`; `365614e6` explorer `ExplorerOverlayState`,
  shared directory content snapshots and search-index identity guard; `78146cbd` RCD
  `SyncOutputCoordinator` extraction; `101406ad` Material 3 dialog accessibility/adaptive
  refinement; `9f92b779` remote folder picker search wired to host top app bar.
- [x] `f4f28338` snapshots explorer test command lists thread-safely (fixes full-suite
  `ConcurrentModificationException` without weakening assertions).
- [x] Matching after screenshots captured for light/dark/compact (37 PNGs at
  `/tmp/opencode/w13/shots-after/`; copy `build/w13-shots-after/`); cold-start remeasured
  under quiet identical settings (10-run median 1372.0ms vs baseline 1328.5ms).
- [x] Fresh `tools/validate.sh quick` passed all steps on `f4f28338`
  (`build/local-validation/20261220T185657Z/`, 695s; six JVM test tasks, detekt/ktlintChanged,
  shell/Python/scope/Maestro host checks).
- [ ] Validation handoff: final fresh `tools/validate.sh full` on final source; push
  fast-forward to `origin modernization/2026` and verify remote SHA.
- [ ] Remaining platform/advisory items: release/minified signed builds (absent keystore),
  16 KB runtime device test, device Macrobenchmarks/traces, real DocumentsProvider SAF
  scenarios, TalkBack/large-font/localization device review; remaining Low items such as
  `TriggerEditorScreen` task-list remember cache, `LogScreen` dead title-overflow plumbing,
  VCP mutation decomposition, hidden AppCompat toolbar removal pending menu-contract coverage,
  SharedPreferences mirror readers, picker empty-folder copy, broader coordinator/overlay test
  breadth.

## Session state (2026-12-20 Wave13; historical)

- [x] Starting-tree `61d8f860` fresh full validation passed all 17 steps including five Maestro
  flows (`build/local-validation/20261220T152934Z/`).
- [x] Wave13 integrated and pushed fast-forward to `origin modernization/2026` at `2d09373a`
  (local/remote SHA verified): explorer search feedback/empty clear actions and
  interaction/scroll-restore regression coverage (`e617498a`, `0c09e2ed`); log empty-state
  Clear filters action (`0137bb33`); sharing modal focus/accessibility + stale UI cache fixes
  (`c9402fea`); `VirtualContentProvider` query/catalog coordinator/refresher/projection
  extraction and disabled-query coverage (`62c6dda7`, `564e9de3`); integration/detekt/API 23
  and deterministic test fixes (`2d09373a`).
- [x] Fresh `tools/validate.sh quick` passed on `2d09373a` (`build/local-validation/w13-quick`).
- [x] Independent Wave13 review: mergeable, no P1/P2 findings; P3 advisory only (filtered log
  empty state vertical centering on normal height; compact large-font reachability kept).
- [ ] Wave13 follow-up from real-device screenshot pass: verify log filtered-empty focus fix
  on emulator/Maestro, then capture matching light/dark/compact after screenshots and rerun
  identical-setting cold-start measurement; run fresh `tools/validate.sh full` on final tree.
- [ ] Wave14 slices in isolated worktrees (base `2d09373a`): shell pinned-remote/shortcut
  coordinator `cb2fd692` (under review); visual Material 3 refinement; explorer overlay state
  extraction + directory snapshot/search-index consistency; RCD/worker decomposition;
  remote-folder-picker search field/clear action. Integrate only after independent review and
  passing targeted checks.
- [ ] Remaining platform/advisory items: release/minified signed builds (absent keystore),
  16 KB runtime device test, device Macrobenchmarks/traces, real DocumentsProvider SAF
  scenarios, TalkBack/large-font/localization device review; remaining Low items such as
  `TriggerEditorScreen` task-list remember cache, `LogScreen` dead title-overflow plumbing,
  VCP mutation decomposition, hidden AppCompat toolbar removal pending menu-contract coverage,
  SharedPreferences mirror readers.

## Session state (2026-12-19; historical)

- [x] Baseline repair `4b89c09b` pushed fast-forward; fresh `quick13` passed (558s).
- [x] Shell/Explorer Compose-owned chrome (`2324b9c0`, `d593729c`, `ae99f148`) independently
  reviewed/merged: visible toolbar/search/breadcrumbs solely Compose-owned; hidden XML search
  and legacy Breadcrumb/Crumb/ToolbarSearchBar/hidden `app_bar_main` resources removed; menu
  toolbar/drawer/locked-config/automation IDs preserved; IME Search, focus/back/rotation,
  breadcrumb parity and measured viewport/menu reachability tests added.
- [x] Sharing ownership separation + visible UX (`e70b5652`, `35f984e2`, `602d788c`, merge
  `2555b823`) independently reviewed/merged: staging/queue/preflight/progress/session state
  collaborators; destination/progress/cancel/actionable errors; terminal failure persistence
  across rotation including in-flight copy; modal blocked overlay; no duplicate/re-enqueue or
  cancellation deletion; duplicate/permission/simultaneous/recreation/cancel tests; racy test
  helper fixed.
- [x] Adaptive UX + trigger time state (`1c605230`, `f039f95b`, merge `e17cb225`) independently
  reviewed/merged: saveable time dialog/saver (rotation restore, Cancel never applies, draft
  preserved), shared `RoundSyncAlertDialog` IME/safe-drawing/weighted scrollable content/fixed
  wrapping actions, wrapped metadata/no truncation, adaptive regression tests.
- [x] Performance/search/picker fixes (`7fdd232d`, `ce63f75c`, `e9ef5497`, merge `ccc6962d`)
  independently reviewed/merged: picker decomposition, cached-navigation/search/selection race
  fixes, timestamp-preserving cached sorts across picker/Explorer/destinations, index ownership,
  `docs/perf-search-s13.md` desktop-JVM measurements (search ~1.9x–2.1x, fewer bytes; sorting
  unchanged vs legacy).
- [x] Fresh `quick14`–`quick17` passed after each integration; fresh `full1` on `e17cb225`
  stopped on one `DirectoryViewModelListingTest` Main-reset flake; test-only fix `6790a186`
  passed 5 repeated fresh targeted runs + detekt/ktlintChanged + review. Fresh `full2` on
  `6790a186` passed every non-Maestro gate but failed Maestro `tasks`/`triggers` on stale
  same-id task-title cache + one-line row truncation; fix `2a12f0d7` (revision-keyed cache,
  wrapping titles/targets, regression tests) passed targeted checks, independent review,
  direct five-flow Maestro run, and fresh full `full3` (all 17 steps, `build/local-validation/full3`;
  app OSS/RS 302 suites/2,108 tests each, all modules and both instrumentation suites clean,
  all five Maestro flows passed). `2a12f0d7` pushed fast-forward with remote SHA/tree verified;
  post-change screenshots in `/tmp/opencode/s13/post-shots/`.
- [x] **Full validation of final source/test tree `2a12f0d7` (`full3`)**: passed all gates.
  Docs-only handoff commit follows.
- [ ] Remaining platform/advisory items: release/minified signed builds (absent keystore),
  16 KB runtime device test, device Macrobenchmarks/traces, real DocumentsProvider SAF
  scenarios, TalkBack/large-font/localization device review; optional Low follow-ups:
  `TaskRemoteFilter` revision-keyed fallback options, remove latent `TriggerEditorScreen`
  task-list remember cache, clean up `LogScreen` dead title-overflow path, optional
  `TasksViewModel` revision-bump test, stronger long-title dialog assertions, clear existing
  focus on sharing modal, `ConfigImportViewModelTest` narrower Main-reset race if observed.
  Do not redo completed slices.

## Final session state (2026-12-18; historical)

- [x] Final code tree `ff91b4ef` pushed fast-forward to `origin modernization/2026` at
  `2026-12-18T03:15:09Z` (remote SHA verified); scope frozen after `cab352f3`, docs-only
  handoff commit follows.
- [x] Integrated Wave 7 Blue Material 3 design system, Compose shell/navigation/explorer chrome,
  worker/SAF/RCD/services decomposition, sync output policy, thumbnail coordinator, editor
  validation/failure/error accessibility, picker/explorer recovery, failed-listing cache fix,
  startup recovery hardening (`cab352f3`), Robolectric isolation + animation policy fixes, and
  final editor card-inset + resting refresh-indicator fixes (`ff91b4ef`).
- [x] Fresh final validation on `ff91b4ef`: six JVM tasks 205/205 (app OSS/RS 222 suites/1644
  tests each), static/Kover/lint 292/292 (lint 0 errors/465 warnings each), debug builds
  182/182, AndroidTest/benchmark assemblies 495/495, native build 8/8 + strict 16 KB verify
  16384, Python/shell harness tests, instrumentation OSS/RS 26 each (1 skipped 16 KB test),
  five Maestro flows passed, JVM microbenchmark passed; visual before/after pairs and matrix
  inspected.
- [ ] Hosted validation of final `ff91b4ef` pending/unavailable (no runs created; manual
  dispatch HTTP 422 "Actions has been disabled for this repository"). Latest observed runs on
  `1355e8d1`: Android validation `50187778824` failed two assertions + 8-minute JVM timeout
  (addressed by later local commits); Maestro `50187778934` passed. Re-run hosted workflows
  when Actions is available; do not claim hosted green for `ff91b4ef` before then.
- [ ] Remaining device/platform and advisory items below (release/minified blocked on keystore;
  16 KB runtime image; device Macrobenchmarks; real SAF provider scenarios; TalkBack/large-font/
  localization review; settings lock reset old writers; onboarding opt-in write failure UI
  consistency; global/order-dependent Compose reset policy; pull-to-refresh progress semantics
  at rest; dark-theme matrix retained-scroll selector).

## Overnight completed / current state (2026-12-17, historical)

- [x] Audit remediations A1–A6, B1–B4, C1–C5, D1–D2 integrated and independently
  reviewed/verified (details in `OVERNIGHT_REPORT.md` and private matrix); no dependency,
  Gradle wrapper, rclone build, SDK/ABI, flavor, app identity or signing changes. A1 adds
  Room schema 7→8 via `MIGRATION_7_8` (`task_remote_root_mode`; schema `8.json`) and extends
  backup export/import/snapshot handling with legacy compatibility preserved; migration tests
  pass and older strict backup decoders cannot read new explicit root-mode fields (advisory).
- [x] Compose Material 3 shell/explorer/onboarding/settings/tasks/triggers/logs/remotes/
  sharing/picker screens; shared `RoundSyncHostTheme`; M-polish states; accessibility fixes.
- [x] All weighted `:app:detekt` findings resolved (`73d66b38`, `d58562ef`/`6593d091`) without
  config/threshold changes or new baseline entries (only 11 stale onboarding entries pruned in
  `72e26024`); worker spawn-outside-config-gate concurrency fix included.
- [x] Hosted checkpoint `1fbcb777` failed two hosted checks: Android validation on a
  reader-thread await race in `StreamingProcessTest` (fixed in `733d910b` with regression test)
  and Maestro `smoke` on missing legacy onboarding resource IDs `next`/`done` after the Compose
  migration (fixed in `fbea8a45` via package-qualified Compose test tags with
  `testTagsAsResourceId` and explicit `ids.xml` entries, plus tests; detekt helper-placement
  fixup `7f03bb04`); all independently reviewed. Final local integrated validation on
  `7f03bb04` is recorded in `docs/testing.md`, `OVERNIGHT_REPORT.md`, and `PROJECT_STATE.md`;
  `a96c7daf` published `7f03bb04` and hosted Maestro `49971125269` passed; Android validation
  `49971125076` hit a self-hosted Gradle-daemon failure addressed by reviewed CI-only
  runner-memory hardening commit `57695868`, on which hosted Android validation
  `49978899648`, Maestro `49978899616`, and dependency verification `49978899658` all passed.
- [x] Local API 34 emulator instrumentation passed OSS/RS packaged-rclone startup/process
  tests on `7f03bb04`; local Maestro CLI 2.6.1 passed all five flows on the final APK.
- [x] Share/picker Compose host cleanup integrated (`336a6a35`, merged `d31e6396`):
  Compose breadcrumbs, Material 3 pull-to-refresh, obsolete picker layout and legacy host
  wiring removed; targeted tests/detekt/ktlint passed.
- [x] Root-module `:core:data:detekt` findings resolved (`b42c5afe`, merged `ea94b01c`) without
  config/threshold changes or new baseline entries.
- [x] Final documentation/checkpoint push (`a96c7daf`) and hosted Maestro verification
  (`49971125269` passed).
- [x] Hosted verification of CI-hardening commit `57695868` (Android validation
  `49978899648`, Maestro `49978899616`, dependency verification `49978899658` all passed).
- [ ] Remaining P3/advisory items, platform-only checks and blocked release/16 KB runtime
  validation listed below.

## Next sequence (priority order)

- [ ] **Validate the new UI fixes** in GitHub Actions. Keep all Maestro assertions.
  - [ ] Confirm `bb16c36f` displays "Select destination" before choosing the move target.
    Verify the toolbar title returns after closing search on phone and tablet.
  - [ ] Verify trigger creation, validation, editing, copying and deletion with the single
    "Description" field and the new assertion before keyboard dismissal.
  - [x] Verify picker root path fix `4c684775` plus path-alias sync reconstruction fix
    `f69fd3dc` end-to-end for `tasks` flow and `/sdcard/roundsync-task-file.txt` host check
    (hosted `d13a1b14`: Maestro `49704084363` passed; `checks/task-output.txt` = `task source
    fixture`, byte-identical to fixture; `sync.log` records
    `RS E2E Copy Task Edited sync successful`). Historical failures: `aa3a6b7a` lacked
    `4c684775`; `cc7f4278` still failed because `SyncWorker` reconstructed
    `RemoteItem(remoteId, remoteType, "")` without `isPathAlias`.
  - [x] Rerun all five hosted Maestro flows and Android validation on `d13a1b14`: Maestro
    `49704084363` success (`smoke`, `local-files`, `tasks`, `triggers`, `remotes` each
    `tests="1" failures="0"`), Android validation `49704084526` success (instrumentation
    skipped no KVM). Dependency verification not triggered on this push (no dependency/build
    paths changed; last pass `49653745756` on `62017b12`).
  - [x] Hosted Android validation on `cc7f4278` (`49698594120`) succeeded with instrumentation
    skipped because KVM is unavailable; hosted Maestro `49698594127` all five flows passed but
    task host checks failed (fix `f69fd3dc` subsequently hosted-verified on `d13a1b14`).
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
  - [x] Step 2: Compose Material 3 shell/drawer/scaffold + `ExplorerChrome` bridge;
    preserve nav/config/back contracts (`074b2d8a`, `5f303d86`, `3ecbee2b`; hosted Maestro
    passed on baseline `4e089f05`). Legacy compatibility chrome remains for existing
    test/Maestro selectors.
  - [x] Step 3: immutable `ExplorerUiState`/reducer/ViewModel + Compose explorer; listener/
    duplicate thumbnail guards, off-main sorting/filtering, per-row anchored menus,
    safe thumbnail cleanup, full filename semantics and scroll retention (`26f168fd`,
    `ec7c4a3b`, `94f00f7d`). P3 UI-level menu/scroll/long-filename tests remain advisory.
  - [x] Picker root legacy `/UUID` mapping to local alias root (`4c684775`) and local path-alias
    catalog rehydration for sync tasks (`f69fd3dc`) with regression tests; hosted Maestro
    passed on `4e089f05` and overnight checkpoint results are recorded in the report.
  - [x] Step 4: Share/RemoteFolderPicker Compose host cleanup (`336a6a35` merged
    `d31e6396`): Compose breadcrumb row, Material 3 pull-to-refresh, obsolete
    `fragment_remote_folder_picker_list.xml` removal; on-device rotation instrumentation
    remains a follow-up.
  - [ ] Steps 5–6: SAF/VCP/RCD ownership remediation is integrated, with larger
    decomposition follow-ups remaining; remove obsolete adapters/preferences/resources after
    reference verification; legacy compatibility chrome cleanup requires hosted Maestro/device
    replacement validation.
  - [x] Resolve all weighted `:app:detekt` findings without config/threshold changes or new
    baseline entries (only 11 stale onboarding entries pruned in `72e26024`); revisit narrow
    boundary suppressions only with architecture work.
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
