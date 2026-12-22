package ca.pkay.rcloneexplorer.rclone

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget

/** Which remote base an SFTP destination resolves against. */
internal enum class RemoteRootLabel {
    HOME,
    FILESYSTEM_ROOT,
}

/** Result of resolving a remote destination into the operand rclone receives. */
internal sealed interface RemoteOperandResolution {
    data class Resolved(
        val operand: String,
        val rootLabel: RemoteRootLabel?,
    ) : RemoteOperandResolution

    data object ReselectionRequired : RemoteOperandResolution

    data object Invalid : RemoteOperandResolution
}

/**
 * Single source of truth for turning stored task/target paths into the exact
 * remote operand passed to rclone. Shared by the command planner, worker
 * safeguards and transfer review UI so reviewed values match execution.
 */
internal object RemoteOperandResolver {
    fun resolveStructured(
        remoteItem: RemoteItem,
        syncTarget: SyncRemoteTarget,
        localSection: String,
    ): RemoteOperandResolution {
        if (!syncTarget.isValid() || syncTarget.remoteName != remoteItem.name) {
            return RemoteOperandResolution.Invalid
        }
        val homeRoot = remoteItem.name + ":" + localSection
        val root =
            if (syncTarget.rootMode) {
                if (homeRoot.endsWith("/")) homeRoot else "$homeRoot/"
            } else {
                homeRoot
            }
        return RemoteOperandResolution.Resolved(
            operand = root + syncTarget.relativeSegments.joinToString("/"),
            rootLabel = if (syncTarget.rootMode) RemoteRootLabel.FILESYSTEM_ROOT else RemoteRootLabel.HOME,
        )
    }

    fun resolveLegacy(
        remoteItem: RemoteItem,
        remotePath: String,
        localSection: String,
    ): RemoteOperandResolution =
        when {
            hasTraversalSegment(remotePath) -> {
                RemoteOperandResolution.Invalid
            }

            remoteItem.isRemoteType(RemoteItem.SFTP) &&
                SyncRemoteTarget.legacySftpPathRequiresReselection(remotePath) -> {
                RemoteOperandResolution.ReselectionRequired
            }

            else -> {
                resolveLegacyPath(remoteItem, remotePath, localSection)
            }
        }

    private fun resolveLegacyPath(
        remoteItem: RemoteItem,
        remotePath: String,
        localSection: String,
    ): RemoteOperandResolution {
        val remoteName = remoteItem.name
        val remoteRoot = remoteName + ":" + localSection
        val normalizedPath = remotePath.trimEnd('/')
        val rootLabel =
            if (remoteItem.isRemoteType(RemoteItem.SFTP)) {
                if (remotePath == "/") RemoteRootLabel.FILESYSTEM_ROOT else RemoteRootLabel.HOME
            } else {
                null
            }
        return when {
            remotePath.startsWith("//") -> {
                val canonical = canonicalRemoteSection(remoteName, remoteRoot, remotePath)
                if (canonical == null) {
                    RemoteOperandResolution.Invalid
                } else {
                    RemoteOperandResolution.Resolved(canonical, rootLabel)
                }
            }

            normalizedPath == "/$remoteName" -> {
                RemoteOperandResolution.Resolved(remoteRoot, rootLabel)
            }

            remotePath == "/" -> {
                RemoteOperandResolution.Resolved(
                    if (remoteRoot.endsWith("/")) remoteRoot else "$remoteRoot/",
                    rootLabel,
                )
            }

            else -> {
                RemoteOperandResolution.Resolved(remoteRoot + normalizedPath, rootLabel)
            }
        }
    }

    /**
     * Resolves a persistent SFTP task with its explicitly recorded root mode, or
     * the unambiguous legacy intent when no root mode was stored. Leading-slash
     * descendants without a root mode are ambiguous and require reselection.
     */
    fun resolveSftp(
        remoteName: String,
        remotePath: String,
        rootMode: Boolean?,
    ): RemoteOperandResolution =
        when {
            remoteName.isBlank() || '/' in remoteName -> {
                RemoteOperandResolution.Invalid
            }

            hasTraversalSegment(remotePath) -> {
                RemoteOperandResolution.Invalid
            }

            rootMode != null -> {
                val target = SyncRemoteTarget.fromStoredPath(remoteName, remotePath, rootMode)
                if (target == null) {
                    RemoteOperandResolution.Invalid
                } else {
                    resolveStructured(RemoteItem(remoteName, "sftp"), target, "")
                }
            }

            SyncRemoteTarget.legacySftpPathRequiresReselection(remotePath) -> {
                RemoteOperandResolution.ReselectionRequired
            }

            remotePath == "/" -> {
                RemoteOperandResolution.Resolved("$remoteName:/", RemoteRootLabel.FILESYSTEM_ROOT)
            }

            else -> {
                val normalized = remotePath.trimEnd('/')
                RemoteOperandResolution.Resolved("$remoteName:$normalized", RemoteRootLabel.HOME)
            }
        }

    private fun hasTraversalSegment(path: String): Boolean = path.split('/').any { it == "." || it == ".." }

    private fun canonicalRemoteSection(
        remoteName: String,
        remoteRoot: String,
        remotePath: String,
    ): String? {
        val canonical = remotePath.trimEnd('/')
        val prefix = "//$remoteName/"
        val relative =
            when {
                canonical == "//$remoteName" -> {
                    ""
                }

                canonical.startsWith(prefix) -> {
                    canonical
                        .removePrefix(prefix)
                        .split('/')
                        .filter { it.isNotEmpty() }
                        .joinToString("/")
                }

                else -> {
                    return null
                }
            }
        return if (relative.isEmpty()) remoteRoot else "$remoteRoot/$relative"
    }
}
