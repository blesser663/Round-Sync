# Round Sync checkpoint

Reviewed on 2026-12-20 for [`modernization/2026`](https://github.com/blesser663/Round-Sync/tree/modernization/2026).
The latest reviewed application and test changes end at
[`f4f28338`](https://github.com/blesser663/Round-Sync/commit/f4f28338c0eaefe649df21acd4926f6a48c56ed9).
The published commit `fb70b9bd` adds documentation only.

**Decision pending** — assess the [first transfer and recovery experience](TODO.md)
on this build. There is evidence of better navigation, error handling and search.
The branch has no signed release verdict or demonstrated device performance improvement.

## What users can try

- The visible Compose drawer restores pins by remote name. It ignores stale taps
  and keeps Settings and About accessible when height is limited.
- Explorer search shows results and offers a way out of an empty query result.
  The folder picker has search in the top app bar. Returning to a listing guards
  against applying an obsolete scroll position.
- Task edits and remote aliases refresh without changing IDs. The trigger editor
  snapshots task names at load. It does not subscribe to outside edits.
- Logs can clear active filters when nothing matches. The focus crash found in
  that state was fixed in `13a7dd7c`. Sharing errors move focus away from
  covered controls. Several destructive and settings dialogs now use shared
  Material 3 actions and scrollable content.

## Evidence by source revision

| Source | Observed result | Limits |
| --- | --- | --- |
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
