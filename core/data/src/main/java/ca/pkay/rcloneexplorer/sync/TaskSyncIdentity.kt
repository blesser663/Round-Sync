package ca.pkay.rcloneexplorer.sync

import ca.pkay.rcloneexplorer.Items.Task

/**
 * Synchronization inputs that determine whether a completed initial bisync run
 * still describes the currently stored task. Presentation fields, followups
 * and connectivity options are intentionally excluded so unrelated edits do
 * not block the direction transition.
 */
data class TaskSyncIdentity(
    val remoteId: String,
    val remoteType: Int,
    val remotePath: String,
    val remoteRootMode: Boolean?,
    val localPath: String,
    val md5sum: Boolean,
    val filterId: Long?,
    val deleteExcluded: Boolean,
) {
    private var observedDirection: Int? = null

    /**
     * Returns the direction observed when this identity snapshot was taken,
     * falling back to [fallback] for snapshots constructed without a task.
     * Direction is intentionally excluded from identity equality because
     * direction transitions are tracked separately from endpoint identity.
     */
    fun expectedDirectionOr(fallback: Int): Int = observedDirection ?: fallback

    /** Returns a snapshot with an explicit expected direction. */
    fun withExpectedDirection(direction: Int): TaskSyncIdentity = copy().also { it.observedDirection = direction }

    companion object {
        fun from(task: Task): TaskSyncIdentity =
            TaskSyncIdentity(
                remoteId = task.remoteId,
                remoteType = task.remoteType,
                remotePath = task.remotePath,
                remoteRootMode = task.remoteRootMode,
                localPath = task.localPath,
                md5sum = task.md5sum,
                filterId = task.filterId,
                deleteExcluded = task.deleteExcluded,
            ).also { it.observedDirection = task.direction }
    }
}

fun Task.syncIdentity(): TaskSyncIdentity = TaskSyncIdentity.from(this)

/**
 * Returns true when success/failure follow-up references among [tasks] form a
 * cycle. References to missing tasks (for example legacy dangling ids or -1)
 * are ignored, so callers can preserve them without blocking unrelated tasks.
 */
fun hasFollowupCycle(tasks: List<Task>): Boolean {
    val byId = tasks.associateBy { it.id }
    val visiting = mutableSetOf<Long>()
    val visited = mutableSetOf<Long>()

    fun visit(id: Long): Boolean =
        when {
            id in visited -> {
                false
            }

            !visiting.add(id) -> {
                true
            }

            else -> {
                val task = byId[id]
                val targets = listOf(task?.onFailFollowup, task?.onSuccessFollowup)
                val hasCycle =
                    task != null &&
                        targets.any { target ->
                            target != null && target in byId && visit(target)
                        }
                if (!hasCycle) {
                    visiting.remove(id)
                    visited.add(id)
                }
                hasCycle
            }
        }

    return byId.keys.any(::visit)
}

/**
 * Returns true when the success/failure follow-up graph reachable from
 * [startTaskId] contains a cycle, including a self-reference or an existing
 * cycle reachable through newly added edges. Missing targets and dangling
 * references are ignored. Unrelated cycles elsewhere in [tasks] do not block
 * writes to independent tasks.
 */
fun hasFollowupCycleFrom(
    tasks: List<Task>,
    startTaskId: Long,
): Boolean {
    val byId = tasks.associateBy { it.id }
    if (startTaskId !in byId) return false
    val visiting = mutableSetOf<Long>()
    val completed = mutableSetOf<Long>()

    fun visit(id: Long): Boolean =
        when {
            id in visiting -> {
                true
            }

            id in completed -> {
                false
            }

            else -> {
                visiting.add(id)
                val task = byId[id]
                val targets = listOf(task?.onFailFollowup, task?.onSuccessFollowup)
                val hasCycle =
                    task != null &&
                        targets.any { target ->
                            target != null && target in byId && visit(target)
                        }
                if (!hasCycle) {
                    visiting.remove(id)
                    completed.add(id)
                }
                hasCycle
            }
        }

    return visit(startTaskId)
}
