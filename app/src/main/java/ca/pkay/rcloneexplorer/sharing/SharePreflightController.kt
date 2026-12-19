package ca.pkay.rcloneexplorer.sharing

import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.rclone.RemoteCatalogResult
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface SharePreflightResult {
    data object Ready : SharePreflightResult

    data object NotConfigured : SharePreflightResult

    data object Failure : SharePreflightResult
}

internal object SharePreflightCheck {
    suspend fun load(rclone: Rclone): SharePreflightResult =
        withContext(Dispatchers.IO) {
            if (!rclone.isConfigFileCreated()) {
                return@withContext SharePreflightResult.NotConfigured
            }
            if (rclone.isConfigEncryptedCancellable()) {
                return@withContext SharePreflightResult.NotConfigured
            }
            when (val catalog = rclone.loadRemotesCancellable()) {
                is RemoteCatalogResult.Success -> {
                    if (catalog.remotes.isEmpty()) {
                        SharePreflightResult.NotConfigured
                    } else {
                        SharePreflightResult.Ready
                    }
                }

                is RemoteCatalogResult.Failure -> {
                    FLog.w(TAG, "Share preflight could not load remotes: ${catalog.reason}")
                    SharePreflightResult.Failure
                }
            }
        }

    private const val TAG = "SharingActivity"
}

internal data class SharePreflightOperations(
    val load: suspend () -> SharePreflightResult,
    val isHostDead: () -> Boolean,
    val canDeliver: () -> Boolean,
    val onLoadingChanged: (Boolean) -> Unit,
    val onReady: () -> Unit,
    val onNotConfigured: () -> Unit,
    val onFailure: () -> Unit,
    val onLoadError: (Exception) -> Unit = {
        FLog.e(TAG, "Unable to check share configuration", it)
    },
)

/** Guards preflight loading by generation and defers results until the host can deliver them. */
internal class SharePreflightController(
    private val scope: CoroutineScope,
    private val operations: SharePreflightOperations,
) {
    private var preflightJob: Job? = null
    private var preflightGeneration = 0L
    private var pendingResult: SharePreflightResult? = null

    var isReady: Boolean = false
        private set

    fun start() {
        preflightJob?.cancel()
        isReady = false
        pendingResult = null
        val generation = ++preflightGeneration
        operations.onLoadingChanged(true)
        preflightJob =
            scope.launch {
                val result = loadSafely()
                if (generation != preflightGeneration || operations.isHostDead()) return@launch
                preflightJob = null
                pendingResult = result
                deliverPendingResult()
            }
    }

    fun restoreReady() {
        isReady = true
        operations.onLoadingChanged(false)
        operations.onReady()
    }

    fun deliverPendingResult() {
        val result = pendingResult ?: return
        if (!operations.canDeliver()) return
        pendingResult = null
        operations.onLoadingChanged(false)
        applyResult(result)
    }

    fun onDestroy() {
        preflightJob?.cancel()
        preflightJob = null
        preflightGeneration += 1
        pendingResult = null
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun loadSafely(): SharePreflightResult =
        try {
            operations.load()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            operations.onLoadError(e)
            SharePreflightResult.Failure
        }

    private fun applyResult(result: SharePreflightResult) {
        when (result) {
            SharePreflightResult.Ready -> {
                isReady = true
                operations.onReady()
            }

            SharePreflightResult.NotConfigured -> {
                isReady = false
                operations.onNotConfigured()
            }

            SharePreflightResult.Failure -> {
                isReady = false
                operations.onFailure()
            }
        }
    }

    companion object {
        private const val TAG = "SharingActivity"
    }
}
