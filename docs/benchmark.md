# Performance harness

The `:benchmark` module is a standalone Macrobenchmark test APK targeting
`de.felixnuesse.extract` for both the `oss` and `rs` flavors. The target app's `benchmark`
build type is initialized from `release`: it is minified, resource-shrunk, non-debuggable,
profileable through `app/src/benchmark/AndroidManifest.xml`, and signed with the debug key so
it can be installed on test devices without release signing material. It packages the
baseline profile from `app/src/main/baseline-prof.txt`. The harness test APK itself remains
debuggable as configured in `benchmark/build.gradle`; that is separate from the target app
under test.

Connected Macrobenchmark tasks (`:benchmark:connected*`) have not been executed on this
branch; the harness targets the `benchmark` build/package `de.felixnuesse.extract`, while the
available emulator provisioning had the OSS debug APK installed as
`de.felixnuesse.extract.debug`. Ad-hoc debug-APK profiling results and their caveats are
recorded under "Actual measured results" below. Harness compilation and static checks are not
performance measurements. The sections below separate the harness contract and expected
improvement hypotheses from actual measured results.

## Harness coverage

| Area | Harness | Metrics | Setup verification |
| --- | --- | --- | --- |
| Cold/warm startup | `StartupBenchmark` | `StartupTimingMetric`; memory on cold | Launches to the main screen, asserts the foreground package, the `Internal shared storage` alias and the main-screen `Add remote` action before the measured start |
| Large-directory scrolling | `ScrollingBenchmark` | `FrameTimingMetric`, `MemoryUsageMetric(Last)` | Creates and verifies a fresh 48-file fixture, locates navigation rows with bounded bidirectional explorer-list scrolling, verifies the Download destination and fixture directory, checks sorted top-of-list content and scroll-000 filename alignment, probes one scroll, and resets to the verified top before measuring three upward swipes and idle waits |
| Directory loading | `DirectoryLoadBenchmark` | `FrameTimingMetric`, `MemoryUsageMetric(Last)` | Creates and verifies the fixture, restarts the app, asserts the root and Download breadcrumbs and that the fixture directory is listed (using bounded bidirectional explorer-list scrolling if needed); the measured block opens the fixture directory and includes the waits/checks for its verified sorted rows |
| Memory usage | Startup, scrolling and directory-load benchmarks | `MemoryUsageMetric(Mode.Last)` where attached | Same setup checks as the owning benchmark |
| Native invocation counts | Unit boundary test (`:core:process` `ProcessExecutorTest`); device counting plan below | Process count from Perfetto/shell | Not yet automated on device |
| Thumbnail loading | Not implemented in the harness; plan below | — | The text fixture does not exercise thumbnails |
| Process ownership/cancellation | Not automated in the harness; plan below | Process tree/lifecycle checks | Not yet measured |
| Main-thread blocking | Not automated in the harness; plan below | Perfetto main-thread trace inspection | Not yet measured |

## Device prerequisites

Benchmarks run against an already-provisioned device or emulator (prefer a fresh AVD or a
dedicated physical device). Use API 34 x86_64 with hardware virtualization for an emulator
or an arm64 physical device:

- Install and launch the benchmark target once, complete onboarding, and grant all-files
  access so the local storage alias is present on the main screen.
- Keep the device in English. The navigation labels asserted by the harness are
  `Internal shared storage`, `Download`, and the main-screen `Add remote` action (the local
  alias display name comes from the platform storage-volume description). When the target row
  is not fully visible in the current viewport, the harness searches the explorer list
  bidirectionally within a bound: it checks the current viewport, then swipes up (toward
  later rows) at most 16 times, then swipes down (back toward earlier rows) at most 16 times.
  A direction stops early after two consecutive swipes leave the visible filename rows
  unchanged. The target must become fully visible within the explorer list viewport and at
  least 12dp high; otherwise setup fails with a diagnostic.
- Keep local-storage and explorer settings at their defaults, in particular ascending
  filename sort order (`ALPHA_ASCENDING`). The explorer sorts directories first and then
  filenames case-insensitively, so the fixture directory and `scroll-NNN.txt` entries have a
  deterministic order.
- Leave thumbnails disabled for the text fixture benchmarks (their default) and keep the
  device interactive and unlocked.
- Existing device content in `/sdcard/Download` is preserved. Each run creates a uniquely
  named, marker-owned fixture directory whose leading `0-` keeps it near the top of the
  default directory sort; unrelated files and folders are never deleted or required to be
  absent.
- Install one flavor at a time. Both flavors use the application ID
  `de.felixnuesse.extract`, so uninstall the target app before switching between `oss` and
  `rs` runs and provision the fresh install again.

`ScrollingBenchmark` and `DirectoryLoadBenchmark` create a fresh deterministic fixture
directory before each iteration at `/sdcard/Download/0-roundsync-scroll-fixture-<timestamp>-<token>`
containing 48 `scroll-NNN.txt` files and a `zz-roundsync-benchmark-fixture` marker naming that
exact directory. The marker name sorts after `scroll-047.txt` in the explorer's case-insensitive
ascending filename order, so it never appears ahead of the fixture rows or shifts `scroll-000.txt`
away from the viewport top; the explorer lists it as the final row. The harness removes only the
directory it created for the active run after the test. Cleanup first rejects symlinks, verifies
the marker matches the directory name, and checks that the directory contains only the expected
fixture files plus marker; it deletes only those known entries and removes the directory only if
it is then empty. Missing, mismatched, symlinked or unexpected entries abort cleanup without
recursively deleting anything. On a prepare failure, cleanup may remove a marker-owned subset of
the known fixture files (still refusing unexpected entries or symlinks) and includes the cleanup
result in the failure diagnostic.

If a run is aborted before cleanup, its uniquely named directory may remain. Inspect it first;
only after confirming the path is a real directory (not a symlink), the marker matches the
directory name, and the directory contains only `scroll-000.txt` through `scroll-047.txt` plus
the marker should those known entries be removed and the empty directory deleted:

```shell
adb shell 'ls -la "/sdcard/Download/0-roundsync-scroll-fixture-"*'
adb shell 'cat "/sdcard/Download/0-roundsync-scroll-fixture-<timestamp>-<token>/zz-roundsync-benchmark-fixture"'
```

Manual cleanup should follow the same verify-then-remove sequence instead of recursive deletion.
Replace `<timestamp>-<token>` in the snippet below, then run it. It refuses symlinks, marker
mismatches and unexpected entries, removes only the verified 48 fixture files plus the marker,
and calls `rmdir` only on the then-empty directory:

```shell
adb shell '
dir="/sdcard/Download/0-roundsync-scroll-fixture-<timestamp>-<token>"
marker="$dir/zz-roundsync-benchmark-fixture"
expected="roundsync-benchmark-scroll-fixture:0-roundsync-scroll-fixture-<timestamp>-<token>"
[ ! -L "$dir" ] && [ -d "$dir" ] && [ ! -L "$marker" ] && [ -f "$marker" ] || {
  echo "Refusing: fixture directory or marker is missing or a symlink"
  exit 1
}
[ "$(cat "$marker")" = "$expected" ] || { echo "Refusing: marker mismatch"; exit 1; }
for entry in "$dir"/* "$dir"/.*; do
  [ -e "$entry" ] || [ -L "$entry" ] || continue
  name=${entry##*/}
  case "$name" in .|..) continue ;; esac
  case "$name" in
    scroll-00[0-9].txt|scroll-01[0-9].txt|scroll-02[0-9].txt|scroll-03[0-9].txt|scroll-04[0-7].txt) ;;
    zz-roundsync-benchmark-fixture) ;;
    *) echo "Refusing: unexpected entry $name"; exit 1 ;;
  esac
  [ ! -L "$entry" ] || { echo "Refusing: symlink $name"; exit 1; }
done
i=0
while [ "$i" -lt 48 ]; do
  name=$(printf "scroll-%03d.txt" "$i")
  rm -f "$dir/$name" || exit 1
  i=$((i + 1))
done
rm -f "$marker" || exit 1
rmdir "$dir"
'
```

Do not use recursive deletion on `/sdcard/Download` or on a directory that has not been
verified with its ownership marker.

## Deterministic setup contract

Fixture creation, app relaunch, and setup-only destination navigation/assertions run in the
Macrobenchmark `setupBlock`, outside the traced measurement. The measured blocks themselves
are not assertion-free or interaction-only: synchronization waits and verification helpers
called from them overlap the traced window and are part of the measurement protocol:

- `StartupBenchmark` verifies the destination in setup (foreground package,
  `Internal shared storage` alias, and main-screen `Add remote` action) and then measures the
  framework-synchronized `startActivityAndWait()` launch. For cold startup Macrobenchmark
  drops shader/page caches and kills the process after setup; for warm startup setup leaves a
  valid process backgrounded on the launcher.
- `ScrollingBenchmark` verifies in setup that the fixture directory contains exactly the 48
  expected scroll files plus the trailing `zz-roundsync-benchmark-fixture` marker, that the
  explorer shows at least three fixture items in ascending order starting at
  `scroll-000.txt`, and that `scroll-047.txt` is not already visible. It also
  verifies the `scroll-000.txt` filename text is unclipped at its full text height and its
  visible top is within 24dp of the explorer list viewport top (the row's resting top padding
  is 8dp; 24dp is the explicit comparability tolerance for density/font rounding). It probes
  one upward swipe, resets to the verified top, and re-verifies the top prefix. The measured
  block performs three upward swipes with `device.waitForIdle()` after each; those waits are
  inside the trace.
- `DirectoryLoadBenchmark` creates and verifies the fixture in setup, restarts the app, and
  verifies the root and Download destination (explorer list present, main-screen add action
  gone, local-storage and `Download` breadcrumbs) and that the active uniquely named fixture
  directory is listed in Download, using the bounded bidirectional explorer-list search when
  the row is not already fully visible. Its measured block invokes `openScrollFixtureDirectory()`, which
  clicks the fixture directory, waits for the first sorted rows, and runs the
  top/order/alignment assertions inside the trace.

Because measured traces include these synchronization waits and verification helpers, keep
their implementation stable when comparing builds and record any protocol change with the
results. They are intentionally part of how "directory loaded" and "settled scroll frame"
are defined, not an assertion-free single-gesture measurement. If additional diagnostic
assertions are needed, prefer setup unless changing the measured protocol deliberately.

If the device is not provisioned, the UI labels changed, sorting differs, or the list is not
populated/scrollable in the expected state, setup fails with a diagnostic instead of
producing a meaningless trace. The assertions target the current Compose remote list
(`Internal shared storage` alias and `Add remote` content description) and the explorer's
breadcrumb and filename `TextView`; update them deliberately if those UI contracts change.
Explorer navigation does not assume the list starts at the top: it checks the current
viewport, then searches toward later rows and then back toward earlier rows with the bounded
16-swipe-per-direction search described above, requiring the requested row to be fully
visible before clicking. Do not weaken these checks to make a run pass.

## Build the harness

Compile-check both flavors without building native rclone:

```shell
./gradlew :benchmark:compileOssBenchmarkKotlin :benchmark:compileRsBenchmarkKotlin
```

Build the benchmark target and harness APKs for device runs. Device runs need the real
packaged rclone native binaries, so do not exclude `:rclone:buildAll` unless prebuilt native
binaries are already available:

```shell
./gradlew :app:assembleOssBenchmark :app:assembleRsBenchmark \
  :benchmark:assembleOssBenchmark :benchmark:assembleRsBenchmark
```

In the current Android validation workflow, the JVM/static-analysis step runs
`detekt`, `ktlintChanged` and Kover with `-x :rclone:buildAll`. The packaging step runs
`:app:assembleOssDebug`, `:app:assembleRsDebug`, `:app:lintOssDebug`, `:app:lintRsDebug`,
`:app:assembleOssDebugAndroidTest`, `:app:assembleRsDebugAndroidTest`,
`:app:assembleOssBenchmark`, `:benchmark:assembleOssBenchmark` and
`:benchmark:assembleRsBenchmark`, also with `-x :rclone:buildAll`. It does not currently
assemble `:app:assembleRsBenchmark` and does not run any `:benchmark:connected*` tasks.
Packaging with `-x :rclone:buildAll` is only a compile/package check and is not sufficient
for a real device measurement of rclone-backed flows. Adding `:app:assembleRsBenchmark` to
the CI packaging step would keep both benchmark target flavors packaged; that workflow
change is recommended for the CI/build owner rather than assumed here.

## JVM sorting microbenchmark (non-device)

`DirectoryOrganizerMicrobenchmark` in `feature/explorer/src/test` compares the
current `DirectoryOrganizer` sorting path with the legacy `FileComparators`
comparator instances on a desktop JVM test worker. It checks ordering parity
and reports median per-sort time plus, where the HotSpot thread allocation bean
is available, allocated bytes per sort for 48- and 1024-item fixtures across
all six sort modes. Fixture input lists are prepared outside the timed window;
directory listing, UI rendering and Android runtime effects are excluded.

This is a JVM microbenchmark only, **not** an Android device or emulator
measurement. Do not present its numbers as device startup, scrolling or
directory-load results. Run it with:

```shell
./gradlew :feature:explorer:testDebugUnitTest \
  --tests ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizerMicrobenchmark \
  --info -x :rclone:buildAll
```

The test asserts ordering only, not timing thresholds, so shared CI runners do
not acquire flaky performance gates.

### Measured JVM results on final tree `ff91b4ef` (2026-12-18, non-device)

Fresh `./gradlew --no-daemon :feature:explorer:testDebugUnitTest --tests
ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizerMicrobenchmark --info --rerun-tasks
-x :rclone:buildAll` passed (`/tmp/opencode/logs/fix5-microbenchmark.log`, desktop JVM test
worker, not an Android device measurement):

| Size | Mode | Legacy ms/sort | Optimized ms/sort | Speedup | Legacy bytes | Optimized bytes |
| --- | --- | --- | --- | --- | --- | --- |
| 48 | alpha-asc | 0.0125 | 0.0056 | 2.23x | 6776 | 2568 |
| 48 | alpha-desc | 0.0077 | 0.0051 | 1.51x | 6856 | 2568 |
| 48 | time-asc | 0.0073 | 0.0047 | 1.55x | 8824 | 2040 |
| 48 | time-desc | 0.0074 | 0.0047 | 1.58x | 9224 | 2040 |
| 48 | size-asc | 0.0063 | 0.0044 | 1.43x | 8032 | 2040 |
| 48 | size-desc | 0.0069 | 0.0038 | 1.80x | 8000 | 2040 |
| 1024 | alpha-asc | 0.2803 | 0.1109 | 2.53x | 285932 | 52356 |
| 1024 | alpha-desc | 0.2966 | 0.1112 | 2.67x | 290148 | 52356 |
| 1024 | time-asc | 0.1311 | 0.0809 | 1.62x | 403460 | 40148 |
| 1024 | time-desc | 0.1447 | 0.0807 | 1.79x | 402924 | 40148 |
| 1024 | size-asc | 0.1310 | 0.0932 | 1.41x | 357476 | 40148 |
| 1024 | size-desc | 0.1487 | 0.0898 | 1.66x | 357204 | 40148 |

Summary: 48-item sorts 1.43x–2.23x faster (allocations 6,776–9,224 -> 2,040–2,568 bytes);
1024-item sorts 1.41x–2.67x faster (allocations 285,932–403,460 -> 40,148–52,356 bytes). These
are desktop JVM results only. Connected device Macrobenchmark runs remain pending; the earlier
ad-hoc debug emulator profiling in "Actual measured results" is directional only.

## Run on device

Run the startup, scrolling and directory-load benchmarks on a connected device or emulator
with hardware virtualization (and with the real rclone native binaries built):

```shell
./gradlew :benchmark:connectedOssBenchmarkAndroidTest
```

Run one flavor at a time by substituting `connectedRsBenchmarkAndroidTest` for `rs`. To run a
single benchmark class or method:

```shell
./gradlew :benchmark:connectedOssBenchmarkAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=ca.pkay.rcloneexplorer.benchmark.ScrollingBenchmark

./gradlew :benchmark:connectedOssBenchmarkAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=ca.pkay.rcloneexplorer.benchmark.StartupBenchmark#coldStartup

./gradlew :benchmark:connectedOssBenchmarkAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=ca.pkay.rcloneexplorer.benchmark.DirectoryLoadBenchmark
```

Benchmark JSON reports are produced by the AndroidX Benchmark library in the Gradle
connected-test output. Attach the JSON result artifacts and full command/device details for
every claimed measurement. Do not commit environment-specific result files as product
performance claims.

## Device/KVM measurement plan

Record the following for every run: device model/AVD image, API level, ABI, locale, build
flavor (`oss`/`rs`), target build type (`benchmark`, minified), harness APK details, Git SHA,
compilation mode (`Partial`), iteration count, network/peripheral state, and result artifact
path. Compare runs only on the same device image, flavor, ABI, SHA-built artifacts and
compilation mode. Use a fresh install and repeat runs at least twice; keep first-install
warm-up behavior separate when it differs.

1. **Startup timing (`StartupBenchmark`)**
   - Run `coldStartup` and `warmStartup`.
   - Setup launches the app and asserts the target package is foreground with the
     `Internal shared storage` alias and main-screen `Add remote` action before the measured
     launch; a setup failure means the device is not provisioned or the launch destination
     changed.
   - Record `StartupTimingMetric` results and cold-start `MemoryUsageMetric` values.
2. **Large-directory scrolling (`ScrollingBenchmark`)**
   - Run `localDirectoryScroll`.
   - Setup creates and verifies the 48-file fixture, probes scrollability, resets to
     `scroll-000.txt` and asserts the sorted top prefix with the `scroll-000.txt` filename
     text unclipped at full height and aligned within 24dp of the explorer list viewport top.
     The measured block performs three 100-step upward swipes from the top with
     `device.waitForIdle()` after each; those idle waits are part of the traced measurement
     protocol.
   - Record `FrameTimingMetric` percentiles/jank and `MemoryUsageMetric(Mode.Last)`.
3. **Directory loading (`DirectoryLoadBenchmark`)**
   - Run `localDirectoryLoad`.
   - Setup verifies the fixture exists, restarts the app cleanly, checks the root and
     `Download` breadcrumbs and asserts the fixture directory is listed in Download, using
     the bounded bidirectional explorer-list search when the row is not already fully
     visible. The measured block opens the fixture directory
     and includes the wait for the first sorted fixture rows plus their order/alignment
     checks; those waits and assertions overlap the trace and are part of the protocol.
   - Record `FrameTimingMetric`, `MemoryUsageMetric(Mode.Last)` and the number of native
     `lsjson` invocations observed while opening the directory (process counting below).
4. **Memory usage**
   - Use the memory values attached to startup, scrolling and directory-load runs. For
     sustained allocations, also capture
     `adb shell dumpsys meminfo de.felixnuesse.extract` before and after a repeated
     scrolling/thumbnail session and record total PSS, Java heap and native heap separately.
   - Treat process/session state as part of the result: a fresh app restart before each
     measurement is required for comparability.
5. **Native process invocation counts**
   - Count child processes whose executable/basename is `librclone.so` using a Perfetto
     trace with process-exec/scheduling events, or carefully timed
     `adb shell ps -A -o PID,PPID,NAME,ARGS` sampling; also record the app PID so children are
     attributed correctly.
   - One directory-listing boundary should spawn one `lsjson` child and destroy any earlier
     listing child when the user navigates or cancels. Thumbnail/streaming sessions should
     own at most one `serve` child and leave no `librclone.so` children after the screen
     leaves or cancellation completes. `ProcessExecutorTest` in `core/process/src/test`
     covers capture/timeout/cancellation and process-boundary counts at the JVM layer; device
     counts must still be measured directly.
6. **Thumbnail loading**
   - The committed fixture contains only `.txt` files, so thumbnail loading is intentionally
     not exercised by the committed benchmarks. A separate future fixture/benchmark should
     create small deterministic image files in a directory, enable thumbnails in settings,
     verify destination and image rows, then record frame timing, memory and the `serve`
     process count while scrolling and after leaving the directory.
7. **Process ownership and cancellation**
   - While a directory open, thumbnail start, stream probe or download is in flight, navigate
     back/reload/cancel and observe the process tree. Record whether the old `librclone.so`
     child exits promptly, whether only the newest request updates the UI, and whether
     foreground notifications/services stop after the final owner leaves.
   - Check overlapping starts explicitly (for example, resume an explorer with thumbnails
     enabled or open a second stream before the first settles) to catch duplicate owners.
8. **Main-thread blocking**
   - Inspect startup, directory-open and scrolling traces for main-thread file I/O,
     SharedPreferences/DataStore waits, storage-volume checks, network/socket checks, port
     allocation, sorting/filtering and native process waits.
   - Correlate long main-thread slices with dropped frames from `FrameTimingMetric` and
     `dumpsys gfxinfo de.felixnuesse.extract framestats`. Record trace section names and
     durations instead of attributing causes without trace evidence.

## Known review targets (not changed by this harness)

The measurement plan is intended to validate these existing hotspots before or alongside
architecture changes; they were reviewed for benchmark determinism and left unchanged here:

- `Activities/MainActivity.kt`: `onPostCreate()` calls `requestPermissions()`, which performs
  `LocalAliasManager.isRefreshRequired()` storage IO on the main thread; `onDestroy()` deletes
  external-cache children with `dir.list()!!` on the main thread; startup also schedules
  trigger-service/update-check work and pinned-remote preferences.
- `Fragments/FileExplorerFragment.kt`: the preference change listener is registered in
  `onCreate()` but only nulled in `onDetach()` instead of being unregistered;
  `startThumbnailService()` is called from both `onCreateView()` and `onStart()` without the
  running-service guard; thumbnail port/auth setup runs on the main thread; sorting/filtering
  can run on the main thread while displaying/searching.
- `DirectoryViewModel.kt`, `rclone/RcloneFileSystem.kt`, `rclone/RcloneProcessRunner.kt` and
  `core/process/.../ProcessExecutor.kt`: listing uses one cancellable `ProcessRequest` per
  load, but each invocation reads preferences/logging settings and constructs command/env
  arrays on the calling path, `ProcessExecutor.capture()` blocks its calling coroutine with
  blocking stream drains, and `ProcessExecutor.daemon()` drains in an unstructured IO scope.
- `Services/ThumbnailsLoadingService.kt`, `Services/StreamingService.kt` and
  `file/FileOpenCoordinator.kt`: overlapping service starts can spawn a second `serve`
  process and overwrite the single process handle; stream probing allocates ports and polls
  HTTP for up to 30 seconds with a port/start ownership race.

## Actual vs expected performance

### Actual measured results

#### Ad-hoc debug profiling on API 34 emulator (not a Macrobenchmark run)

Measured on `emulator-5554` (AVD `tests34`, `sdk_gphone64_x86_64`, API 34, 1080x2340,
software GPU) with the OSS x86_64 **debug** APK
(`roundsync_v2.5.6-oss-x86_64-debug.apk`, package `de.felixnuesse.extract.debug`,
versionName `2.5.6-DEBUG`). The target was base commit `9ffa47a7` before the branch changes
("before") and the `wave7/perf` debug build after the changes ("after"). The fixture was
`/sdcard/Download/0-rs-perf-fixture` containing 48 `scroll-NN.txt` files and one `image.png`.
Connected Macrobenchmark tasks remain **pending** for the reasons above.

Caveats:

- These are debug-build, software-GPU emulator numbers on a shared host. Host load average
  was roughly 8-10 during the paired runs, and an initial after-only startup capture taken
  during a concurrent Gradle/Kotlin compile was much slower for both builds; it is excluded.
  Wall-clock timings are directional and noisy. The deterministic native-invocation count is
  the reliable result.
- Debug Compose first-viewport recomposition/layout dominates directory-open frames (about
  190-235 ms in the paired runs), so the avoided native listing spawn is only part of the
  frame. Release minified builds and baseline-profile effects are not measured by these
  debug-APK runs.
- Startup numbers are reported from the original baseline and from paired baseline/after
  installs on the same emulator session. Startup has no stable before/after delta in the
  paired runs; the startup recovery marker was absent, and the async recovery change moves
  only work that is a no-op in that state off the main thread.

**Controlled directory open (Perfetto, one cold launch per trace; navigate to Download, tap
`0-rs-perf-fixture` while tracing):**

| Run | `librclone.so` children | Child duration | Content frame duration | `measureAndLayout` | Input-to-content-frame start delta |
| --- | --- | --- | --- | --- | --- |
| Paired baseline 1 | 1 | 66.5 ms | 234.9 ms | 200.6 ms | 247.3 ms |
| Paired baseline 2 | 1 | 64.3 ms | 229.1 ms | 198.7 ms | 236.5 ms |
| Paired after 1 | 0 | — | 219.2 ms | 191.6 ms | 123.6 ms |
| Paired after 2 | 0 | — | 232.1 ms | 200.7 ms | 209.2 ms |

Earlier separate baseline traces showed the same single `librclone.so` child per fixture open
with durations 60.8 / 84.5 / 83.5 ms and content frame durations 287.3 / 452.8 / 360.4 ms on
the same emulator. The local path-alias direct listing removed the one `lsjson` child per
fixture open (`librclone.so` count 1 -> 0) and preserves item names, sizes, MIME types and
paths (unit tests cover parity, symlink/unknown-extension fallback and cancellation); the
debug Compose layout cost is otherwise unchanged.

**Startup (`am start -W` `TotalTime`, ms, cold = force-stop + HOME + 1 s, warm = HOME + 1.2 s):**

- Original baseline: 7 cold samples `1151, 1285, 1570, 1146, 1283, 1737, 1149`
  (median 1283); 5 warm samples `131, 106, 138, 236, 114` (median 131).
- Paired baseline/after installs on the same session (raw sorted cold samples):
  baseline round 1 `1147, 1230, 1233, 1265, 1268, 1311, 1573` (median 1265), after round 1
  `1035, 1139, 1218, 1243, 1265, 1311, 1476` (median 1243); baseline round 2
  `969, 1024, 1110, 1153, 1188, 1241, 1417` (median 1153), after round 2
  `1122, 1134, 1194, 1224, 1336, 1402, 1429` (median 1194). Warm medians were baseline
  190 / 157 ms and after 193 / 122 ms. Startup remained in the same 0.97-1.57 s range for
  both builds; no stable startup improvement is claimed from these debug runs.

**Memory (`dumpsys meminfo` app summary, KB):**

| Snapshot | Build | TOTAL PSS | Java Heap | Native Heap | TOTAL RSS | Swap PSS |
| --- | --- | --- | --- | --- | --- | --- |
| Cold startup | before | 91455 | 15976 | 16088 | 179384 | 656 |
| Cold startup | after | 91202 | 15980 | 16100 | 179316 | 656 |
| Fixture open | before | 97583 | 17244 | 17772 | 188464 | 421 |
| Fixture open | after | 96514 | 17228 | 18004 | 187792 | 421 |
| After scroll swipes | before | 106176 | 19412 | 18804 | 198220 | 235 |
| After scroll swipes | after | 105212 | 19376 | 19472 | 197444 | 236 |

**Scrolling (fixture open, `dumpsys gfxinfo` after 4 up + 4 down swipes, reset before
swiping):** baseline rendered 88 frames, 86 janky (97.73%), p50 77 ms, p90 125 ms; after
rendered 62 frames, 61 janky (98.39%), p50 89 ms, p90 150 ms. The swipes are driven through
`adb input` on a software GPU, the frame counts differ with gesture timing, and no UI,
theme or layout code changed on this branch; no scrolling improvement is claimed.

**Changes measured in this branch:**

- `rclone/RcloneFileSystem.kt`: for a plain local path alias whose rclone config section is a
  simple `type = alias` with an absolute local `remote` path, list the directory directly
  (API 26+ `NOFOLLOW_LINKS` attributes, strict extension/MIME table matching rclone's local
  backend) and fall back to the existing `rclone lsjson` invocation on any ambiguity,
  cancellation, symlink, special file, unknown extension, unreadable entry or corrupted
  option. Managed local storage and SAF behavior are unchanged. This is the change that
  reduced the controlled fixture open from 1 native child to 0.
- `RoundSyncApplication.kt`: durable configuration-generation marker checks and recovery
  now run inside the IO `recoveryScope` instead of synchronously in `onCreate`, preserving
  the synchronous helper used by tests and retry-on-failure behavior.
- `app/src/main/baseline-prof.txt`: added class/package hot rules for the app, Compose
  explorer shell/UI, rclone, settings, items, config, data, services and workmanager code so
  the release benchmark target can use them. Release runtime gain was not measurable on the
  debug APK; baseline-profile packaging is compile-checked below.

Remaining hotspots observed but not changed here because the files are owned by other work:

- `Activities/MainActivity.kt` / manifest startup: `WorkManagerInitializer` (~27 ms), view
  inflation (~132 ms) and debug Compose first frame (~400 ms) dominate cold startup; storage
  checks and permission work still run on the main thread.
- `rclone/RcloneProcessRunner.kt` / `preferences/SettingsStore.kt`: every listing still
  calls `settingsStore.current()` twice (logging check and environment), copying the legacy
  preference map; cache the snapshot per invocation or expose a cheap settings read.
- `Items/FileItem.kt`: per-item `OffsetDateTime.parse`, relative-time span and
  `DateFormat.getDateTimeInstance().format` run on the listing IO thread for every row.
- `Fragments/FileExplorerFragment.kt`: thumbnail service start guard/preferences work and
  main-thread sorting/filtering remain; `Services/ThumbnailsLoadingService.kt` was not
  changed because no measured thumbnail scenario was run.
- `ui/ExplorerScreen.kt` / Compose explorer: debug first-viewport recomposition/layout is
  the dominant directory-open cost; release profiling with the baseline profile is still
  needed.

### Expected improvement hypotheses (not measurements)

These are hypotheses to validate with the measurement plan, not reported results:

- Moving startup work such as storage-volume checks, settings reads and configuration
  inspection off the main thread, together with a lighter navigation shell, is expected to
  reduce cold/warm startup time and startup memory.
- Reducing main-thread work and avoiding redundant native/background activity during explorer
  rendering is expected to improve directory-load and large-directory scrolling frame timing
  and memory.
- Guarding thumbnail/streaming service ownership and cancellation is expected to reduce
  native process counts and avoid duplicate `serve` processes; it must be verified on device.

No numeric targets or CI regression thresholds are added until a dedicated stable
device/KVM runner has captured comparable baseline runs. Emulator results are useful for
regression direction but are not production-speed claims.
