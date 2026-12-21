# Round Sync checkpoint

Reviewed on 2026-12-21 for [`master` at `bdfe9094`](https://github.com/blesser663/Round-Sync/tree/bdfe9094c046c7da0db9d322f5519c64d1a536a0).
The latest reviewed application and test changes end at
[`a016a909`](https://github.com/blesser663/Round-Sync/commit/a016a90921685a46518927f07bb8b77d84b14319).
Earlier reviewed changes end at `f4f28338`; `fb70b9bd` adds documentation only.

**Decision pending** — destructive-transfer defaults, empty weekdays and
autumn DST repeated-hour scheduling remain product decisions and were not
changed. The branch has no signed release verdict or demonstrated device
performance improvement.

## What users can try

- The visible Compose drawer restores pins by remote name. It ignores stale taps
  and keeps Settings and About accessible when height is limited.
- Explorer search shows results and offers a way out of an empty query result.
  The folder picker has search in the top app bar. Returning to a listing guards
  against applying an obsolete scroll position.
- Starting a transfer opens a Material 3 review showing source, destination,
  direction and overwrite/deletion risk before work begins. Validation and
  queue failures offer edit/retry/cancel recovery and survive fragment recreation.
- SAF deletes report success only after verifying the document is gone. Copy
  keeps destination-only files. File-picker selection and sorting stay consistent
  across roots and refreshes. Task and trigger saves reject stale or vanished
  targets instead of overwriting newer state, and deleting a task detaches its
  triggers without cancelling a concurrently retargeted trigger.
- Wi-Fi-only transfers require unmetered Wi-Fi; metered Wi-Fi, cellular and
  offline local copies follow the per-task and global policy.
- Task edits and remote aliases refresh without changing IDs. The trigger editor
  snapshots task names at load. It does not subscribe to outside edits.
- Logs can clear active filters when nothing matches. The focus crash found in
  that state was fixed in `13a7dd7c`. Sharing errors move focus away from
  covered controls. Several destructive and settings dialogs now use shared
  Material 3 actions and scrollable content.

## Evidence by source revision

| Source | Observed result | Limits |
| --- | --- | --- |
| `a016a909` | Fresh `tools/validate.sh full` passed all 17 steps (`build/local-validation/20261221T003638Z/`): six fresh JVM tasks (OSS/RS 2,268 tests each; data 57, process 72, explorer 40, SAF/DAV 298; 0 failures/errors/skips), detekt/ktlintChanged, Kover, OSS/RS lint, debug APKs with unchanged hashes after native reassembly, AndroidTest/benchmark assemblies, native build + strict 16 KB alignment, OSS/RS instrumentation with the copy-preservation tests on both flavors, and all five Maestro flows including the transfer-review confirmation. Quick passed on `7d022415` and `a016a909`; targeted trigger, task, Wi-Fi and first-transfer tests plus detekt/ktlintChanged passed fresh on `7d022415`. | 16 KB startup skipped on the 4 KB AVD. Release/minified builds and 16 KB runtime startup remain blocked. Wi-Fi/cellular policy is covered by JVM tests, not a physical-network device trace. An earlier full attempt on `7d022415` failed compiling the new instrumentation test and was fixed in `a016a909`. |
| `fb70b9bd` (source/test tree `f4f28338`) | Fresh `tools/validate.sh full` passed all 17 steps (`build/local-validation/20261220T193104Z/`): six fresh JVM tasks (OSS/RS 312 suites / 2,202 tests each; data 49, process 72, explorer 37, SAF/DAV 295; 0 failures/errors/skips), detekt/ktlintChanged, Kover OSS/RS, lint OSS/RS, debug and AndroidTest/benchmark APKs, native build/reassembly + strict 16 KB verification, OSS/RS instrumentation (27 reported each) and all five Maestro flows. Quick passed earlier on `f4f28338`. | 16 KB startup skipped on the 4 KB AVD. A first full attempt lost its Gradle daemon under memory pressure during the static step; stopping stale daemons and rerunning cleanly passed. Release/minified builds and 16 KB runtime startup remain blocked. |
| December 20 UI checks | The implementation session reported passing targeted filter and clear checks on the OSS debug app, plus 37 light, dark and compact screenshots. | The screenshots are local to that session. Counts alone do not establish visual quality. |
| `61d8f860` | The prior session recorded a full 17-step pass including all five Maestro flows. | This predates the subsequent explorer, picker, log, provider and worker changes. |

The December 20 handoff reports a cold-start median of **1,372 ms** across 10
debug runs, versus **1,328.5 ms** across 8 baseline runs. The median increased
43.5 ms (3.3%). The ranges overlap. Treat this as a reason to measure on the
[benchmark target](docs/benchmark.md), not a confirmed regression or speedup.

## Product gaps found in the source

- **Language coverage.** At `f4f28338`, the app has 691 default string names
  under `app/src/main/res/values/` after excluding `translatable="false"`.
  Matching names are absent for 136 strings in Catalan, 223 in German and 183
  in Simplified Chinese. These are resource counts, not ratings of translation
  quality. All three sets lack the task empty-state description, the SFTP
  folder reselection prompt and the empty log filter controls.
- **In-app history.** The [changelog opened from About](app/src/main/assets/changelog.md)
  starts at 1.12.0. The [app build](app/build.gradle) declares 2.5.6. The
  [store screenshots](fastlane/metadata/android/en-US/images/phoneScreenshots)
  are unchanged from `a58699ff`. They cannot serve as evidence of the redesign.

## Missing evidence

- Signed, minified release builds with the intended keystore and native startup on a
  16 KB image. ELF alignment alone cannot establish runtime behavior.
- Device Macrobenchmarks, real DocumentsProvider failure scenarios, TalkBack,
  large text and language review. Some automated layout coverage already exists.

See the [archived handoff](docs/history/2026-12-20-handoff.md) for earlier evidence
and local capture paths. Replace this snapshot when a new result changes a decision.
