# Round Sync modernization

Round Sync should let someone browse their storage, move files deliberately and
understand what happened when a transfer runs in the background. Existing tasks,
configurations and storage grants must survive an upgrade.

**Recommendation for the next decision** — review the current app from setup
through one verified copy before planning another broad implementation round.
The [review steps](TODO.md) use disposable files. The [checkpoint](PROJECT_STATE.md)
records what has actually been tested.

## Where the work stands

The [original plan](https://github.com/blesser663/Round-Sync/blob/e1615073e7790113842c86ffdd0552775f25a382/MODERNIZATION.md)
called for safer upgrades, clearer ownership, a modern Android UI and measured
performance. The branch now has foundations for all four. Their remaining risks differ.

Between `master` at `a58699ff` and `f4f28338`, layout resources in
`app/src/main/res/layout*` fell from 88 to 4. Two are variants of the AppCompat
toolbar. Over the same period, Kotlin and Java files under `app/src/main` grew
from 146 to 430. The UI migration is substantial. File counts alone say little
about whether the app is easier to use or the behavior easier to change.

| Area | What exists on the branch | What would establish confidence |
| --- | --- | --- |
| First use and navigation | Compose onboarding, remotes, drawer, bottom bar and rail. A shared Blue Material 3 theme honors the app's light and dark setting. | On a fresh install, find a folder, return from search and open the same pinned remote after rotation. |
| File management | Explorer rows, menus, breadcrumbs, selection, search feedback and folder pickers use Compose. | In a long directory, act on the intended item and keep your place after navigation or refresh. Test compact layouts with large text. |
| Tasks and triggers | Editors show direction and paths. WorkManager queues runs. Logs support filtering and recovery from an empty result. | Predict what a run will overwrite or delete, verify the destination and identify a failed run without reading a developer log. |
| Data and execution | Room migrations, configuration recovery, process ownership and provider operations have regression coverage. | Restore an older backup and exercise a real Android document provider with revoked access and interrupted writes on test data. |
| Performance | JVM measurements, debug emulator samples, a baseline profile and a Macrobenchmark harness exist. | Compare matching builds on the same device and fixtures. Measure startup, scroll frames and directory load separately. |
| Distribution | Both app flavors and native packaging have local validation tasks. | Verify the exact release candidate, including signed builds and 16 KB runtime startup. |

## What deserves attention first

The [task editor](app/src/main/java/ca/pkay/rcloneexplorer/TaskEditorViewModel.kt)
initially selects **Sync local to remote** and the first available remote. The
editor explains the deletion risk. Browsing a different remote beforehand does
not select it in the editor. The [automated copy flow](.maestro/tasks.yaml) explicitly switches
to **Copy local to remote**. It proves that a scripted user can make that choice.
It cannot tell us whether a first-time user notices the difference.

Watch someone make that choice using disposable folders. Before starting, ask which
remote is selected and what will happen to a file that exists only at the destination.
Afterward, ask them to find the result. A wrong prediction or an ambiguous outcome
is a concrete problem to fix. Preserve saved directions and automation semantics.

## When to change the architecture

Keep refactoring tied to a defect, a measured cost or a specific behavior that is
hard to test. For example, if returning from search jumps to the wrong row, capture
the failing interaction and trace state through the [explorer owners](docs/architecture-migration.md).
Extract a component only when that makes the behavior clearer or safer.

The remaining AppCompat menu bridge, fragment hosts and preference mirror have
compatibility duties. File length, the number of agents and the time left in a
session do not determine whether those duties should move. If the review finds
no material issue, record that result and stop.

## Reference

- [Current evidence and limitations](PROJECT_STATE.md)
- [Prioritized work and acceptance checks](TODO.md)
- [Architecture and compatibility boundaries](docs/architecture-migration.md)
- [Local validation](docs/testing.md) and [performance measurements](docs/benchmark.md)
- [Historical reports](OVERNIGHT_REPORT.md)
