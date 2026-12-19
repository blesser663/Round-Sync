package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerRestoredState
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerStartState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.coroutines.CoroutineContext

private class RestorationGatedDispatcher(
    scheduler: TestCoroutineScheduler,
) : CoroutineDispatcher() {
    private val delegate = StandardTestDispatcher(scheduler)
    private val queued = ArrayDeque<Pair<CoroutineContext, Runnable>>()
    var gated: Boolean = false

    val queuedCount: Int
        get() = queued.size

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

    fun releaseAll() {
        gated = false
        while (queued.isNotEmpty()) {
            val next = queued.removeFirst()
            delegate.dispatch(next.first, next.second)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class RemoteFolderPickerRestorationTest {
    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        path: String,
        isDir: Boolean = false,
        modTime: String = "2026-06-01T00:00:00Z",
    ) = FileItem(
        remote,
        path,
        name,
        10,
        modTime,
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

    @Test
    fun restoredSearchPublishesFilteredContentBeforeBackgroundPreparationCommits() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "photo.txt")
            val doc = file("doc.txt", "doc.txt")
            val gated = RestorationGatedDispatcher(testScheduler)
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = gated,
                    searchDebounceMillis = 0L,
                    scope = this,
                )
            gated.gated = true
            viewModel.initialize(
                restoredStart(
                    listOf(folder, photo, doc),
                    searchMode = true,
                    searchString = "ph",
                ).copy(
                    restored =
                        RemoteFolderPickerRestoredState(
                            path = "//drive",
                            items = listOf(folder, photo, doc),
                            searchMode = true,
                            searchString = "ph",
                            selectedItems = listOf(folder, photo),
                        ),
                ),
            )
            testScheduler.runCurrent()
            assertTrue(gated.queuedCount > 0)
            val immediate = viewModel.state.value
            assertEquals(listOf(photo), immediate.items)
            assertEquals(listOf(photo), immediate.selectedItems)
            assertTrue(immediate.initialized)
            assertTrue(immediate.loading)
            assertTrue(immediate.searchMode)
            assertEquals("ph", immediate.searchString)

            gated.releaseAll()
            testScheduler.advanceUntilIdle()

            val committed = viewModel.state.value
            assertEquals(listOf(photo), committed.items)
            assertEquals(listOf(photo), committed.selectedItems)
            assertTrue(committed.initialized)
            assertFalse(committed.loading)
        }

    @Test
    fun restoredSearchCommitKeepsSelectionChangesMadeWhileLoading() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "photo.txt")
            val doc = file("doc.txt", "doc.txt")
            val gated = RestorationGatedDispatcher(testScheduler)
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = gated,
                    searchDebounceMillis = 0L,
                    scope = this,
                )
            gated.gated = true
            viewModel.initialize(
                restoredStart(
                    listOf(folder, photo, doc),
                    searchMode = true,
                    searchString = "txt",
                ).copy(
                    restored =
                        RemoteFolderPickerRestoredState(
                            path = "//drive",
                            items = listOf(folder, photo, doc),
                            searchMode = true,
                            searchString = "txt",
                            selectedItems = listOf(photo),
                        ),
                ),
            )
            testScheduler.runCurrent()
            assertTrue(gated.queuedCount > 0)
            val initial = viewModel.state.value
            assertTrue(initial.loading)
            assertEquals(listOf(photo, doc), initial.items)
            assertEquals(listOf(photo), initial.selectedItems)

            viewModel.toggleSelection(photo)
            viewModel.toggleSelection(doc)
            assertEquals(listOf(doc), viewModel.state.value.selectedItems)

            gated.releaseAll()
            testScheduler.advanceUntilIdle()

            val committed = viewModel.state.value
            assertFalse(committed.loading)
            assertEquals(listOf(photo, doc), committed.items)
            assertEquals(listOf(doc), committed.selectedItems)
        }

    @Test
    fun dateDescendingDialogSelectionMatchesRestoredPreferenceOnListingRefresh() =
        runTest {
            val oldest = file("oldest", "oldest", modTime = "2026-06-01T00:00:00Z")
            val middle = file("middle", "middle", modTime = "2026-06-02T00:00:00Z")
            val newest = file("newest", "newest", modTime = "2026-06-03T00:00:00Z")
            val folder = file("folder", "folder", isDir = true)
            val rootItems = listOf(folder, oldest, middle, newest)
            val expectedDescending = listOf("folder", "newest", "middle", "oldest")

            val restoredViewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = StandardTestDispatcher(testScheduler),
                    searchDebounceMillis = 0L,
                    scope = this,
                )
            restoredViewModel.initialize(
                restoredStart(rootItems, sortOrder = SortOrder.MOD_TIME_DESCENDING),
            )
            restoredViewModel.onDirectoryLoaded("//drive", rootItems, silent = false)
            testScheduler.advanceUntilIdle()
            val restoredState = restoredViewModel.state.value
            assertEquals(SortOrder.MOD_TIME_ASCENDING, restoredState.sortOrder)
            assertEquals(expectedDescending, restoredState.items.map { it.name })

            val dialogViewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = StandardTestDispatcher(testScheduler),
                    searchDebounceMillis = 0L,
                    scope = this,
                )
            dialogViewModel.initialize(
                restoredStart(rootItems, sortOrder = SortOrder.ALPHA_ASCENDING),
            )
            dialogViewModel.sortBySelection(R.id.radio_sort_date, R.id.radio_sort_descending)
            testScheduler.advanceUntilIdle()
            assertEquals(
                SortOrder.MOD_TIME_DESCENDING,
                dialogViewModel.state.value.sortOrder,
            )
            assertEquals(
                expectedDescending,
                dialogViewModel.state.value.items
                    .map { it.name },
            )

            dialogViewModel.onDirectoryLoaded("//drive", rootItems, silent = false)
            testScheduler.advanceUntilIdle()
            val dialogState = dialogViewModel.state.value
            assertEquals(restoredState.sortOrder, dialogState.sortOrder)
            assertEquals(expectedDescending, dialogState.items.map { it.name })
        }
}
