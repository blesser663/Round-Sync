# Search performance measurements (s13/perf-search)

Historical results from 2026-12-19. “Current branch” below refers to the
search experiment at that time. See [project state](../PROJECT_STATE.md)
for today's evidence and the [benchmark guide](benchmark.md) for device runs.

## Scope and environment

- Branch: `s13/perf-search` (merged baseline `4b89c09b`, merged `wave11/search-perf` at `e97534a0`).
- Worktree: `/var/home/localhost/Documents/Round-Sync-worktrees/s13/perf`.
- Measurements are desktop JVM test-worker measurements only. They are **not** Android
  device, emulator, startup, scrolling, or directory-load Macrobenchmark results.
- Host: Linux x86_64, 16 logical CPUs, AMD Ryzen 7 7735HS; desktop JVM test workers
  (the app build configures `maxHeapSize = "2g"` and `forkEvery = 25` for its test
  tasks; the `:feature:explorer` microbenchmark uses Gradle worker defaults).
- Toolchain: JDK 17.0.20.1+1 (`JAVA_HOME=/var/home/localhost/android-tools/jdk-17.0.20.1+1`),
  Android SDK at `/var/home/localhost/android-tools/sdk`.
- Gradle was serialized with `flock -w 1800 /tmp/opencode/gradle-build.lock` and invoked
  with `--no-daemon --max-workers=2 -x :rclone:buildAll`.
- A baseline snapshot was extracted into `/tmp/opencode/s13-baseline` with
  `git archive 4b89c09b` for before/after comparison; only a temporary
  `DirectorySearchBaselineMicrobenchmark` harness was added inside that extracted
  snapshot. The main worktree and other worktrees were not modified.

## Correctness changes accompanying the performance work

The merged search/sort optimization and the picker decomposition were kept, with these
review/task corrections:

- Ported the coherent uncommitted picker decomposition from the `w11/search-perf`
  worktree (`RemoteFolderPickerContentPreparer`, `RemoteFolderPickerInitializer`,
  `RemoteFolderPickerListingSupport`) without modifying that worktree.
- Cached picker navigation publishes cached items immediately with `initialized = true`,
  while preserving the background sort/query pipeline.
- Sort-only picker commits use `DirectoryObject.setContent(..., refreshTimestamp = false)`,
  preserving the cached snapshot timestamp so stale cached listings (expired or valid) are
  not made to look freshly fetched before a silent refresh succeeds. Fresh network listings
  in `onDirectoryLoaded` still stamp a new timestamp.
- Explorer cached navigation/sort (`ExplorerContentController`) and share/remote destination
  cached navigation/sort also pass `refreshTimestamp = false`; `ExplorerDirectoryStore.setContent`
  exposes that flag. A cached sort that commits before a silent refresh fails (or repeated
  destination cached navigation/sort) therefore cannot extend cache validity and make the
  next `onStart` skip the required refresh. Fresh listing writes still use the default
  timestamp refresh.
- A silent listing failure cancels pending preparation and advances the preparation epoch,
  so late sort work cannot clear loading or refresh a stale cache timestamp. If search mode
  has a pending query, filtering is restarted against the cached content after loading
  clears instead of leaving unfiltered items under the active query.
- `updateDirectory` keeps selection by value equality (`snapshot.contains`) instead of
  identity-only filtering.
- Explicit dialog sort selection is limited to pending listing/preparation; it is cleared
  for direct sorts and navigation so restored date/size preferences and post-dialog
  navigation follow the same legacy `sortCurrent` token behavior.
- Restored picker search publishes filtered visible items and filtered selection
  immediately; background preparation still completes off the caller thread and preserves
  selection changes made while loading.
- Explorer search filtering checks index ownership (`searchIndex.items === items`) before
  using a cached `SearchKeyIndex`.
- Added `UiState.contentRevision` so `StateFlow` still publishes a replacement listing whose
  `FileItem` values compare equal under the legacy `FileItem.equals` (path/name identity)
  but whose objects/list keys are fresh.

New/updated tests: `RemoteFolderPickerCachedRaceTest`,
`RemoteFolderPickerFolderCreationTest`, `RemoteFolderPickerRestorationTest`,
`RemoteFolderPickerAsyncTest`, `RemoteFolderPickerViewModelStateTest`,
`RemoteFolderPickerViewModelTest`, `ExplorerViewModelTest`,
`ExplorerDirectoryStoreTest`, `ShareDestinationViewModelTest`,
`RemoteDestinationViewModelTest`, `ExplorerStateTest`,
`DirectoryObjectCacheBehaviorTest`, and `DirectorySearchMicrobenchmark`.

## JVM sorting microbenchmark (unchanged sort path)

The existing `DirectoryOrganizerMicrobenchmark` was run fresh on both baseline
`4b89c09b` and the current branch. It compares six sort modes on 48- and 1024-item
fixtures against legacy `FileComparators`, with allocations sampled through the HotSpot
thread allocation bean. Ordering parity assertions passed.

Baseline `4b89c09b` (fresh `--rerun-tasks`):

| Size | Mode | Legacy ms/sort | Optimized ms/sort | Speedup |
| --- | --- | --- | --- | --- |
| 48 | alpha-asc | 0.0176 | 0.0057 | 3.09x |
| 48 | alpha-desc | 0.0075 | 0.0053 | 1.43x |
| 48 | time-asc | 0.0075 | 0.0021 | 3.55x |
| 48 | time-desc | 0.0077 | 0.0018 | 4.34x |
| 48 | size-asc | 0.0069 | 0.0022 | 3.19x |
| 48 | size-desc | 0.0032 | 0.0017 | 1.81x |
| 1024 | alpha-asc | 0.2747 | 0.1119 | 2.45x |
| 1024 | alpha-desc | 0.3270 | 0.1154 | 2.83x |
| 1024 | time-asc | 0.1282 | 0.0759 | 1.69x |
| 1024 | time-desc | 0.1434 | 0.0734 | 1.95x |
| 1024 | size-asc | 0.1324 | 0.0840 | 1.58x |
| 1024 | size-desc | 0.1551 | 0.0874 | 1.77x |

Current branch (fresh `--rerun-tasks`):

| Size | Mode | Legacy ms/sort | Optimized ms/sort | Speedup |
| --- | --- | --- | --- | --- |
| 48 | alpha-asc | 0.0133 | 0.0052 | 2.58x |
| 48 | alpha-desc | 0.0077 | 0.0051 | 1.50x |
| 48 | time-asc | 0.0036 | 0.0022 | 1.61x |
| 48 | time-desc | 0.0078 | 0.0018 | 4.30x |
| 48 | size-asc | 0.0066 | 0.0019 | 3.43x |
| 48 | size-desc | 0.0072 | 0.0019 | 3.72x |
| 1024 | alpha-asc | 0.2908 | 0.1137 | 2.56x |
| 1024 | alpha-desc | 0.2864 | 0.1179 | 2.43x |
| 1024 | time-asc | 0.1299 | 0.0740 | 1.76x |
| 1024 | time-desc | 0.1549 | 0.0709 | 2.19x |
| 1024 | size-asc | 0.1313 | 0.0844 | 1.56x |
| 1024 | size-desc | 0.1507 | 0.0841 | 1.79x |

The sorting implementation is unchanged by this branch; differences between baseline and
current optimized sort timings are JVM warm-up/scheduling noise, not a claimed regression
or speedup. Sorting remains faster than legacy comparators, with lower allocation
(48-item modes: 6,776-9,224 -> 256-2,569 bytes; 1024-item modes: 285,932-403,460 ->
3,284-52,380 bytes on the current run).

## JVM search microbenchmark (cached search-key index)

The branch adds `DirectorySearchMicrobenchmark` (`feature/explorer/src/test`). Workload:
one listing fixture of 48 or 1024 synthetic items, 8 mixed-case substring queries, 5
timed rounds with warm-up; the indexed path builds `DirectoryOrganizer.searchIndex` once
per pass (amortized across the 8 queries) and filters with the precomputed keys, while
the legacy control calls `DirectoryOrganizer.filter` for every query (lowercasing every
name each time). Ordering parity between both paths is asserted for every query and size.
Results are median per-query milliseconds and allocated bytes per query.

Baseline `4b89c09b` (same workload via a uncommitted temporary harness in the extracted
baseline snapshot; two fresh runs to show variance):

| Size | Queries | Run | Legacy control ms/query | Bytes/query |
| --- | --- | --- | --- | --- |
| 48 | 8 | 1 | 0.0032 | 1,185 |
| 48 | 8 | 2 | 0.0026 | 1,185 |
| 1024 | 8 | 1 | 0.0352 | 24,546 |
| 1024 | 8 | 2 | 0.0343 | 24,546 |

Current branch (fresh `--rerun-tasks`, branch tree benchmark):

| Size | Queries | Legacy control ms/query | Indexed ms/query | Within-run speedup | Legacy bytes/query | Indexed bytes/query |
| --- | --- | --- | --- | --- | --- | --- |
| 48 | 8 | 0.0024 | 0.0013 | 1.86x | 1,156 | 387 |
| 1024 | 8 | 0.0235 | 0.0114 | 2.07x | 24,549 | 7,216 |

Comparison summary: the indexed path reduced per-query filtering time by about 1.9x on
48 items and 2.1x on 1024 items versus the legacy control in the same branch run, and
allocated about 67-71% fewer bytes per query. An earlier branch run measured 0.0013-0.0021
ms/query (48) and 0.0114-0.0134 ms/query (1024) for the indexed path, confirming JVM
run-to-run variance. Baseline legacy control timings were higher than the branch legacy
control on 1024 items (0.0343-0.0352 vs 0.0235 ms/query) because these are short,
independent JVM worker runs with warm-up noise; treat the within-run legacy/indexed
speedup as the more conservative comparison. No timing thresholds are asserted by either
benchmark, so shared runners do not gain flaky performance gates.

## Commands and validation

Baseline microbenchmarks (two separate fresh runs in the extracted snapshot):

```shell
cd /tmp/opencode/s13-baseline
export JAVA_HOME=/var/home/localhost/android-tools/jdk-17.0.20.1+1
export ANDROID_HOME=/var/home/localhost/android-tools/sdk
export ANDROID_SDK_ROOT=$ANDROID_HOME
flock -w 1800 /tmp/opencode/gradle-build.lock ./gradlew --no-daemon --max-workers=2 \
  :feature:explorer:testDebugUnitTest \
  --tests 'ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizerMicrobenchmark' \
  --info --rerun-tasks -x :rclone:buildAll
flock -w 1800 /tmp/opencode/gradle-build.lock ./gradlew --no-daemon --max-workers=2 \
  :feature:explorer:testDebugUnitTest \
  --tests 'ca.pkay.rcloneexplorer.feature.explorer.DirectorySearchBaselineMicrobenchmark' \
  --info --rerun-tasks -x :rclone:buildAll
```

Current branch microbenchmarks:

```shell
cd /var/home/localhost/Documents/Round-Sync-worktrees/s13/perf
export JAVA_HOME=/var/home/localhost/android-tools/jdk-17.0.20.1+1
export ANDROID_HOME=/var/home/localhost/android-tools/sdk
export ANDROID_SDK_ROOT=$ANDROID_HOME
flock -w 1800 /tmp/opencode/gradle-build.lock ./gradlew --no-daemon --max-workers=2 \
  :feature:explorer:testDebugUnitTest --info --rerun-tasks -x :rclone:buildAll
```

Targeted tests and static checks (run on the final tree after the last code change):

- `:app:testOssDebugUnitTest --tests 'ca.pkay.rcloneexplorer.ui.ExplorerViewModelTest' --tests 'ca.pkay.rcloneexplorer.ui.explorer.ExplorerDirectoryStoreTest' --tests 'ca.pkay.rcloneexplorer.ui.ShareDestination*' --tests 'ca.pkay.rcloneexplorer.ui.RemoteDestination*' --tests 'ca.pkay.rcloneexplorer.RemoteFolderPicker*' --tests 'ca.pkay.rcloneexplorer.items.DirectoryObject*' --tests 'ca.pkay.rcloneexplorer.DirectoryObjectTest' --tests 'ca.pkay.rcloneexplorer.ui.BlueUiEditorPickerViewModelTest' --tests 'ca.pkay.rcloneexplorer.ui.ExplorerStateTest' --tests 'ca.pkay.rcloneexplorer.util.ExplorerSortingTest'` — passed on the final tree (Gradle incremental run, 254 tests across the selected classes with 0 skipped/failed/errors; Explorer cached-sort timestamp, destination cache-lifetime, picker async/race/restoration/folder-creation/state/screen and `DirectoryObject` cache tests included).
- `:feature:explorer:testDebugUnitTest --rerun-tasks -x :rclone:buildAll` — passed fresh (37 tests across `DirectoryOrganizerTest`, `FileComparatorsTest`, `FilePickerLogicTest`, and both microbenchmarks; 53 tasks executed).
- `detekt ktlintChanged -x :rclone:buildAll` with `KTLINT_BASE=e97534a0` — passed; `:app:detekt` and `ktlintChanged` executed fresh on the final Kotlin changes, with all other module `detekt` tasks up-to-date and no findings.
- `git diff --check` — passed.

Not run/pending: connected device/emulator Macrobenchmark and full release validation were
intentionally not run in this task. The JVM numbers above exclude Android runtime, UI
rendering, filesystem/rclone listing I/O, and device thermal/scheduler effects; use
connected Macrobenchmarks (`:benchmark:connectedOssBenchmarkAndroidTest`) for device
claims.
