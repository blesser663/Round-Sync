package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Database.ConfigurationGenerationGate

/**
 * Recovers a crash-interrupted import and reconciles durable trigger work when
 * the reconciliation-pending marker is present. Must be called while holding
 * [ConfigurationGenerationGate]. The marker is cleared only after
 * [reconcileTriggers] completes successfully, so failures and process death
 * leave it set for a later retry; repeated calls are idempotent.
 */
internal suspend fun reconcilePendingConfigurationIfNeededLocked(
    context: Context,
    reconcileTriggers: suspend () -> Unit,
): Boolean {
    val recovered = ConfigurationGeneration.recoverPendingIfPresent(context)
    if (recovered == null && !ConfigurationGeneration.isReconciliationPending(context)) {
        return false
    }
    reconcileTriggers()
    ConfigurationGeneration.clearReconciliationPending(context)
    return true
}
