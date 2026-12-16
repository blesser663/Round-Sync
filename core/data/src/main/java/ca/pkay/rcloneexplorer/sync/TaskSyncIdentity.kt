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
    val localPath: String,
    val md5sum: Boolean,
    val filterId: Long?,
    val deleteExcluded: Boolean,
) {
    companion object {
        fun from(task: Task): TaskSyncIdentity =
            TaskSyncIdentity(
                remoteId = task.remoteId,
                remoteType = task.remoteType,
                remotePath = task.remotePath,
                localPath = task.localPath,
                md5sum = task.md5sum,
                filterId = task.filterId,
                deleteExcluded = task.deleteExcluded,
            )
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

    fun visit(id: Long): Boolean {
        if (id in visited) return false
        if (!visiting.add(id)) return true
        val task = byId[id]
        if (task != null) {
            val targets = listOf(task.onFailFollowup, task.onSuccessFollowup)
            for (target in targets) {
                if (target != null && target in byId && visit(target)) {
                    return true
                }
            }
        }
        visiting.remove(id)
        visited.add(id)
        return false
    }

    return byId.keys.any(::visit)
}
