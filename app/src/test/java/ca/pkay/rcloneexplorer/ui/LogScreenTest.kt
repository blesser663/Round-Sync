package ca.pkay.rcloneexplorer.ui

import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.MainDispatcherRule
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.SyncLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LogScreenTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun mapsStoredLogEntryToImmutableRow() {
        val entry =
            JSONObject()
                .put(SyncLog.TITLE, "Sync finished")
                .put(SyncLog.CONTENT, "Details")
                .put(SyncLog.TIMESTAMP, 1234L)
                .put(SyncLog.TYPE, SyncLog.TYPE_ERROR)
        assertEquals(
            LogEntryUi(
                title = "Sync finished",
                details = "Details",
                timestamp = 1234L,
                type = SyncLog.TYPE_ERROR,
            ),
            logEntryUi(entry),
        )
    }

    @Test
    fun missingLogFieldsUseLegacyDefaults() {
        val row = logEntryUi(JSONObject())
        assertEquals("", row.title)
        assertEquals("", row.details)
        assertEquals(-1L, row.timestamp)
        assertEquals(-1, row.type)
    }

    @Test
    fun logIconsMatchLegacyTypes() {
        assertEquals(R.drawable.ic_twotone_error_24, logIconRes(SyncLog.TYPE_ERROR))
        assertEquals(R.drawable.ic_twotone_info_24, logIconRes(SyncLog.TYPE_INFO))
        assertEquals(0, logIconRes(-1))
    }

    @Test
    fun missingTimestampHasNoDateOrDetailedToast() {
        assertEquals("", logDateLabel(-1L) { _ -> "should not be used" })
        assertEquals("5 minutes ago", logDateLabel(1000L) { "5 minutes ago" })
        assertNull(formatLogTimestamp(-1L))
        assertNotNull(formatLogTimestamp(0L))
    }

    @Test
    fun titleRevealActionShowsFullTruncatedTitle() {
        val longTitle =
            "A very long log title that is truncated in the row but must be shown in full when revealed"
        var revealed: String? = null
        logTitleRevealAction(longTitle) { revealed = it }.invoke()
        assertEquals(longTitle, revealed)
    }

    @Test
    fun titleRevealActionIgnoresBlankTitle() {
        var revealed: String? = null
        logTitleRevealAction("   ") { revealed = it }.invoke()
        assertNull(revealed)
    }

    @Test
    fun uiStateDerivesLoadingEmptyAndErrorStates() {
        val initial = LogViewModel.UiState()
        assertTrue(initial.loading)
        assertTrue(initial.showLoading)
        assertFalse(initial.showEmpty)
        assertFalse(initial.showError)

        val empty = LogViewModel.UiState(loading = false)
        assertFalse(empty.showLoading)
        assertTrue(empty.showEmpty)
        assertFalse(empty.showError)

        val failed = LogViewModel.UiState(loading = false, loadFailed = true)
        assertFalse(failed.showLoading)
        assertFalse(failed.showEmpty)
        assertTrue(failed.showError)

        val stale =
            LogViewModel.UiState(
                entries = listOf(LogEntryUi("saved", "details", 1L, SyncLog.TYPE_INFO)),
                loading = false,
                loadFailed = true,
            )
        assertFalse(stale.showLoading)
        assertFalse(stale.showEmpty)
        assertFalse(stale.showError)
        assertTrue(stale.loadFailed)
    }

    @Test
    fun initialLoadFailurePublishesErrorState() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel =
                LogViewModel(
                    loadEntries = { error("unable to read log") },
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )

            viewModel.refresh()
            assertTrue(viewModel.state.value.showLoading)

            advanceUntilIdle()
            val state = viewModel.state.value
            assertFalse(state.loading)
            assertTrue(state.loadFailed)
            assertTrue(state.showError)
            assertTrue(state.entries.isEmpty())
        }

    @Test
    fun retryAfterFailureClearsErrorAndPublishesEntries() =
        runTest(mainDispatcherRule.dispatcher) {
            val entries = listOf(LogEntryUi("recovered", "details", 1L, SyncLog.TYPE_INFO))
            var calls = 0
            val viewModel =
                LogViewModel(
                    loadEntries = {
                        calls++
                        if (calls == 1) error("unable to read log") else entries
                    },
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )

            viewModel.refresh()
            advanceUntilIdle()
            assertTrue(viewModel.state.value.loadFailed)

            viewModel.refresh()
            assertTrue(viewModel.state.value.loading)
            assertFalse(viewModel.state.value.loadFailed)

            advanceUntilIdle()
            assertEquals(entries, viewModel.state.value.entries)
            assertFalse(viewModel.state.value.loading)
            assertFalse(viewModel.state.value.loadFailed)
        }

    @Test
    fun refreshKeepsPreviousEntriesVisibleWhileReloading() =
        runTest(mainDispatcherRule.dispatcher) {
            val initial = listOf(LogEntryUi("saved", "details", 1L, SyncLog.TYPE_INFO))
            val updated = listOf(LogEntryUi("updated", "details", 2L, SyncLog.TYPE_INFO))
            val release = CompletableDeferred<List<LogEntryUi>>()
            var calls = 0
            val viewModel =
                LogViewModel(
                    loadEntries = {
                        calls++
                        if (calls == 1) initial else release.await()
                    },
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )

            viewModel.refresh()
            advanceUntilIdle()
            assertEquals(initial, viewModel.state.value.entries)

            viewModel.refresh()
            advanceUntilIdle()
            val loading = viewModel.state.value
            assertTrue(loading.loading)
            assertFalse(loading.showLoading)
            assertEquals(initial, loading.entries)

            release.complete(updated)
            advanceUntilIdle()
            assertEquals(updated, viewModel.state.value.entries)
            assertFalse(viewModel.state.value.loading)
        }

    @Test
    fun viewModelRefreshPublishesEntriesAndEmptyState() =
        runTest(mainDispatcherRule.dispatcher) {
            val entries =
                listOf(
                    LogEntryUi("newest", "first", 2L, SyncLog.TYPE_ERROR),
                    LogEntryUi("older", "second", 1L, SyncLog.TYPE_INFO),
                )
            val viewModel =
                LogViewModel(
                    loadEntries = { entries },
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )
            assertEquals(emptyList<LogEntryUi>(), viewModel.state.value.entries)
            viewModel.refresh()
            assertEquals(emptyList<LogEntryUi>(), viewModel.state.value.entries)
            advanceUntilIdle()
            assertEquals(entries, viewModel.state.value.entries)
            val emptyViewModel =
                LogViewModel(
                    loadEntries = { emptyList() },
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )
            emptyViewModel.refresh()
            advanceUntilIdle()
            assertTrue(
                emptyViewModel.state.value.entries
                    .isEmpty(),
            )
        }

    @Test
    fun refreshDoesNotRunLoaderSynchronouslyOnCallerThread() =
        runTest(mainDispatcherRule.dispatcher) {
            var loads = 0
            val viewModel =
                LogViewModel(
                    loadEntries = {
                        loads++
                        listOf(LogEntryUi("row", "details", 1L, SyncLog.TYPE_INFO))
                    },
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )

            viewModel.refresh()

            assertEquals(0, loads)
            assertTrue(
                viewModel.state.value.entries
                    .isEmpty(),
            )
            advanceUntilIdle()
            assertEquals(1, loads)
            assertEquals(1, viewModel.state.value.entries.size)
        }

    @Test
    fun newerRefreshSupersedesStaleInFlightLoad() =
        runTest(mainDispatcherRule.dispatcher) {
            val staleResult = CompletableDeferred<List<LogEntryUi>>()
            var calls = 0
            val newer = listOf(LogEntryUi("newer", "details", 2L, SyncLog.TYPE_INFO))
            val viewModel =
                LogViewModel(
                    loadEntries = {
                        calls++
                        if (calls == 1) staleResult.await() else newer
                    },
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )

            viewModel.refresh()
            advanceUntilIdle()
            assertEquals(1, calls)

            viewModel.refresh()
            advanceUntilIdle()
            assertEquals(newer, viewModel.state.value.entries)

            staleResult.complete(
                listOf(LogEntryUi("stale", "details", 1L, SyncLog.TYPE_ERROR)),
            )
            advanceUntilIdle()

            assertEquals(newer, viewModel.state.value.entries)
        }

    @Test
    fun loaderFailureIsContainedAndKeepsPreviousEntries() =
        runTest(mainDispatcherRule.dispatcher) {
            val initial = listOf(LogEntryUi("saved", "details", 1L, SyncLog.TYPE_INFO))
            var calls = 0
            val viewModel =
                LogViewModel(
                    loadEntries = {
                        calls++
                        if (calls == 1) initial else error("unable to read log")
                    },
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )

            viewModel.refresh()
            advanceUntilIdle()
            assertEquals(initial, viewModel.state.value.entries)

            viewModel.refresh()
            advanceUntilIdle()

            assertEquals(2, calls)
            assertEquals(initial, viewModel.state.value.entries)
        }

    @Test
    fun cancellingViewModelCancelsInFlightLoadWithoutPublishing() =
        runTest(mainDispatcherRule.dispatcher) {
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val release = CompletableDeferred<List<LogEntryUi>>()
            val viewModel =
                LogViewModel(
                    loadEntries = {
                        started.complete(Unit)
                        try {
                            release.await()
                        } catch (cancellation: CancellationException) {
                            cancelled.complete(Unit)
                            throw cancellation
                        }
                    },
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )

            viewModel.refresh()
            advanceUntilIdle()
            assertTrue(started.isCompleted)

            viewModel.viewModelScope.cancel()
            advanceUntilIdle()

            assertTrue(cancelled.isCompleted)
            assertTrue(
                viewModel.state.value.entries
                    .isEmpty(),
            )
        }
}
