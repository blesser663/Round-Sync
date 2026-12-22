# Round Sync checkpoint

Reviewed 2026-12-22. The integration branch is
[`master`](https://github.com/blesser663/Round-Sync/tree/master). The latest
application and test revision for manual review is
[`8b59e68b`](https://github.com/blesser663/Round-Sync/commit/8b59e68b331e3eafcef4faf9c46934c3bbfecf65).
The build still declares version 2.5.6. These changes are unreleased.

**Next decision** — verify the [first transfer and recovery](TODO.md) on a
disposable emulator before release. Keep the existing default direction, empty
weekday behavior and repeated-hour scheduling until those product decisions
are made explicitly.

## What users can try

- The visible Compose drawer restores pins by remote name. It ignores stale taps
  and keeps Settings and About accessible when height is limited.
- Explorer search shows results and offers a way out of an empty query result.
  The folder picker has search in the top app bar. Returning to a listing guards
  against applying an obsolete scroll position.
- **Tasks → Start Task** opens a review. Check the source, destination, direction,
  SFTP base and overwrite or deletion risk. If a follow-up warning appears,
  check the linked tasks in the editor. **Start transfer** queues the run. Recovery offers a fresh review, edit or retry as appropriate.
- The review keeps its configuration generation across rotation. An import cannot
  silently reuse the same task ID for confirmation. The worker checks the saved
  task, both follow-up IDs and filter rules again before launching rclone. A stale
  approval starts neither the transfer nor a follow-up.
- SAF deletes report success only after verifying the document is gone. Copy
  keeps destination-only files. File-picker selection and sorting stay consistent
  across roots and refreshes. Task and trigger saves reject stale or vanished
  targets instead of overwriting newer state, and deleting a task detaches its
  triggers without cancelling a concurrently retargeted trigger.
- Wi-Fi-only transfers require unmetered Wi-Fi. Metered Wi-Fi, cellular and
  offline local copies follow the per-task and global policy.
- Task edits and remote aliases refresh without changing IDs. The trigger editor
  snapshots task names at load. It does not subscribe to outside edits.
- Logs can clear active filters when nothing matches. The focus crash found in
  that state was fixed in `13a7dd7c`. Sharing errors move focus away from
  covered controls. Several destructive and settings dialogs now use shared
  Material 3 actions and scrollable content.

## Evidence by source revision

### Manual transfer review at `8b59e68b`

The [validation fix](https://github.com/blesser663/Round-Sync/commit/0e94fb3eaa59b19b7372056b6044414d46766636)
at `0e94fb3e` preserves the same application, tests and native sources.
The local scope check now consumes the full Git history window. This avoids
an intermittent broken pipe when the first line matches. All 19 cases passed
in 12 consecutive runs after the fix.

- `tools/validate.sh quick` passed all seven steps at `0e94fb3e`
  (`build/local-validation/20261222T162645Z/`). Both app JVM tasks executed
  323 suites and 2,301 tests each. Data (57), process (72), explorer (40)
  and SAF/DAV (298) were up to date. The six reports total **5,069 tests,
  zero failures, errors or skips**. Changed-file ktlint ran against the
  pre-merge `master`. Detekt was up to date. Python (35), validation scope
  (19) and Maestro host checks (17) passed.
- Earlier single-worker OSS runs hit the eight-minute task timeout. A temporary
  host configuration used two app test workers with three visible CPUs each.
  The existing test selection, timeout, heap and assertions stayed in force.
  The repository's Gradle configuration is unchanged.
- The [focused transfer suites](docs/testing.md#manual-transfer-review) ran
  50 tests in each flavor, including stale imports, missing manual input,
  delayed enqueue failures, follow-up edits, rotation and SFTP path selection.
  Both passed without errors or skips. These cases also belong to the full
  app test suite.
- A fresh bundled rclone build completed for armeabi-v7a, arm64-v8a, x86
  and x86_64. OSS and RS debug assemblies and Kover verification passed.
  Strict `verify_native.py --require-16k` checks passed on all four ABI
  variants and the universal APK in each flavor. Minimum ELF segment alignment
  was 16,384 bytes.
- Android lint reported zero errors in both flavors, with 518 OSS warnings and
  531 RS warnings. Both AndroidTest APKs, both benchmark harness APKs and
  the minified, debug-signed OSS benchmark target built successfully. The
  combined build executed 419 tasks, restored 90 from cache and reused 152
  up-to-date tasks. The packaged changelog and credits matched the checked-in
  files in all ten debug APKs.
- Full validation stopped at preflight on this host. There is no disposable
  x86_64 emulator or Maestro CLI. Android instrumentation and the five Maestro
  flows have yet to run on this revision.
- Independent code review identified two cases where an approved operation could
  change before it ran. The follow-up review confirmed the import and chained-task
  fixes, delayed enqueue failure handling and the guard against confirming while
  filter rules are still loading.

### Earlier builds

The last recorded complete local pass was on
[`a016a909`](https://github.com/blesser663/Round-Sync/commit/a016a90921685a46518927f07bb8b77d84b14319).
All 17 steps passed, including 5,003 JVM executions, both flavors of Android
instrumentation with copy-preservation checks and the five Maestro flows.
The 16 KB startup test skipped on the 4 KB emulator. See the
[earlier validation ledger](https://github.com/blesser663/Round-Sync/blob/bdfe9094c046c7da0db9d322f5519c64d1a536a0/PROJECT_STATE.md)
for detailed counts and earlier revisions. That evidence predates the new
approval checks.

The December 20 handoff reports a cold-start median of **1,372 ms** across 10
debug runs, versus **1,328.5 ms** across 8 baseline runs. The median increased
43.5 ms (3.3%). The ranges overlap. A reliable comparison requires matched
runs on the [benchmark target](docs/benchmark.md).

## Product gaps found in the source

- **Remote changes.** A review checks the saved remote name, type and paths.
  An in-place account or host change without an import can still redirect a job.
  The snapshot covers follow-up IDs but excludes the settings of the child tasks.
  See [approval scope](docs/architecture-migration.md#scope-of-manual-approval).
- **Queue recovery.** The app observes delayed WorkManager failures. Process
  death between recording a queued status and WorkManager accepting the request
  can leave an outdated entry.
- **Language coverage.** The default resources contain 722 translatable string
  names. Catalan lacks 167, German 254 and Simplified Chinese 214. All three
  lack the 28 `first_transfer_*` entries. These counts compare names under
  `app/src/main/res/values*` and exclude default strings marked nontranslatable.
- **Release materials.** The [in-app history](app/src/main/assets/changelog.md)
  describes unreleased changes. The [store screenshots](fastlane/metadata/android/en-US/images/phoneScreenshots)
  still match the pre-modernization tag. Replace them with captures of the
  release candidate and review the localized store copy before publishing.

## Missing evidence

- Signed, minified release builds with the intended keystore and native startup on a
  16 KB image. ELF alignment alone cannot establish runtime behavior.
- Device Macrobenchmarks, real DocumentsProvider failure scenarios, TalkBack,
  large text and language review. Some automated layout coverage already exists.

See the [archived handoff](docs/history/2026-12-20-handoff.md) for earlier evidence
and local capture paths. Replace this snapshot when a new result changes a decision.
