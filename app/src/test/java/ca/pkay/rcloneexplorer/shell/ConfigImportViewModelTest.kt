package ca.pkay.rcloneexplorer.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import ca.pkay.rcloneexplorer.MainDispatcherRule
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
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

class ConfigImportViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun resultIsRetainedForANewObserverUntilHandled() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var cleanupRan = false
            val viewModel = ConfigImportViewModel(mainDispatcherRule.dispatcher)
            val clearPreferences: suspend () -> Boolean = {
                cleanupRan = true
                true
            }
            val importConfig: suspend () -> ConfigBackupManager.ImportResult = {
                started.complete(Unit)
                release.await()
                ConfigBackupManager.ImportResult.Success
            }

            assertTrue(viewModel.startImport({ false }, importConfig, clearPreferences))
            assertFalse(viewModel.startImport({ false }, importConfig, clearPreferences))
            assertTrue(started.isCompleted)
            assertEquals(ConfigImportState.Running, viewModel.state.value)

            release.complete(Unit)
            val expected =
                ImportResultDecision.Succeeded(tryEnableSaf = false, clearPreferences = true)
            assertEquals(ConfigImportState.Completed(expected), viewModel.state.value)
            assertTrue(cleanupRan)

            // A destroyed Activity can cancel its observer without clearing the retained result.
            val oldObserver = launch(Dispatchers.Unconfined) { viewModel.state.collect { } }
            oldObserver.cancelAndJoin()
            assertFalse(viewModel.startImport({ false }, importConfig, clearPreferences))
            assertEquals(ConfigImportState.Completed(expected), viewModel.state.value)

            // The recreated Activity observes the same result and acknowledges it once handled.
            assertEquals(expected, (viewModel.state.first() as ConfigImportState.Completed).decision)
            viewModel.acknowledgeResult()
            assertEquals(ConfigImportState.Idle, viewModel.state.value)
            assertTrue(viewModel.startImport({ false }, importConfig, clearPreferences))
        }

    @Test
    fun clearingViewModelCancelsUncommittedImport() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val store = ViewModelStore()
            val factory =
                object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        require(modelClass.isAssignableFrom(ConfigImportViewModel::class.java))
                        return ConfigImportViewModel(mainDispatcherRule.dispatcher) as T
                    }
                }
            val viewModel = ViewModelProvider(store, factory)[ConfigImportViewModel::class.java]
            assertTrue(
                viewModel.startImport(
                    { false },
                    {
                        started.complete(Unit)
                        awaitCancellation()
                    },
                    { true },
                ),
            )
            assertTrue(started.isCompleted)

            store.clear()

            withTimeout(5_000) {
                viewModel.state.first { it == ConfigImportState.Idle }
            }
            assertEquals(ConfigImportState.Idle, viewModel.state.value)
        }

    @Test
    fun committedImportPublishesCleanupWarningEvenWhenTransactionIsCancelled() =
        runBlocking {
            val viewModel = ConfigImportViewModel(mainDispatcherRule.dispatcher)
            val started =
                viewModel.startImport(
                    safPreferenceEnabled = { true },
                    importConfig = {
                        currentCoroutineContext().cancel()
                        ConfigBackupManager.ImportResult.Success
                    },
                    clearPreferences = { false },
                )

            assertTrue(started)
            val result = withTimeout(5_000) { viewModel.state.first { it is ConfigImportState.Completed } }
            val expected =
                ImportResultDecision.Succeeded(
                    tryEnableSaf = true,
                    clearPreferences = true,
                    preferencesCleanupFailed = true,
                )
            assertEquals(ConfigImportState.Completed(expected), result)
            viewModel.acknowledgeResult()
            assertEquals(ConfigImportState.Idle, viewModel.state.value)
        }

    @Test
    fun cancelledImportWithIncompleteRollbackPublishesRollbackFailure() =
        runBlocking {
            val viewModel = ConfigImportViewModel(mainDispatcherRule.dispatcher)

            assertTrue(
                viewModel.startImport(
                    safPreferenceEnabled = { false },
                    importConfig = {
                        currentCoroutineContext().cancel()
                        ConfigBackupManager.ImportResult.Failure(
                            ConfigBackupManager.ImportFailure.UNSPECIFIED,
                            rollbackFailed = true,
                        )
                    },
                    clearPreferences = { true },
                ),
            )

            val result = withTimeout(5_000) { viewModel.state.first { it is ConfigImportState.Completed } }
            assertEquals(
                ConfigImportState.Completed(
                    ImportResultDecision.Failure(R.string.import_configuration_fail_rollback),
                ),
                result,
            )
            viewModel.acknowledgeResult()
            assertEquals(ConfigImportState.Idle, viewModel.state.value)
        }

    @Test
    fun productionImportDispatcherCompletesHandoffAndPublishesResult() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val viewModel = ConfigImportViewModel()

            assertTrue(
                viewModel.startImport(
                    safPreferenceEnabled = { false },
                    importConfig = {
                        started.complete(Unit)
                        release.await()
                        ConfigBackupManager.ImportResult.Success
                    },
                    clearPreferences = { true },
                ),
            )
            withTimeout(5_000) { started.await() }
            release.complete(Unit)
            val result = withTimeout(5_000) { viewModel.state.first { it is ConfigImportState.Completed } }
            assertEquals(
                ConfigImportState.Completed(
                    ImportResultDecision.Succeeded(tryEnableSaf = false, clearPreferences = true),
                ),
                result,
            )
        }

    @Test
    fun unexpectedFailureReportsFailureInsteadOfLeavingImportRunning() =
        runBlocking {
            val viewModel = ConfigImportViewModel(mainDispatcherRule.dispatcher)

            assertTrue(
                viewModel.startImport(
                    { false },
                    { error("unexpected import failure") },
                    { true },
                ),
            )

            assertEquals(
                ConfigImportState.Completed(
                    ImportResultDecision.Failure(R.string.copying_rclone_config_fail),
                ),
                viewModel.state.value,
            )
            viewModel.acknowledgeResult()
            assertEquals(ConfigImportState.Idle, viewModel.state.value)
        }
}
