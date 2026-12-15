# Round Sync modernization checklist

Branch: `modernization/2026` (never merged to `master` without explicit approval).
Baseline reference: `master` at `a58699ff`.
Preserved contracts: app/application identity, signing identity, provider authorities, SQLite data,
backup compatibility, minSdk 23, compile/targetSdk 34, both flavors, four ABIs plus universal APK,
and native rclone execution.

## Wave 2 integrated checkpoint (2026-12-15)

Wave 2 P0 correctness work is integrated above `469a8dc8` through `9b566220`: config
validation/staged backup import/atomic replacement/rollback/export recovery, SAF/WebDAV staged
overwrite/recovery and collection-target guards, sync conditional direction updates and failed
persistence reporting, TaskEditor directions 5/6, remote-config lifecycle/interrupted-marker/
secret omission/OAuth coordination, CI validation scope/E2E/instrumentation/Kover expansion,
benchmark hardening, and repository architecture migration plan
(`docs/architecture-migration.md`, `60dc66b3`).

Combined local validation on `9b566220` passed all six JVM unit-test modules, root `detekt`,
`ktlintChanged` against `469a8dc8`, Kover XML reports for all modules and both app-flavor
`koverVerify`. Measured Kover: app OSS 17.14% instruction / 20.43% line, RS 17.15%/20.43%;
`:core:data` 74.75/79.94; `:core:process` 97.57/98.59; `:feature:explorer` 90.95/90.80;
`:safdav` 55.97/56.35. Hosted CI for this checkpoint, local APK/lint/androidTest assembly and
fresh `:rclone:buildAll` remain pending; no device/emulator measurements are claimed.

## Status legend

- Implemented: code is on `modernization/2026`.
- Verified: the listed validation actually ran and passed on the stated SHA/working tree.
- Pending: not yet implemented or not yet executed.
- Blocked: cannot be executed in this environment (KVM/emulator, release signing).

## Execution checklist

1. [x] Regression safety and data integrity
   - [x] Verified baseline and CI on `modernization/2026`
   - [x] Migration tests for every supported database version and version 1/6 normalization
   - [x] Corrupted/partial backup, concurrent write, replacement failure and recovery tests
   - [x] WorkManager trigger timing, weekday and cancellation semantics
   - [x] Filter editor regression coverage preserved through ViewModel state tests
2. [x] Architecture, dependency injection and decomposition
   - [x] Application composition root and constructor injection
   - [x] Rclone decomposed into process/configuration/remote/filesystem collaborators
   - [x] MainActivity, FileExplorerFragment, VirtualContentProvider and oversized workers decomposed
3. [x] Module boundaries and obsolete implementations
   - [x] `:core:process`, `:core:data`, `:core:designsystem`, `:feature:explorer` pilot modules
   - [x] Convention plugins and explicit dependency boundaries
   - [x] Obsolete AboutLibraries and filter XML/adapter implementations removed
4. [ ] Modern Kotlin and concurrency
   - [x] Structured concurrency with lifecycle-owned/structured scopes and cancellation propagation
     - [x] OAuth URL reader/session, `InteractiveRunner`, `MarkdownView`
     - [x] Streaming/thumbnail services, `Log2File`, `RcloneRcd`, `RcloneFileSystem` pipe monitors
     - [x] `ProcessExecutor` uses structured coroutine children instead of persistent executors;
       `VirtualContentProvider` pipe transfers and updater downloads use coroutine scopes
   - [ ] MVVM/UDF with immutable UiState, StateFlow and explicit events/effects
     - [x] Task/trigger/filter ViewModels own immutable state, mutations and effects
     - [x] Task/trigger/filter adapters delegate events and are stateless relative to persistence
     - [x] Directory listing exposed through immutable `StateFlow` state
     - [ ] Remaining legacy activities/fragments await the UI migration phase
   - [ ] Remove remaining obsolete implementations as screens are migrated
5. [x] Compatible toolchain upgrades and dependency verification
   - [x] Gradle 8.13, AGP 8.9.3, Kotlin 2.0.21 with Compose compiler plugin
   - [x] Compose BOM 2024.06.00; WorkManager retained at 2.9.0 for minSdk 23/compileSdk 34
   - [x] Gradle dependency verification metadata
   - [x] minSdk 23, compile/targetSdk 34, flavors, ABIs, universal APK and native packaging preserved
6. [ ] Quality and measurable performance gates
   - [x] Detekt, changed-file ktlint and coverage gates implemented in Gradle and CI
   - [x] Macrobenchmark/baseline profile scaffolding (`:benchmark`, startup/scrolling tests,
     profileable benchmark build type, packaged baseline profile; commands in `docs/benchmark.md`)
   - [x] Native invocation-count unit coverage (directory listing uses one native process per boundary;
     process spawn/timeout/cancellation tests pass)
   - [ ] Startup, directory loading, scrolling, memory and native process invocation measurements
     on device (instrumentation is blocked on this runner because KVM is unavailable)
7. [ ] Complete UI modernization (paused until foundations are complete)
   - [x] Design-system theme, dynamic colors, spacing, top app bar and section card components
   - [x] Library credits and filter editor migrated to Compose Material 3
   - [x] About shell, changelog and contributors use Compose Material 3 Scaffold/top app bar;
     obsolete About layouts and `AboutScreen` removed while preserving adaptive 600dp content width
     and missing-WebView handling
   - [x] Settings hub migrated to Compose Material 3 with all category/backup destinations, labels,
     icons and colors preserved; obsolete hub layout/shape/dimens removed
   - [x] Task list migrated to Compose Material 3 with existing ViewModel state/events, path
     direction rendering and task menu actions preserved; obsolete adapter/layout/menu removed
   - [x] Trigger list migrated to Compose Material 3 with existing ViewModel state/events,
     schedule/interval rendering, enable toggle and menu actions preserved; obsolete
     adapter/layouts/menu removed
   - [x] Local file picker and remote folder picker list migrated to Compose Material 3 with shared
     immutable picker state/actions and existing path selection/navigation behavior preserved
   - [x] Remote list, provider picker, dynamic remote configuration form, shared dialogs and share
     destination action bar migrated to Compose Material 3 with immutable UI state/models; obsolete
     layouts, menus and adapters removed where superseded
   - [x] Settings categories (general, file access/SAF/VCP, theming, logging, notifications) migrated
     to Compose Material 3 backed by a typed DataStore `SettingsStore` with non-destructive one-way
     SharedPreferences migration and write-through compatibility mirror; obsolete preference XML,
     layouts and `PreferenceFragment` screens removed
   - [x] Task and trigger editors migrated to Compose Material 3 with immutable ViewModel UiState,
     callbacks/effects and validation behavior preserved; obsolete editor layouts removed
   - [ ] Remaining XML/AppCompat screens, preferences, adaptive layouts and accessibility review
8. [ ] Final validation and independent review
   - [ ] Both flavors, four ABIs and universal APK full validation on final SHA
   - [ ] Release/minified builds, native execution, 16 KB pages, migrations, backup and background work
   - [ ] Independent architecture and regression review on final SHA

## Stabilization checkpoint (2026-12-15)

- [x] Hosted baseline on `469a8dc8` (code identical to `d2a06d08`): Android validation
  `49553192108` passed, Maestro UI smoke `49553191935` passed, dependency verification
  `49553071473` passed on `d2a06d08`. This is the latest fully verified hosted checkpoint.
- [x] `900c8bda` passed Android validation (`49545506712`) and dependency chain (`49545506703`)
  locally/hosted, but its hosted Maestro run (`49545506732`) **failed** due to the launcher ANR
  dialog; it must not be described as fully verified. The ANR guard fixed it in later runs.
- [x] Integrated and locally verified stabilization `900c8bda` on `:app:testOssDebugUnitTest`,
  `:app:testRsDebugUnitTest`, `detekt`, `ktlintChanged`, `:app:lintOssDebug`, `:app:lintRsDebug`.
- [x] Hosted Android validation (`49545506712`) and dependency chain (`49545506703`) passed on
  `900c8bda`. Hosted Maestro `49545506732` exposed a hosted-emulator launcher ANR dialog during
  onboarding; `.maestro/smoke.yaml` now guards every onboarding/restart wait (`f72e9f6b`).
- [x] Data-integrity reviews completed and findings addressed for workers/triggers/aliases/DB
  (`ab1a73c9`, `20d4cd75`), backup/rollback/export (`3e6f12ef`, `0085f327`), SAF/WebDAV
  (`a1e4eaf0`) and remote config (`11f3c65a`); detekt findings resolved without changing
  thresholds (`846c1e5d`).
- [x] CI validation-scope hardening and 16-case shell test, Kover applied/wired for all core
  feature/safdav modules plus both app flavors, explicit emulator/instrumentation skip
  reporting (`a5e35bbd`). Coverage percentages not yet measured.
- [ ] Final integrated-SHA local/native/coverage validation, hosted Maestro confirmation,
  device/emulator validation of recovered Maestro/instrumentation/benchmark work, and P2 UI
  migrations remain pending. See `PROJECT_STATE.md` and `TODO.md` for exact state, preserved
  branches and ordered next steps.

## Validation evidence

- CI Android validation passed on pushed commits:
  - `05c48d6a`: run `49396098678`
  - `fe57dc32`: run `49398914858`
  - `706cbd3b`: run `49400536591`
  - `a2da0cef`: run `49406161147`
  - `8a0b6e1f`: run `49429049405`; Maestro UI smoke run `49429049710` also passed on the
    Compose settings hub journey
  - `d7539769`: Android validation run `49434839629`; Maestro run `49434839610` passed on the
    latest pushed SHA (commits after it are not yet pushed)
- Local integrated refactor batch through `48a3b92f`: `:app:testOssDebugUnitTest`,
  `:app:testRsDebugUnitTest`, `detekt`, `ktlintChanged`, `:app:lintOssDebug` and
  `:app:lintRsDebug` passed with `--no-build-cache` after clearing `app/build` (Go/native build
  excluded with `-x :rclone:buildAll`). This covers Agent 4 core/background decomposition and the
  Agent 1/2 explorer, remote configuration, dialog and sharing migrations.
- Local settings/task/trigger migration validation at `460dd4f0`: the same combined Gradle
  command (`:app:testOssDebugUnitTest :app:testRsDebugUnitTest detekt ktlintChanged
  :app:lintOssDebug :app:lintRsDebug -x :rclone:buildAll`, `--no-build-cache`, fresh `app/build`)
  passed in 3m 8s. New tests cover DataStore migration/mirror/backup refresh, settings logic,
  task/trigger editor ViewModels, remote configuration models, picker state, dialogs and
  Rcd/SAF/worker collaborators.
- Gradle build/CI modernization (`9992caf1`, `c1e82a60`) and the diagnostics/path-filter follow-up
  (`c498a083`) were checked with local Gradle configuration (`:rclone:help`); the combined
  validation above also exercised `:app` Gradle script configuration.
- Local `706cbd3b` + concurrency working tree: `:core:process:testDebugUnitTest`,
  `:app:testOssDebugUnitTest`, `:app:testRsDebugUnitTest`, `:app:lintOssDebug`,
  `:app:lintRsDebug`, `detekt`, `:app:compileOssDebugAndroidTestKotlin` and `ktlintChanged`
  passed. New tests cover process timeout/cancellation/spawn counts, single-invocation directory
  listing and filter entry edit/remove isolation.
- Local About/Markdown migration (on top of `55f0166e`): `:app:testOssDebugUnitTest`,
  `:app:testRsDebugUnitTest`, `:app:lintOssDebug`, `:app:lintRsDebug`, `detekt` and
  `:app:compileOssDebugAndroidTestKotlin` passed.
- Local VirtualContentProvider SAF decomposition (on top of `93237cb7`): extracted
  `VirtualFileState`, `RcdJobLock`, `RcdSession` and `PipeTransfer` with regression tests for
  sticky/cached cache semantics and job completion/timeouts. `:app:testOssDebugUnitTest`,
  `:app:testRsDebugUnitTest`, `detekt`, `ktlintChanged`, `:app:lintOssDebug` and
  `:app:lintRsDebug` passed.
- Local rcd decomposition (on top of `65ee33fa`): extracted `RcdEnvironment` and
  `RcdJobMonitor`, split RC request encoding/response decoding helpers, and added tests for
  proxy environment defaults and job lifecycle/dispatch. Transient job-status errors now requeue
  the job instead of dropping it on an NPE. `:app:testOssDebugUnitTest`,
  `:app:testRsDebugUnitTest`, `detekt`, `ktlintChanged`, `:app:lintOssDebug` and
  `:app:lintRsDebug` passed. Ktlint formatting was also applied to the preceding SAF extraction
  files so the changed-file style gate covers new files.
- Local Settings Compose migration (on top of `9313a612`): `:app:testOssDebugUnitTest`,
  `:app:testRsDebugUnitTest`, `detekt`, `ktlintChanged`, `:app:lintOssDebug` and
  `:app:lintRsDebug` passed.
- Local benchmark scaffolding validation: `:app:assembleOssBenchmark`,
  `:app:assembleRsBenchmark`, `:benchmark:assembleOssBenchmark`, `:benchmark:assembleRsBenchmark`
  and both harness `compile*BenchmarkKotlin` tasks passed. The OSS benchmark APK contains
  `assets/dexopt/baseline.prof`, `assets/dexopt/baseline.profm` and the profileinstaller metadata.
  Benchmark instrumentation/measurements have not run (no KVM/device).
- Earlier local waves through `706cbd3b`: modularization, convention plugins, structured
  concurrency, MVVM/UDF, toolchain upgrades, dependency verification metadata, Detekt/ktlint/Kover
  gates, design-system refactor, Compose library credits and Compose filter editor all passed their
  relevant builds, unit tests, lint, detekt and changed-file ktlint checks.
- The self-hosted runner skips device tests because `/dev/kvm`
  is unavailable. The hosted results below cover Android 14 on x86_64.
- At `0b51d1ad`, GitHub-hosted [Android validation](https://github.com/blesser663/Round-Sync/actions/runs/49412216258)
  passed instrumentation on API 34. [Maestro](https://github.com/blesser663/Round-Sync/actions/runs/49412216299)
  passed onboarding, storage, task navigation and restart. Device benchmarks and 16 KB page-size
  compatibility remain unverified.
- Local task/trigger list Compose migration (on top of `8a0b6e1f`): `:app:testOssDebugUnitTest`,
  `:app:testRsDebugUnitTest`, `detekt`, `ktlintChanged`, `:app:lintOssDebug` and
  `:app:lintRsDebug` passed. Obsolete list adapters, layouts and menus were removed, and stale
  detekt baseline entries were pruned.
- The Maestro smoke journey opens the Settings hub and checks its category rows; the hosted
  emulator run passed at `8a0b6e1f`. The smoke journey now also opens the Compose trigger list;
  task/trigger list smoke still requires a fresh CI run after pushing.
- Release/minified build validation is blocked on absent
  `app/.config/android/roundsync.keystore`; signing identity must not be weakened to work around it.
- Local emulator/instrumentation and 16 KB checks remain blocked by missing `/dev/kvm`; hosted CI
  covers some API 34/device paths. Actual device benchmark measurements have not run.
- The DataStore migration is intentionally one-way and idempotent: legacy SharedPreferences values
  are mirrored on writes and retained for un-migrated readers. Full removal of SharedPreferences
  remains deferred until all readers/backup flows migrate.
- Only checks actually executed on the stated SHA are claimed as verified.

## Technical debt and follow-up

- Remaining XML/AppCompat screens and SharedPreferences readers await the UI migration phase:
  main/file-explorer shells and lists, share destination/remote pickers, remote destination and
  serve dialogs, onboarding, logs and some task/trigger/settings fragment containers still host
  legacy XML or `ComposeView` shells. `MainActivity` and `FileExplorerFragment` still have large
  legacy sections despite collaborator extraction. `VirtualContentProvider` now delegates SAF
  state, rcd binding, job waiting and pipe transfer; its provider operations remain in one class.
  `RcloneRcd` now delegates environment construction, job monitoring and request
  encoding/decoding, while its public RC API and Jackson DTOs remain in one class.
- `SyncWorker` and `EphemeralWorker` now share connectivity preconditions and receiver lifecycle
  helpers, but retain large legacy field-heavy structures; deeper splitting is deferred until
  behavior coverage can be exercised on an emulator/device.
- Accessibility/adaptive layout review of remaining screens and complete migration of Settings
  consumers off the SharedPreferences compatibility mirror remain pending.
- Device Macrobenchmark/baseline profile measurements need a KVM-enabled runner or dedicated device;
  the harness compiles and packages on the JVM, but no timing or memory numbers are claimed yet.
- `SyncWorker` and `EphemeralWorker` retain legacy field-heavy structure; notification and status
  collaborators are extracted, but deeper worker splitting is deferred until behavior coverage can
  be exercised on an emulator/device.
- CI workflow concurrency deliberately cancels superseded intermediate runs; full validation is
  recorded by the workflow on completed pushes.
