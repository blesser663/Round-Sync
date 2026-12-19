package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow

/** Shared monotonically increasing IDs for listing and mutation requests. */
internal class ExplorerRequestIds(
    private var next: Long = 1L,
) {
    fun next(): Long = next++
}

/**
 * Owns the ViewModel-to-view effect channel and the view-recreation replay
 * contract. Loads are replayed once when unconsumed; mutations are consumed
 * exactly once because their runner owns the remote side effect.
 */
internal class ExplorerEffectDispatcher(
    private val ids: ExplorerRequestIds,
    private val activeMutationId: () -> Long? = { null },
) {
    private data class PendingLoad(
        val effect: ExplorerEffect.LoadDirectory,
        val id: Long,
        var delivered: Boolean = false,
    )

    private val channel = Channel<ExplorerEffect>(Channel.BUFFERED)
    private var pendingLoad: PendingLoad? = null
    private var replayPending = false

    val effects: Flow<ExplorerEffect> =
        channel
            .receiveAsFlow()
            .filter(::isCurrentRequest)
            .onEach(::markDelivered)

    val hasPendingLoad: Boolean
        get() = pendingLoad != null

    fun send(effect: ExplorerEffect) {
        channel.trySend(effect)
    }

    fun emitLoad(
        remoteName: String,
        path: String,
        startAtRoot: Boolean,
        silent: Boolean,
    ): ExplorerEffect.LoadDirectory {
        val requestId = ids.next()
        val effect =
            ExplorerEffect.LoadDirectory(
                remoteName = remoteName,
                path = path,
                startAtRoot = startAtRoot,
                silent = silent,
                requestId = requestId,
            )
        pendingLoad = PendingLoad(effect, requestId)
        channel.trySend(effect)
        return effect
    }

    fun clearPendingLoad() {
        pendingLoad = null
    }

    fun claimLoad(
        remoteName: String,
        path: String,
    ) {
        val load = pendingLoad ?: return
        if (load.effect.remoteName == remoteName && load.effect.path == path) {
            pendingLoad = null
        }
    }

    fun onViewDestroyed() {
        replayPending = true
    }

    fun onViewAvailable(
        remoteName: String,
        currentPath: String,
        loading: Boolean,
    ) {
        if (!replayPending) return
        replayPending = false
        val load = pendingLoad ?: return
        val matchesCurrentPath =
            load.effect.remoteName == remoteName && load.effect.path == currentPath
        if (load.delivered && loading && matchesCurrentPath) {
            load.delivered = false
            channel.trySend(load.effect)
        }
    }

    private fun isCurrentRequest(effect: ExplorerEffect): Boolean =
        when (effect) {
            is ExplorerEffect.LoadDirectory -> {
                pendingLoad?.id == effect.requestId
            }

            is ExplorerEffect.MakeDirectory -> {
                activeMutationId() == effect.requestId
            }

            is ExplorerEffect.RenameFile -> {
                activeMutationId() == effect.requestId
            }

            else -> {
                true
            }
        }

    private fun markDelivered(effect: ExplorerEffect) {
        if (effect is ExplorerEffect.LoadDirectory) {
            pendingLoad?.takeIf { it.id == effect.requestId }?.delivered = true
        }
    }
}
