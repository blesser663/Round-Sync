package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.rclone.RemoteLookupResult

internal sealed interface TaskRemoteResolution {
    data class Resolved(
        val remote: RemoteItem,
    ) : TaskRemoteResolution

    data class Failed(
        val reason: String,
    ) : TaskRemoteResolution
}

/**
 * Rehydrates persisted tasks with the catalog flags that are not stored in the task row.
 * Local path aliases must keep their alias target instead of receiving the managed
 * local-remote prefix from a flagless [RemoteItem]. Local tasks fail closed when the
 * catalog lookup fails, the remote is missing, or the remote changed type.
 */
@Suppress("DEPRECATION")
internal suspend fun resolveTaskRemoteItem(
    task: Task,
    lookupRemote: suspend (String) -> RemoteLookupResult,
): TaskRemoteResolution {
    val stored = RemoteItem(task.remoteId, task.remoteType, "")
    if (task.remoteType != RemoteItem.LOCAL) {
        return TaskRemoteResolution.Resolved(stored)
    }
    return when (val result = lookupRemote(task.remoteId)) {
        is RemoteLookupResult.Found -> {
            when {
                result.remote.name != task.remoteId -> {
                    TaskRemoteResolution.Failed(
                        "remote lookup returned '${result.remote.name}' for '${task.remoteId}'",
                    )
                }

                !result.remote.isRemoteType(RemoteItem.LOCAL) -> {
                    TaskRemoteResolution.Failed(
                        "remote '${task.remoteId}' is no longer a local remote",
                    )
                }

                else -> {
                    TaskRemoteResolution.Resolved(result.remote)
                }
            }
        }

        RemoteLookupResult.Missing -> {
            TaskRemoteResolution.Failed("local remote '${task.remoteId}' is not configured")
        }

        is RemoteLookupResult.Failure -> {
            TaskRemoteResolution.Failed(
                "could not resolve local remote '${task.remoteId}': ${result.reason}",
            )
        }
    }
}
