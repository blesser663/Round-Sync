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
