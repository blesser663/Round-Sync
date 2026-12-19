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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    fun clear() {
        threads.clear()
    }
}

@RunWith(RobolectricTestRunner::class)
class RemoteFolderPickerAsyncTest {
    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        path: String,
        size: Long = 10,
        isDir: Boolean = false,
    ) = FileItem(
        remote,
        path,
        name,
        size,
        "2026-06-01T00:00:00Z",
        if (isDir) "inode/directory" else "text/plain",
        isDir,
        false,
    )

    private fun restoredStart(
        items: List<FileItem>,
        sortOrder: Int = SortOrder.ALPHA_ASCENDING,
        searchMode: Boolean = false,
        searchString: String? = null,
    ) = RemoteFolderPickerStartState(
        remoteName = remote.name,
        remoteDisplayName = "My Drive",
        initialPath = "//drive",
        sortOrder = sortOrder,
        restored =
            RemoteFolderPickerRestoredState(
                path = "//drive",
                items = items,
                searchMode = searchMode,
                searchString = searchString,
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
            assertEquals(SortOrder.ALPHA_ASCENDING, viewModel.state.value.sortOrder)
            testScheduler.runCurrent()
            viewModel.sortBySelection(R.id.radio_sort_name, R.id.radio_sort_descending)
            assertEquals(SortOrder.ALPHA_DESCENDING, viewModel.state.value.sortOrder)
            testScheduler.runCurrent()

            gated.releaseOne()
            testScheduler.runCurrent()
            assertEquals(SortOrder.ALPHA_DESCENDING, viewModel.state.value.sortOrder)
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
                RemoteFolderPickerEffect.SaveSortOrder(SortOrder.ALPHA_ASCENDING),
                viewModel.effects.first(),
            )
            assertEquals(
                RemoteFolderPickerEffect.SaveSortOrder(SortOrder.ALPHA_DESCENDING),
                viewModel.effects.first(),
            )
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun sortKeepsLatestSearchFilterAndOrdering() =
        runTest {
            val doc = file("doc.txt", "doc.txt")
            val photo = file("photo.txt", "photo.txt")
            val folder = file("folder", "folder", isDir = true)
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
            testScheduler.advanceUntilIdle()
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
            viewModel.initialize(restoredStart(listOf(alpha, beta)))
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

    @Test
    fun sortSelectionPersistsImmediatelyAndSurvivesListingSupersede() =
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
            viewModel.initialize(restoredStart(listOf(alpha, beta), sortOrder = SortOrder.ALPHA_ASCENDING))
            gated.gated = true
            viewModel.sortBySelection(R.id.radio_sort_name, R.id.radio_sort_descending)
            assertEquals(SortOrder.ALPHA_DESCENDING, viewModel.state.value.sortOrder)
            assertEquals(
                RemoteFolderPickerEffect.SaveSortOrder(SortOrder.ALPHA_DESCENDING),
                viewModel.effects.first(),
            )
            testScheduler.runCurrent()

            val freshAlpha = file("alpha-new", "alpha-new")
            val freshBeta = file("beta-new", "beta-new")
            viewModel.onDirectoryLoaded("//drive", listOf(freshAlpha, freshBeta), silent = false)
            testScheduler.runCurrent()
            gated.releaseAll()
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(SortOrder.ALPHA_DESCENDING, state.sortOrder)
            assertTrue(state.initialized)
            assertFalse(state.loading)
            assertEquals(
                listOf("beta-new", "alpha-new"),
                state.items.map { it.name },
            )
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun loadedDirectoryCancelsPendingSearchAndSortAndAppliesLatestQuery() =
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
            viewModel.initialize(restoredStart(listOf(alpha, beta), sortOrder = SortOrder.ALPHA_ASCENDING))
            viewModel.toggleSearch()
            gated.gated = true
            viewModel.sortBySelection(R.id.radio_sort_name, R.id.radio_sort_descending)
            viewModel.searchDirContent("beta")
            testScheduler.runCurrent()

            val freshAlpha = file("alpha-new", "alpha-new")
            val freshBeta = file("beta-new", "beta-new")
            viewModel.onDirectoryLoaded("//drive", listOf(freshAlpha, freshBeta), silent = false)
            testScheduler.runCurrent()
            gated.releaseAll()
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(SortOrder.ALPHA_DESCENDING, state.sortOrder)
            assertEquals("beta", state.searchString)
            assertTrue(state.initialized)
            assertFalse(state.loading)
            assertEquals(
                listOf("beta-new"),
                state.items.map { it.name },
            )
        }

    @Test
    fun navigationCancelsPendingSearchAndSortWithoutOverwritingNewPath() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "photo.txt")
            val gated = PickerGatedDispatcher(testScheduler)
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = gated,
                    searchDebounceMillis = 0L,
                    scope = this,
                )
            viewModel.initialize(restoredStart(listOf(folder, photo), sortOrder = SortOrder.ALPHA_ASCENDING))
            viewModel.toggleSearch()
            gated.gated = true
            viewModel.sortBySelection(R.id.radio_sort_name, R.id.radio_sort_descending)
            viewModel.searchDirContent("ph")
            testScheduler.runCurrent()

            viewModel.onItemClicked(folder, 0)
            testScheduler.runCurrent()
            gated.releaseAll()
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals("//drive/folder", state.currentPath)
            assertTrue(state.loading)
            assertFalse(state.initialized)
            assertTrue(state.items.isEmpty())
            assertFalse(state.searchMode)
            assertNull(state.searchString)
        }

    @Test
    fun reloadCancelsPendingSortAndPreservesPersistedOrder() =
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
            viewModel.initialize(restoredStart(listOf(alpha, beta), sortOrder = SortOrder.ALPHA_ASCENDING))
            gated.gated = true
            viewModel.sortBySelection(R.id.radio_sort_name, R.id.radio_sort_descending)
            testScheduler.runCurrent()
            viewModel.onRefresh()
            testScheduler.runCurrent()
            gated.releaseAll()
            testScheduler.advanceUntilIdle()

            var state = viewModel.state.value
            assertEquals(SortOrder.ALPHA_DESCENDING, state.sortOrder)
            assertEquals(
                listOf("alpha", "beta"),
                state.items.map { it.name },
            )
            assertTrue(state.loading)

            viewModel.onDirectoryLoaded("//drive", listOf(alpha, beta), silent = true)
            testScheduler.advanceUntilIdle()
            state = viewModel.state.value
            assertEquals(SortOrder.ALPHA_DESCENDING, state.sortOrder)
            assertEquals(
                listOf("beta", "alpha"),
                state.items.map { it.name },
            )
            assertFalse(state.loading)
        }

    @Test
    fun restoredSearchAndLoadedDirectoryPreparationRunOffCallerThread() {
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
            viewModel.initialize(
                restoredStart(listOf(beta, alpha), searchMode = true, searchString = "al"),
            )
            awaitCondition {
                viewModel.state.value.initialized &&
                    !viewModel.state.value.loading &&
                    viewModel.state.value.items == listOf(alpha)
            }
            assertTrue(recording.threads.isNotEmpty())
            assertTrue(recording.threads.all { it == "picker-worker" && it != callerThread })

            recording.clear()
            viewModel.toggleSearch()
            val gamma = file("gamma", "gamma")
            viewModel.onDirectoryLoaded("//drive", listOf(gamma, alpha), silent = false)
            awaitCondition {
                viewModel.state.value.initialized &&
                    viewModel.state.value.items
                        .map { it.name } == listOf("alpha", "gamma")
            }
            assertTrue(recording.threads.isNotEmpty())
            assertTrue(recording.threads.all { it == "picker-worker" && it != callerThread })
        } finally {
            scope.cancel()
            executor.shutdownNow()
        }
    }

    @Test
    fun cachedDirectorySortRunsOffCallerThread() {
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
            val folder = file("folder", "folder", isDir = true)
            val beta = file("beta", "beta")
            val alpha = file("alpha", "alpha")
            viewModel.initialize(restoredStart(listOf(folder, beta, alpha)))
            viewModel.onItemClicked(folder, 0)
            viewModel.onDirectoryLoaded("//drive/folder", listOf(file("child", "child")), silent = false)
            awaitCondition {
                viewModel.state.value.initialized &&
                    viewModel.state.value.currentPath == "//drive/folder"
            }

            recording.clear()
            viewModel.onBreadcrumbClicked("//drive")
            awaitCondition {
                viewModel.state.value.currentPath == "//drive" &&
                    viewModel.state.value.initialized &&
                    viewModel.state.value.items
                        .map { it.name } == listOf("folder", "alpha", "beta")
            }
            assertTrue(recording.threads.isNotEmpty())
            assertTrue(recording.threads.all { it == "picker-worker" && it != callerThread })
        } finally {
            scope.cancel()
            executor.shutdownNow()
        }
    }

    @Test
    fun sortSelectionDuringListingPreparationResortsLoadedDirectory() =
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
            viewModel.initialize(restoredStart(listOf(alpha, beta), sortOrder = SortOrder.ALPHA_ASCENDING))
            gated.gated = true
            val freshAlpha = file("alpha-new", "alpha-new")
            val freshBeta = file("beta-new", "beta-new")
            viewModel.onDirectoryLoaded("//drive", listOf(freshAlpha, freshBeta), silent = true)
            testScheduler.runCurrent()

            viewModel.sortBySelection(R.id.radio_sort_date, R.id.radio_sort_descending)
            assertEquals(SortOrder.MOD_TIME_DESCENDING, viewModel.state.value.sortOrder)
            assertEquals(
                RemoteFolderPickerEffect.SaveSortOrder(SortOrder.MOD_TIME_DESCENDING),
                viewModel.effects.first(),
            )
            testScheduler.runCurrent()
            gated.releaseAll()
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(SortOrder.MOD_TIME_DESCENDING, state.sortOrder)
            assertTrue(state.initialized)
            assertFalse(state.loading)
            assertEquals(
                listOf("alpha-new", "beta-new"),
                state.items.map { it.name },
            )
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun directoryErrorCancelsPendingSearchAndSortWithoutLateOverwrite() =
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
            viewModel.initialize(restoredStart(listOf(alpha, beta), sortOrder = SortOrder.ALPHA_ASCENDING))
            viewModel.toggleSearch()
            gated.gated = true
            viewModel.sortBySelection(R.id.radio_sort_name, R.id.radio_sort_descending)
            viewModel.searchDirContent("al")
            testScheduler.runCurrent()

            viewModel.onDirectoryLoaded("//drive", null, silent = false)
            testScheduler.runCurrent()
            gated.releaseAll()
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertTrue(state.directoryError)
            assertTrue(state.initialized)
            assertFalse(state.loading)
            assertTrue(state.items.isEmpty())
            assertTrue(state.selectedItems.isEmpty())
            assertEquals(
                RemoteFolderPickerEffect.SaveSortOrder(SortOrder.ALPHA_DESCENDING),
                viewModel.effects.first(),
            )
            assertEquals(RemoteFolderPickerEffect.ShowDirectoryError, viewModel.effects.first())
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }
}
