package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.config.ConfigBackupManager

internal fun MainActivity.importErrorMessage(result: ConfigBackupManager.ImportResult.Failure): String {
    if (result.rollbackFailed) {
        return getString(R.string.import_configuration_fail_rollback)
    }
    return when (result.reason) {
        ConfigBackupManager.ImportFailure.RCLONE_CONF_NOT_VALID,
        ConfigBackupManager.ImportFailure.ZIP_INVALID_CONF,
        -> {
            getString(R.string.import_configuration_fail_rclone)
        }

        ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF -> {
            getString(R.string.import_configuration_fail_zip_conf_missing)
        }

        ConfigBackupManager.ImportFailure.ZIP_NO_JSON,
        ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON,
        -> {
            getString(R.string.import_configuration_fail_zip_json_missing)
        }

        ConfigBackupManager.ImportFailure.UNSPECIFIED -> {
            getString(R.string.copying_rclone_config_fail)
        }
    }
}
