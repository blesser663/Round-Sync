package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.Items.Task

/**
 * Pure target planning for persistent and legacy ephemeral sync tasks.
 *
 * SFTP leading-slash descendants are ambiguous between home-relative and
 * absolute-root paths and must be reselected instead of guessed. Local alias
 * remotes keep their resolved target identity rather than being rewritten.
 */
internal object SyncTargetPolicy {
    sealed interface PersistentSftpTarget {
        data class Valid(
            val target: SyncRemoteTarget,
        ) : PersistentSftpTarget

        data object ReselectionRequired : PersistentSftpTarget

        data object Invalid : PersistentSftpTarget

        data object LegacyFallback : PersistentSftpTarget
    }

    fun isStoredEphemeralTargetValid(
        storedTarget: SyncRemoteTarget?,
        remoteId: String,
    ): Boolean = storedTarget != null && storedTarget.isValid() && storedTarget.remoteName == remoteId

    fun legacyRootMode(
        remoteName: String,
        remotePath: String,
        remoteType: Int,
    ): Boolean {
        val absoluteNonSftpPath =
            remoteType != RemoteItem.SFTP &&
                remotePath.startsWith("/") &&
                !remotePath.startsWith("//")
        return remotePath == "/" ||
            (absoluteNonSftpPath && remotePath.trimEnd('/') != "/$remoteName")
    }

    fun needsLegacyRemoteTypeLookup(
        remoteType: Int,
        remotePath: String,
    ): Boolean = remoteType == 0 && SyncRemoteTarget.legacySftpPathRequiresReselection(remotePath)

    fun legacySftpRequiresReselection(
        remoteType: Int,
        remotePath: String,
    ): Boolean =
        remoteType == RemoteItem.SFTP &&
            SyncRemoteTarget.legacySftpPathRequiresReselection(remotePath)

    fun reconstructLegacyTarget(
        remoteName: String,
        remotePath: String,
        remoteType: Int?,
    ): SyncRemoteTarget? {
        if (remoteName.isBlank() ||
            remoteType == null ||
            legacySftpRequiresReselection(remoteType, remotePath)
        ) {
            return null
        }
        return SyncRemoteTarget
            .fromStoredPath(
                remoteName,
                remotePath,
                legacyRootMode(remoteName, remotePath, remoteType),
            )?.takeIf { it.isValid() && it.remoteName == remoteName }
    }

    fun resolvePersistentSftpTarget(
        remoteItem: RemoteItem,
        remotePath: String,
        rootMode: Boolean?,
        remoteId: String,
    ): PersistentSftpTarget {
        if (rootMode == null) {
            return if (SyncRemoteTarget.legacySftpPathRequiresReselection(remotePath)) {
                PersistentSftpTarget.ReselectionRequired
            } else {
                PersistentSftpTarget.LegacyFallback
            }
        }
        val target = SyncRemoteTarget.fromStoredPath(remoteItem.name, remotePath, rootMode)
        return if (target == null || target.remoteName != remoteId) {
            PersistentSftpTarget.Invalid
        } else {
            PersistentSftpTarget.Valid(target)
        }
    }
}
