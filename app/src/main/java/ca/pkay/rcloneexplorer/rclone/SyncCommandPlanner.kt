package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.util.FLog

/** Optional flags for a sync/copy invocation. */
internal data class SyncOptions(
    val useMD5Sum: Boolean = false,
    val filters: List<FilterEntry> = emptyList(),
    val deleteExcluded: Boolean = false,
)

/**
 * Pure translation of sync settings into rclone remote operands and command-line flags.
 * Kept separate from [RcloneFileSystem] so command assembly can be unit tested without
 * process execution or Android storage access.
 */
internal object SyncCommandPlanner {
    private const val TAG = "RcloneFileSystem"

    fun remoteSection(
        remoteItem: RemoteItem,
        syncTarget: SyncRemoteTarget,
        context: Context,
    ): String? {
        if (!syncTarget.isValid() || syncTarget.remoteName != remoteItem.name) {
            FLog.e(TAG, "sync: rejected invalid structured sync target '$syncTarget'")
            return null
        }
        val localSection = localRemoteSectionPath(remoteItem, context)
        val homeRoot = remoteItem.name + ":" + localSection
        val root =
            if (syncTarget.rootMode) {
                if (homeRoot.endsWith("/")) homeRoot else "$homeRoot/"
            } else {
                homeRoot
            }
        return root + syncTarget.relativeSegments.joinToString("/")
    }

    fun remoteSection(
        remoteItem: RemoteItem,
        remotePath: String,
        context: Context,
    ): String? {
        val remoteName = remoteItem.name
        val remoteRoot = remoteName + ":" + localRemoteSectionPath(remoteItem, context)
        val rejection = syncPathRejectionReason(remoteItem, remotePath)
        if (rejection != null) {
            FLog.e(TAG, rejection)
            return null
        }
        // The folder picker preserves its legacy `/remote` root result while the
        // explorer uses canonical `//remote` paths. Treat trailing slashes as
        // equivalent so `/remote/` also resolves to the remote root.
        val normalizedPath = remotePath.trimEnd('/')
        return when {
            remotePath.startsWith("//") -> canonicalRemoteSection(remoteName, remoteRoot, remotePath)
            normalizedPath == "/$remoteName" -> remoteRoot
            remotePath == "/" -> if (remoteRoot.endsWith("/")) remoteRoot else "$remoteRoot/"
            else -> remoteRoot + normalizedPath
        }
    }

    fun syncOptions(
        options: SyncOptions,
        deleteExcluded: Boolean,
    ): List<String> {
        val flags =
            mutableListOf("--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log")
        if (options.useMD5Sum) {
            flags.add("--checksum")
        }
        if (deleteExcluded) {
            flags.add("--delete-excluded")
        }
        for (filter in options.filters) {
            flags.add("--filter")
            flags.add((if (filter.filterType == FilterEntry.FILTER_INCLUDE) "+ " else "- ") + filter.filter)
        }
        return flags
    }

    fun isBisync(syncDirection: Int): Boolean =
        syncDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL ||
            syncDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL

    fun directionTokens(
        syncDirection: Int,
        localPath: String,
        remoteSection: String,
    ): MutableList<String>? {
        val direction =
            when (syncDirection) {
                SyncDirectionObject.SYNC_LOCAL_TO_REMOTE -> mutableListOf("sync", localPath, remoteSection)

                SyncDirectionObject.SYNC_REMOTE_TO_LOCAL -> mutableListOf("sync", remoteSection, localPath)

                SyncDirectionObject.COPY_LOCAL_TO_REMOTE -> mutableListOf("copy", localPath, remoteSection)

                SyncDirectionObject.COPY_REMOTE_TO_LOCAL -> mutableListOf("copy", remoteSection, localPath)

                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                -> mutableListOf("bisync", remoteSection, localPath, "--max-lock=2m")

                else -> return null
            }
        if (syncDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL) {
            direction.add("--resync")
        } else if (syncDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL) {
            // Recover after an interrupted incremental run once the lock expires.
            // Keep default conflict handling (preserve both versions); do not
            // add --resilient or --conflict-resolve.
            direction.add("--recover")
        }
        return direction
    }
}

/**
 * Resolves an explorer/picker path into an rclone remote operand using the
 * explicitly recorded root mode. The canonical `//remote` sentinel and leading
 * slashes are path markers only; they must never override the selected root
 * mode (in particular SFTP home mode must stay home-relative).
 */
internal fun resolveRootModePath(
    remote: RemoteItem,
    localRemotePath: String,
    path: String?,
    startAtRoot: Boolean,
): String {
    val raw = path.orEmpty()
    val homeRoot = remote.name + ":" + localRemotePath
    val absoluteRoot = if (homeRoot.endsWith("/")) homeRoot else "$homeRoot/"
    val root = if (startAtRoot) absoluteRoot else homeRoot
    return when {
        raw.isEmpty() || raw == "/" || raw == "//${remote.name}" -> {
            root
        }

        raw.startsWith("//${remote.name}/") -> {
            val relative = raw.removePrefix("//${remote.name}/")
            appendRemoteChild(root, relative)
        }

        raw.startsWith("/") -> {
            appendRemoteChild(root, raw.trimStart('/'))
        }

        else -> {
            appendRemoteChild(root, raw)
        }
    }
}

internal fun appendRemoteChild(
    base: String,
    child: String,
): String =
    when {
        child.isEmpty() -> base
        base.endsWith("/") || base.endsWith(":") -> base + child
        else -> "$base/$child"
    }

private fun hasTraversalSegment(path: String): Boolean = path.split('/').any { it == "." || it == ".." }

private fun syncPathRejectionReason(
    remoteItem: RemoteItem,
    remotePath: String,
): String? =
    when {
        hasTraversalSegment(remotePath) -> {
            "sync: rejected remote path with traversal segment '$remotePath'"
        }

        remoteItem.isRemoteType(RemoteItem.SFTP) &&
            SyncRemoteTarget.legacySftpPathRequiresReselection(remotePath) -> {
            "sync: legacy SFTP remote path '$remotePath' is ambiguous without a root mode"
        }

        else -> {
            null
        }
    }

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
                FLog.e("RcloneFileSystem", "sync: invalid remote path '$remotePath' for remote '$remoteName'")
                return null
            }
        }
    return if (relative.isEmpty()) remoteRoot else "$remoteRoot/$relative"
}

private fun localRemoteSectionPath(
    remoteItem: RemoteItem,
    context: Context,
): String =
    when {
        remoteItem.isRemoteType(RemoteItem.LOCAL) && remoteItem.isPathAlias -> "/"
        RclonePaths.usesManagedLocalStorage(remoteItem) -> RclonePaths.localRemotePathPrefix(remoteItem, context) + "/"
        else -> ""
    }
