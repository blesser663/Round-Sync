package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "ExplorerMutations"

internal interface ExplorerMutationOperations {
    suspend fun makeDirectory(
        remote: RemoteItem,
        newPath: String,
        startAtRoot: Boolean,
    ): Boolean

    suspend fun rename(
        remote: RemoteItem,
        oldPath: String,
        newPath: String,
        startAtRoot: Boolean,
    ): Boolean

    suspend fun emptyTrash(remoteName: String): Boolean

    suspend fun link(
        remote: RemoteItem,
        path: String,
        startAtRoot: Boolean,
    ): String?
}

internal class RcloneExplorerMutationOperations(
    private val rcloneProvider: () -> Rclone,
) : ExplorerMutationOperations {
    override suspend fun makeDirectory(
        remote: RemoteItem,
        newPath: String,
        startAtRoot: Boolean,
    ): Boolean = rcloneProvider().makeDirectoryCancellable(remote, newPath, startAtRoot)

    override suspend fun rename(
        remote: RemoteItem,
        oldPath: String,
        newPath: String,
        startAtRoot: Boolean,
    ): Boolean =
        withContext(Dispatchers.IO) {
            rcloneProvider().moveTo(remote, oldPath, newPath, startAtRoot)
        }

    override suspend fun emptyTrash(remoteName: String): Boolean =
        withContext(Dispatchers.IO) {
            rcloneProvider().emptyTrashCan(remoteName)
        }

    override suspend fun link(
        remote: RemoteItem,
        path: String,
        startAtRoot: Boolean,
    ): String? =
        withContext(Dispatchers.IO) {
            rcloneProvider().link(remote, path, startAtRoot)
        }
}

/** Runs explorer mutations off the UI thread while preserving request IDs and failure events. */
@Suppress("TooManyFunctions", "LongParameterList")
internal class ExplorerMutationRunner(
    private val rcloneAvailable: () -> Boolean,
    private val remoteProvider: () -> RemoteItem?,
    private val remoteNameProvider: () -> String?,
    private val launchMutation: (suspend () -> Unit) -> Unit,
    private val onEvent: (ExplorerEvent) -> Unit,
    private val operations: ExplorerMutationOperations,
    private val onLinkStarted: () -> Unit = {},
) {
    @Suppress("TooGenericExceptionCaught")
    fun makeDirectory(effect: ExplorerEffect.MakeDirectory) {
        val remote = remoteProvider()
        if (!rcloneAvailable() || remote == null) {
            sendMutationFailure(effect, ExplorerMutation.MAKE_DIRECTORY)
            return
        }
        launchMutation {
            val result =
                try {
                    operations.makeDirectory(remote, effect.newPath, effect.startAtRoot)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FLog.e(TAG, "makeDirectory: unable to create folder", e)
                    false
                }
            onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = effect.pathWhenStarted,
                    requestId = effect.requestId,
                    mutation = ExplorerMutation.MAKE_DIRECTORY,
                    success = result,
                ),
            )
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun renameFile(effect: ExplorerEffect.RenameFile) {
        val remote = remoteProvider()
        if (!rcloneAvailable() || remote == null) {
            sendMutationFailure(effect, ExplorerMutation.RENAME)
            return
        }
        launchMutation {
            val result =
                try {
                    operations.rename(
                        remote,
                        effect.oldPath,
                        effect.newPath,
                        effect.startAtRoot,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FLog.e(TAG, "renameFile: unable to rename file", e)
                    false
                }
            onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = effect.pathWhenStarted,
                    requestId = effect.requestId,
                    mutation = ExplorerMutation.RENAME,
                    success = result,
                ),
            )
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun emptyTrashConfirmed() {
        if (!rcloneAvailable()) {
            onEvent(ExplorerEvent.EmptyTrashFinished(success = false))
            return
        }
        val name = remoteNameProvider() ?: return
        launchMutation {
            val result =
                try {
                    operations.emptyTrash(name)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FLog.e(TAG, "emptyTrash: unable to empty trash", e)
                    false
                }
            onEvent(ExplorerEvent.EmptyTrashFinished(result))
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun generateLink(effect: ExplorerEffect.GenerateLink) {
        onLinkStarted()
        val remote = remoteProvider()
        if (!rcloneAvailable() || remote == null) {
            onEvent(ExplorerEvent.LinkFinished(null))
            return
        }
        launchMutation {
            val link =
                try {
                    operations.link(remote, effect.path, effect.startAtRoot)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FLog.e(TAG, "generateLink: unable to generate link", e)
                    null
                }
            onEvent(ExplorerEvent.LinkFinished(link))
        }
    }

    private fun sendMutationFailure(
        effect: ExplorerEffect.RenameFile,
        mutation: ExplorerMutation,
    ) {
        onEvent(
            ExplorerEvent.MutationFinished(
                pathWhenStarted = effect.pathWhenStarted,
                requestId = effect.requestId,
                mutation = mutation,
                success = false,
            ),
        )
    }

    private fun sendMutationFailure(
        effect: ExplorerEffect.MakeDirectory,
        mutation: ExplorerMutation,
    ) {
        onEvent(
            ExplorerEvent.MutationFinished(
                pathWhenStarted = effect.pathWhenStarted,
                requestId = effect.requestId,
                mutation = mutation,
                success = false,
            ),
        )
    }
}
