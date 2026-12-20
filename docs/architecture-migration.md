# Round Sync architecture and compatibility

The branch uses a Compose UI inside Android activity and fragment hosts. The
native executable, persisted tasks and Android entry points are part of the
product contract. Use this map to find the owner of a problem before adding a
new layer. [Open work](../TODO.md) and [validation evidence](../PROJECT_STATE.md)
are tracked separately.

## Where changes belong

| Area | Responsibility | Entry points |
| --- | --- | --- |
| [App](../app) | Android lifecycle, navigation, workers, services, providers and integration | [RoundSyncApplication and AppContainer](../app/src/main/java/ca/pkay/rcloneexplorer/RoundSyncApplication.kt), [manifest](../app/src/main/AndroidManifest.xml) |
| [Design system](../core/designsystem) | Blue Material 3 colors, motion, spacing, controls and dialogs | [Theme](../core/designsystem/src/main/java/ca/pkay/rcloneexplorer/designsystem/Theme.kt), [host theme](../app/src/main/java/ca/pkay/rcloneexplorer/ui/RoundSyncHostTheme.kt) |
| [Explorer](../feature/explorer) | Item and picker state, ordering and comparators | The [fragment](../app/src/main/java/ca/pkay/rcloneexplorer/Fragments/FileExplorerFragment.kt) still handles Android results and lifecycle. [Explorer collaborators](../app/src/main/java/ca/pkay/rcloneexplorer/ui/explorer) handle snapshots, searches and overlays. |
| [Data](../core/data) | Room schema, migrations, task and trigger identity, repositories, backup data | [Schemas](../core/data/schemas), [repository](../core/data/src/main/java/ca/pkay/rcloneexplorer/data/LocalDataRepository.kt) |
| [Processes](../core/process) | Command execution, streaming, process termination and diagnostics | [App-side adapters](../app/src/main/java/ca/pkay/rcloneexplorer/rclone) select commands and arguments. [Native build](../rclone/build.gradle) builds the executable. |
| [Android storage](../app/src/main/java/ca/pkay/rcloneexplorer/saf) | DocumentsProvider queries, catalog refresh, operations and RCD access | [VirtualContentProvider](../app/src/main/java/ca/pkay/rcloneexplorer/VirtualContentProvider.kt) is the Android entry point. [SAF/DAV](../safdav) bridges Android document access and WebDAV. |
| [Benchmarks](../benchmark) | Startup, directory loading, scrolling and memory measurements | [Device procedure](benchmark.md) |

## Trace a saved task

1. The [editor](../app/src/main/java/ca/pkay/rcloneexplorer/TaskEditorViewModel.kt) loads the existing task or
   initializes a new one. Persisted direction numbers are defined in
   [SyncDirectionObject](../app/src/main/java/ca/pkay/rcloneexplorer/Items/SyncDirectionObject.kt). Preserve an
   existing bidirectional task, including its initial sync state.
2. [TasksFragment](../app/src/main/java/ca/pkay/rcloneexplorer/Fragments/TasksFragment.kt) sends a manual start to
   [SyncManager](../app/src/main/java/ca/pkay/rcloneexplorer/workmanager/SyncManager.kt). This enqueues a WorkManager
   request carrying the configuration generation in its input data. WorkManager
   tags identify the task separately. Enqueueing does not establish completion.
3. [SyncWorker](../app/src/main/java/ca/pkay/rcloneexplorer/workmanager/SyncWorker.kt) coordinates execution and
   task ownership. [SyncCommandPlanner](../app/src/main/java/ca/pkay/rcloneexplorer/rclone/SyncCommandPlanner.kt)
   maps directions to operands and flags. Check local aliases, SFTP root versus
   home paths, filters and remote identity together before changing this mapping.
4. [SyncOutputCoordinator](../app/src/main/java/ca/pkay/rcloneexplorer/workmanager/SyncOutputCoordinator.kt) handles
   the worker's output stream, stale generation, read failures and cancellation.
   This is separate from [RcloneRcd](../app/src/main/java/ca/pkay/rcloneexplorer/RcloneRcd.kt). Preserve process
   cleanup, notification updates and generation checks when refactoring either.
5. A run reaches the user through notifications, logs and the destination itself.
   [The Maestro host checks](../.maestro/run.sh) compare the copied bytes and
   verify the source still exists. Test failure and cancellation paths separately.

## Compatibility boundaries

### Navigation and recreation

- [MainActivity](../app/src/main/java/ca/pkay/rcloneexplorer/Activities/MainActivity.kt) receives shortcuts and
  configuration actions. Preserve permission, onboarding and unlock precedence.
  Deliver a pending import or export once across recreation.
- The [shell](../app/src/main/java/ca/pkay/rcloneexplorer/shell) uses one visible Compose drawer. Restore pinned
  remotes by name. Ignore stale taps and late refreshes after a newer selection.
  Keep the automation tags on the visible nodes.
- Back closes an open drawer first. Preserve explorer selection, search, action
  menu and path handling, including the special pinned-remote back stack.
- The hidden AppCompat **toolbar** still supplies the options menu.
  Replacing it requires equivalent actions, state and accessibility in the
  explorer and the locked configuration flow. The hidden drawer was removed.

### Lists, selection and storage

- Task equality uses ID. Remote equality can ignore display names. Use immutable
  presentation values or an explicit revision where edits must invalidate a list.
  Test a same-ID title or alias change. The trigger picker snapshots ID and title
  on load. A changed label must never silently retarget a saved trigger.
- Explorer scroll restoration and search results belong to the directory snapshot
  that produced them. Invalidate stale work on navigation or mutation. Preserve
  menu anchors, thumbnail cleanup and long-name accessibility.
- The remote picker returns `/remoteName` at the root and `/folder` for a nested
  selection. Keep `REQUEST_KEY`, `RESULT_PATH`, `initialPath` restoration and caller
  conversion to an rclone path consistent. Share flows must preserve destination,
  staged content, cancellation and pending upload state across rotation.
- Keep [provider authorities, document IDs, URI grants and external actions](android-boundaries.md)
  stable. Verify partial writes, denied permissions and cancellation with real
  providers before relying on a new storage path.

### Configuration, scheduling and upgrades

- Keep Room migrations and export/import coverage together. The current
  [task model](../core/data/src/main/java/ca/pkay/rcloneexplorer/Items/Task.kt)
  reads older backups without an explicit SFTP root field. Older strict readers
  can reject the new field. Preserve the original backup during an upgrade.
- [Settings](../app/src/main/java/ca/pkay/rcloneexplorer/preferences) still mirror values for legacy consumers.
  Verify remaining readers, import rollback and startup recovery before removing
  a mirror. Preserve encrypted configuration prompts and never restore editable
  credentials from saved UI state.
- Preserve daily local-time scheduling, disabled triggers, explicit replacement
  of missing targets, follow-up cycle rejection and cancellation. Check that stale
  work cannot run against a replacement configuration.

## Check a change

Start with the relevant [tests](../app/src/test/java/ca/pkay/rcloneexplorer) and [local gates](testing.md).
Use [the earlier handoff](history/2026-12-20-handoff.md) for the original migration
sequence and failure history. Completed extractions are historical context, not
a requirement to continue splitting classes.
