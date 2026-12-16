# Round Sync modernization checklist

Branch: `modernization/2026` (never merged to `master` without explicit approval; never
force-push; no remote WIP branches). Baseline reference: `master` at `a58699ff`.

Preserved contracts: app/application identity, signing identity, provider authorities, SQLite
data, backup compatibility, minSdk 23, compile/targetSdk 34, both flavors, four ABIs plus
universal APK, and native rclone execution.

Authoritative final handoff: [`CODEX_HANDOFF.md`](CODEX_HANDOFF.md) (sections A–K), with detailed
state in `PROJECT_STATE.md`, prioritized work in `TODO.md`, architecture plan in
`docs/architecture-migration.md`, and test instructions in `docs/testing.md`.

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
  compile-only experiments. All preserved branches/worktrees left intact.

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
     (Room schema remains version 7; no schema change in handoff)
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
7. [ ] Complete UI modernization (paused until hosted/device validation and handoff review)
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
   - [ ] MainActivity Compose Material 3 shell + ExplorerChrome bridge (Step 2 of
     `docs/architecture-migration.md`); legacy `app_bar_main.xml` toolbar remains (also
     impacts hosted Maestro)
   - [ ] Explorer immutable state/reducer/ViewModel + Compose explorer (Step 3); listener/
     thumbnail/main-thread/streaming fixes
   - [ ] Remaining legacy XML/AppCompat hosts, SharedPreferences compatibility mirror readers,
     adaptive layouts and TalkBack/native-speaker device review
   - [x] SAF/WebDAV remediation/integration (`wave4/safdav-remediation` re-reviewed and
     cherry-picked as `c8a1191a..bcb4c32d`; preserved `wave3/safdav-verify` remains untouched)
8. [ ] Final validation and independent review
   - [x] Local integrated gate on code tree `4bdf9d26`: both flavors unit tests, module tests,
     detekt, ktlintChanged, both lint variants, Kover reports + both app verify, debug/
     androidTest/benchmark assemblies
   - [x] Fresh native `:rclone:buildAll` and strict packaged 16 KB verification both flavors
   - [x] Independent advisory review of integrated range; P1 findings fixed in `4bdf9d26`
     (lower-confidence inherits/advisory items documented in handoff section D)
   - [x] Hosted final-tree confirmation on `d13a1b14` (code `f69fd3dc`): Android validation
     `49704084526` passed (instrumentation skipped, no KVM), Maestro `49704084363` passed all
     five flows and task host checks; dependency verification not triggered (no build/dependency
     path changed, last pass `49653745756` on `62017b12`)
   - [ ] Device/emulator instrumentation, extended Maestro, benchmarks and 16 KB runtime startup
     (`NativeStartupTest.startsOn16kPages`)
   - [ ] Release/minified builds and validation (blocked on absent keystore; do not weaken)
   - [x] SAF branch independent re-review after remediation (approved `3e99c2ce`; integrated)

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
  drawer/content layout) and legacy explorer RecyclerView/state host remain; no Navigation
  Compose dependency added. `MainActivity` retains `LargeClass` suppression pending split.
- Remaining SharedPreferences compatibility mirror readers and legacy dialogs/fragments/
  onboarding/logs/ComposeView containers await migration; full mirror removal deferred until
  consumers/backup flows verified.
- `VirtualContentProvider` and `RcloneRcd` retain large legacy provider/API classes despite
  collaborator extraction; SAF/WebDAV remediation is integrated, with real provider/device
  validation still pending.
- `SyncWorker`/`EphemeralWorker` remain large field-heavy structures; deeper splitting deferred
  until device/emulator behavior coverage exists.
- Android lint reports 463 warnings per flavor (0 errors); detekt boundary suppressions remain
  on large legacy classes/migrations with thresholds unchanged.
- Device macrobenchmark/baseline profile measurements and 16 KB runtime startup need
  KVM/device/16 KB image; release/minified validation blocked on keystore.
- Hosted CI concurrency deliberately cancels superseded intermediate runs; record completed
  runs per push.
