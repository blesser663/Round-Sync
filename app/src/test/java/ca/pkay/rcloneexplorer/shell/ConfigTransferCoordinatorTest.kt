package ca.pkay.rcloneexplorer.shell

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
    fun cleanupRunsAfterSuccessfulImport() {
        val events = mutableListOf<String>()
        val decision =
            runBlocking {
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { true },
                    importConfig = {
                        events += "import"
                        ConfigBackupManager.ImportResult.Success
                    },
                    clearPreferences = {
                        events += "cleanup"
                        true
                    },
                )
            }

        assertEquals(listOf("import", "cleanup"), events)
        assertEquals(
            ImportResultDecision.Succeeded(tryEnableSaf = true, clearPreferences = true),
            decision,
        )
    }

    @Test
    fun safPreferenceIsReadAfterImportCompletes() {
        var safEnabled = false
        val decision =
            runBlocking {
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { safEnabled },
                    importConfig = {
                        safEnabled = true
                        ConfigBackupManager.ImportResult.Success
                    },
                    clearPreferences = { true },
                )
            }

        assertEquals(
            ImportResultDecision.Succeeded(tryEnableSaf = true, clearPreferences = true),
            decision,
        )
    }

    @Test
    fun failedImportDoesNotRunCleanup() {
        var cleanupCalled = false
        val decision =
            runBlocking {
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { true },
                    importConfig = {
                        ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED)
                    },
                    clearPreferences = {
                        cleanupCalled = true
                        true
                    },
                )
            }

        assertFalse(cleanupCalled)
        assertEquals(
            ImportResultDecision.Failure(R.string.copying_rclone_config_fail),
            decision,
        )
    }

    @Test
    fun importAndCleanupReuseNestedCoordinatorTransactionWithoutDeadlock() =
        runBlocking {
            val decision =
                withTimeout(5_000) {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = { false },
                        importConfig = {
                            ConfigFileCoordinator.withTransaction {
                                withContext(Dispatchers.IO) {
                                    ConfigBackupManager.ImportResult.Success
                                }
                            }
                        },
                        clearPreferences = { true },
                    )
                }

            assertEquals(
                ImportResultDecision.Succeeded(tryEnableSaf = false, clearPreferences = true),
                decision,
            )
        }

    @Test
    fun cleanupCommitFailureMarksImportAsSucceededWithCleanupFailure() {
        val decision =
            runBlocking {
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { true },
                    importConfig = { ConfigBackupManager.ImportResult.Success },
                    clearPreferences = { false },
                )
            }

        assertEquals(
            ImportResultDecision.Succeeded(
                tryEnableSaf = true,
                clearPreferences = true,
                preferencesCleanupFailed = true,
            ),
            decision,
        )
    }

    @Test
    fun concurrentWriterWaitsUntilImportAndCleanupTransactionFinishes() =
        runBlocking {
            val importFinished = CompletableDeferred<Unit>()
            val cleanupEntered = CompletableDeferred<Unit>()
            val releaseCleanup = CompletableDeferred<Unit>()
            val importJob =
                async(Dispatchers.Default) {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = { false },
                        importConfig = {
                            ConfigFileCoordinator.withTransaction {
                                importFinished.complete(Unit)
                                ConfigBackupManager.ImportResult.Success
                            }
                        },
                        clearPreferences = {
                            cleanupEntered.complete(Unit)
                            releaseCleanup.await()
                            true
                        },
                    )
                }
            withTimeout(5_000) { importFinished.await() }
            withTimeout(5_000) { cleanupEntered.await() }
            val writerWaiting = CompletableDeferred<Unit>()
            val writerEntered = CompletableDeferred<Unit>()
            val writerJob =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction(
                        onWait = { writerWaiting.complete(Unit) },
                    ) {
                        writerEntered.complete(Unit)
                    }
                }
            withTimeout(5_000) { writerWaiting.await() }
            assertFalse(
                "A configuration writer must not run between import and cleanup",
                writerEntered.isCompleted,
            )
            releaseCleanup.complete(Unit)
            assertEquals(
                ImportResultDecision.Succeeded(tryEnableSaf = false, clearPreferences = true),
                withTimeout(5_000) { importJob.await() },
            )
            withTimeout(5_000) { writerEntered.await() }
            writerJob.join()
        }

    @Test
    fun unreadableSafFlagStillCleansUpAndPublishesCommittedImport() =
        runBlocking {
            var cleaned = false
            var published: ImportResultDecision? = null
            val result =
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { throw ClassCastException("Invalid preference type") },
                    importConfig = { ConfigBackupManager.ImportResult.Success },
                    clearPreferences = {
                        cleaned = true
                        true
                    },
                    publishResult = { published = it },
                )

            assertTrue(cleaned)
            assertEquals(
                ImportResultDecision.Succeeded(
                    tryEnableSaf = false,
                    clearPreferences = true,
                    safPreferenceReadFailed = true,
                ),
                published,
            )
            assertEquals(published, result)
        }

    @Test
    fun cancelledCommittedImportWithPreferenceWarningsStillPublishesSuccess() =
        runBlocking {
            var published: ImportResultDecision? = null
            val job =
                launch {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = { throw ClassCastException("Invalid preference type") },
                        importConfig = {
                            currentCoroutineContext().cancel()
                            ConfigBackupManager.ImportResult.Success
                        },
                        clearPreferences = { false },
                        publishResult = { published = it },
                    )
                }
            withTimeout(5_000) { job.join() }

            assertTrue(job.isCancelled)
            val expected =
                ImportResultDecision.Succeeded(
                    tryEnableSaf = false,
                    clearPreferences = true,
                    preferencesCleanupFailed = true,
                    safPreferenceReadFailed = true,
                )
            assertEquals(expected, published)
        }

    @Test
    fun cleanupExceptionMarksImportAsSucceededWithCleanupFailure() =
        runBlocking {
            val decision =
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { true },
                    importConfig = { ConfigBackupManager.ImportResult.Success },
                    clearPreferences = { error("cleanup failed") },
                )

            assertEquals(
                ImportResultDecision.Succeeded(
                    tryEnableSaf = true,
                    clearPreferences = true,
                    preferencesCleanupFailed = true,
                ),
                decision,
            )
        }

    @Test
    fun cancellationBeforeImportCommitSkipsCleanupAndReleasesTransaction() =
        runBlocking {
            val importStarted = CompletableDeferred<Unit>()
            var cleanupRan = false
            val importJob =
                launch {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = { false },
                        importConfig = {
                            importStarted.complete(Unit)
                            awaitCancellation()
                        },
                        clearPreferences = {
                            cleanupRan = true
                            true
                        },
                    )
                }
            withTimeout(5_000) { importStarted.await() }
            importJob.cancel()
            withTimeout(5_000) { importJob.join() }

            assertTrue(importJob.isCancelled)
            assertFalse(cleanupRan)
            var transactionAvailable = false
            withTimeout(5_000) {
                ConfigFileCoordinator.withTransaction {
                    transactionAvailable = true
                }
            }
            assertTrue(transactionAvailable)
        }

    @Test
    fun cancellationAfterCommittedImportStillRunsCleanup() =
        runBlocking {
            var cleanupRan = false
            val importJob =
                launch {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = { false },
                        importConfig = {
                            currentCoroutineContext().cancel()
                            ConfigBackupManager.ImportResult.Success
                        },
                        clearPreferences = {
                            cleanupRan = true
                            true
                        },
                    )
                }
            withTimeout(5_000) { importJob.join() }

            assertTrue(importJob.isCancelled)
            assertTrue(cleanupRan)
            var transactionAvailable = false
            withTimeout(5_000) {
                ConfigFileCoordinator.withTransaction {
                    transactionAvailable = true
                }
            }
            assertTrue(transactionAvailable)
        }

    @Test
    fun cleanupCancellationMarksImportAsSucceededWithCleanupFailure() =
        runBlocking {
            val decision =
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { true },
                    importConfig = { ConfigBackupManager.ImportResult.Success },
                    clearPreferences = {
                        throw CancellationException("cleanup cancelled")
                    },
                )

            assertEquals(
                ImportResultDecision.Succeeded(
                    tryEnableSaf = true,
                    clearPreferences = true,
                    preferencesCleanupFailed = true,
                ),
                decision,
            )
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
