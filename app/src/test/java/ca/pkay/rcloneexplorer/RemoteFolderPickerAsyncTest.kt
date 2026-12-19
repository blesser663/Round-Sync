package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEffect
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerRestoredState
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerStartState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

private class PickerGatedDispatcher(
    scheduler: TestCoroutineScheduler,
) : CoroutineDispatcher() {
    private val delegate = StandardTestDispatcher(scheduler)
    private val queued = ArrayDeque<Pair<CoroutineContext, Runnable>>()
    var gated: Boolean = false

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        if (gated) {
            queued.addLast(context to block)
        } else {
            delegate.dispatch(context, block)
        }
    }

    fun releaseOne() {
        val next = queued.removeFirstOrNull() ?: return
        delegate.dispatch(next.first, next.second)
    }

    fun releaseAll() {
        gated = false
        while (queued.isNotEmpty()) {
            val next = queued.removeFirst()
            delegate.dispatch(next.first, next.second)
        }
    }
}

private class RecordingDispatcher(
    private val delegate: CoroutineDispatcher,
) : CoroutineDispatcher() {
    val threads = CopyOnWriteArrayList<String>()

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        delegate.dispatch(context) {
            threads += Thread.currentThread().name
            block.run()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class RemoteFolderPickerAsyncTest {
    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        path: String,
        size: Long = 10,
    ) = FileItem(
        remote,
        path,
        name,
        size,
        "2026-06-01T00:00:00Z",
        "text/plain",
        false,
        false,
    )

    private fun restoredStart(
        items: List<FileItem>,
        sortOrder: Int = SortOrder.ALPHA_ASCENDING,
    ) = RemoteFolderPickerStartState(
        remoteName = remote.name,
        remoteDisplayName = "My Drive",
        initialPath = "//drive",
        sortOrder = sortOrder,
        restored =
            RemoteFolderPickerRestoredState(
                path = "//drive",
                items = items,
                searchMode = false,
            ),
        loadDirectory = false,
    )

    private fun awaitCondition(
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            if (System.nanoTime() >= deadline) {
                error("Timed out waiting for condition")
            }
            Thread.sleep(5)
        }
    }

    @Test
    fun staleSearchResultIsDroppedWhenQueryChanges() =
        runTest {
            val folder = file("folder", "folder")
            val photo = file("photo.txt", "photo.txt")
            val doc = file("doc.txt", "doc.txt")
            val gated = PickerGatedDispatcher(testScheduler)
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = gated,
                    searchDebounceMillis = 0L,
                    scope = this,
                )
            viewModel.initialize(restoredStart(listOf(folder, photo, doc)))
            viewModel.toggleSearch()
            gated.gated = true
            viewModel.searchDirContent("doc")
            testScheduler.runCurrent()
            viewModel.searchDirContent("ph")
            testScheduler.runCurrent()

            gated.releaseOne()
            testScheduler.runCurrent()
            val stale = viewModel.state.value
            assertEquals("ph", stale.searchString)
            assertEquals(
                listOf("folder", "photo.txt", "doc.txt"),
                stale.items.map { it.name },
            )

            gated.releaseAll()
            testScheduler.advanceUntilIdle()
            assertEquals(
                listOf("photo.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )
        }

    @Test
    fun searchDebounceCoalescesRapidQueries() =
        runTest {
            val photo = file("photo.txt", "photo.txt")
            val doc = file("doc.txt", "doc.txt")
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = StandardTestDispatcher(testScheduler),
                    searchDebounceMillis = RemoteFolderPickerViewModel.DEFAULT_SEARCH_DEBOUNCE_MILLIS,
                    scope = this,
                )
            viewModel.initialize(restoredStart(listOf(photo, doc)))
            viewModel.toggleSearch()
            viewModel.searchDirContent("doc")
            testScheduler.advanceTimeBy(100)
            testScheduler.runCurrent()
            assertEquals(2, viewModel.state.value.items.size)

            viewModel.searchDirContent("ph")
            testScheduler.advanceTimeBy(RemoteFolderPickerViewModel.DEFAULT_SEARCH_DEBOUNCE_MILLIS - 1)
            testScheduler.runCurrent()
            assertEquals("ph", viewModel.state.value.searchString)
            assertEquals(
                listOf("photo.txt", "doc.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )

            testScheduler.advanceTimeBy(1)
            testScheduler.advanceUntilIdle()
            assertEquals(
                listOf("photo.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )
        }

    @Test
    fun staleSortResultIsDroppedWhenNewSortStarts() =
        runTest {
            val alpha = file("alpha", "alpha")
            val beta = file("beta", "beta")
            val gated = PickerGatedDispatcher(testScheduler)
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = gated,
                    searchDebounceMillis = 0L,
                    scope = this,
                )
            viewModel.initialize(restoredStart(listOf(alpha, beta), sortOrder = 0))
            gated.gated = true
            viewModel.sortBySelection(R.id.radio_sort_name, R.id.radio_sort_ascending)
            testScheduler.runCurrent()
            viewModel.sortBySelection(R.id.radio_sort_name, R.id.radio_sort_descending)
            testScheduler.runCurrent()

            gated.releaseOne()
            testScheduler.runCurrent()
            assertEquals(0, viewModel.state.value.sortOrder)
            assertEquals(
                listOf("alpha", "beta"),
                viewModel.state.value.items
                    .map { it.name },
            )

            gated.releaseAll()
            testScheduler.advanceUntilIdle()
            assertEquals(SortOrder.ALPHA_DESCENDING, viewModel.state.value.sortOrder)
            assertEquals(
                listOf("beta", "alpha"),
                viewModel.state.value.items
                    .map { it.name },
            )
            assertEquals(
                RemoteFolderPickerEffect.SaveSortOrder(SortOrder.ALPHA_DESCENDING),
                viewModel.effects.first(),
            )
        }

    @Test
    fun sortKeepsLatestSearchFilterAndOrdering() =
        runTest {
            val doc = file("doc.txt", "doc.txt")
            val photo = file("photo.txt", "photo.txt")
            val folder = file("folder", "folder")
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = StandardTestDispatcher(testScheduler),
                    scope = this,
                )
            viewModel.initialize(restoredStart(listOf(doc, photo, folder)))
            viewModel.toggleSearch()
            viewModel.searchDirContent(".txt")
            testScheduler.advanceUntilIdle()
            assertEquals(
                listOf("doc.txt", "photo.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )

            viewModel.sortBySelection(R.id.radio_sort_name, R.id.radio_sort_descending)
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertTrue(state.searchMode)
            assertEquals(".txt", state.searchString)
            assertEquals(SortOrder.ALPHA_DESCENDING, state.sortOrder)
            assertEquals(
                listOf("photo.txt", "doc.txt"),
                state.items.map { it.name },
            )
            assertEquals(
                listOf("folder", "photo.txt", "doc.txt"),
                viewModel.snapshotForSave().items.map { it.name },
            )
            assertEquals(
                RemoteFolderPickerEffect.SaveSortOrder(SortOrder.ALPHA_DESCENDING),
                viewModel.effects.first(),
            )
        }

    @Test
    fun searchUsesFreshKeysAfterEqualListingReplacement() =
        runTest {
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = StandardTestDispatcher(testScheduler),
                    scope = this,
                )
            viewModel.initialize(restoredStart(listOf(file("alpha", "alpha"))))
            viewModel.toggleSearch()
            viewModel.searchDirContent("al")
            testScheduler.advanceUntilIdle()
            val originalItems = viewModel.state.value.items
            val original = originalItems.single()

            val replacement = file("alpha", "alpha", size = 99)
            viewModel.toggleSearch()
            viewModel.onDirectoryLoaded("//drive", listOf(replacement), silent = false)
            viewModel.toggleSearch()
            viewModel.searchDirContent("al")
            testScheduler.advanceUntilIdle()

            val currentItems = viewModel.state.value.items
            val current = currentItems.single()
            assertTrue(current === replacement)
            assertTrue(current !== original)
        }

    @Test
    fun searchAndSortFilteringRunOffCallerThread() {
        val callerThread = Thread.currentThread().name
        val executor =
            Executors.newSingleThreadExecutor { task ->
                Thread(task, "picker-worker").apply { isDaemon = true }
            }
        val recording = RecordingDispatcher(executor.asCoroutineDispatcher())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel =
            RemoteFolderPickerViewModel(
                sortDispatcher = recording,
                searchDebounceMillis = 0L,
                scope = scope,
            )
        try {
            val beta = file("beta", "beta")
            val alpha = file("alpha", "alpha")
            viewModel.initialize(restoredStart(listOf(beta, alpha)))
            viewModel.toggleSearch()
            viewModel.searchDirContent("al")
            awaitCondition { viewModel.state.value.items == listOf(alpha) }
            assertTrue(recording.threads.isNotEmpty())
            assertTrue(recording.threads.all { it == "picker-worker" && it != callerThread })

            viewModel.toggleSearch()
            viewModel.sortBySelection(R.id.radio_sort_name, R.id.radio_sort_descending)
            awaitCondition {
                viewModel.state.value.sortOrder == SortOrder.ALPHA_DESCENDING &&
                    viewModel.state.value.items
                        .map { it.name } == listOf("beta", "alpha")
            }
            assertTrue(recording.threads.all { it == "picker-worker" && it != callerThread })
        } finally {
            scope.cancel()
            executor.shutdownNow()
        }
    }
}
