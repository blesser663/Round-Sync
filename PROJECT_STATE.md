# PROJECT STATE

Updated 2026-12-20 after the Wave14 modernization checkpoint on top of `2d09373a`
(Wave13 full/quick validation passed on earlier checkpoints; Wave14 quick and full validation
status is recorded below).
Branch: `modernization/2026` (single remote development branch; never merge into `master`
without explicit approval; never force-push; do not create remote WIP branches).
Repository: `https://github.com/blesser663/Round-Sync.git`
Authoritative handoff: [`CODEX_HANDOFF.md`](CODEX_HANDOFF.md), with architecture plan in
`docs/architecture-migration.md`, prioritized work in `TODO.md`, validation instructions in
`docs/testing.md`, and session evidence in `OVERNIGHT_REPORT.md`.

## 2026-12-20 Wave14 modernization checkpoint (`f4f28338` + docs)

- Five independently reviewed wave14 slices integrated: shell pinned-remote/shortcut
  coordinator (`eb689ad8`); explorer overlay state + directory snapshot/search-index
  consistency (`365614e6`); RCD `SyncOutputCoordinator` extraction (`78146cbd`); Material 3
  dialog accessibility/adaptive refinement (`101406ad`); remote folder picker host search
  wiring (`9f92b779`). Log filtered-empty focus/layout fix (`13a7dd7c`) avoids dynamic ancestor
  scroll modifiers and passes device Maestro filter/clear flows. Thread-safe test command
  snapshots (`f4f28338`) fix a full-suite lifecycle-test race.
- Verification: targeted OSS+RS log suites 42 tests pass; full OSS app unit run 2,167 tests
  passed except the fixed test race; per-slice targeted/full OSS/picker checks and
  detekt/ktlintChanged passed in isolated worktrees. After screenshots: 37 PNGs under
  `/tmp/opencode/w13/shots-after/` (`build/w13-shots-after/` copy); baseline
  `/tmp/opencode/w13/shots-baseline/`. Cold start 10 quiet runs median 1372.0ms (min 1137ms,
  max 1421ms) vs baseline 8 runs median 1328.5ms (min 1107ms, max 1368ms).
- Fresh `tools/validate.sh quick` passed all steps on `f4f28338`
  (`build/local-validation/20261220T185657Z/`, 695s); fresh full validation pending final
  handoff run. See `CODEX_HANDOFF.md` for authoritative final evidence and blockers.

## 2026-12-20 Wave13 modernization checkpoint (`2d09373a`)

- Starting-tree `61d8f860` passed fresh `tools/validate.sh full` (all 17 steps, including five
  Maestro flows; `build/local-validation/20261220T152934Z/`). Wave13 commits pushed
  fast-forward from `61d8f860` to `2d09373a` and remote SHA verified.
- Explorer search feedback/counts and clear-search empty actions, stale scroll-restore guard,
  and interaction regression tests (`e617498a`, `0c09e2ed`); log Clear filters action
  (`0137bb33`); sharing modal focus/accessibility and stale cache fixes (`c9402fea`).
- `VirtualContentProvider` query/catalog extracted into `ProviderQueryCoordinator`,
  `ProviderCatalogRefresher`, and `ProviderProjections` (`62c6dda7`, `564e9de3`); mutation
  decomposition remains follow-up.
- Integration fixes (`2d09373a`): API 23 accessibility-focus compatibility, detekt helper
  extraction, grouped explorer empty-state semantics, deterministic Robolectric layout/semantics
  assertions without weakening coverage.
- Independent review: mergeable, no P1/P2 findings, one P3 vertical-centering advisory for
  normal-height filtered log empty state. Fresh `tools/validate.sh quick` passed on `2d09373a`
  (`build/local-validation/w13-quick`). Final full gate, matching screenshots, and cold-start
  remeasurement are recorded at handoff.

## 2026-12-19 modernization session (`modernization/2026`; fresh full validation passed on `2a12f0d7`)

- Session window: started `2026-12-19T18:37:30Z`; deadline `2026-12-20T04:37:30Z`.
  Single development branch `modernization/2026`; fast-forward pushes only, no remote WIP
  branches, `master` untouched, `.github/workflows` untouched, and no SDK/flavor/ABI/rclone/
  signing/identity/dependency/schema changes.
- Baseline repair commit `4b89c09b` (`Repair baseline whitespace and stale test expectations`)
  pushed fast-forward from `5288bf17`; fresh `tools/validate.sh quick` passed on it
  (`build/local-validation/quick13`, 558s).
- Four independently reviewed slices delivered and merged fast-forward/fast-forward-merge:
  - **Shell/Explorer (`2324b9c0`, `d593729c`, `ae99f148`)** — Compose `MainShellTopBar` /
    `ShellChromeController` are the sole visible toolbar, search and breadcrumb owner; removed
    `XmlExplorerChrome`, the hidden XML search/breadcrumb mirror in `shell_legacy_app_bar.xml`
    (phone + `sw720dp`), legacy `ToolbarSearchBar`/`BreadcrumbView`/`CrumbView` classes and
    layouts, orphaned pill/breadcrumb styles/strings/colors/dimens and stale detekt baseline
    entries. Retained the hidden AppBarLayout/Toolbar for AppCompat options-menu state,
    drawer/`nav_view`, locked-config views and stable automation resource IDs (`ids.xml`).
    Added Compose search IME `ImeAction.Search` + keyboard action clearing focus/hiding the
    keyboard while keeping search active; focus/IME/back/rotation/shortcuts/menu/pinned-remote
    and locked-config coverage migrated to the visible Compose UI. `AccessibilityLayoutTest`
    now measures the production Compose top bar; `FileExplorerFragmentLifecycleTest` uses real
    measured viewport heights and includes a short-phone (`w360dp-h360dp`) menu reachability
    test; breadcrumb path/removal parity matrix restored in `ShellBreadcrumbsTest`.
  - **Sharing (`6fa4fd86` previous wave12 decomposition merge, `e70b5652`, `35f984e2`,
    `602d788c`, merged as `2555b823`)** — `SharingActivity` delegates to focused collaborators
    (`ShareFileStager`, `ShareCopyCoordinator`, `SharePreflightController`,
    `ShareUploadProgressPresenter`, `SharingUploadCoordinator`, `SharingSession`,
    `SharingHostChrome`, `SharingStatusStateStore`, `StagedFileRegistry`). Visible Blue status
    overlay shows destination, preparation count/current file, upload wait/start, cancel and
    actionable duplicate-name/permission-loss/copy/enqueue/preflight errors with stable
    `sharing_status_*` tags. Terminal failures persist across rotation/session recreation
    (including `PreflightFailed` during in-flight copy), suppress background loading/retry
    loops until Retry, and show a full-size pointer-consuming modal scrim that disables/blocks
    the underlying fragment, focus and top-bar actions. Empty upload queues become visible
    enqueue failures rather than silent finish; progress handles are obtained only after
    liveness/early-abort gates; pre-enqueue cancellation discards the claimed staged file and
    never re-tracks/enqueues twice; queued files are not deleted by cancellation. Fixed the
    racy `ShareFragmentLifecycleTest` command-list iteration under synchronization.
  - **Adaptive UX (`1c605230`, `f039f95b`, merged as `e17cb225`)** — `TriggerTimeSection` uses
    `rememberSaveable` dialog state and a `TriggerTimePickerStateSaver`
    (`hour`/`minute`/`is24hour`) so unconfirmed selections survive recreation/rotation,
    Cancel discards without applying, Select applies the restored selection, and drafts are
    preserved. Shared `core:designsystem` `RoundSyncAlertDialog` now uses full-window
    safe-drawing/IME-aware layout with icon/title/body in a weighted scrollable region,
    fixed wrapping `FlowRow` actions, centered width cap, and M3 `bodyMedium` text style.
    File picker/Explorer row metadata wraps, empty/error states scroll, and truncating
    `maxLines`/ellipsis removed from validation summaries/editor picker/button labels.
    `TriggerTimeDialogStateTest` (5) and `AdaptiveLayoutRegressionTest` (14) cover rotation,
    24-hour saver, wide minute restore, Cancel/reopen, compact/wide/large-font/dark/IME
    layouts, action bounds/clickability and retry bounds.
  - **Performance (`e97534a0` previous wave11 merge, `7fdd232d`, `ce63f75c`, `e9ef5497`,
    merged as `ccc6962d`)** — ported picker decomposition
    (`RemoteFolderPickerContentPreparer`/`Initializer`/`ListingSupport`) and fixed cached
    navigation/preparation races: cached content publishes immediately; sort-only cached
    writes preserve `savedAt` (`DirectoryObject.setContent(..., refreshTimestamp = false)`)
    in picker, Explorer and share/remote destinations; fresh listings still refresh timestamps;
    silent refresh failures cancel preparation, advance epochs and reapply pending search
    queries; restored search preserves user selections made while loading; equal replacement
    listings emit via `UiState.contentRevision`; Explorer search index ownership checked.
    `docs/perf-search-s13.md` records honest desktop-JVM-only measurements: indexed search
    filtering ~1.86x faster on 48 items and ~2.07x on 1024 items with ~67–71% fewer
    bytes/query vs the legacy control in the same runs; sort path unchanged (existing
    microbenchmark shows 1.4x–4.3x vs legacy comparators). Device/Macrobenchmark results are
    not claimed.
- **Validation state**: fresh `tools/validate.sh quick` passed after each integration:
  `quick14` on `ae99f148` (627s), `quick15` on `2555b823` (614s), `quick16` on `ccc6962d`
  (581s), `quick17` on `e17cb225` (593s; app OSS/RS 302 suites/2104 tests each, core:data
  8/49, core:process 5/72, feature:explorer 5/37, safdav 4/295, all 0 failures/errors/skipped).
  The first fresh full run `full1` on `e17cb225` passed base steps and failed only in
  `jvm-tests-fresh` on a test-isolation flake in `DirectoryViewModelListingTest` (canceled
  listing job resuming on Main after test return; 2104 OSS tests, 1 failed; later steps did
  not run). Test-only fix `6790a186` awaits canceled job completion in both cancellation
  tests (5 repeated targeted runs, detekt/ktlintChanged passed, independently reviewed no
  blocking findings). Fresh `full2` on `6790a186` passed every non-Maestro gate (base
  harnesses, six fresh JVM tasks, detekt/ktlintChanged, Kover OSS/RS, lint OSS/RS, debug APKs,
  AndroidTest/benchmark assemblies, native build/reassembly, strict 16 KB verification, and
  OSS/RS instrumentation), but `maestro-flows` failed `tasks` and `triggers`: the DB held the
  edited title while the modernized task list rendered the old title, and row titles were
  truncated to one line. Investigation proved two product regressions in the modernized UI:
  `TaskListScreen` cached `filteredTasks` with `remember(state.tasks, state.remoteFilterId)`
  while `Task` is a data class whose equality only compares `id`, so refreshed same-id tasks
  never invalidated the cache; and Task/Trigger/Log row titles used `maxLines = 1` with
  ellipsis. Commit `2a12f0d7` adds `state.revision` to the cache key, removes single-line
  title/target truncation so long text wraps, and adds a same-id edit-propagation Compose test
  plus three large-font wrapping regression tests (17 adaptive layout tests total). Targeted
  tests and `:app:detekt ktlintChanged` passed; independent review found no blocking findings
  (mergeable; low-severity advisory follow-ups noted below). Fresh full `full3` on `2a12f0d7`
  passed all 17 steps in 2,457s (`build/local-validation/full3`): six fresh JVM tasks (app
  OSS/RS 302 suites/2,108 tests each; `:core:data` 8/49; `:core:process` 5/72;
  `:feature:explorer` 5/37; `:safdav` 4/295; 0 failures/errors/skipped), detekt/ktlintChanged,
  Kover OSS/RS verify, lint OSS/RS, both debug APKs, AndroidTest/benchmark assemblies, native
  build/reassembly, strict 16 KB verification for all ABIs/universal in OSS and RS, OSS/RS
  instrumentation (26 tests each, `NativeStartupTest.startsOn16kPages` skipped on the 4 KB
  image), all five Maestro flows (`smoke`, `local-files`, `tasks`, `triggers`, `remotes`),
  plus Python (35), validation-scope (19) and Maestro host-check (17) tests. Source/test tree
  `2a12f0d7` was pushed fast-forward to `origin modernization/2026` and local/remote
  SHA/tree verified; docs-only handoff commit follows. Post-change screenshots captured at
  `/tmp/opencode/s13/post-shots/{s13-main,s13-search,s13-trigger-time}.png` alongside baseline
  `/tmp/opencode/s13/baseline-shots/{current,main,shell}.png`.
- **Advisory follow-ups (non-blocking, review of `2a12f0d7`)**: `TaskRemoteFilter` still keys
  a `remember` on `state.remotes`/`state.tasks` (same id-only equality hazard when deriving
  fallback filter options); `TriggerEditorScreen` keys task-title dropdown on `state.tasks`
  (latent because editor loads tasks once); `LogScreen` still carries title-overflow/reveal
  plumbing after wrapping titles (benign dead path); optional ViewModel test asserting
  `revision` increments on refresh/copy/delete.
- **Preserved**: all existing worktrees/branches (including `wave3/safdav-verify` and the
  `s13/*` slice worktrees at their reviewed commits), `/tmp/opencode` baseline/experiment
  worktrees, and `.tmp-mockups/`; no force-push, no branch deletion, no generated/private
  files committed.

## 2026-12-18 final tree (`d4d19888`; owner-requested push-and-stop ~10:10 UTC)

- Final code/script tree `d4d19888` (`Assert keep-saved onboarding action does not write again`)
  on `modernization/2026`; commits above `3faf29d0`: `4256acd2` (compact dialog tap-outside
  dismissal/header pinning, banner FlowRow, dialog bounds/callback test, lint warning removal),
  `04c89f6b` (keep-saved after failed upgrade reset test), `8eea99eb` (`tools/validate.sh`,
  including review P2 failure-propagation/preflight fixes), `d4d19888` (updateAttempts
  assertion). Docs-only handoff commit follows.
- **GitHub Actions**: permanently disabled by owner decision; do not investigate, dispatch, or
  wait for hosted runs. Existing `.github/workflows` are preserved. Local validation is
  authoritative: `tools/validate.sh quick` during work, `tools/validate.sh full` before handoff.
- **Validation status**: fresh full local validation passed on earlier `b1ab02d3` (all gates
  recorded in the historical section below). `tools/validate.sh quick` passed at 10:02 UTC on the
  initial script version. A final fresh `tools/validate.sh full` run started at 10:06 UTC on
  `d4d19888`; base steps passed (preflight, shell-syntax, git-diff-check, python-tools-tests,
  validation-scope-tests, maestro-host-checks) and `jvm-tests-fresh` was in progress when the
  owner requested push-and-stop; it was terminated. Full validation of `d4d19888` is
  **pending** (run `tools/validate.sh full`). Independent re-review confirmed no P1/P2 remain
  after `8eea99eb`; P3 advisories only.
- **Blocked/pending**: final-tree full validation; release/minified builds (absent keystore),
  16 KB runtime image, device Macrobenchmarks, real DocumentsProvider SAF scenarios,
  TalkBack/localization device review. `.tmp-mockups/`, preserved branches/worktrees,
  compatibility, signing, data untouched; fast-forward pushes only.

## 2026-12-18 continued session final tree (`b1ab02d3`; historical)

- Final code tree `b1ab02d3` (`Test trigger scheduling failure retry without duplication`),
  pushed fast-forward to `origin modernization/2026` at `2026-12-18T09:31:33Z`; remote SHA
  verified `b1ab02d3385eca043e4d3005042054d1fdb3ce35`. Docs-only handoff commit follows with
  identical code tree.
- New commits over previous tree `ff91b4ef`/`ac0d6f63`:
  - `930cf223` Clear idle pull-to-refresh progress semantics;
  - `c8eda0ff` Mark active refresh progress indeterminate;
  - `978f62c5` + `b4b5ee91` Explorer move destination failure recovery (UI disable/restore/clear
    error on Back/Cancel; ViewModel guards QueueMove; Compose + legacy XML action disabling);
  - `bdb62f33` + `b1ab02d3` Trigger editor keeps `saving` true through scheduling; double-save
    deterministic test; scheduling-failure retry preserves stored ID and avoids duplication;
  - `564eff30` + `59e2124d` Onboarding update preference persistence, accessible error banner
    with Retry and Keep saved setting (clears error, preserves saved value, allows completion),
    rapid-toggle/rotation/upgrade/recovery/persistent-failure tests;
  - `c30fe233` + `a2604c2f` Compact trigger time dialog uses `TimeInput` under 640 dp and an
    explicit vertical dial otherwise; compact mode is a full-screen scrollable safe/IME-inset
    dialog with header actions so Cancel/Select stay above the IME (verified on emulator
    landscape with `mInputShown=true`, actions y=131..192 above IME top y=502; tall mode keeps
    `AlertDialog` + vertical dial).
- **Fresh local evidence on `b1ab02d3`** (logs under `/tmp/opencode/`):
  - Six JVM tasks `--rerun-tasks -x :rclone:buildAll` (`lead-jvm-fresh2.log`): **BUILD
    SUCCESSFUL in 5m09s**, 205/205 tasks executed. App OSS and RS each **227 suites / 1672
    tests**, 0 failures/errors/skipped; `:core:data` 8/49; `:core:process` 5/72;
    `:feature:explorer` 4/32; `:safdav` 4/295; all 0 failures/errors/skipped.
  - Static/Kover/lint fresh (`lead-static-kover-lint-fresh2.log`, `KTLINT_BASE=4e089f05`):
    **BUILD SUCCESSFUL in 6m39s**, 372/372 tasks executed — detekt (five modules),
    ktlintChanged, Kover XML/HTML/Verify OSS+RS, lint OSS+RS all passed. Lint: **0 errors / 467
    warnings** each (2 info; new warnings are two `MissingTranslation` entries for new onboarding
    strings). Kover instruction/line/branch: `:app` OSS 69.67/72.95/59.65%, RS
    69.67/72.95/59.64%; `:core:data` 80.21/84.41/62.18; `:core:process` 87.70/85.99/66.67;
    `:feature:explorer` 92.31/90.15/83.06; `:safdav` 63.37/68.44/56.77. Threshold/config
    unchanged.
  - Debug assemblies fresh (`lead-assemble-debug-fresh2.log`): **BUILD SUCCESSFUL in 2m41s**,
    182/182 tasks executed; OSS/RS each 5 APKs (four ABIs + universal).
  - AndroidTest/benchmark assemblies fresh (`lead-assemble-tests-bench-fresh2.log`): **BUILD
    SUCCESSFUL in 4m37s**, 495/495 tasks executed.
  - Native fresh (`lead-native-fresh2.log`): `:rclone:buildAll --rerun-tasks` **BUILD
    SUCCESSFUL in 40s**, 8/8 tasks; split OSS/RS reassembly 27s each after clearing generated
    JNI/APK outputs, APK hashes identical before/after; strict `tools/verify_native.py ...
    --require-16k` exited 0 for OSS and RS, minimum PT_LOAD alignment **16384** for all ABIs +
    universal APKs.
  - Python/shell: tools unittest discovery 35 OK, validation-scope 19 passed, Maestro host
    checks 11 passed, `bash -n .maestro/run.sh`, `git diff --check` clean.
  - Instrumentation API 34 `tests34` (OSS/RS): **26 tests each, 0 failures, 0 errors, 1 skipped**
    (`NativeStartupTest.startsOn16kPages` on 4 KB image).
  - Five Maestro flows fresh (`lead-maestro-fresh2.log`): `smoke` (1m22s), `local-files`
    (2m01s), `tasks` (1m42s), `triggers` (1m31s), `remotes` (1m29s) all **passed** with
    host/crash/ANR checks clean.
  - Screenshots: `/tmp/opencode/rs-blue-ui-screenshots/` (dark/light/large-font/landscape
    trigger time dialog before/after, retained-scroll dark editor return) and IME proof
    `/tmp/opencode/ime-landscape-dialog.png` → `/tmp/opencode/time-dialog-ime-fix2.png`
    (`ime-q4.png` after Select).
- Independent review: final follow-up review reported **no P1/P2**; P3 advisories only
  (tap-outside dismissal lost in full-screen dialog; header can scroll under extreme constraints;
  banner action row may ellipsize narrow/large font; bounds/IME test gap). Details in
  `OVERNIGHT_REPORT.md`.
- **Workflow decision (2026-12-18, permanent)**: GitHub Actions is disabled for this
  repository by GitHub, and the owner has decided to continue without it. Stop investigating
  availability, dispatching workflows, or waiting for hosted runs; existing `.github/workflows`
  files are preserved for potential future use. Local validation via `tools/validate.sh` is the
  authoritative quality gate (`quick` during development, `full` before handoff/push).
- **Historical hosted CI context (do not investigate)**: pushes for `a2604c2f`/`b1ab02d3`
  created 0 runs/check-runs and manual dispatch returned HTTP 422 "Actions has been disabled
  for this repository"; latest observed runs remain on `1355e8d1` (Android validation
  `50187778824` failure, Maestro `50187778934` success). Last fully hosted-green checkpoint
  remains `57695868`.
- **Blocked/pending**: release/minified builds (absent keystore), 16 KB runtime image, device
  Macrobenchmarks, real DocumentsProvider SAF scenarios, TalkBack/localization device review.
  `.tmp-mockups/`, preserved branches/worktrees, compatibility, signing, data untouched; only
  fast-forward pushes.

## 2026-12-18 prior session final tree (06:50Z; historical)

- Final code tree: `ff91b4ef` (`Restore editor card insets and hide resting refresh indicator`),
  pushed fast-forward to `origin modernization/2026` at `2026-12-18T03:15:09Z`; remote SHA
  verified as `ff91b4ef1b8759146734ce7cdb208965f09b4f9c`. A docs-only handoff commit follows.
- Continued modernization landed above `9ffa47a7`/`7f03bb04`: Wave 7 coordination/architecture
  decomposition (workers/SAF/RCD/services, sync output policy, explorer thumbnail coordinator),
  Blue Material 3 design system + Compose shell/navigation + explorer chrome, explicit editor
  validation/failure/error accessibility, explorer/picker recovery and failed-listing caching
  fix, startup recovery hardening (`cab352f3`), Robolectric lifecycle/DataStore/lock isolation
  and animation policy fixes, and final visual fixes (`ff91b4ef`: editor card horizontal insets
  restored; resting pull-to-refresh indicator ghost hidden in all four pull-to-refresh screens).
- Scope was frozen after `cab352f3`, then two visual-validation regressions found in review were
  fixed in `ff91b4ef`:
  - `SettingsSection` uses zero content padding by design; raw notes, `PickerField`, and filter
    controls now apply `RoundSyncSpacing.CardHorizontal` in `TaskEditorScreen.kt`,
    `TaskEditorFilterControls.kt`, and `TriggerEditorTaskSection.kt`; regression assertions
    folded into existing `BlueUiEditorPickerConsistencyTest` validation tests.
  - `PullToRefreshIndicator.kt` applies `graphicsLayer` alpha `0f` at rest (`1f` only while
    refreshing or progress > 0) in `ExplorerScreen`, `RemoteDestinationScreen`,
    `RemoteFolderPickerScreen`, and `ShareDestinationScreen`.
- **Fresh local evidence on `ff91b4ef`** (logs under `/tmp/opencode/logs/`):
  - Six JVM tasks `--rerun-tasks -x :rclone:buildAll` (`fix5-jvm-fresh.log`): **BUILD SUCCESSFUL
    in 5m 20s**, 205/205 tasks executed. App OSS and RS each **222 suites / 1644 tests**, 0
    failures/errors/skipped; `:core:data` 8/49; `:core:process` 5/72; `:feature:explorer` 4/32;
    `:safdav` 4/295; all 0 failures/errors/skipped.
  - Static/Kover/lint fresh (`fix5-static-only-fresh.log`): **BUILD SUCCESSFUL in 7m 24s**,
    292/292 tasks executed — detekt (five module tasks), ktlintChanged (`KTLINT_BASE=4e089f05`),
    Kover XML/HTML/Verify OSS+RS, lint OSS+RS (**0 errors / 465 warnings** each) all passed.
    Kover instruction/line/branch: `:app` OSS 69.18/72.67/59.42%, RS 69.18/72.67/59.43%;
    `:core:data` 80.21/84.41/62.18; `:core:process` 87.70/85.99/66.49; `:feature:explorer`
    92.31/90.15/83.06; `:safdav` 63.37/68.44/56.77 (app values fresh on `ff91b4ef`; module values
    from generated evidence-only reports on unchanged module sources since `cab352f3`).
  - Debug assemblies fresh (`fix5-debug-assemble-fresh.log`): **BUILD SUCCESSFUL in 2m 47s**,
    182/182 tasks executed; OSS/RS each 5 APKs (four ABIs + universal).
  - AndroidTest/benchmark assemblies fresh (`fix5-testbench-assemble.log`): **BUILD SUCCESSFUL in
    4m 45s**, 495/495 tasks executed (`assembleOssDebugAndroidTest`, `assembleRsDebugAndroidTest`,
    `assembleOssBenchmark`, benchmark OSS/RS).
  - Native fresh (`fix5-native-fresh.log`): `:rclone:buildAll --rerun-tasks` **BUILD SUCCESSFUL
    in 41s**, 8/8 tasks; reassembly (`fix5-reassemble-after-native.log`) **16s**, fingerprints
    unchanged (APK hashes identical); strict `tools/verify_native.py ... --require-16k` exited 0
    for OSS and RS, minimum PT_LOAD alignment **16384** for all ABIs + universal APKs.
  - Python/shell: tools discovery 35 tests OK, sync harness 28 OK, validation-scope 19 passed,
    Maestro host checks 11 passed, `bash -n .maestro/run.sh`, `git diff --check` clean.
  - Instrumentation API 34 `tests34` (OSS/RS): **26 tests each, 0 failures, 0 errors, 1 skipped**
    (`NativeStartupTest.startsOn16kPages` on 4 KB image).
  - Maestro CLI 2.6.1 full `.maestro/run.sh` on final APK (`fix5-maestro.log`): all five flows
    (`smoke`, `local-files`, `tasks`, `triggers`, `remotes`) **passed** with host/crash/ANR checks.
  - JVM `DirectoryOrganizerMicrobenchmark` fresh (`fix5-microbenchmark.log`): 48-item sorts
    1.43x–2.23x faster; 1024-item sorts 1.41x–2.67x faster; allocations reduced. Device
    Macrobenchmark remains pending.
  - Visual matrix screenshots under `build/maestro-matrix/` (wide, large font, rotation, keyboard
    open, light/dark, normal editor, picker/indicator) and before/after pairs under
    `build/maestro-compare/`; details/root causes in `OVERNIGHT_REPORT.md`. The dark-theme
    matrix flow captured its four themed screens then stopped at a back-to-editor `Title`
    visibility assertion because the editor retained scroll position; separate `trigger-dark`
    passed and captured trigger dark screens.
  - Independent review of final fixes: no P0/P1/P2 regressions; advisories only (see
    `OVERNIGHT_REPORT.md`).
- **Hosted CI**: latest observed runs on `1355e8d1`: Android validation `50187778824` failed
  (two assertions + 8-minute JVM timeout after 1367 tests; root causes addressed by
  `26722a46`/`4738c048`/`c7399b49`/`66bd288a`), Maestro `50187778934` passed. No runs were
  created for `cab352f3` or `ff91b4ef`; manual dispatch returned HTTP 422
  `Actions has been disabled for this repository`. Hosted validation of final `ff91b4ef` is
  **pending/unavailable**; local fresh gates above are the validation of record. Last fully
  hosted-green checkpoint remains `57695868` (runs `49978899648`, `49978899616`, `49978899658`).
- **Blocked/pending**: release/minified builds (absent keystore), 16 KB runtime startup (no 16 KB
  image), device Macrobenchmarks, real DocumentsProvider SAF scenarios, TalkBack/localization
  device review. Low-priority advisories: settings lock reset old-writer cancellation, failed
  onboarding opt-in write UI/storage mismatch, global/order-dependent Compose reset policy,
  pull-to-refresh semantics at rest, dark-theme matrix selector retained-scroll assumption,
  container cgroup `pids.max=2048` tightness for full Robolectric suite.

## Current state (2026-12-17 checkpoint history)

- Published baseline at recovery: `origin modernization/2026` = `4e089f05` (hosted Maestro
  `49927629566` passed all five flows; Android validation `49927629725` failed only
  `RemoteListDialogsTest` dispatcher isolation, fixed in `94ed3dd6`).
- Integrated overnight code tree: `7f03bb04` (`Move onboarding resource-id helper to satisfy
  detekt`), on top of `fbea8a45` (`Restore legacy onboarding resource ids for UI automation`),
  `733d910b` (`Ensure diagnostic reader await returns after thread exit`), picker merge
  `d31e6396`, and published documentation checkpoint `1fbcb777`. It fixes both hosted failures
  observed on `1fbcb777`: the reader-thread shutdown race in `StreamingProcessTest`
  (`733d910b`) and missing legacy AppIntro resource IDs in Compose onboarding used by Maestro
  (`fbea8a45`); `7f03bb04` moves the helper to satisfy detekt without behavior change. The
  docs-only reconciliation commit `a96c7daf` was pushed fast-forward to
  `origin modernization/2026` at `03:52:15Z`; CI-hardening commit `57695868` (lowering the
  Gradle heap on 7000–11999 MiB self-hosted runners to leave room for the 2g test JVM after
  hosted Android validation hit a Gradle-daemon failure on the 7.8 GiB runner, plus doc
  reconciliation) was pushed fast-forward at `04:50:56Z`. Hosted runs on `57695868` all
  passed: Android validation `49978899648`, Maestro UI smoke `49978899616`, and dependency
  verification `49978899658`.
- The branch is ahead of `4e089f05` with all audit remediations and modernization work below.
  It has not been merged to `master`, force-pushed, or pushed to any WIP remote branch.
- Preserved contracts: app/application identity, signing identity, provider authorities,
  SQLite data/upgrade compatibility, backup compatibility, minSdk 23, compile/targetSdk 34,
  OSS/RS flavors, four ABIs plus universal APK, rclone 1.71.0, and native bundled execution.
  No dependency, Gradle wrapper, `rclone/` build, SDK/ABI, flavor, app identity, or signing
  changes were made since `4e089f05`; the only CI change is the self-hosted
  `.github/scripts/runner-limits.sh` heap threshold follow-up. The overnight A1 remediation raises Room schema 7→8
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

## Validation evidence (2026-12-17 checkpoint `7f03bb04`; superseded by 2026-12-18 section above)

### Fresh local results

- Six JVM test tasks with `--rerun-tasks -x :rclone:buildAll`: **BUILD SUCCESSFUL in 4m31s**,
  205/205 actionable tasks executed:
  - `:app:testOssDebugUnitTest`: 196 suites / **1506 tests**, 0 failures, 0 errors, 0 skipped.
  - `:app:testRsDebugUnitTest`: 196 suites / **1506 tests**, 0 failures, 0 errors, 0 skipped.
  - `:core:data:testDebugUnitTest`: 8 suites / **49 tests**, 0 failures/errors/skipped.
  - `:core:process:testDebugUnitTest`: 5 suites / **72 tests**, 0 failures/errors/skipped
    (includes new `awaitDiagnosticReaderReportsTimeoutUntilBlockedReaderExits`).
  - `:feature:explorer:testDebugUnitTest`: 4 suites / **32 tests**, 0 failures/errors/skipped.
  - `:safdav:testDebugUnitTest`: 4 suites / **295 tests**, 0 failures/errors/skipped.
- Static/Kover/lint/assemblies combined: **BUILD SUCCESSFUL in 3m4s**, 742 actionable tasks
  (81 executed, 661 up-to-date):
  - `ktlintChanged` (`KTLINT_BASE=4e089f05`) executed fresh in the combined run and in a
    separate `detekt ktlintChanged --rerun-tasks -x :rclone:buildAll` run (BUILD SUCCESSFUL in
    24s, 10/10 actionable tasks executed on `7f03bb04`), and passed both times.
  - Detekt: module detekt tasks were UP-TO-DATE in the combined run; the separate
    `detekt ktlintChanged --rerun-tasks -x :rclone:buildAll` executed all five module detekt
    tasks fresh on the final code tree `7f03bb04` and passed in 24s (no weighted findings). No
    config/threshold changes or new baseline entries; only the 11 stale onboarding baseline
    entries were pruned in `72e26024`.
  - `:app:koverVerifyOssDebug` and `:app:koverVerifyRsDebug` executed fresh and passed (existing
    threshold unchanged). Reports measured: `:app` OSS instruction 66.40%, line 70.29%, branch
    57.16%; RS 66.40/70.29/57.13; `:core:data` 80.21/84.41/62.18; `:core:process`
    87.51/85.88/66.32; `:feature:explorer` 92.31/90.15/83.06; `:safdav` 63.37/68.44/56.77
    (instruction/line/branch; module gates not configured beyond app).
  - `:app:lintOssDebug` and `:app:lintRsDebug` executed fresh: **0 errors, 472 warnings** each
    (warnings remain).
  - Assemblies succeeded: `:app:assembleOssDebug`, `:app:assembleRsDebug`,
    `:app:assembleOssBenchmark` executed; `:app:assembleOssDebugAndroidTest`,
    `:app:assembleRsDebugAndroidTest`, `:benchmark:assembleOssBenchmark`, and
    `:benchmark:assembleRsBenchmark` UP-TO-DATE on unchanged inputs.
- Native build and strict APK packaging:
  - Earlier fresh `:rclone:buildAll --rerun-tasks` (Go 1.24.13) on `d31e6396` **BUILD
    SUCCESSFUL in 42s** (8/8 tasks executed) and reassembly after deleting stale generated JNI
    intermediates/APK outputs **BUILD SUCCESSFUL in 26s** remain valid because no rclone/native
    source changed.
  - Strict `tools/verify_native.py ... --require-16k` re-ran on the freshly rebuilt `7f03bb04`
    OSS and RS debug APK outputs and exited 0 for both; all four ABIs and both universal APKs
    report minimum PT_LOAD alignment **16384**.
- Local API 34 emulator (`tests34`, x86_64, 4 KB pages):
  - `:app:connectedOssDebugAndroidTest`: **26 tests, 0 failures, 0 errors, 1 skipped**
    (`NativeStartupTest.startsOn16kPages` requires 16 KB image); BUILD SUCCESSFUL in 26s.
  - `:app:connectedRsDebugAndroidTest`: **26 tests, 0 failures, 0 errors, 1 skipped**; BUILD
    SUCCESSFUL in 25s.
- Python/shell checks fresh on final tree `7f03bb04`: `tools/test_verify_native.py` (7
  tests) + `tools/sync_reliability/test_harness.py` (28 tests) pass; validation-scope shell
  tests (19) and Maestro host-check shell tests (11) pass; `.maestro/run.sh` `bash -n`
  passes; `git diff --check` clean.
- Local Maestro CLI 2.6.1 full `.maestro/run.sh` on the API 34 emulator: **passed all five
  flows** (`smoke`, `local-files`, `tasks`, `triggers`, `remotes`) and host/crash/ANR checks
  on the final `7f03bb04` APK.

### Hosted CI

- On published baseline `4e089f05`: hosted Maestro `49927629566` passed; Android validation
  `49927629725` failed only `RemoteListDialogsTest` (fixed in `94ed3dd6`).
- On published checkpoint `1fbcb777` (code `d31e6396`): Android validation `49963628257`
  failed only `StreamingProcessTest.repeatedAndConcurrentDestroyAreIdempotentAndBounded`
  (reader-thread shutdown race at `assertFalse(diagnosticReaderAlive())` immediately after
  `awaitDiagnosticReader`); fixed in `733d910b` with a regression test and local full gate.
  Maestro `49963628308` **failed** at `2026-12-17T03:12:49Z` in `smoke` with missing
  `.*:id/next` because the Compose onboarding migration no longer exposed legacy AppIntro
  resource IDs, cascading into all later flows; fixed in `fbea8a45` by restoring
  package-qualified legacy IDs (`next`/`done`/`back`/`title`/`description`/`image`) through
  Compose test tags with `testTagsAsResourceId` and explicit `ids.xml` entries, plus tests.
- Final code tree `7f03bb04` was published in docs-only checkpoint `a96c7daf` (fast-forward
  push `1fbcb777..a96c7daf`, remote HEAD verified with `git ls-remote`). Hosted Maestro UI
  smoke `49971125269` on `a96c7daf` **passed** (15m58s). Hosted Android validation
  `49971125076` attempt 1 **failed** at 04:12:32Z because the Gradle daemon disappeared during
  `:app:testOssDebugUnitTest` after ~12m (no assertion failure; core/feature/safdav tests had
  completed); attempt 2 was canceled after >25m in the JVM-test step; attempt 3 was superseded
  by a CI-only follow-up commit lowering the 7000–11999 MiB runner Gradle heap from 4096m to
  2560m (two independent reviews approved; local cold `:app:testOssDebugUnitTest
  --rerun-tasks` under `-Xmx2560m` passed in 3m41s, 122/122 tasks). That commit `57695868`
  was pushed fast-forward at `04:50:56Z` (remote HEAD verified with `git ls-remote`), and all
  three hosted workflows on it **passed**:
  - Android validation `49978899648` (job `android` 04:54:11–05:13:09Z, 18m58s; `BUILD_ARGS`
    `-Xmx2560m`; JVM tests BUILD SUCCESSFUL 3m43s; static/ktlint/Kover gates 1m; OSS/RS debug
    assemble + Android lint 12m58s; 16 KB packaging verification passed; instrumentation
    skipped because KVM is unavailable).
  - Maestro UI smoke `49978899616` (job `smoke` 16m22s, 04:50:59–05:07:21Z).
  - Verify dependency chain `49978899658` (job `verify-dependencies` 2m52s; no offending
    libs).
  A docs-only commit after `57695868` records these results and changes Markdown only.

### Pending / blocked

- Release/minified validation blocked by absent `app/.config/android/roundsync.keystore`.
- 16 KB runtime startup test blocked by absence of a 16 KB Android image/device (packaging/ELF
  strict verification passes).
- Hosted Android validation `49978899648`, Maestro `49978899616`, and dependency verification
  `49978899658` all passed on `57695868`; hosted Maestro `49971125269` on `a96c7daf` also
  passed; local Maestro CLI 2.6.1 full five-flow run passed on the final `7f03bb04` APK.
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
