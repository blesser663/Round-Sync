package ca.pkay.rcloneexplorer.config

import ca.pkay.rcloneexplorer.util.FLog

internal class AliasChanges {
    val created = mutableListOf<LocalAliasDescriptor>()
    val updated = mutableListOf<Pair<String, Map<String, String>>>()
    val deleted = mutableListOf<Pair<String, Map<String, String>>>()
    private var rolledBack = false

    @Suppress("TooGenericExceptionCaught")
    suspend fun rollbackOnce(operations: LocalAliasOperations) {
        if (rolledBack) return
        rolledBack = true
        for (alias in created.asReversed()) {
            val removed =
                try {
                    operations.deleteAlias(alias.id)
                } catch (e: Exception) {
                    FLog.e(TAG, "Could not remove partially created alias %s", e, alias.id)
                    false
                }
            if (!removed) {
                FLog.w(TAG, "Could not remove partially created alias %s", alias.id)
            }
        }
        for ((remoteId, config) in updated.asReversed() + deleted.asReversed()) {
            val restored =
                try {
                    operations.restoreAlias(remoteId, config)
                } catch (e: Exception) {
                    FLog.e(TAG, "Could not restore alias %s", e, remoteId)
                    false
                }
            if (!restored) {
                FLog.w(TAG, "Could not restore alias %s", remoteId)
            }
        }
    }

    private companion object {
        const val TAG = "LocalAliasManager"
    }
}
