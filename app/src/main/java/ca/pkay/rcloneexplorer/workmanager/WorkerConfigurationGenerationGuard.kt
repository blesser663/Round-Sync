package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import androidx.work.Data
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * Shared configuration-generation guard for workers that run rclone.
 *
 * Must be called while holding [ca.pkay.rcloneexplorer.Database.ConfigurationGenerationGate].
 * A crash-interrupted import is recovered and pending trigger reconciliation is
 * completed before the queued request generation is compared. Failures keep the
 * durable marker for retry and fail the request closed.
 */
internal object WorkerConfigurationGenerationGuard {
    const val GENERATION_KEY = ConfigurationGeneration.REQUEST_KEY

    @Suppress("TooGenericExceptionCaught")
    suspend fun isRequestGenerationCurrentLocked(
        context: Context,
        inputData: Data,
        reconciler: suspend () -> Unit,
        logTag: String,
        logPrefix: String = "",
    ): Boolean {
        val reconciled =
            try {
                reconcilePendingConfigurationIfNeededLocked(context, reconciler)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                FLog.e(logTag, "${logPrefix}Unable to recover pending configuration generation", e)
                false
            } catch (e: Exception) {
                FLog.e(logTag, "${logPrefix}Unable to reconcile pending configuration work", e)
                false
            }
        return reconciled &&
            ConfigurationGeneration.isCurrent(
                context,
                inputData.getLong(GENERATION_KEY, 0L),
            )
    }
}
