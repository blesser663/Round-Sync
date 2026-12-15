# Shell, Explorer and Legacy UI Migration Plan

Status: approved architecture direction derived from the Wave 2 read-only architecture review
(2026-12-15), updated 2026-12-16 for the controlled handoff. No production behavior is changed
by this document. Authoritative current state and validation: `CODEX_HANDOFF.md` and
`PROJECT_STATE.md`. Baseline contracts: preserve application ID, provider authorities,
database/backup compatibility, minSdk 23, both flavors, native ABIs, entry points and existing
user-visible flows.

## Current state at handoff

- **Completed coordinators:** `app/.../shell/` now contains `ShellNavigation.kt`,
  `StartupCoordinator.kt`, `ConfigTransferCoordinator.kt`, `ConfigImportViewModel.kt`, and
  `HostContracts.kt` with pure/contract tests. Back with drawer open now consumes/closes the
  drawer rather than also dispatching default back; drawer import/export starts the flows.
  Config import/export lifecycle, cancellation/rollback/rotation recovery, and host interfaces
  replacing concrete Activity casts are in place. These are intentional behavior changes
  codified by `ShellNavigatorTest`/contract tests; confirm with product if needed.
- **Migrated UI surfaces (Compose Material 3/state):** design system, library credits, filter
  editor, About/changelog/contributors, settings hub/categories, task list, trigger list,
  local/remote pickers, remote list/provider picker/dynamic remote config form, shared dialogs,
  task/trigger editors, share destination action bar/screen, and remote folder picker screen.
  Share destination has Compose state/events with rotation recovery, relative path/breadcrumb
  handling and saved-state restoration. Remote folder picker has immutable state/restoration,
  parceled `initial_path`, corrected result paths (root `/remoteName`, nested `/folder`) and
  nested results mapped by `syncRemoteSection()` to `remote:folder` (`f7fd5554`, `c2bc145a`).
- **Remote configuration/secrets:** edit-target config loading is asynchronous/off-main/
  cancellable and retries after activity recreation if the restored fragment is not
  `DynamicRemoteConfigFragment`; editable sensitive fields require non-blank re-entry on
  restore; managed/non-editable fields including OAuth `token` are exempt. Fragment args/saved
  state carry no secrets.
- **Accessibility/adaptive P2:** log title/timestamp actions without nested clickable
  duplicates, task direction width cap/semantics, disabled save FAB semantics, localized
  `a11y_*` strings for `ca`/`de`/`zh-rCN`, decorative icon hiding, contextual unit selector
  description, strengthened layout/locale tests. Native-speaker/TalkBack/device review pending.
- **Still legacy / not migrated:**
  - `MainActivity` remains the launcher/shortcut/config-action target hosting the legacy
    XML/AppCompat shell (`app_bar_main.xml` toolbar, drawer/content layout) and owns startup
    permission/onboarding gates, fragment replacements/back-stack and cache cleanup. It retains
    detekt `LargeClass`/suppression debt pending shell split.
  - `FileExplorerFragment` remains the legacy RecyclerView/state host controlling
    activity-owned toolbar, search, breadcrumb, bottom/move bars and mutable state; no
    Compose shell or `ExplorerChrome` bridge yet.
  - `ShareFragment` and `RemoteFolderPickerFragment` are Compose hosts (`ComposeView`) but
    still contain some legacy fragment lifecycle/container code; Share/picker on-device
    rotation instrumentation is absent.
  - Other legacy XML/`ComposeView` hosts include `LoadScreen`/onboarding and some settings/
    remote dialog hosts; SharedPreferences compatibility mirror readers remain.
  - `VirtualContentProvider` delegates SAF state/jobs/pipe transfer but retains provider
    operations in one class; `RcloneRcd` retains its public RC API; `SyncWorker`/
    `EphemeralWorker` remain large field-heavy structures.
  - No Navigation Compose dependency exists; do not add one (or `ui-test-junit4`) without a
    separate compatibility/dependency-verification review.

Known defects and their status:

- Resolved in integrated work: Share restored-content crash/missing restoration and rotation/
  relative path handling (`wave3/share-ui-v2`); remote picker `initialPath` process-death
  argument restoration and main-thread directory creation/result path (`wave3/picker-ui`);
  remote config secret state in saved state/async edit loading (`wave3/remote-secrets-v2`,
  `1c0991d4`, `4bdf9d26`).
- Still to fix with migration (tests first): preference-listener leak and duplicate thumbnail
  service starts/main-thread port setup in explorer; main-thread sorting/filtering and
  directory-loading/stream ownership issues in `FileExplorerFragment`; synchronous VCP
  cache-miss/listing calls on provider paths; legacy toolbar title layout visibility affecting
  hosted Maestro (`app_bar_main.xml`).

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
  `initialPath` process-death restoration must remain exact. Root selection returns
  `/remoteName`; nested selection returns `/folder`; callers map nested results through
  `syncRemoteSection()`.
- `ShareFragment` preserves destination selection result/upload/cancel flow, breadcrumb/path
  state, new-folder error handling and orientation decision (removal only as an explicit
  reviewed behavior change). Saved-state restoration includes in-flight load/folder creation,
  explicit loading/initialized/content state and pending upload restoration.

### SAF and native boundaries

- Preserve provider authority/IDs, projections, notifications, permission/grant semantics,
  pipe/open transfer behavior and single-process directory listing boundaries.
- Do not mix `VirtualContentProvider`/`saf`/`safdav` edits into shell/explorer changes.
- The unintegrated `wave3/safdav-verify` branch (`c77ca9b9`) must not be integrated as-is;
  residual correctness findings are in `CODEX_HANDOFF.md` section E.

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
5. **Share and RemoteFolderPicker**: finish migration of remaining fragment containers/IO to
   Compose state/events without changing result contracts; add rotation/instrumentation
   coverage.
6. **Cleanup**: remove obsolete layouts/adapters/fragments/compat paths only after references
   are gone and replacements are verified.

## Implementation sequence and acceptance

Dependency order is risk-ranked; land each step with tests before/with behavior changes.

### Step 0 — Guard tests (partially complete)

Shell navigation/back/startup/config-transfer/explorer contract/share state/picker state tests
exist in part (`ShellNavigatorTest`, shell contract tests, Share/Picker state tests,
`SelectionStateTest`/explorer sorting/restoration tests). Keep existing `ScreenMigrationTest`,
`AppStateStoreTest`, config, directory/sorting, `FileOpenCoordinatorTest`, dialogs and SAF
tests green. Add remaining guard tests before refactoring each legacy host.

### Step 1 — Pure coordinators (complete)

Extracted `ShellNavigation`, `StartupCoordinator`, `ConfigTransferCoordinator`,
`ConfigImportViewModel`, and `HostContracts`; XML UI largely intact; concrete Activity casts
replaced by host interfaces where migrated; config/import/alias work moved off main or made
cancellable (`c22b3075`, `4bdf9d26`). Acceptance: unit tests cover precedence/back/action/
import/export/permission branches and both flavor compiles/tests — passed local gate on
`4bdf9d26`.

### Step 2 — Compose shell + ExplorerChrome bridge (pending)

Introduce Material 3 shell/drawer/scaffold and `ExplorerChrome`; migrate explorer toolbar/
breadcrumb/search/selection/move ownership; preserve `FileExplorerFragment.newInstance` and
existing Maestro semantics during transition. Also resolve legacy toolbar title layout
visibility. Acceptance: shell/bridge tests, `ScreenMigrationTest`, theme recreate,
`onNewIntent`, hosted Maestro flows.

### Step 3 — Explorer state/ViewModel + Compose (pending)

Implement immutable state/reducer/ViewModel and Compose explorer; fix lifecycle/streaming/
thumbnail/preference/main-thread issues; preserve listing/sort/search/selection/move/results/
restoration and capability visibility. Acceptance: explorer state/listing tests, existing
explorer tests, compile/lint/detekt/ktlint both flavors.

### Step 4 — Share and RemoteFolderPicker (substantially implemented; verification pending)

Compose state/events, restored-content handling, state restoration, `initialPath` arguments,
path/breadcrumb and main-thread new-folder IO fixes are integrated (`9d9635ae`, `c30fd71b`,
`f7fd5554`, `c2bc145a`). Remaining: finish any legacy fragment container cleanup, add
instrumented rotation/pending-upload coverage, verify on device. Acceptance: state restoration/
result contract/error/progress tests and caller verification plus device instrumentation.

### Step 5 — SAF/VCP and RCD/process follow-ups (pending)

After shell/explorer, decompose VCP projection/cache/listing/transfer/notification boundaries
and RCD/process ownership with contract tests; coordinate SAF owners; no shell edits mixed in.
Remediate `wave3/safdav-verify` separately as described in `CODEX_HANDOFF.md` section E.

### Step 6 — Cleanup and final validation (pending)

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
  available; strict 16 KB packaged verification (`tools/verify_native.py --require-16k`);
  Kover reports/verify without lowering thresholds.
- Hosted Android validation, dependency verification, Maestro smoke/extended flows,
  instrumentation and benchmarks on KVM/device when available; report executed vs cached vs
  skipped vs blocked explicitly. See `docs/testing.md` for current commands and evidence.
