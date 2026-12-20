# Shell, Explorer and Legacy UI Migration Plan

Status: approved architecture direction derived from the Wave 2 read-only architecture review
(2026-12-15), updated 2026-12-20 after migrating the remaining drawer behavior to Compose.
For the current state and validation results, see
`CODEX_HANDOFF.md`, `PROJECT_STATE.md`, and `OVERNIGHT_REPORT.md`. Baseline
contracts: preserve application ID, provider authorities, database/backup compatibility,
minSdk 23, both flavors, native ABIs, entry points and existing user-visible flows.

## Current state (2026-12-20 update)

- **Completed coordinators:** `app/.../shell/` now contains `ShellNavigation.kt`,
  `StartupCoordinator.kt`, `ConfigTransferCoordinator.kt`, `ConfigImportViewModel.kt`, and
  `HostContracts.kt` with pure/contract tests. Back with drawer open now consumes/closes the
  drawer rather than also dispatching default back; drawer import/export starts the flows.
  Config import/export lifecycle, cancellation/rollback/rotation recovery, and host interfaces
  replacing concrete Activity casts are in place. These are intentional behavior changes
  codified by `ShellNavigatorTest`/contract tests; confirm with product if needed.
- **Wave14 architecture/UI (wave14 commits `eb689ad8`, `365614e6`, `78146cbd`, `101406ad`,
  `9f92b779`, log fix `13a7dd7c`):** `MainActivity` delegates pinned-remote/shortcut refresh
  to `ShellPinnedRemoteCoordinator`; `FileExplorerFragment` delegates menu/FAB overlay tokens
  to `ExplorerOverlayState`, `ExplorerDirectoryStore` shares invalidated content snapshots,
  and `ExplorerSearchController` guards index reuse by revision/locale/list identity;
  `SyncWorker` delegates output parsing/stale-generation/cancellation paths to
  `SyncOutputCoordinator`; remote folder picker search is wired through host top app bar
  state with empty/clear/back/IME/restoration coverage; shared Material 3 dialogs gained
  destructive/disabled button colors and scrollable/wrapped content for compact layouts.
  Filtered log empty state keeps controls static (focus-safe) with a scrollable content area.
- **Wave13 architecture/UI (`2d09373a`):** `VirtualContentProvider` now delegates query/
  catalog coordination to `ProviderQueryCoordinator`, `ProviderCatalogRefresher`, and
  `ProviderProjections`; mutation/reservations remain in `ProviderDocumentOperations` as the
  next VCP decomposition slice. Explorer search feedback/clear actions and stale scroll-restore
  guards are covered by interaction regressions; log filtered-empty states offer Clear filters;
  sharing modal overlays block underlying interaction and clear focus while keeping overlay
  actions reachable.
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
- **Overnight 2026-12-17 migration progress:**
  - Compose Material 3 shell/drawer/scaffold + `ExplorerChrome` bridge are integrated
    (`074b2d8a`..`3ecbee2b`, published baseline `4e089f05`); hidden legacy compatibility
    chrome preserves existing test/Maestro selectors during transition.
  - Compose explorer is integrated (`ec7c4a3b` merged `94f00f7d`); `FileExplorerFragment`
    remains a compatibility host for result/back contracts while Compose owns list/row/
    anchored menus/breadcrumbs/search state through `ExplorerChrome`.
  - Shared `RoundSyncHostTheme` covers 28 hosts; onboarding, settings, task/trigger hosts,
    logs, remotes, share destination, and remote folder picker are on Compose Material 3
    (`8f40f15f`, `4cae189b`, `533b2bc5`, `89196124`).
  - Share/picker host cleanup (`336a6a35` merged `d31e6396`) moves breadcrumbs into shared
    Compose `RoundSyncBreadcrumbRow`, uses Material 3 pull-to-refresh, and removes
    `fragment_remote_folder_picker_list.xml` plus legacy `BreadcrumbView`/`SwipeRefreshLayout`
    wiring from `RemoteFolderPickerFragment`, `ShareFragment`, and `TaskActivity`.
- **Still legacy / not migrated:**
  - `MainActivity` still handles launcher and shortcut intents, startup and permission gates,
    fragment transactions and cache cleanup. An AppCompat toolbar supplies options-menu
    actions. The drawer uses Compose for both display and interaction.
  - `FileExplorerFragment` remains a compatibility host around the Compose explorer; legacy
    `showFileMenu` test hooks and some XML/AppCompat plumbing remain pending replacement
    validation.
  - Share/picker on-device rotation instrumentation and TalkBack/large-font checks remain
    absent; picker/share fragment containers intentionally retain lifecycle glue.
  - SharedPreferences compatibility mirror readers and some older remote dialog/Settings
    plumbing remain; `LoadScreen` was migrated in M-onboarding.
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
- Resolved overnight: explorer listener/thumbnail-service ownership, off-main sorting/
  filtering, scroll retention and per-row anchored menus (`ec7c4a3b`/`94f00f7d`); legacy
  toolbar title layout visibility (hosted Maestro passed on `4e089f05`); Share/picker async
  preflight/listing/creation and breadcrumb Compose cleanup (`08e83f24`, `336a6a35`).
- Resolved 2026-12-18: Blue Material 3/Compose shell/explorer chrome modernization, editor
  validation/failure/error accessibility and picker/explorer recovery, failed-listing cache
  poisoning, startup recovery malformed-marker handling, Robolectric isolation/animation
  hangs, editor card insets and resting refresh-indicator ghost (`ff91b4ef`).
- Remaining follow-ups: VCP mutation/reservation/cleanup decomposition and broader RCD
  session decomposition; inline directory-error/retry parity for Share and remote
  destinations; removing the AppCompat toolbar after replacing and testing its menu
  contract; remaining Compose UI-level per-row anchoring/restoration device coverage;
  TalkBack/large-font review; device Macrobenchmarks and real SAF provider scenarios;
  picker filtered-empty copy parity and optional direct disabled-button/coordinator-cancel
  test breadth. Filtered log empty-state vertical centering is improved via padding but
  exact viewport centering remains optional polish.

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

### Step 2 — Compose shell + ExplorerChrome bridge (complete)

Material 3 shell/drawer/scaffold and `ExplorerChrome` are integrated (`074b2d8a`,
`5f303d86`, `3ecbee2b`, published baseline `4e089f05`); explorer toolbar/breadcrumb/search/
selection/move ownership is bridged while preserving `FileExplorerFragment.newInstance` and
the original Maestro selectors. Hosted Maestro flows
passed on `4e089f05` (run `49927629566`); shell/bridge, `ScreenMigrationTest`, theme recreate,
and `onNewIntent` tests pass. Legacy toolbar title layout visibility was fixed.

The December 20 migration removed the hidden `NavigationView`, its menu and header.
`ShellDrawerCoordinator` now resolves taps from the drawer, bottom bar and rail. It uses
remote names to restore a pin after recreation, because row IDs are local to the activity.
Removing or invalidating a pin retires its ID. A delayed tap is ignored and a later pin
refresh respects any newer top-level selection. The visible Compose nodes expose the
existing resource IDs for automation. On short screens or at large font sizes, Settings
and About scroll with the destinations to keep all actions reachable.

### Step 3 — Explorer state/ViewModel + Compose (complete; P3 UI test gaps)

Immutable `ExplorerUiState`/ViewModel and Compose Material 3 explorer are integrated
(M-explorer `ec7c4a3b` merged `94f00f7d`, review approved no P0–P2). Per-row anchored
dropdown menus, app-context thumbnail cleanup, full filename semantics, hoisted scroll
retention, `FileItem` equality/hash contract, deterministic rotation/lifecycle tests, and
off-main sorting/filtering are in place; compilation/lint/detekt/ktlint and explorer tests are
covered by the final tree validation. Residual P3: no Compose UI-level test for per-row
dropdown anchoring/scroll retention/long-filename visuals; legacy `showFileMenu` test hook
remains duplicated.

### Step 4 — Share and RemoteFolderPicker (complete; device rotation coverage pending)

Compose state/events, restored-content handling, state restoration, `initialPath` arguments,
path/breadcrumb and main-thread new-folder IO fixes are integrated (`9d9635ae`, `c30fd71b`,
`f7fd5554`, `c2bc145a`). Overnight remediation `08e83f24`/`126709f4` moved catalog/preflight/
listing off main with failure-aware generations; Compose host cleanup `336a6a35` merged
`d31e6396` moves breadcrumbs into shared `RoundSyncBreadcrumbRow`, uses Material 3 pull-to-
refresh, removes the legacy picker XML layout, and deletes legacy `BreadcrumbView`/
`SwipeRefreshLayout` wiring. Remaining: instrumented on-device rotation/pending-upload
coverage and real-provider checks. Acceptance: state restoration/result contract/error/
progress tests and caller verification pass (covered by final tree validation); device
instrumentation remains follow-up.

### Step 5 — SAF/VCP and RCD/process follow-ups (remediation complete; decomposition follow-up)

Audit remediations for SAF/VCP/RCD/process ownership are integrated and independently
reviewed: C2 streaming stderr/force-kill (`10793d24`), C3 process ownership recovery
(`51580d1f`..`b7f89956`), C4 SAF provider hardening (`6180fba5`), and C2/C3/C4 residual
P2/P3 advisories are documented in `CODEX_HANDOFF.md` / the overnight report. Larger VCP
projection/cache/listing decomposition and RCD session decomposition remain follow-up
architecture work; the preserved `wave3/safdav-verify` branch (`c77ca9b9`) remains
unintegrated per section E.

### Step 6 — Cleanup and final validation (in progress)

Completed: obsolete `fragment_remote_folder_picker_list.xml` and legacy picker/share
breadcrumb and swipe-refresh wiring removed (`336a6a35`); all weighted `detekt` findings in
`:app` and `:core:data` resolved without config/threshold changes or new baseline entries
(`73d66b38`, `d58562ef`, `6593d091`, `b42c5afe`, `ea94b01c`; only 11 stale onboarding
baseline entries pruned in `72e26024`); Wave 7 Blue Material 3 design system, Compose shell/
navigation/explorer chrome, worker/SAF/RCD/services decomposition, sync output policy and
thumbnail coordinator landed (`12d98dd8`..`91539de3`, `304da675`, `1c103b35`); editor validation/
failure/error accessibility, picker/explorer recovery, startup recovery hardening (`cab352f3`),
Robolectric isolation/animation-policy fixes, and final editor card-inset + resting refresh
indicator fixes (`ff91b4ef`) landed. Fresh local pre-push gates on final code tree `ff91b4ef`
passed (six JVM tasks, detekt/ktlintChanged/Kover/lint, both debug builds, AndroidTest/benchmark
assemblies, native build + strict 16 KB verification, Python/shell harness, instrumentation
OSS/RS, five Maestro flows, JVM microbenchmark, visual matrix). Hosted validation of `ff91b4ef`
is pending/unavailable (no runs created; dispatch returned HTTP 422 Actions disabled); latest
observed runs on `1355e8d1` were Android validation failure (JVM assertion/timeout addressed
locally) and Maestro success. Docs reconciled.

Remaining work: keep compatibility hooks until hosted Maestro/device replacement exists,
revisit narrow boundary suppressions with architecture work, remove legacy adapters after
reference verification, and run hosted CI/benchmarks where available. Do not claim unexecuted
device checks; release/minified and 16 KB runtime startup remain blocked as documented.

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
