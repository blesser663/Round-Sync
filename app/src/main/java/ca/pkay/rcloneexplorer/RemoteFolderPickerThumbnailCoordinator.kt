package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.file.FileOpenCoordinator
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerThumbnailParams
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

private const val PICKER_THUMBNAIL_TAG = "RemoteFolderPickerFragment"

internal data class RemoteFolderPickerThumbnailOperations(
    val contextAvailable: () -> Boolean = { false },
    val isAdded: () -> Boolean = { false },
    val isStarted: () -> Boolean = { false },
    val launchInit: (suspend () -> Unit) -> Job = { Job() },
    val startService: (RemoteItem, String?, Int) -> Unit = { _, _, _ -> },
    val stopService: () -> Unit = {},
    val onDisplaySettings: (SettingsSnapshot, Boolean) -> Unit = { _, _ -> },
    val createParams: suspend () -> RemoteFolderPickerThumbnailParams = ::createDefaultThumbnailParams,
    val logError: (String, Throwable) -> Unit = { message, error ->
        FLog.e(PICKER_THUMBNAIL_TAG, message, error)
    },
)

/**
 * Owns the picker's thumbnail server parameters and thumbnail service
 * start/stop lifecycle while preserving display-setting synchronization.
 */
internal class RemoteFolderPickerThumbnailCoordinator(
    private val remote: RemoteItem,
    private val operations: RemoteFolderPickerThumbnailOperations,
) {
    private var displaySettings: SettingsSnapshot? = null
    private var showThumbnails = false
    private var isServiceRunning = false
    private var serverAuth: String? = null
    private var serverPort = 0
    private var initJob: Job? = null

    fun serverParams(): Array<String> =
        arrayOf(
            (serverAuth ?: "") + "/" + remote.name,
            serverPort.toString(),
        )

    fun paramsAvailable(): Boolean =
        remote.isRemoteType(RemoteItem.SAFW) ||
            (serverAuth != null && serverPort > 0)

    fun onStart() {
        if (showThumbnails) {
            if (paramsAvailable()) {
                startThumbnailService()
            } else {
                ensureThumbnailParams()
            }
        }
    }

    fun onStop() {
        stopThumbnailService()
    }

    fun onDestroyView() {
        initJob?.cancel()
        initJob = null
    }

    fun applySettings(snapshot: SettingsSnapshot) {
        displaySettings = snapshot
        showThumbnails = snapshot.showThumbnails
        operations.onDisplaySettings(snapshot, paramsAvailable())
        if (!snapshot.showThumbnails) {
            stopThumbnailService()
        } else if (paramsAvailable()) {
            maybeStartThumbnailService()
        } else {
            ensureThumbnailParams()
        }
    }

    private fun startThumbnailService() {
        if (
            !operations.contextAvailable() ||
            isServiceRunning ||
            remote.isRemoteType(RemoteItem.SAFW)
        ) {
            // safdav also serves files for thumbnails
            return
        }
        if (!paramsAvailable()) {
            ensureThumbnailParams()
            return
        }
        operations.startService(remote, serverAuth, serverPort)
        isServiceRunning = true
    }

    private fun stopThumbnailService() {
        if (!isServiceRunning) return
        if (operations.contextAvailable()) {
            operations.stopService()
        }
        isServiceRunning = false
    }

    private fun maybeStartThumbnailService() {
        if (showThumbnails && operations.isStarted() && !isServiceRunning) {
            startThumbnailService()
        }
    }

    private fun ensureThumbnailParams() {
        if (paramsAvailable() || initJob?.isActive == true || !operations.isAdded()) return
        initJob =
            operations.launchInit {
                val params =
                    try {
                        operations.createParams()
                    } catch (e: IllegalStateException) {
                        operations.logError("Unable to allocate thumbnail server port", e)
                        null
                    }
                initJob = null
                if (!operations.isAdded() || params == null) return@launchInit
                serverAuth = params.auth
                serverPort = params.port
                val snapshot = displaySettings ?: return@launchInit
                operations.onDisplaySettings(snapshot, paramsAvailable())
                if (snapshot.showThumbnails) {
                    maybeStartThumbnailService()
                }
            }
    }
}

private suspend fun createDefaultThumbnailParams(): RemoteFolderPickerThumbnailParams =
    withContext(Dispatchers.IO) {
        RemoteFolderPickerThumbnailParams.create(
            allocatePort = { port, allocateFallback ->
                FileOpenCoordinator.allocatePort(port, allocateFallback)
            },
        )
    }
