@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Fragments

import android.content.Context
import android.net.Uri
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ExternalConfigImportRunner(
    private val searchExternalConfig: suspend (Context) -> Uri?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private var job: Job? = null

    @Suppress("TooGenericExceptionCaught")
    fun run(
        scope: CoroutineScope,
        appContext: Context,
        isHostReady: () -> Boolean,
        onResult: (Uri?) -> Unit,
    ) {
        if (job?.isActive == true) return
        job =
            scope.launch {
                val externalConfig =
                    try {
                        withContext(ioDispatcher) {
                            searchExternalConfig(appContext)
                        }
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Exception) {
                        FLog.e(TAG, "Unable to search for external rclone config", error)
                        null
                    }
                if (!isHostReady()) return@launch
                onResult(externalConfig)
            }
    }

    companion object {
        private const val TAG = "ExternalConfigImportRunner"
    }
}
