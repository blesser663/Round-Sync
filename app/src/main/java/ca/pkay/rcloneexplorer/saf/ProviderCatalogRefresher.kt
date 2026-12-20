package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Owns remote catalog reload synchronization, directory cache invalidation on generation
 * changes and background refresh notifications.
 */
internal class ProviderCatalogRefresher(
    private val remoteCatalog: ProviderRemoteCatalog,
    private val scope: CoroutineScope,
    private val clearDirectoryCache: () -> Unit,
    private val notifyUri: (Uri) -> Unit,
    private val onError: (Throwable) -> Unit,
) {
    @Synchronized
    fun reload(): Boolean {
        val generation = remoteCatalog.generation
        val changed = remoteCatalog.reloadIfRequired()
        val invalidated = remoteCatalog.generation != generation
        if (invalidated) {
            clearDirectoryCache()
        }
        return changed || invalidated
    }

    fun reloadOnBackground() {
        background { reload() }
    }

    fun refreshAsync(
        notificationUri: Uri?,
        onReloaded: (() -> Unit)? = null,
    ) {
        val wasInitialized = remoteCatalog.isInitialized
        background {
            val changed = reload()
            if (!wasInitialized || changed) {
                onReloaded?.invoke()
                notificationUri?.let { notifyUri(it) }
            }
        }
    }

    /**
     * Starts a root refresh and returns whether the catalog was initialized before it.
     */
    fun refreshRoots(notificationUri: Uri): Boolean {
        val wasInitialized = remoteCatalog.isInitialized
        background {
            val changed = reload()
            if (!wasInitialized || changed) {
                FLog.v(TAG, "queryRoots: notify remote data change")
                notifyUri(notificationUri)
            } else {
                FLog.v(TAG, "queryRoots: no remote data change")
            }
        }
        return wasInitialized
    }

    @Suppress("TooGenericExceptionCaught")
    private fun background(action: () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e)
            }
        }
    }

    companion object {
        private const val TAG = "VirtualContentProvider"
    }
}
