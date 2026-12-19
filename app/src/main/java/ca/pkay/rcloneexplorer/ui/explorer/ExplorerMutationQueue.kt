package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerMutation

internal data class PendingExplorerMutation(
    val effect: ExplorerEffect,
    val mutation: ExplorerMutation,
    val pathWhenStarted: String,
    val id: Long,
)

/** Serializes explorer mutations and ignores stale or zero-id completions. */
internal class ExplorerMutationQueue {
    private val queue = ArrayDeque<PendingExplorerMutation>()
    private var active: PendingExplorerMutation? = null

    val activeId: Long?
        get() = active?.id

    val activePathWhenStarted: String?
        get() = active?.pathWhenStarted

    val hasActive: Boolean
        get() = active != null

    fun enqueue(
        pending: PendingExplorerMutation,
        onStarted: (ExplorerEffect) -> Unit,
    ) {
        if (active == null) {
            active = pending
            onStarted(pending.effect)
        } else {
            queue.addLast(pending)
        }
    }

    fun finish(requestId: Long): PendingExplorerMutation? {
        val current = active
        return if (current != null && requestId > 0L && current.id == requestId) {
            active = null
            current
        } else {
            null
        }
    }

    fun takeNext(): PendingExplorerMutation? {
        val next = queue.removeFirstOrNull() ?: return null
        active = next
        return next
    }
}
