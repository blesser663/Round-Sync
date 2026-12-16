package ca.pkay.rcloneexplorer.shell

import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigTransferCoordinatorSafEnableTest {
    @Test
    fun safEnableFailureStillReportsSuccessAfterCleanup() {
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
                    enableSaf = {
                        events += "enableSaf"
                        false
                    },
                )
            }

        assertEquals(listOf("import", "cleanup", "enableSaf"), events)
        assertEquals(
            ImportResultDecision.Succeeded(
                tryEnableSaf = true,
                clearPreferences = true,
                safEnableFailed = true,
            ),
            decision,
        )
    }

    @Test
    fun safEnableExceptionStillReportsSuccessAfterCleanup() {
        var cleanupRan = false
        val decision =
            runBlocking {
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { true },
                    importConfig = { ConfigBackupManager.ImportResult.Success },
                    clearPreferences = {
                        cleanupRan = true
                        true
                    },
                    enableSaf = { error("enable SAF failed") },
                )
            }

        assertTrue(cleanupRan)
        assertEquals(
            ImportResultDecision.Succeeded(
                tryEnableSaf = true,
                clearPreferences = true,
                safEnableFailed = true,
            ),
            decision,
        )
    }

    @Test
    fun safEnableCancellationStillReportsSuccessAfterCleanup() {
        var cleanupRan = false
        val decision =
            runBlocking {
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { true },
                    importConfig = { ConfigBackupManager.ImportResult.Success },
                    clearPreferences = {
                        cleanupRan = true
                        true
                    },
                    enableSaf = { throw CancellationException("enable SAF cancelled") },
                )
            }

        assertTrue(cleanupRan)
        assertEquals(
            ImportResultDecision.Succeeded(
                tryEnableSaf = true,
                clearPreferences = true,
                safEnableFailed = true,
            ),
            decision,
        )
    }

    @Test
    fun safEnableIsSkippedWhenPreferenceIsDisabled() {
        var enableSafCalls = 0
        val decision =
            runBlocking {
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { false },
                    importConfig = { ConfigBackupManager.ImportResult.Success },
                    clearPreferences = { true },
                    enableSaf = {
                        enableSafCalls++
                        true
                    },
                )
            }

        assertEquals(0, enableSafCalls)
        assertEquals(
            ImportResultDecision.Succeeded(tryEnableSaf = false, clearPreferences = true),
            decision,
        )
    }

    @Test
    fun safEnableIsSkippedWhenPreferenceCannotBeRead() {
        var enableSafCalls = 0
        val decision =
            runBlocking {
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { throw ClassCastException("Invalid preference type") },
                    importConfig = { ConfigBackupManager.ImportResult.Success },
                    clearPreferences = { true },
                    enableSaf = {
                        enableSafCalls++
                        true
                    },
                )
            }

        assertEquals(0, enableSafCalls)
        assertEquals(
            ImportResultDecision.Succeeded(
                tryEnableSaf = false,
                clearPreferences = true,
                safPreferenceReadFailed = true,
            ),
            decision,
        )
    }

    @Test
    fun safEnableRunsOnceWhenCommittedImportWasCancelled() =
        runBlocking {
            var enableSafCalls = 0
            var cleanupRan = false
            var published: ImportResultDecision? = null
            val job =
                launch {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = { true },
                        importConfig = {
                            currentCoroutineContext().cancel()
                            ConfigBackupManager.ImportResult.Success
                        },
                        clearPreferences = {
                            cleanupRan = true
                            true
                        },
                        publishResult = { published = it },
                        enableSaf = {
                            currentCoroutineContext().ensureActive()
                            enableSafCalls++
                            true
                        },
                    )
                }
            withTimeout(5_000) { job.join() }

            assertTrue(job.isCancelled)
            assertTrue(cleanupRan)
            assertEquals(1, enableSafCalls)
            assertEquals(
                ImportResultDecision.Succeeded(tryEnableSaf = true, clearPreferences = true),
                published,
            )
        }

    @Test
    fun safEnableReusesImportTransactionWithoutDeadlock() =
        runBlocking {
            val decision =
                withTimeout(5_000) {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = { true },
                        importConfig = { ConfigBackupManager.ImportResult.Success },
                        clearPreferences = { true },
                        enableSaf = {
                            ConfigFileCoordinator.withTransaction { true }
                        },
                    )
                }

            assertEquals(
                ImportResultDecision.Succeeded(tryEnableSaf = true, clearPreferences = true),
                decision,
            )
        }
}
