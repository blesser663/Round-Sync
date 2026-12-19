package ca.pkay.rcloneexplorer.shell

import android.content.Context
import android.content.Intent
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.file.FileOpenCoordinator
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.ui.ExplorerThumbnailParams
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

/**
 * Owns the explorer's thumbnail server parameters and [ThumbnailsLoadingService]
 * start/stop lifecycle. Parameter allocation and service starts are isolated from
 * the fragment so lifecycle, settings and failure handling can be tested directly.
 */
@Suppress("LongParameterList", "TooManyFunctions")
internal class ExplorerThumbnailCoordinator(
    private val remote: RemoteItem,
    initialSettings: SettingsSnapshot,
    private val contextProvider: () -> Context?,
    private val isAddedProvider: () -> Boolean,
    private val isStartedProvider: () -> Boolean,
    private val launchInit: (suspend () -> Unit) -> Job,
    private val onDisplaySettings: (SettingsSnapshot, Boolean) -> Unit,
    private val startAtRootProvider: () -> Boolean,
    private val startService: (Context, Intent) -> Unit = { context, intent ->
        ActivityHelper.tryStartForegroundService(context, intent)
    },
    private val stopService: (Context, Intent) -> Unit = { context, intent ->
        context.stopService(intent)
    },
    private val createParams: suspend () -> ExplorerThumbnailParams = ::createDefaultThumbnailParams,
) {
    private var displaySettings: SettingsSnapshot? = initialSettings
    private var showThumbnails: Boolean = initialSettings.showThumbnails
    private var isServiceRunning = false
    private var serverAuth: String? = null
    private var serverPort = 0
    private var initJob: Job? = null
    private var initInFlight = false
    private var initGeneration = 0L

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
        initGeneration++
        initJob?.cancel()
        initJob = null
        initInFlight = false
        stopThumbnailService()
    }

    fun applySettings(snapshot: SettingsSnapshot) {
        displaySettings = snapshot
        showThumbnails = snapshot.showThumbnails
        syncDisplaySettings(snapshot)
        if (!snapshot.showThumbnails) {
            stopThumbnailService()
        } else if (paramsAvailable()) {
            maybeStartThumbnailService()
        } else {
            ensureThumbnailParams()
        }
    }

    private fun startThumbnailService() {
        val context = contextProvider() ?: return
        if (remote.isRemoteType(RemoteItem.SAFW) || isServiceRunning) return
        if (paramsAvailable()) {
            val serveIntent = Intent(context, ThumbnailsLoadingService::class.java)
            serveIntent.putExtra(ThumbnailsLoadingService.REMOTE_ARG, remote)
            serveIntent.putExtra(ThumbnailsLoadingService.HIDDEN_PATH, serverAuth)
            serveIntent.putExtra(ThumbnailsLoadingService.SERVER_PORT, serverPort)
            serveIntent.putExtra(ThumbnailsLoadingService.SERVE_ROOT_MODE, startAtRootProvider())
            startService(context, serveIntent)
            isServiceRunning = true
        } else {
            // safdav also serves files for thumbnails
            ensureThumbnailParams()
        }
    }

    private fun stopThumbnailService() {
        if (!isServiceRunning) return
        val context = contextProvider()
        if (context != null) {
            stopService(context, Intent(context, ThumbnailsLoadingService::class.java))
        }
        isServiceRunning = false
    }

    private fun syncDisplaySettings(snapshot: SettingsSnapshot) {
        onDisplaySettings(snapshot, paramsAvailable())
    }

    private fun maybeStartThumbnailService() {
        if (showThumbnails && isStartedProvider() && !isServiceRunning) {
            startThumbnailService()
        }
    }

    private fun ensureThumbnailParams() {
        if (paramsAvailable() || initInFlight || !isAddedProvider()) return
        initInFlight = true
        val generation = initGeneration
        initJob =
            launchInit {
                val params =
                    try {
                        createParams()
                    } catch (e: IllegalStateException) {
                        FLog.e(TAG, "Unable to allocate thumbnail server port", e)
                        null
                    } finally {
                        if (generation == initGeneration) {
                            initInFlight = false
                            initJob = null
                        }
                    }
                if (generation != initGeneration) return@launchInit
                if (!isAddedProvider() || params == null) return@launchInit
                serverAuth = params.auth
                serverPort = params.port
                val snapshot = displaySettings ?: return@launchInit
                syncDisplaySettings(snapshot)
                if (snapshot.showThumbnails) {
                    maybeStartThumbnailService()
                }
            }
    }

    companion object {
        private const val TAG = "FileExplorerFragment"
    }
}

private suspend fun createDefaultThumbnailParams(): ExplorerThumbnailParams =
    withContext(Dispatchers.IO) {
        ExplorerThumbnailParams.create(
            allocatePort = { port, allocateFallback ->
                FileOpenCoordinator.allocatePort(port, allocateFallback)
            },
        )
    }
