# Round Sync modernization checklist

Branch: `modernization/2026` (never merged to `master` without explicit approval; never
force-push; no remote WIP branches). Baseline reference: `master` at `a58699ff`.

Preserved contracts: app/application identity, signing identity, provider authorities, SQLite
data, backup compatibility, minSdk 23, compile/targetSdk 34, both flavors, four ABIs plus
universal APK, and native rclone execution.

Authoritative final handoff: [`CODEX_HANDOFF.md`](CODEX_HANDOFF.md) (sections A–K), with detailed
state in `PROJECT_STATE.md`, prioritized work in `TODO.md`, architecture plan in
`docs/architecture-migration.md`, and test instructions in `docs/testing.md`.

## Continued modernization checkpoint (2026-12-19; fresh full validation passed on `2a12f0d7`)

- Branch `modernization/2026`; session window `2026-12-19T18:37:30Z`–`2026-12-20T04:37:30Z`.
  Baseline repair `4b89c09b` pushed fast-forward; final source/test tree `2a12f0d7` on top of
  reviewed slice integrations: shell `ae99f148`, sharing `2555b823`, performance `ccc6962d`,
  adaptive `e17cb225`, test flake fix `6790a186`, task-title/row-wrap fix `2a12f0d7`.
  `2a12f0d7` pushed fast-forward to `origin modernization/2026`; remote SHA/tree verified
  (`2a12f0d70019254bcd83808580b8e6e15728c880`, tree
  `34f67ce71a49e003569a06b0d8c948d2be3214e3`); docs-only handoff commit follows.
- Delivered (all independently reviewed; P1/P2 findings fixed and re-reviewed):
  - Shell/Explorer: Compose-owned visible toolbar/search/breadcrumbs; removed hidden XML
    search/breadcrumb mirror, `XmlExplorerChrome`, legacy breadcrumb/search classes and
    orphaned resources; retained hidden menu toolbar/drawer/locked-config/automation IDs;
    IME Search, focus/back/rotation, breadcrumb parity and measured viewport tests.
  - Sharing: staging/queue/preflight/progress/session collaborators; visible Blue multi-file
    destination/progress/cancel/actionable-error UX; terminal failure survival across
    rotation (including in-flight copy); modal blocked overlay; no duplicate enqueue/queued-file
    deletion; expanded duplicate/permission/cancellation/simultaneous/recreation tests.
  - Adaptive UX: saveable trigger time picker state (rotation restore, Cancel discards, draft
    preserved), shared `RoundSyncAlertDialog` safe-drawing/IME/weighted scrollable content/fixed
    wrapping actions/bodyMedium, wrapped metadata and removed truncation; 19 new adaptive/state
    tests.
  - Performance: picker decomposition and cached-navigation/search/selection races fixed;
    timestamp-preserving sort-only cached writes in picker/Explorer/destinations; index
    ownership; `docs/perf-search-s13.md` desktop-JVM-only measurements (indexed search
    ~1.86x @48 / ~2.07x @1024 items, 67–71% fewer bytes/query; sort path unchanged).
- Fresh quick gates passed on `4b89c09b`, `ae99f148`, `2555b823`, `ccc6962d`, `e17cb225`
  (`quick13`–`quick17`, 558–627s each; `quick17` app 302 suites/2,104 tests each flavor, all
  modules clean). Fresh `full1` on `e17cb225` stopped in `jvm-tests-fresh` on one
  `DirectoryViewModelListingTest` `Dispatchers.Main` reset race (1/2,104 OSS); fix `6790a186`
  awaits canceled listing jobs (5 repeated fresh targeted runs + detekt/ktlintChanged +
  review clean). Fresh `full2` on `6790a186` passed every non-Maestro gate but failed Maestro
  `tasks`/`triggers` because `TaskListScreen` cached `filteredTasks` on id-only-equal
  `Task` lists and Task/Trigger/Log titles were truncated to one line. Fix `2a12f0d7` keys
  the cache on `state.revision`, wraps titles/targets, and adds same-id refresh + 3 wrapping
  regression tests (17 adaptive layout tests); targeted tests + detekt/ktlintChanged +
  independent review (mergeable, only Low advisories) passed. **Fresh full `full3` on
  `2a12f0d7` passed all 17 steps** (2,457s, `build/local-validation/full3`): fresh JVM
  app OSS/RS 302 suites/2,108 tests each plus all module suites clean, detekt/ktlintChanged,
  Kover OSS/RS, lint OSS/RS, both debug APKs, AndroidTest/benchmark assemblies, native
  build/reassembly and strict 16 KB verification for all ABIs/universal in both flavors,
  OSS/RS instrumentation (16 KB startup test skipped on 4 KB image), all five Maestro flows,
  Python 35 / validation-scope 19 / Maestro-host 17 tests. Baseline screenshots
  `/tmp/opencode/s13/baseline-shots/`; post-change screenshots
  `/tmp/opencode/s13/post-shots/{s13-main,s13-search,s13-trigger-time}.png`.
- Preserved contracts/branches/worktrees/`.tmp-mockups/`; no dependency/wrapper/SDK/ABI/
  flavor/rclone/signing/identity/schema/workflow changes; no force-push/`master` merge.

## Final validation checkpoint (2026-12-18; historical)

- Final code tree: `ff91b4ef` (`Restore editor card insets and hide resting refresh indicator`),
  pushed fast-forward to `origin modernization/2026` at `2026-12-18T03:15:09Z`; remote SHA
  `ff91b4ef1b8759146734ce7cdb208965f09b4f9c`; docs-only handoff commit follows. Scope frozen
  after `cab352f3`.
- Delivered since `9ffa47a7`/`7f03bb04`: Wave 7 reliability/architecture/visual/shell/explorer/
  perf work (worker/SAF/RCD/services decomposition, sync output line policy, thumbnail
  coordinator, Blue Material 3 design system, Compose shell/navigation/explorer chrome),
  editor validation/failure/error accessibility, picker/explorer recovery + failed-listing
  caching fix, startup recovery hardening (`cab352f3`), Robolectric isolation + infinite
  animation policy fixes, and final visual fixes (`ff91b4ef`: editor card insets restored;
  resting pull-to-refresh indicator hidden in Explorer/RemoteDestination/RemoteFolderPicker/
  Share).
- Fresh local validation on `ff91b4ef` (details in `OVERNIGHT_REPORT.md`, `PROJECT_STATE.md`,
  `CODEX_HANDOFF.md` section H, `docs/testing.md`): six JVM tasks 205/205 (app OSS/RS 222
  suites/1644 tests each, all 0 failures/errors/skipped); static/Kover/lint 292/292 (lint 0
  errors/465 warnings each); debug builds 182/182; AndroidTest/benchmark assemblies 495/495;
  native build 8/8 + strict 16 KB verify 16384 for both flavors/ABIs; Python/shell harness
  tests; instrumentation OSS/RS 26 each (1 skipped 16 KB test); five Maestro flows passed;
  JVM microbenchmark passed; before/after pairs under `build/maestro-compare/` and matrix
  screenshots under `build/maestro-matrix/` inspected.
- Hosted CI for final `ff91b4ef` is pending/unavailable: no runs created for `cab352f3`/
  `ff91b4ef`; manual dispatch returned HTTP 422 "Actions has been disabled for this
  repository". Latest observed runs on `1355e8d1`: Android validation `50187778824` failure
  (two assertions + 8-minute JVM timeout after 1367 tests; addressed by later local commits),
  Maestro `50187778934` success. Last fully hosted-green checkpoint remains `57695868`.
- Preserved contracts/branches/`.tmp-mockups/`; no dependency/Gradle-wrapper/SDK/ABI/signing/
  flavor changes; no test/threshold/config weakening.

## Overnight checkpoint (2026-12-17; historical)

- Audit remediations A1–A6, B1–B4, C1–C5, D1–D2 are integrated on `modernization/2026` with
  independent reviews/verification; the living matrix and validation evidence are in
  `OVERNIGHT_REPORT.md` and the private operational notes.
- Integrated after the published `4e089f05` baseline:
  - Runtime guards for follow-up cycles, missing filters, remote deletion visibility and
    Compose test dispatcher fixes (`94ed3dd6`, `63f2d6b4`, `e79f83f9`, `2b0cdb29`, `fe51aeab`).
  - C2 bounded/lossless streaming stderr and process cleanup (`10793d24`).
  - C3 process ownership recovery and live-process tracking (`51580d1f`, `d904034b`,
    `e3b2293b`, `b7f89956`).
  - A1 explicit SFTP root-mode threading, legacy target/backup compatibility and hash fix
    (`de93f12d`, `e0404126`, including `11210f7f`/`b5d450cf`): Room schema 7→8 migration
    (`MIGRATION_7_8` adds `task_remote_root_mode`; schema `8.json`) and backup export/import/
    snapshot handling extended with legacy compatibility preserved; 10 migration tests pass.
  - A5 restore generation/quiesce/reconciliation (`c6861f9f`) and A5-P2 durable reconciliation
    marker/ephemeral generation binding (`6e12e726`).
  - A6 fail-closed unavailable managed storage (`6369a496`, `1f503aa0`).
  - C4 SAF provider hardening (`6180fba5`), C5 picker/sharing preflight async remediation
    (`08e83f24`, `126709f4`), D1/D2 harness and WebDAV campaign (`fb33856f`, `c234610a`).
  - M-polish (`533b2bc5`, `04c05e6f`, `885f39f5`), M-onboarding (`8f40f15f`, `e9126a40`,
    `beb794f1`), M-hosts (`23fb18ec`, `ac25927c`, `f1700277`), M-explorer (`94f00f7d`),
    M-theme (`89196124`, follow-up `5fd56275`).
  - Detekt cleanup and worker spawn concurrency fix (`73d66b38`, `d58562ef`, merged
    `6593d091`): all `:app:detekt` weighted findings resolved; rclone launch moved outside
    `ConfigurationGenerationGate` with generation validation and `lease.beginSpawn()`
    remaining inside the gate. Remaining root-module `:core:data:detekt` findings fixed in
    `b42c5afe` merged `ea94b01c`. No detekt config/threshold changes or new baseline entries;
    only 11 obsolete onboarding entries were pruned in `72e26024`.
  - Share/picker Compose host cleanup (`336a6a35` merged `d31e6396`): shared
    `RoundSyncBreadcrumbRow` in Compose, Material 3 pull-to-refresh, HTML layout removal, legacy
    `BreadcrumbView`/`SwipeRefreshLayout` host wiring removed; accessibility/semantics and host
    tests added (17 suites / 120 targeted tests passed, detekt/ktlint clean).
  - Hosted-failure fix `733d910b`: `awaitDiagnosticReader` joins the stderr reader thread within
    the timeout before reporting completion, fixing the single hosted JVM failure on
    `1fbcb777`/`d31e6396`; new blocked-reader timeout/termination regression test; independent
    review approved.
  - Hosted Maestro fix `fbea8a45`: Compose onboarding exposes legacy package-qualified resource
    IDs (`next`/`done`/`back`/`title`/`description`/`image`) with `testTagsAsResourceId` and
    explicit `ids.xml` entries, fixing the hosted `smoke` failure on `1fbcb777` (missing
    `.*:id/next`); tests updated/added; independent review approved.
  - Detekt fixup `7f03bb04`: moved `onboardingResourceIdTag` to `OnboardingResourceIds.kt` and
    shortened a test to keep detekt clean without behavior change; independent review approved.
- Local API 34 emulator instrumentation passed OSS/RS packaged-rclone startup/process tests on
  final code tree `7f03bb04`; local Maestro CLI 2.6.1 passed all five flows on the final APK.
  Published checkpoint `a96c7daf` (code `7f03bb04`) passed hosted Maestro `49971125269`;
  hosted Android validation `49971125076` hit a self-hosted Gradle-daemon failure. CI-hardening
  commit `57695868` then passed hosted Android validation `49978899648`, Maestro
  `49978899616`, and dependency verification `49978899658`; details are recorded in
  `OVERNIGHT_REPORT.md`.
- Validation counts/commands are maintained in `docs/testing.md`; stale counts in the historical
  sections below describe earlier checkpoints only.

## Final controlled handoff checkpoint (2026-12-16)

- Code checkpoint: `4bdf9d26`, 20 code commits above pushed `62017b12`; docs-only handoff commit
  above it adds/reconciles the handoff and tracked docs (code identical to `4bdf9d26`).
- Implementation stopped; all agents completed/collected; no active implementation agents or
  background repository modifiers.
- Integrated since `62017b12`: Share destination Compose state/rotation/path fixes; picker
  state/restoration/path contract; shell/startup/config contract tests; sync identity CAS and
  conflict/reload preservation; accessibility/adaptive P2; remote config credential re-entry
  and async cancel-safe edit loading; reconnect/alias cancellable transactions and lock-order
  separation; shell import cleanup fixes; integrated review/detekt fixes.
- Full local integrated validation on `4bdf9d26` (log `/tmp/opencode/final-validation.log`):
  **BUILD SUCCESSFUL in 6m 7s**, 742 tasks (319 executed, 136 from cache, 287 up-to-date):
  - `:app:testOssDebugUnitTest` and `:app:testRsDebugUnitTest` executed fresh — 108 suites /
    616 tests each, 0 failures/errors/skipped.
  - `:core:data` 3/23, `:core:process` 2/6, `:feature:explorer` 3/18, `:safdav` 4/126 tests
    (UP-TO-DATE on unchanged module sources; all 0 failures/errors/skipped).
  - `ktlintChanged` vs `62017b12` fresh passed; root `detekt` tasks UP-TO-DATE in combined run,
    with post-`4bdf9d26` targeted run executing fresh and passing `:app:detekt` (plus affected
    tests/ktlint) in 39s.
  - Kover reports generated for all modules; `:app:koverVerifyOssDebug` and
    `:app:koverVerifyRsDebug` executed and passed (thresholds unchanged). Measured
    instruction/line/branch: app OSS and RS 23.54/29.03/25.77; `core:data`
    72.95/79.57/45.09; `core:process` 97.98/98.82/65.38; `feature:explorer`
    90.95/90.80/73.75; `safdav` 55.97/56.35/46.90.
  - Android lint OSS and RS debug both executed fresh: **0 errors / 463 warnings** each
    (identical reports; warnings unresolved).
  - OSS/RS debug APK, androidTest, and benchmark assemblies all succeeded.
- Fresh native + strict 16 KB packaging: `:rclone:buildAll --rerun-tasks` succeeded in 41s
  (8 tasks executed) with `-Wl,-z,max-page-size=16384`; after deleting stale
  `merged_jni_libs`/`merged_native_libs`/`stripped_native_libs` intermediates and old APK
  outputs, OSS/RS debug reassembly succeeded in 29s and `tools/verify_native.py ... --require-16k`
  exited 0 for both flavors with alignment **16384** for all four ABIs + universal APKs.
- Not run/blocked: local instrumentation/Maestro/benchmarks (no AVD/KVM), hosted instrumentation
  (self-hosted runner lacks `/dev/kvm`), 16 KB runtime startup test (no 16 KB device/image),
  release/minified builds (absent `app/.config/android/roundsync.keystore`).
- Hosted CI on pushed `62017b12`: dependency verification `49653745756` passed, Android
  validation `49653745671` passed (instrumentation skipped), Maestro `49653745705` **failed**
  on `local-files`, `tasks` host check, and `triggers` (root causes/fixes in
  `CODEX_HANDOFF.md` section I; picker path fix integrated but not hosted-verified).
  Latest fully hosted-green baseline remains `469a8dc8` (runs `49553192108`, `49553191935`,
  `49553071473` on identical-code docs commit `d2a06d08`). Final docs push triggers new runs;
  record actual results before claiming hosted green.
- Not integrated: `wave3/safdav-verify` (`c77ca9b9`), preserved with residual correctness
  findings in `CODEX_HANDOFF.md` section E; `agent6-recovered` and `agentF-perf-arch` preserved
  compile-only experiments. Preserved branch refs left intact; some historical
  `/tmp/opencode/phase3/*`/`phase4/*` worktree checkouts are now prunable/missing.

## Resumed work checkpoint (2026-12-16, after handoff)

- Local branch advanced from validated/pushed `aa3a6b7a` to final code tree `bcb4c32d`
  (18 commits above `aa3a6b7a`), with the tracked docs commit directly above it:
  - Agent G serve process ownership / request cancellation races: `e14f3b53`, `b9ab305d`.
  - Agent F share/picker rotation/path and remote-config reveal preservation: `a88577f9`.
  - Agent E explorer shell bridge, preference observer, listener cleanup, search helper and
    toolbar layout tests: `26f168fd`, formatting/baseline `f05850a9`, `7b581db2`.
  - Config-import settlement cancellation replay and metadata: `8d42f371`.
  - Picker root `/UUID` local-alias mapping for sync tasks + tests: `4c684775`.
  - Agent H findings 3/4 and review follow-up fixes: incomplete rollback cancellation reporting
    with stronger tests (`cce547f2`), pre-upgrade ephemeral DELETE/MOVE refresh path fallback +
    Robolectric tests (`14bacd7a`), root-level legacy paths and cancelled-rollback wrapper
    preservation (`2b91c51b`), cross-dispatcher prompt-cancellation test (`a08d5b89`).
  - SAF remediation integrated after two independent re-reviews: `c8a1191a`, `7c94cf9c`,
    `718befe4`, `9210c6c7`, `bcb4c32d` (fixing all c2 findings plus P1 owned-cleanup race, P2
    fresh restore reporting and P3 cases). Preserved `wave3/safdav-verify` (`c77ca9b9`) remains
    untouched/unintegrated.
- Hosted on `aa3a6b7a`: Android validation `49684929068` passed (instrumentation skipped, no
  KVM); Maestro `49684928995` all five flows passed but host task checks failed on missing
  `/sdcard/roundsync-task-file.txt`; root cause fixed in `4c684775` and not yet hosted-verified.
- Final local pre-push gate on `bcb4c32d` passed:
  - Six JVM test tasks fresh (`--rerun-tasks --no-build-cache`, 205/205 tasks, 2m22s): app OSS
    and RS each 119 suites / 695 tests; `core:data` 3/23, `core:process` 2/8,
    `feature:explorer` 3/18, `safdav` 4/295; all 0 failures/errors/skipped.
  - Root `detekt` + `ktlintChanged` (`KTLINT_BASE=1961397e`) fresh: 10/10 tasks executed,
    passed; Kover module reports generated, both app verify tasks passed (thresholds unchanged);
    Android lint both flavors 0 errors / 456 warnings each; debug APKs, androidTest APKs and
    benchmark assemblies succeeded (test/benchmark module assemblies UP-TO-DATE on unchanged
    sources).
  - Fresh `:rclone:buildAll --rerun-tasks` 8/8 tasks (37s); after clearing stale merged JNI and
    APK outputs, debug reassembly succeeded (OSS package retried alone after transient
    incremental-splitter failure) and strict 16 KB verification exited 0 for OSS and RS with
    16384 alignment on all four ABIs + universal APKs.
- Hosted confirmation of the final tree, emulator/device instrumentation, 16 KB runtime image
  and release/minified build remain pending/blocked as before.

## Hosted `cc7f4278` results + path-alias sync fix `f69fd3dc` (2026-12-16)

- Hosted Android validation `49698594120` on `cc7f4278` (code tree `bcb4c32d`) **passed**
  (instrumentation skipped, no KVM). Hosted Maestro `49698594127` **failed** with all five
  flows passing but task host checks missing `/sdcard/roundsync-task-file.txt`.
- Remaining root cause: `SyncWorker.handleTask` rebuilt
  `RemoteItem(mTask.remoteId, mTask.remoteType, "")`, which lost `isPathAlias` for local alias
  remotes stored with `remoteType = LOCAL`; `RclonePaths.localRemotePathPrefix` then used the
  app external-files prefix and the alias copy landed under a wrong nested path. `4c684775`'s
  picker-root mapping was necessary but its test set `isPathAlias` manually and missed this.
- `f69fd3dc` (`Restore local alias flags when running sync tasks`) adds
  `resolveTaskRemoteItem(task, loadRemote)`: only `LOCAL` task remotes are resolved from the
  rclone catalog after precondition checks, preserving catalog flags with fallback to the
  stored item; non-local tasks skip lookup; no schema/task compatibility change.
  `TaskSyncRemoteResolutionTest` covers catalog config dump → `UUID:/` destination, managed
  local prefix retention, non-local skip, and missing-alias fallback. Targeted tests passed.
- Full local pre-push gate on `f69fd3dc` passed: six JVM test tasks fresh (`--rerun-tasks
  --no-build-cache`, 205/205 tasks, 2m18s; app OSS/RS 120 suites / 699 tests each, `core:data`
  3/23, `core:process` 2/8, `feature:explorer` 3/18, `safdav` 4/295, 0 failures/errors/skipped);
  root `detekt` + `ktlintChanged` fresh 10/10 (19s); Kover app reports/verify executed and
  passed (thresholds unchanged), module reports generated; both Android lint variants
  fresh 0 errors / 456 warnings each; OSS/RS debug APKs rebuilt, androidTest packaging and
  benchmark module assemblies UP-TO-DATE, app benchmark assembly succeeded; fresh
  `:rclone:buildAll --rerun-tasks` 8/8 (36s), reassembly 22s, strict 16 KB verification exited
  0 for OSS/RS with 16384 alignment for all four ABIs + universal APKs.
- Hosted confirmation on `d13a1b14` (code tree `f69fd3dc`): Android validation
  `49704084526` **passed** (full scope, instrumentation skipped no KVM); Maestro UI smoke
  `49704084363` **passed** with all five flows and task host checks green
  (`/sdcard/roundsync-task-file.txt` byte-identical to fixture; `sync.log` records
  `RS E2E Copy Task Edited sync successful`). Dependency verification workflow was not
  triggered on this push (no dependency/build/Gradle/workflow paths changed); last pass
  remains `49653745756` on `62017b12`.

## Status legend

- Implemented: code is on `modernization/2026`.
- Verified: listed validation actually ran and passed on the stated SHA/tree.
- Pending: not yet implemented or not yet executed.
- Blocked: cannot execute in this environment (KVM/device, release signing).

## Execution checklist

1. [x] Regression safety and data integrity
   - [x] Verified baseline and CI on `modernization/2026`
   - [x] Migration tests for supported database versions and version 1/6 normalization
     (overnight A1 raises Room schema to version 8 via `MIGRATION_7_8` adding
     `task_remote_root_mode`; schema `8.json` committed; `RoomDatabaseMigrationTest` covers
     migration paths through version 7 in `:core:data`, 10 tests passing)
   - [x] Corrupted/partial backup, concurrent write, replacement failure and recovery tests
   - [x] WorkManager trigger timing, weekday and cancellation semantics
   - [x] Filter editor regression coverage preserved through ViewModel state tests
   - [x] Sync marker durability fail-closed recovery, thresholded direction updates, sync
     identity CAS, failed-save non-closing, editor conflict/reload persistence
   - [x] Backup/import/export rollback, cancellation and rollback-failure reporting
2. [x] Architecture, dependency injection and decomposition (foundational)
   - [x] Application composition root and constructor injection
   - [x] Rclone decomposed into process/configuration/remote/filesystem collaborators
   - [x] MainActivity/FileExplorerFragment/VirtualContentProvider/worker collaborator
     extraction and shell/startup/config coordinators; full Compose shell/explorer migration
     remains under item 7
3. [x] Module boundaries and obsolete implementations
   - [x] `:core:process`, `:core:data`, `:core:designsystem`, `:feature:explorer` pilot modules
   - [x] Convention plugins and explicit dependency boundaries
   - [x] Obsolete AboutLibraries and filter XML/adapter implementations removed
4. [ ] Modern Kotlin and concurrency
   - [x] Structured concurrency with lifecycle-owned scopes and cancellation propagation
     - [x] OAuth URL reader/session, `InteractiveRunner`, `MarkdownView`
     - [x] Streaming/thumbnail services, `Log2File`, `RcloneRcd`, `RcloneFileSystem` pipe
       monitors
     - [x] `ProcessExecutor` structured coroutine children; `VirtualContentProvider` pipe
       transfers and updater downloads use coroutine scopes
     - [x] Reconnect/alias config I/O suspend/cancellation-aware; process capture cancels
       active child; config transactions cancellable while waiting
   - [ ] MVVM/UDF with immutable UiState, StateFlow and explicit events/effects
     - [x] Task/trigger/filter ViewModels own immutable state, mutations and effects
     - [x] Task/trigger/filter adapters delegate events and are stateless relative to persistence
     - [x] Directory listing exposed through immutable `StateFlow` state
     - [x] Share destination, remote folder picker, remote config secret/validation state
     - [ ] Remaining legacy activities/fragments await UI migration phase
   - [ ] Remove remaining obsolete implementations as screens are migrated
5. [x] Compatible toolchain upgrades and dependency verification
   - [x] Gradle 8.13, AGP 8.9.3, Kotlin 2.0.21 with Compose compiler plugin
   - [x] Compose BOM 2024.06.00; WorkManager retained at 2.9.0 for minSdk 23/compileSdk 34
   - [x] Gradle dependency verification metadata
   - [x] minSdk 23, compile/targetSdk 34, flavors, ABIs, universal APK and native packaging
     preserved; native 16 KB ELF alignment flag added to `rclone/build.gradle`
6. [ ] Quality and measurable performance gates
   - [x] Detekt, changed-file ktlint, Android lint, Kover reports/verify implemented in
     Gradle/CI; gate thresholds unchanged
   - [x] Macrobenchmark/baseline profile scaffolding (`:benchmark`, startup/scrolling tests,
     profileable benchmark build type, packaged baseline profile; `docs/benchmark.md`)
   - [x] Native invocation-count unit coverage (one native process per listing boundary; process
     spawn/timeout/cancellation tests pass)
   - [x] Benchmark fixture ownership/cleanup hardening integrated; benchmark assemblies compile
   - [ ] Startup, directory loading, scrolling, memory and native process invocation measurements
     on device (blocked: no KVM/device)
   - [ ] Hosted Maestro stability (toolbar title, trigger duplicate label, picker task host
     check; see TODO)
   - [ ] Remaining detekt boundary suppressions review/removal as architecture work lands
7. [ ] Complete UI modernization (Compose migration integrated; residual compatibility/device
   and accessibility validation below)
   - [x] Design-system theme, dynamic colors, spacing, top app bar and section card components
   - [x] Library credits and filter editor migrated to Compose Material 3
   - [x] About shell, changelog and contributors Compose Material 3 (obsolete layouts removed;
     adaptive width and missing-WebView handling preserved)
   - [x] Settings hub migrated to Compose Material 3 with all destinations/labels/icons/colors;
     obsolete hub layout/shape/dimens removed
   - [x] Task list migrated to Compose Material 3 with existing ViewModel state/events, path
     direction rendering and menu actions preserved; obsolete adapter/layout/menu removed
   - [x] Trigger list migrated to Compose Material 3 with existing ViewModel state/events,
     schedule/interval rendering, enable toggle and menu actions preserved; obsolete
     adapter/layouts/menu removed
   - [x] Local file picker and remote folder picker list migrated to Compose Material 3 with
     shared immutable picker state/actions and path selection/navigation preserved; picker
     result path/restore contract fixed (`f7fd5554`, `c2bc145a`)
   - [x] Remote list, provider picker, dynamic remote configuration form, shared dialogs and
     share destination action bar migrated to Compose Material 3 with immutable UI state/models;
     obsolete layouts/menus/adapters removed where superseded
   - [x] Settings categories (general, file access/SAF/VCP, theming, logging, notifications)
     migrated to Compose Material 3 backed by typed DataStore `SettingsStore` with
     non-destructive one-way SharedPreferences migration and write-through compatibility mirror;
     obsolete preference XML/layouts/PreferenceFragment screens removed
   - [x] Task and trigger editors migrated to Compose Material 3 with immutable ViewModel UiState,
     callbacks/effects and validation preserved; obsolete editor layouts removed
   - [x] Share destination Compose state/events, rotation recovery, relative path/breadcrumb
     handling and saved-state restoration; picker rotation/path contract tests
   - [x] Accessibility/adaptive P2: log title/timestamp actions, task direction semantics/width,
     disabled save FAB semantics, localized `a11y_*` strings (`ca`/`de`/`zh-rCN`), decorative
     icon hiding, unit selector description, strengthened layout/locale tests
   - [x] MainActivity Compose Material 3 shell + ExplorerChrome bridge (Step 2 of
     `docs/architecture-migration.md`; integrated before overnight baseline `4e089f05`;
     hidden legacy compatibility chrome/`app_bar_main.xml` toolbar remains for existing
     test/Maestro selectors)
   - [x] Explorer immutable state/reducer/ViewModel + Compose explorer (Step 3;
     `ec7c4a3b` merged `94f00f7d`, off-main sorting/filtering, per-row anchored menus, scroll
     retention and safe thumbnail cleanup); `FileExplorerFragment` remains a compatibility/
     result host
   - [x] Share/picker Compose host cleanup (`336a6a35` merged `d31e6396`): Compose
     breadcrumbs, Material 3 pull-to-refresh, obsolete picker layout removal
   - [x] Wave13 explorer/log/sharing polish (`2d09373a`): query-aware explorer search feedback
     and clear-search empty actions, stale scroll-restore guard and interaction regressions,
     log filtered-empty Clear filters action, sharing modal focus blocking/accessibility and
     stale UI cache fixes, plus VCP query/catalog coordinator extraction (`62c6dda7`,
     `564e9de3`)
   - [x] Wave14 polish/architecture (`13a7dd7c`, `eb689ad8`, `365614e6`, `78146cbd`, `101406ad`,
     `9f92b779`, `f4f28338`): focus-safe filtered log empty state, shell pinned-remote/
     shortcut coordinator, explorer overlay state + content snapshot/search-index guards,
     `SyncOutputCoordinator` extraction, Material 3 dialog accessibility/adaptive refinement,
     remote folder picker host search wiring, and thread-safe explorer test command snapshots
   - [ ] Remaining compatibility host glue (legacy chrome selectors), SharedPreferences
     compatibility mirror readers, some older remote-dialog/Settings plumbing, adaptive
     layouts and TalkBack/native-speaker device review
   - [x] SAF/WebDAV remediation/integration (`wave4/safdav-remediation` re-reviewed and
     cherry-picked as `c8a1191a..bcb4c32d`; preserved `wave3/safdav-verify` remains untouched)
8. [ ] Final validation and independent review
   - [x] Overnight local integrated gate on final code tree `7f03bb04` (`d31e6396` picker
     merge plus hosted-failure reader-await fix `733d910b`, onboarding resource-ID fix
     `fbea8a45`, and detekt helper-placement fixup `7f03bb04`): fresh `--rerun-tasks` six JVM
     test tasks (`app` 196 suites/1506 tests per flavor, module tests 49/72/32/295, all
     0 failures/errors/skipped), fresh `detekt ktlintChanged --rerun-tasks`, both lint
     variants (0 errors/472 warnings each), Kover reports + both app verify, debug/androidTest/
     benchmark assemblies
   - [x] Native `:rclone:buildAll --rerun-tasks` on `d31e6396` and strict packaged 16 KB
     verification on rebuilt `7f03bb04` APKs both flavors (16384 minimum PT_LOAD alignment all
     ABIs + universal APKs)
   - [x] Local API 34 emulator instrumentation (`tests34`, 4 KB pages) on `7f03bb04`: OSS and
     RS `connectedDebugAndroidTest` each 26 tests, 0 failures/errors, 1 skipped
     (`NativeStartupTest.startsOn16kPages` requires 16 KB image); local Maestro CLI 2.6.1
     full five-flow run passed on the final APK
   - [x] Independent advisory final-tree review: APPROVE, no P0–P2 regressions; validation/
     docs claim audit discrepancies corrected (schema 7→8, baseline prune, stale checklist);
     `733d910b`, `fbea8a45`, and `7f03bb04` fixes independently approved
   - [x] Hosted checkpoint `1fbcb777` Android validation `49963628257` failure diagnosed (only
     `StreamingProcessTest` reader-await race) and fixed in `733d910b`; Maestro `49963628308`
     failure (missing onboarding resource IDs) fixed in `fbea8a45`
   - [x] Hosted Maestro UI smoke `49971125269` on published `a96c7daf` (code `7f03bb04`)
     passed; Android validation `49971125076` failed on a self-hosted Gradle-daemon
     disappearance (no test assertion failure) and was addressed by a CI-only runner-memory
     hardening follow-up
   - [x] Hosted verification of CI-hardening commit `57695868`: Android validation
     `49978899648`, Maestro `49978899616`, and dependency verification `49978899658` all
     passed
   - [ ] Device macrobenchmarks/traces, real DocumentsProvider SAF scenarios, extended Maestro
     and 16 KB runtime startup (`NativeStartupTest.startsOn16kPages`)
   - [ ] Release/minified builds and validation (blocked on absent keystore; do not weaken)
   - [x] Historical checkpoints `4bdf9d26`/`d13a1b14` and SAF re-review records retained below

## Prior checkpoints (historical)

- `9b566220` Wave 2 integrated checkpoint: combined local JVM/static/Kover gate passed; hosted
  CI/local APK/lint/native validation were pending and subsequently covered by Wave 3/CI work.
- `469a8dc8` (docs `d2a06d08`): latest fully hosted-green baseline — Android validation
  `49553192108`, Maestro `49553191935`, dependency `49553071473`.
- `900c8bda`: Android validation `49545506712`/dependency `49545506703` passed; Maestro
  `49545506732` failed on launcher ANR dialog (later handled in Maestro harness).
- `62017b12`: dependency verification `49653745756` and Android validation `49653745671`
  passed; Maestro `49653745705` failed (4 validation steps; see handoff section I).
- Earlier local validation waves through `706cbd3b`/`460dd4f0`/`9992caf1`/SAF/rcd/VCP/
  settings/task/trigger migrations are retained in git history and commit messages; only
  checks actually executed on the stated tree are claimed.

## Technical debt and follow-up

- Legacy `MainActivity`/`FileExplorerFragment` XML/AppCompat shell (`app_bar_main.xml` toolbar,
  drawer/content layout) remains as compatibility chrome behind the Compose shell/ExplorerChrome
  (`4e089f05`); Compose explorer (`ec7c4a3b`/`94f00f7d`) owns list/rows/menus/breadcrumbs/
  search/scroll. No Navigation Compose dependency added. `MainActivity` retains `LargeClass`
  suppression pending shell split.
- Remaining SharedPreferences compatibility mirror readers and some older remote-dialog/
  Settings plumbing remain; onboarding, logs, settings, remotes, task/trigger hosts and
  share/picker are on Compose Material 3 (`72e26024`, `e9126a40`, `beb794f1`, `23fb18ec`,
  `4cae189b`, `ac25927c`, `f1700277`, `336a6a35`). Full mirror removal deferred until
  consumers/backup flows verified.
- `VirtualContentProvider` and `RcloneRcd` retain large legacy provider/API classes despite
  collaborator extraction; SAF/WebDAV remediation is integrated, with real provider/device
  validation still pending.
- `SyncWorker`/`EphemeralWorker` remain large field-heavy structures; deeper splitting deferred
  until device/emulator behavior coverage exists.
- Android lint reports 472 warnings per flavor (0 errors); detekt boundary suppressions remain
  on large legacy classes/migrations with thresholds unchanged (no config/threshold changes or
  new baseline entries; 11 stale onboarding entries pruned in `72e26024`).
- Device macrobenchmark/baseline profile measurements and 16 KB runtime startup need
  KVM/device/16 KB image; release/minified validation blocked on keystore.
- Hosted CI concurrency deliberately cancels superseded intermediate runs; record completed
  runs per push.
