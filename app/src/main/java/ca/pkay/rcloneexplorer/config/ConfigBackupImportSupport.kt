package ca.pkay.rcloneexplorer.config

import org.json.JSONException

internal class ConfigBackupImportException(
    val reason: ConfigBackupManager.ImportFailure,
    cause: Throwable? = null,
) : Exception(cause)

internal object ConfigBackupFailureRules {
    fun reason(error: Exception): ConfigBackupManager.ImportFailure =
        when (error) {
            is JSONException, is IllegalArgumentException -> ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON
            else -> ConfigBackupManager.ImportFailure.UNSPECIFIED
        }
}
