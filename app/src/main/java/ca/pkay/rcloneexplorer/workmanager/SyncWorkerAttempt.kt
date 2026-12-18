package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.CancellationException

/**
 * Runs one sync worker attempt while guaranteeing cleanup and that coroutine
 * cancellation is propagated instead of being converted into Result.failure().
 */
@Suppress("TooGenericExceptionCaught")
internal suspend fun runSyncWorkerAttempt(
    onCancellation: () -> Unit,
    onFailure: (Exception) -> Unit,
    onFinally: suspend () -> Unit,
    block: suspend () -> Unit,
) {
    try {
        block()
    } catch (e: CancellationException) {
        onCancellation()
        throw e
    } catch (e: Exception) {
        onFailure(e)
    } finally {
        onFinally()
    }
}
