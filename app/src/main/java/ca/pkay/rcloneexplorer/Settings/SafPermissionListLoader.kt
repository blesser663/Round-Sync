@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Settings

import android.net.Uri
import ca.pkay.rcloneexplorer.ui.SafPermissionItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SafPermissionListLoader(
    private val readUris: () -> List<Uri>,
    private val labelFor: suspend (Uri) -> String,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private var refreshJob: Job? = null
    private var generation = 0L

    fun refresh(
        scope: CoroutineScope,
        isHostReady: () -> Boolean,
        onLoaded: (List<SafPermissionItem>) -> Unit,
    ) {
        val requestGeneration = ++generation
        refreshJob?.cancel()
        refreshJob =
            scope.launch {
                val items =
                    withContext(ioDispatcher) {
                        readUris().map { uri ->
                            SafPermissionItem(
                                uri = uri,
                                label = labelFor(uri),
                            )
                        }
                    }
                if (requestGeneration != generation || !isHostReady()) return@launch
                onLoaded(items)
            }
    }
}
