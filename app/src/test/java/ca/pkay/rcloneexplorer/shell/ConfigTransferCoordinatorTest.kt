package ca.pkay.rcloneexplorer.shell

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

class ConfigTransferCoordinatorTest {
    @Test
    fun configOperationGuardRejectsEveryInvalidActivityState() {
        assertTrue(ConfigTransferCoordinator.canRunConfigOperation(false, false, false))
        assertFalse(ConfigTransferCoordinator.canRunConfigOperation(true, false, false))
        assertFalse(ConfigTransferCoordinator.canRunConfigOperation(false, true, false))
        assertFalse(ConfigTransferCoordinator.canRunConfigOperation(false, false, true))
        assertFalse(ConfigTransferCoordinator.canRunConfigOperation(true, true, true))
    }

    @Test
    fun importStartWarnsBeforeSearchingExternalConfigWhenConfigExists() {
        var searched = false
        val decision =
            ConfigTransferCoordinator.startImport(configExists = true) {
                searched = true
                "external"
            }

        assertEquals(ImportStartDecision.WarnOverwrite, decision)
        assertFalse(searched)
    }

    @Test
    fun importStartUsesExternalConfigOrPickerWhenConfigMissing() {
        val external = ConfigTransferCoordinator.startImport(configExists = false) { "external" }
        val picker = ConfigTransferCoordinator.startImport(configExists = false) { null }

        assertEquals(ImportStartDecision.AskUseExternalConfig("external"), external)
        assertEquals(ImportStartDecision.PickImportFile, picker)
    }

    @Test
    fun overwriteConfirmationRechecksExternalConfig() {
        assertEquals(
            ImportStartDecision.AskUseExternalConfig("external"),
            ConfigTransferCoordinator.afterOverwriteConfirmed("external"),
        )
        assertEquals(
            ImportStartDecision.PickImportFile,
            ConfigTransferCoordinator.afterOverwriteConfirmed(null),
        )
    }

    @Test
    fun exportRequiresConfigAndBuildsLegacyBackupFileName() {
        val missing =
            ConfigTransferCoordinator.startExport(
                configExists = false,
                appName = "Round Sync",
                timestampMillis = 0L,
            )
        val created =
            ConfigTransferCoordinator.startExport(
                configExists = true,
                appName = "Round Sync",
                timestampMillis = 0L,
                locale = Locale.US,
                timeZone = TimeZone.getTimeZone("UTC"),
            )

        assertEquals(ExportStartDecision.NoConfigFound, missing)
        assertEquals(
            ExportStartDecision.CreateDocument("Round Sync-backup-1970-01-01_000000.zip"),
            created,
        )
    }

    @Test
    fun importFailureMappingMatchesLegacyMessages() {
        assertImportMessage(
            ConfigBackupManager.ImportFailure.UNSPECIFIED,
            R.string.copying_rclone_config_fail,
        )
        assertImportMessage(
            ConfigBackupManager.ImportFailure.RCLONE_CONF_NOT_VALID,
            R.string.import_configuration_fail_rclone,
        )
        assertImportMessage(
            ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF,
            R.string.import_configuration_fail_zip_conf_missing,
        )
        assertImportMessage(
            ConfigBackupManager.ImportFailure.ZIP_INVALID_CONF,
            R.string.import_configuration_fail_rclone,
        )
        assertImportMessage(
            ConfigBackupManager.ImportFailure.ZIP_NO_JSON,
            R.string.import_configuration_fail_zip_json_missing,
        )
        assertImportMessage(
            ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON,
            R.string.import_configuration_fail_zip_json_missing,
        )
        val rollback =
            ConfigTransferCoordinator.afterImport(
                ConfigBackupManager.ImportResult.Failure(
                    reason = ConfigBackupManager.ImportFailure.UNSPECIFIED,
                    rollbackFailed = true,
                ),
                safPreferenceEnabled = true,
            )
        assertEquals(
            ImportResultDecision.Failure(R.string.import_configuration_fail_rollback),
            rollback,
        )
    }

    @Test
    fun successfulImportPreservesSafPreferenceAndClearsLegacyPreferences() {
        val safOn =
            ConfigTransferCoordinator.afterImport(
                ConfigBackupManager.ImportResult.Success,
                safPreferenceEnabled = true,
            )
        val safOff =
            ConfigTransferCoordinator.afterImport(
                ConfigBackupManager.ImportResult.Success,
                safPreferenceEnabled = false,
            )

        assertEquals(ImportResultDecision.Succeeded(tryEnableSaf = true, clearPreferences = true), safOn)
        assertEquals(ImportResultDecision.Succeeded(tryEnableSaf = false, clearPreferences = true), safOff)
    }

    @Test
    fun encryptedImportRequiresPasswordAndLeavesShortcutsAndRemotesUntouched() {
        val plan = ConfigTransferCoordinator.afterImportConfigEncryptionChecked(configEncrypted = true)

        assertFalse(plan.removeAllShortcuts)
        assertTrue(plan.requireConfigPassword)
        assertTrue(plan.cancelRemoteRefresh)
        assertTrue(plan.renderEmptyPinnedRemotes)
        assertFalse(plan.refreshPinnedRemotesWithShortcuts)
        assertFalse(plan.showRemotes)
    }

    @Test
    fun unencryptedImportRefreshesShortcutsAndRemotes() {
        val plan = ConfigTransferCoordinator.afterImportConfigEncryptionChecked(configEncrypted = false)

        assertTrue(plan.removeAllShortcuts)
        assertFalse(plan.requireConfigPassword)
        assertFalse(plan.cancelRemoteRefresh)
        assertFalse(plan.renderEmptyPinnedRemotes)
        assertTrue(plan.refreshPinnedRemotesWithShortcuts)
        assertTrue(plan.showRemotes)
    }

    private fun assertImportMessage(
        reason: ConfigBackupManager.ImportFailure,
        expected: Int,
    ) {
        val decision =
            ConfigTransferCoordinator.afterImport(
                ConfigBackupManager.ImportResult.Failure(reason),
                safPreferenceEnabled = false,
            )
        assertEquals(ImportResultDecision.Failure(expected), decision)
    }
}
