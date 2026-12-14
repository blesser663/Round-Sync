# Round Sync modernization checklist

Branch: `modernization/2026` (never merged to `master` without explicit approval).
Baseline reference: `master` at `a58699ff`.
Preserved contracts: app/application identity, signing identity, provider authorities, SQLite data,
backup compatibility, minSdk 23, compile/targetSdk 34, both flavors, four ABIs plus universal APK,
and native rclone execution.

## Completed before this phase

- Version catalog and dependency alignment; incremental/reproducible native rclone build.
- Activity Result, back handling, foreground-service launch paths and receiver hardening.
- AsyncTask removal, ProcessExecutor routing, Room migration 6->7, DataStore app state,
  WorkManager trigger scheduling, task/trigger repositories and ViewModels.
- Initial Compose/Material 3 theme, permission screen and About screen content.
- Database access moved off the main thread; `allowMainThreadQueries` removed.

## Revised execution order

1. [ ] Baseline and regression safety
   - [x] Verify HEAD and CI on `modernization/2026`
   - [x] Expand migration tests for every supported database version
   - [x] Add corrupted/partial backup, concurrent write, replacement failure and recovery tests
   - [x] Verify WorkManager trigger timing, weekday and cancellation semantics
2. [ ] Architecture and dependency injection
   - [x] Application composition root and constructor injection
   - [x] Decompose Rclone into process/configuration/remote/filesystem collaborators
   - [x] Decompose MainActivity, FileExplorerFragment, VirtualContentProvider and oversized workers
3. [ ] Modularization
   - [x] `:core:process`, `:core:data`, `:core:designsystem`, `:feature:explorer` pilot
   - [x] Convention plugins and explicit dependency boundaries
4. [ ] Modern Kotlin and concurrency
   - [ ] Structured concurrency with lifecycle-owned scopes and cancellation propagation
     - [x] OAuth URL reader/session, `InteractiveRunner`, `MarkdownView`
     - [x] Streaming/thumbnail services use cancellable service scopes and interruptible waits
     - [ ] `RcloneRcd` job monitor, `Log2File` writer, `RcloneFileSystem` pipe monitors
   - [ ] MVVM/UDF with immutable UiState, StateFlow and explicit events/effects
     - [x] Task/trigger ViewModels own immutable state, mutations and scheduling events
     - [x] Task/trigger adapters are stateless relative to persistence and delegate events
     - [x] Directory listing exposed through immutable `StateFlow` state
     - [ ] Remaining activities/fragments and filter screens
   - [ ] Domain use cases where justified; remove obsolete implementations
5. [ ] Toolchain and dependencies
   - [ ] Stage compatible AGP, Gradle, Kotlin and Compose upgrades
   - [ ] Gradle dependency verification metadata
   - [ ] Keep SDK changes separate; preserve minSdk 23/native compatibility
6. [ ] Quality and performance
   - [ ] Detekt, changed-file ktlint and coverage gates
   - [ ] Macrobenchmark/baseline profiles where applicable
   - [ ] Measure startup, directory loading, scrolling, memory and native process invocations
7. [ ] Complete UI modernization
   - [ ] Resume Compose/Material 3 migration after foundations
   - [ ] Design system, typography, spacing, navigation, animations, adaptive layouts
   - [ ] Accessibility, dark mode, dynamic colors and edge-to-edge
8. [ ] Final validation
   - [ ] Both flavors, four ABIs and universal APK
   - [ ] Release/minified builds, native execution, 16 KB pages, migrations, backup and background work
   - [ ] Independent architecture and regression review on final SHA

## Validation evidence

- Local `613e57ea`: OSS compile/tests/lint and RS compile/tests passed.
- Local through `82a72a32`: OSS unit tests/lint and RS unit tests/lint passed; OSS/RS compile passed.
- Local architecture wave (`ee9ece25`..`6378f379`): OSS tests/lint and RS tests/lint passed;
  added tests for Rclone collaborators, composition root, config backup flows, FileOpenCoordinator,
  DirectoryOrganizer and SAF document ids/sorting.
- Local modularization wave `05b87c75`: `buildSrc` convention plugins (`roundsync.android.application`,
  `library`, `feature`) define shared SDK/JVM/lint/Compose configuration. Extracted `:core:process`
  (process execution and redaction diagnostics), `:core:data` (Room database, migrations, backup JSON,
  task/trigger/filter models and `DataRepository`), `:core:designsystem` (Compose theme and Material 3
  color resources) and `:feature:explorer` (directory organizer, SAF sorting helpers and explorer
  comparators). OSS/RS unit tests and app lint passed; all four library module unit-test and lint tasks
  passed; `:core:data` ran all 7 database/backup/trigger tests and `:feature:explorer` ran comparator tests.
- Local concurrency/UDF wave through `73006a5a`: OAuth URL monitoring and interactive recipes run in
  cancellable scopes; cancellation destroys the native process; Markdown loading and streaming/thumbnail
  services are scope-bound; task/trigger screens route copy/delete/toggle through ViewModels with
  immutable state and tested repositories/scheduler. Validation on `73006a5a`: all core/feature/app OSS
  and RS unit tests plus OSS/RS lint passed; new tests cover OAuth attempt replacement, task/trigger
  ViewModel state/events, and full item duplication (fixing data-class copy dropping body fields).
- CI: `37ba2190`, `a9141bbb`, `be39a2b1` Android validation passed;
  `5bb52ea2` and `89258d01` dependency verification passed.
- CI runs after `37ba2190` were repeatedly cancelled by workflow concurrency; not test failures.
- Local commits `05b87c75`..`73006a5a` are not yet pushed: this environment has no valid `GH_TOKEN`
  or SSH credential for `blesser663/Round-Sync`; push/CI validation remains pending.
- Instrumentation/emulator and 16 KB validation remain pending because the DigitalOcean runner has no KVM.
- Only checks actually run on the final SHA will be claimed.

## Technical debt

- Many screens and preference keys still use XML/AppCompat and SharedPreferences.
- `MainActivity`, `FileExplorerFragment`, `RcloneRcd` and `VirtualContentProvider` still contain
  large UI/provider sections despite collaborator extraction.
- Remaining threads/executors: `RcloneRcd` job monitor, `Log2File` writer, `RcloneFileSystem` pipe
  monitors and `ProcessExecutor` drain/timer executors.
- `SyncWorker`/`EphemeralWorker` notification logic is partially extracted; further worker splitting remains.
- Filters still use activity-scoped repository launches rather than a ViewModel/UDF state flow.
- CI concurrency cancels intermediate validation runs; quality gates are not yet enforced.
- No Gradle dependency verification metadata or coverage/Detekt gate yet.
