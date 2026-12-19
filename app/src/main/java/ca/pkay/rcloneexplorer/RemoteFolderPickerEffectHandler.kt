package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEffect
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerLogic
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

private const val PICKER_EFFECT_TAG = "RemoteFolderPickerFragment"

internal interface RemoteFolderPickerDirectoryMaker {
    suspend fun makeDirectory(
        remote: RemoteItem,
        path: String,
        startAtRoot: Boolean,
    ): Boolean
}

internal data class RemoteFolderPickerEffectOperations(
    val remoteItem: () -> RemoteItem? = { null },
    val remoteName: () -> String? = { null },
    val rcloneAvailable: () -> Boolean = { false },
    val startAtRoot: () -> Boolean = { false },
    val cancelListing: () -> Unit = {},
    val loadDirectory: (RemoteItem, String, Boolean, Boolean) -> Unit = { _, _, _, _ -> },
    val deliverDirectoryResult: (String, String?, Boolean) -> Unit = { _, _, _ -> },
    val exitPicker: () -> Unit = {},
    val showNewFolderDialog: () -> Unit = {},
    val showToast: (Int, Boolean) -> Unit = { _, _ -> },
    val onMakeDirectoryFinished: (String, Boolean) -> Unit = { _, _ -> },
    val onMakeDirectoryCancelled: (String) -> Unit = {},
    val saveSortOrder: (Int) -> Unit = {},
    val saveGoToPreference: (Boolean, Boolean) -> Unit = { _, _ -> },
    val launchMakeDirectory: (suspend () -> Unit) -> Job = { Job() },
    val isAdded: () -> Boolean = { true },
    val makeDirectoryProvider: () -> RemoteFolderPickerDirectoryMaker? = { null },
    val logError: (String, Throwable) -> Unit = { message, error ->
        FLog.e(PICKER_EFFECT_TAG, message, error)
    },
)

/** Dispatches picker effects through injected operations and owns folder creation work. */
internal class RemoteFolderPickerEffectHandler(
    private val operations: RemoteFolderPickerEffectOperations,
) {
    private var newFolderJob: Job? = null
    private var activeMakeDirectoryPath: String? = null

    fun handle(effect: RemoteFolderPickerEffect) {
        when (effect) {
            RemoteFolderPickerEffect.CancelListing -> {
                operations.cancelListing()
            }

            is RemoteFolderPickerEffect.LoadDirectory -> {
                handleLoadDirectory(effect)
            }

            is RemoteFolderPickerEffect.DirectorySelected -> {
                handleDirectorySelected(effect)
            }

            RemoteFolderPickerEffect.ShowDirectoryError -> {
                operations.showToast(R.string.error_getting_dir_content, true)
            }

            RemoteFolderPickerEffect.ShowNewFolderDialog -> {
                operations.showNewFolderDialog()
            }

            is RemoteFolderPickerEffect.MakeDirectory -> {
                makeDirectory(effect)
            }

            RemoteFolderPickerEffect.FolderCreated -> {
                operations.showToast(R.string.make_directory_success, false)
            }

            RemoteFolderPickerEffect.FolderCreationFailed -> {
                operations.showToast(R.string.error_mkdir, true)
            }

            is RemoteFolderPickerEffect.SaveSortOrder -> {
                operations.saveSortOrder(effect.sortOrder)
            }

            is RemoteFolderPickerEffect.SaveGoToPreference -> {
                saveGoToPreference(effect)
            }
        }
    }

    fun onViewDestroyed() {
        val pendingMakeDirectoryPath = activeMakeDirectoryPath
        newFolderJob?.cancel()
        newFolderJob = null
        activeMakeDirectoryPath = null
        if (pendingMakeDirectoryPath != null) {
            operations.onMakeDirectoryCancelled(pendingMakeDirectoryPath)
        }
    }

    fun onDestroyed() {
        newFolderJob?.cancel()
        newFolderJob = null
        activeMakeDirectoryPath = null
    }

    fun cancelForDetach() {
        newFolderJob?.cancel()
        activeMakeDirectoryPath = null
    }

    private fun handleLoadDirectory(effect: RemoteFolderPickerEffect.LoadDirectory) {
        val remoteItem = operations.remoteItem()
        if (
            remoteItem != null &&
            operations.rcloneAvailable() &&
            effect.remoteName == remoteItem.name
        ) {
            val listingPath = RemoteFolderPickerLogic.listingPath(remoteItem.name, effect.path)
            operations.loadDirectory(remoteItem, listingPath, effect.startAtRoot, effect.silent)
        }
    }

    private fun handleDirectorySelected(effect: RemoteFolderPickerEffect.DirectorySelected) {
        operations.deliverDirectoryResult(
            effect.path,
            operations.remoteName(),
            operations.startAtRoot(),
        )
        operations.exitPicker()
    }

    @Suppress("TooGenericExceptionCaught")
    private fun makeDirectory(effect: RemoteFolderPickerEffect.MakeDirectory) {
        val remoteItem = operations.remoteItem()
        val directoryMaker = if (remoteItem == null) null else operations.makeDirectoryProvider()
        if (remoteItem == null || directoryMaker == null) {
            operations.onMakeDirectoryFinished(effect.pathWhenStarted, false)
            return
        }
        val directoryPath =
            RemoteFolderPickerLogic.makeDirectoryPath(
                remoteItem.name,
                effect.newPath,
                operations.startAtRoot(),
            )
        newFolderJob?.cancel()
        activeMakeDirectoryPath = effect.pathWhenStarted
        newFolderJob =
            operations.launchMakeDirectory {
                val result =
                    try {
                        directoryMaker.makeDirectory(
                            remoteItem,
                            directoryPath,
                            operations.startAtRoot(),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        operations.logError("makeDirectory: unable to create folder", e)
                        false
                    }
                if (!operations.isAdded() || activeMakeDirectoryPath != effect.pathWhenStarted) {
                    return@launchMakeDirectory
                }
                activeMakeDirectoryPath = null
                operations.onMakeDirectoryFinished(effect.pathWhenStarted, result)
            }
    }

    private fun saveGoToPreference(effect: RemoteFolderPickerEffect.SaveGoToPreference) {
        if (operations.remoteItem()?.isRemoteType(RemoteItem.SFTP) != true) return
        operations.saveGoToPreference(effect.startAtRoot, effect.isSetAsDefault)
    }
}
