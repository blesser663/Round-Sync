package ca.pkay.rcloneexplorer.shell

import ca.pkay.rcloneexplorer.MainDispatcherRule
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ConfigImportPostCommitTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun committedImportWithCleanupFailureSurvivesCancellationAndObserverChange() =
        runBlocking {
            val viewModel = ConfigImportViewModel(mainDispatcherRule.dispatcher)
            assertTrue(
                viewModel.startImport(
                    safPreferenceEnabled = { true },
                    importConfig = {
                        currentCoroutineContext().cancel()
                        ConfigBackupManager.ImportResult.Success
                    },
                    clearPreferences = { error("cleanup failed") },
                ),
            )
            val expected =
                ConfigImportState.Completed(
                    ImportResultDecision.Succeeded(
                        tryEnableSaf = true,
                        clearPreferences = true,
                        preferencesCleanupFailed = true,
                    ),
                )
            val observed = withTimeout(5_000) { viewModel.state.first { it is ConfigImportState.Completed } }
            assertEquals(expected, observed)

            // An Activity observer can disappear and be recreated without losing the committed result.
            val oldObserver = launch(Dispatchers.Unconfined) { viewModel.state.collect { } }
            oldObserver.cancelAndJoin()
            assertFalse(
                viewModel.startImport(
                    safPreferenceEnabled = { true },
                    importConfig = { ConfigBackupManager.ImportResult.Success },
                    clearPreferences = { true },
                ),
            )
            assertEquals(expected, viewModel.state.value)
            viewModel.acknowledgeResult()
            assertEquals(ConfigImportState.Idle, viewModel.state.value)
        }

    @Test
    fun committedImportRetainsSafEnableFailureAcrossCancellationAndObserverLoss() =
        runBlocking {
            val viewModel = ConfigImportViewModel(mainDispatcherRule.dispatcher)
            var enableSafCalls = 0
            var cleanupRan = false
            assertTrue(
                viewModel.startImport(
                    safPreferenceEnabled = { true },
                    importConfig = {
                        currentCoroutineContext().cancel()
                        ConfigBackupManager.ImportResult.Success
                    },
                    clearPreferences = {
                        cleanupRan = true
                        true
                    },
                    enableSaf = {
                        enableSafCalls++
                        error("enable SAF failed")
                    },
                ),
            )
            val expected =
                ConfigImportState.Completed(
                    ImportResultDecision.Succeeded(
                        tryEnableSaf = true,
                        clearPreferences = true,
                        safEnableFailed = true,
                    ),
                )
            val observed = withTimeout(5_000) { viewModel.state.first { it is ConfigImportState.Completed } }
            assertEquals(expected, observed)
            assertTrue(cleanupRan)
            assertEquals(1, enableSafCalls)

            val oldObserver = launch(Dispatchers.Unconfined) { viewModel.state.collect { } }
            oldObserver.cancelAndJoin()
            assertFalse(
                viewModel.startImport(
                    safPreferenceEnabled = { true },
                    importConfig = { ConfigBackupManager.ImportResult.Success },
                    clearPreferences = { true },
                    enableSaf = {
                        enableSafCalls++
                        true
                    },
                ),
            )
            assertEquals(expected, viewModel.state.value)
            assertEquals(1, enableSafCalls)
            viewModel.acknowledgeResult()
            assertEquals(ConfigImportState.Idle, viewModel.state.value)
        }
}
