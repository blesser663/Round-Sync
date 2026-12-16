package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Destroys [process] when the worker coroutine is cancelled so blocking stream
 * reads and waitFor calls can return and clean up.
 */
internal suspend fun <T> watchProcess(
    process: Process,
    block: suspend () -> T,
): T =
    coroutineScope {
        val watcher =
            launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } catch (_: CancellationException) {
                    // The enclosing work was cancelled or the block completed.
                } finally {
                    process.destroyQuietly()
                }
            }
        try {
            block()
        } finally {
            watcher.cancel()
        }
    }

/** Destroy failures must not skip the remaining worker or service cleanup. */
internal fun Process.destroyQuietly() {
    runCatching { destroy() }
}
