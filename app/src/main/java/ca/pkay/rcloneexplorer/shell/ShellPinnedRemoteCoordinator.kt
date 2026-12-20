package ca.pkay.rcloneexplorer.shell

import ca.pkay.rcloneexplorer.Items.RemoteItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Activity-facing effects for refreshing the pinned drawer remotes and launching shortcuts. */
internal interface ShellPinnedRemoteHost {
    suspend fun loadRemotes(): List<RemoteItem>

    suspend fun populateShortcuts(remotes: List<RemoteItem>)

    suspend fun reportShortcutUsage(remoteName: String)

    suspend fun runWhenResumed(block: () -> Unit)

    fun renderPinnedRemotes(remotes: List<RemoteItem>)

    fun openRemote(remote: RemoteItem)

    fun onShortcutRemoteMissing()
}

/**
 * Owns the cancellable pinned-remote refresh pipeline: load a fresh remote snapshot off the main
 * thread, refresh dynamic shortcuts when requested, resolve and open launch shortcuts, and render
 * the sorted pinned remotes once the activity is resumed.
 */
internal class ShellPinnedRemoteCoordinator(
    private val host: ShellPinnedRemoteHost,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private var refreshJob: Job? = null

    fun refresh(
        scope: CoroutineScope,
        refreshShortcuts: Boolean = false,
        shortcut: String? = null,
    ) {
        refreshJob?.cancel()
        refreshJob =
            scope.launch {
                val snapshot = withContext(ioDispatcher) { host.loadRemotes() }
                if (refreshShortcuts) host.populateShortcuts(snapshot)
                val shortcutItem = shortcut?.let { name -> snapshot.firstOrNull { it.name == name } }
                if (shortcut != null) {
                    if (shortcutItem == null) {
                        host.runWhenResumed { host.onShortcutRemoteMissing() }
                        return@launch
                    }
                    host.reportShortcutUsage(shortcutItem.name)
                }
                host.runWhenResumed {
                    if (shortcutItem != null) host.openRemote(shortcutItem)
                    host.renderPinnedRemotes(snapshot.sorted())
                }
            }
    }

    fun cancel() {
        refreshJob?.cancel()
        refreshJob = null
    }
}
