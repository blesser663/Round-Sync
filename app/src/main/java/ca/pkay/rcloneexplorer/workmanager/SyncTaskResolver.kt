package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.rclone.RemoteLookupResult
import kotlinx.serialization.json.Json

/**
 * Loads the task referenced by a sync worker request. A serialized ephemeral
 * task takes precedence over the persistent task id when both are present;
 * malformed ephemeral JSON leaves the previously loaded task intact.
 */
internal object SyncTaskLoader {
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    suspend fun load(
        taskId: Long?,
        ephemeralTaskJson: String?,
        lookupTask: suspend (Long) -> Task?,
        onDeserializeError: () -> Unit,
    ): Task? {
        var task: Task? = null
        if (taskId != null) {
            task = lookupTask(taskId)
        }
        if (!ephemeralTaskJson.isNullOrEmpty()) {
            try {
                task = Json.decodeFromString<Task>(ephemeralTaskJson)
            } catch (_: Exception) {
                onDeserializeError()
            }
        }
        return task
    }
}

internal sealed interface SyncTargetResolution {
    data class Ready(
        val target: SyncRemoteTarget?,
    ) : SyncTargetResolution

    data class Failed(
        val reason: SyncWorker.FailureReason,
    ) : SyncTargetResolution
}

/**
 * Resolves legacy and structured targets for persistent and ephemeral sync
 * tasks. Side effects on the task (reconstructed ephemeral target and looked-up
 * legacy remote type) are preserved so later stages see the same task state.
 */
internal class SyncTargetResolver(
    private val log: (String) -> Unit,
    private val logError: (String) -> Unit,
) {
    suspend fun ensureEphemeralTarget(
        task: Task,
        lookupRemote: suspend (String) -> RemoteLookupResult,
    ): SyncTargetResolution {
        val storedTarget = task.syncTarget
        if (storedTarget != null) {
            return if (SyncTargetPolicy.isStoredEphemeralTargetValid(storedTarget, task.remoteId)) {
                SyncTargetResolution.Ready(storedTarget)
            } else {
                SyncTargetResolution.Failed(SyncWorker.FailureReason.INVALID_SYNC_TARGET)
            }
        }
        return reconstructLegacySyncTarget(task, lookupRemote)
    }

    suspend fun resolveLaunchTarget(
        task: Task,
        remoteItem: RemoteItem,
        isPersistentTask: Boolean,
        lookupRemote: suspend (String) -> RemoteLookupResult,
    ): SyncTargetResolution =
        when {
            !isPersistentTask -> {
                SyncTargetResolution.Ready(task.syncTarget)
            }

            remoteItem.isRemoteType(RemoteItem.SFTP) -> {
                resolvePersistentSftpTarget(task, remoteItem)
            }

            else -> {
                SyncTargetResolution.Ready(null)
            }
        }

    private suspend fun reconstructLegacySyncTarget(
        task: Task,
        lookupRemote: suspend (String) -> RemoteLookupResult,
    ): SyncTargetResolution {
        val remoteName = task.remoteId
        val remotePath = task.remotePath
        val resolved =
            if (remoteName.isBlank()) {
                null
            } else {
                resolveLegacyRemoteType(task, remoteName, remotePath, lookupRemote)
            }
        val remoteType =
            when (resolved) {
                null -> {
                    null
                }

                is LegacyRemoteType.Resolution -> {
                    resolved.type
                }

                is LegacyRemoteType.Failure -> {
                    return SyncTargetResolution.Failed(resolved.reason)
                }
            }
        return when {
            SyncTargetPolicy.legacySftpRequiresReselection(remoteType ?: -1, remotePath) -> {
                logError(
                    "Sync: legacy ephemeral SFTP path '$remotePath' requires folder reselection",
                )
                log("Sync: remote folder requires reselection")
                SyncTargetResolution.Failed(
                    SyncWorker.FailureReason.REMOTE_PATH_RESELECTION_REQUIRED,
                )
            }

            else -> {
                val target = SyncTargetPolicy.reconstructLegacyTarget(remoteName, remotePath, remoteType)
                if (target != null) {
                    task.syncTarget = target
                    SyncTargetResolution.Ready(target)
                } else {
                    SyncTargetResolution.Failed(SyncWorker.FailureReason.INVALID_SYNC_TARGET)
                }
            }
        }
    }

    private suspend fun resolveLegacyRemoteType(
        task: Task,
        remoteName: String,
        remotePath: String,
        lookupRemote: suspend (String) -> RemoteLookupResult,
    ): LegacyRemoteType {
        val remoteType = task.remoteType
        if (!SyncTargetPolicy.needsLegacyRemoteTypeLookup(remoteType, remotePath)) {
            return LegacyRemoteType.Resolution(remoteType)
        }
        return when (val lookup = lookupRemote(remoteName)) {
            is RemoteLookupResult.Found -> {
                task.remoteType = lookup.remote.type
                LegacyRemoteType.Resolution(lookup.remote.type)
            }

            RemoteLookupResult.Missing -> {
                log("Sync: legacy remote '$remoteName' is not configured")
                LegacyRemoteType.Failure(SyncWorker.FailureReason.REMOTE_RESOLUTION_FAILED)
            }

            is RemoteLookupResult.Failure -> {
                log("Sync: could not resolve legacy remote '$remoteName': ${lookup.reason}")
                LegacyRemoteType.Failure(SyncWorker.FailureReason.REMOTE_RESOLUTION_FAILED)
            }
        }
    }

    private fun resolvePersistentSftpTarget(
        task: Task,
        remoteItem: RemoteItem,
    ): SyncTargetResolution =
        when (
            val resolution =
                SyncTargetPolicy.resolvePersistentSftpTarget(
                    remoteItem = remoteItem,
                    remotePath = task.remotePath,
                    rootMode = task.remoteRootMode,
                    remoteId = task.remoteId,
                )
        ) {
            is SyncTargetPolicy.PersistentSftpTarget.Valid -> {
                SyncTargetResolution.Ready(resolution.target)
            }

            SyncTargetPolicy.PersistentSftpTarget.ReselectionRequired -> {
                logError(
                    "Sync: legacy SFTP path '${task.remotePath}' requires folder reselection",
                )
                log("Sync: remote folder requires reselection")
                SyncTargetResolution.Failed(
                    SyncWorker.FailureReason.REMOTE_PATH_RESELECTION_REQUIRED,
                )
            }

            SyncTargetPolicy.PersistentSftpTarget.Invalid -> {
                logError(
                    "Sync: invalid stored SFTP target '${task.remotePath}' " +
                        "rootMode=${task.remoteRootMode}",
                )
                log("Sync: invalid stored remote target")
                SyncTargetResolution.Failed(SyncWorker.FailureReason.INVALID_SYNC_TARGET)
            }

            SyncTargetPolicy.PersistentSftpTarget.LegacyFallback -> {
                SyncTargetResolution.Ready(null)
            }
        }

    private sealed interface LegacyRemoteType {
        data class Resolution(
            val type: Int,
        ) : LegacyRemoteType

        data class Failure(
            val reason: SyncWorker.FailureReason,
        ) : LegacyRemoteType
    }
}
