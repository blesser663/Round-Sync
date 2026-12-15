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
import kotlinx.coroutines.cancelAndJoin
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
            val runner =
                ImportTransactionRunner { safPreferenceEnabled, _, clearPreferences ->
                    started.complete(Unit)
                    release.await()
                    val decision =
                        ConfigTransferCoordinator.afterImport(
                            ConfigBackupManager.ImportResult.Success,
                            safPreferenceEnabled(),
                        )
                    if (decision is ImportResultDecision.Succeeded && decision.clearPreferences) {
                        cleanupRan = clearPreferences()
                    }
                    decision
                }
            val viewModel = ConfigImportViewModel(runner)
            val clearPreferences: suspend () -> Boolean = { true }
            val importConfig: suspend () -> ConfigBackupManager.ImportResult = {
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
            val runner =
                ImportTransactionRunner { _, _, _ ->
                    started.complete(Unit)
                    awaitCancellation()
                }
            val store = ViewModelStore()
            val factory =
                object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        require(modelClass.isAssignableFrom(ConfigImportViewModel::class.java))
                        return ConfigImportViewModel(runner) as T
                    }
                }
            val viewModel = ViewModelProvider(store, factory)[ConfigImportViewModel::class.java]
            assertTrue(
                viewModel.startImport(
                    { false },
                    { ConfigBackupManager.ImportResult.Success },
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
    fun unexpectedFailureReportsFailureInsteadOfLeavingImportRunning() =
        runBlocking {
            val runner =
                ImportTransactionRunner { _, _, _ ->
                    error("unexpected import failure")
                }
            val viewModel = ConfigImportViewModel(runner)

            assertTrue(
                viewModel.startImport(
                    { false },
                    { ConfigBackupManager.ImportResult.Success },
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
