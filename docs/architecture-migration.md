# Shell, Explorer and Legacy UI Migration Plan

Status: approved architecture direction derived from the Wave 2 read-only architecture review
(2026-12-15). No production behavior is changed by this document. Baseline contracts: preserve
application ID, provider authorities, database/backup compatibility, minSdk 23, both flavors,
native ABIs, entry points and existing user-visible flows.

## Current state

- `MainActivity` remains the launcher/shortcut/config-action target and owns startup
  permission/onboarding gates, config lock/import/export, local-alias refresh, drawer/pinned
  remote navigation, fragment replacements/back-stack handling and cache cleanup.
- Most feature screens are Compose Material 3 hosted in legacy fragments/activities via
  `ComposeView`. No Navigation Compose dependency exists; do not add one without a separate
  compatibility/dependency-verification review.
- `FileExplorerFragment` still directly controls activity-owned toolbar, search, breadcrumb,
  bottom/move bars and mutable state. `ShareFragment` and `RemoteFolderPickerFragment` still
  contain legacy list/state and lifecycle gaps.
- `VirtualContentProvider` delegates SAF state/jobs/pipe transfer but retains provider
  operations in one class; `RcloneRcd` similarly retains its public RC API.

Known defects to fix with the migration (tests first):
- Preference-listener leak and duplicate thumbnail service starts/main-thread port setup in
  the explorer.
- Main-thread sorting/filtering and directory-loading/stream ownership issues.
- `ShareFragment` adapter-before-init crash on restored content and missing restoration.
- `RemoteFolderPickerFragment` main-thread directory creation and `initialPath` not stored in
  arguments for process recreation.
- Synchronous VCP cache-miss/listing calls on provider paths.

## Behavioral contracts to preserve

### Startup, permissions and config

- Launcher/onboarding redirect: permissions/intro gate must preserve current precedence,
  upgrade handling, encrypted-config unlock prompt, shortcut finish behavior and cache cleanup.
- Config import/export: exact dialogs/actions, content-validated ZIP import, failure mapping,
  preference/list clearing, encrypted import re-prompt, local-alias/shortcut refresh, loading
  dismissal on failure/cancellation, and activity-result/process-recreation guards.
- Action compatibility: preserve `MAIN_ACTIVITY_START_*` actions, shortcut extra handling,
  `SharingActivity` share intents and `onNewIntent` semantics.

### Navigation and shell

- Drawer selection resets to top-level destination and records `lastOpenFragment`.
- Pinned remote navigation preserves its special back-stack behavior.
- Back precedence: drawer open → close; explorer selection/search/FAB/path handling; tasks and
  triggers back to remotes; otherwise finish.
- Settings/About remain separate activities in the initial shell phase, preserving theme
  recreate result behavior.
- Survive configuration changes and process recreation using explicit saved state; do not
  duplicate config actions on resume/recreation.

### Explorer, pickers and sharing

- Preserve root/path stack/breadcrumb truncation, cache validity and invalidation, sort tokens
  and legacy sort flip behavior, search/selection/move/title/bottom-bar/move-bar behavior,
  file capabilities/actions, activity results (upload/download/sync/stream), broadcast refresh,
  scroll position restoration and large saved-state trimming.
- `RemoteFolderPicker` result contract (`REQUEST_KEY`/`RESULT_PATH`), path normalization,
  directory-vs-item selection, back/title restoration, new-folder errors/progress and
  `initialPath` process-death restoration must remain exact.
- `ShareFragment` preserves destination selection result/upload/cancel flow, breadcrumb/path
  state, new-folder error handling and orientation decision (removal only as an explicit
  reviewed behavior change).

### SAF and native boundaries

- Preserve provider authority/IDs, projections, notifications, permission/grant semantics,
  pipe/open transfer behavior and single-process directory listing boundaries.
- Do not mix `VirtualContentProvider`/`saf`/`safdav` edits into shell/explorer changes.

## Target design (minimal, no unnecessary layers)

1. **Navigation model**: explicit immutable `ShellDestination`/`ShellState`/`ShellNavigator`
   under `app/.../shell/`, with root selection, top-level reset, pinned-remote behavior, back
   precedence and effects for settings/about/import/export/dialogs. Avoid Navigation Compose
   initially.
2. **Startup and config coordinators**: pure/injected `StartupCoordinator` and
   `ConfigTransferCoordinator` (or small import/export equivalents) owning decisions and
   effects; Activity/Fragment adapters handle lifecycle and activity-result APIs. Expose a
   small config-import host interface for `RemotesFragment`/`PermissionFragment` instead of
   concrete `MainActivity` casts.
3. **Shell host**: Compose Material 3 drawer/scaffold hosting a `FragmentContainerView` for the
   existing explorer during transition. `ExplorerChrome` bridge owns title/search/crumbs/
   bottom/move bars/navigation icon/dialogs so the fragment stops touching shell IDs. Keep XML
   layouts until the bridge is verified.
4. **Explorer state**: immutable `ExplorerUiState`, reducer/ViewModel, saved-state restore,
   derived visible items, selection/move/search/sort state and effect dispatch. Keep listing
   through the existing `DirectoryViewModel`/single native boundary; move sorting/filtering off
   main; fix listener/thumbnail/stream ownership. Replace legacy explorer UI with Compose after
   parity tests.
5. **Share and RemoteFolderPicker**: migrate remaining screens to Compose state/events, fixing
   restoration, main-thread IO and argument problems without changing result contracts.
6. **Cleanup**: remove obsolete layouts/adapters/fragments/compat paths only after references
   are gone and replacements are verified.

## Implementation sequence and acceptance

Dependency order is risk-ranked; land each step with tests before/with behavior changes.

### Step 0 — Guard tests
Add tests for shell navigation/back/startup/config transfers/explorer reducer+listing/share
state/picker restoration. Keep existing `ScreenMigrationTest`, `AppStateStoreTest`, config,
directory/sorting, `FileOpenCoordinatorTest`, dialogs and SAF tests green.

### Step 1 — Pure coordinators
Extract shell navigation/startup/config-transfer coordinators; keep XML UI intact; replace
concrete Activity casts with host interfaces; move cache/alias/IO work off main.
Acceptance: unit tests cover all precedence/back/action/import/export/permission branches and
both flavor compiles/tests.

### Step 2 — Compose shell + ExplorerChrome bridge
Introduce Material 3 shell/drawer/scaffold and `ExplorerChrome`; migrate explorer toolbar/
breadcrumb/search/selection/move ownership; preserve `FileExplorerFragment.newInstance` and
existing Maestro semantics during transition.
Acceptance: shell/bridge tests, `ScreenMigrationTest`, theme recreate, `onNewIntent` checks.

### Step 3 — Explorer state/ViewModel + Compose
Implement immutable state/reducer/ViewModel and Compose explorer; fix lifecycle/streaming/
thumbnail/preference/main-thread issues; preserve listing/sort/search/selection/move/results/
restoration and capability visibility.
Acceptance: explorer state/listing tests, existing explorer tests, compile/lint/detekt/ktlint
both flavors.

### Step 4 — Share and RemoteFolderPicker
Migrate both to Compose state/events; fix restored-content crash, state restoration,
`initialPath` arguments and main-thread new-folder IO.
Acceptance: state restoration/result contract/error/progress tests and caller verification.

### Step 5 — SAF/VCP and RCD/process follow-ups
After shell/explorer, decompose VCP projection/cache/listing/transfer/notification boundaries
and RCD/process ownership with contract tests; coordinate SAF owners; no shell edits mixed in.

### Step 6 — Cleanup and final validation
Remove dead layouts/adapters/resources, update Maestro selectors/seeds, reduce suppressions/
baselines, run full validation including hosted CI, device/emulator and benchmarks where
available. Never claim unexecuted device checks.

## Regression test matrix

Must cover: shell navigation/back/drawer/pinned/shortcut/process recreation; startup/permission/
onboarding/config lock/cache/alias; config import/export branches and error/cancellation;
explorer reducer/listing/stale cancellation/errors/off-main sorting/restoration/listener/
thumbnail ownership; Share restored state/new-folder/result; picker `initialPath`/selection/
result/normalization/back/new-folder errors; VCP projections/query/notify/grants/pipe/cache
miss; instrumented launcher/share/process-death/SAF flows and Maestro journeys.

## File ownership and conflict map

- Shell/explorer owner is the single coordinated owner for `MainActivity`,
  `FileExplorerFragment`, new shell/explorer state/Compose files and shared shell layouts.
- Config/backup owner keeps `RcloneConfiguration`, `ConfigBackup*`, `LocalAliasManager` and
  MainActivity config flows serialized with shell owner via coordinator interfaces.
- Remote-config owner retains `RemoteConfig/**`, remote lists and picker screens; coordinate
  `RemoteFolderPicker*`/`RemotesFragment` before changes.
- SAF/VCP owner retains `VirtualContentProvider`, `saf/**`, `safdav/**`, `RcloneRcd`/`rcd/**`;
  shell phase should not touch these files.
- CI/build owner owns Gradle/dependency verification/metadata changes, including any future
  Navigation Compose proposal; UI phases avoid dependency edits.
- Benchmark owner keeps `benchmark/**` and docs; shell/explorer must preserve startup/scroll
  destinations and selectors used by benchmarks.
- Avoid simultaneous edits to `AndroidManifest.xml`, `AppContainer`/Application composition
  root, shared design-system primitives and service intents; keep changes additive.

## Validation gates

- Both flavors app unit tests; `core:data`, `core:process`, `feature:explorer`, `safdav` tests.
- `detekt`, `ktlintChanged` with implementation base, both flavor Android lint.
- Both debug APK and androidTest assemblies; native `:rclone:buildAll` and execution when
  available; Kover reports/verify without lowering thresholds.
- Hosted Android validation, dependency verification, Maestro smoke/extended flows,
  instrumentation and benchmarks on KVM/device when available; report executed vs cached vs
  skipped vs blocked explicitly.
