package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.DirectoryObject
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

private class CachedRaceGatedDispatcher(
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
class RemoteFolderPickerCachedRaceTest {
    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        path: String,
        isDir: Boolean = false,
    ) = FileItem(
        remote,
        path,
        name,
        10,
        "2026-06-01T00:00:00Z",
        if (isDir) "inode/directory" else "text/plain",
        isDir,
        false,
    )

    @Test
    fun silentCachedLoadFailureKeepsCachedContentAndClearsLoading() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val alpha = file("alpha", "alpha")
            var now = 0L
            val directory = DirectoryObject { now }
            val gated = CachedRaceGatedDispatcher(testScheduler)
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = gated,
                    searchDebounceMillis = 0L,
                    scope = this,
                    directory = directory,
                )
            viewModel.initialize(
                RemoteFolderPickerStartState(
                    remoteName = remote.name,
                    remoteDisplayName = "My Drive",
                    initialPath = "//drive",
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                    restored =
                        RemoteFolderPickerRestoredState(
                            path = "//drive",
                            items = listOf(folder, alpha),
                        ),
                    loadDirectory = false,
                ),
            )
            viewModel.onItemClicked(folder, 0)
            viewModel.onDirectoryLoaded(
                "//drive/folder",
                listOf(file("child.txt", "child.txt")),
                silent = false,
            )
            testScheduler.advanceUntilIdle()
            assertEquals("//drive/folder", viewModel.state.value.currentPath)

            now += 10 * 60 * 1000L
            gated.gated = true
            viewModel.onBreadcrumbClicked("//drive")
            testScheduler.runCurrent()
            assertTrue(gated.queuedCount > 0)
            val cached = viewModel.state.value
            assertEquals("//drive", cached.currentPath)
            assertTrue(cached.initialized)
            assertTrue(cached.loading)
            assertTrue(cached.items.map { it.name }.containsAll(listOf("folder", "alpha")))

            viewModel.onDirectoryLoaded("//drive", null, silent = true)
            assertFalse(viewModel.state.value.loading)

            gated.releaseAll()
            testScheduler.advanceUntilIdle()
            val finalState = viewModel.state.value
            assertEquals("//drive", finalState.currentPath)
            assertTrue(finalState.initialized)
            assertFalse(finalState.loading)
            assertEquals(setOf("folder", "alpha"), finalState.items.map { it.name }.toSet())

            // The failed refresh must not have refreshed the stale cache timestamp.
            now += 2 * 60 * 1000L
            viewModel.onStart()
            assertTrue(viewModel.state.value.loading)
        }

    @Test
    fun validCachedNavigationKeepsContentVisibleBeforeSortCommits() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val beta = file("beta", "beta")
            val alpha = file("alpha", "alpha")
            var now = 0L
            val directory = DirectoryObject { now }
            val gated = CachedRaceGatedDispatcher(testScheduler)
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = gated,
                    searchDebounceMillis = 0L,
                    scope = this,
                    directory = directory,
                )
            viewModel.initialize(
                RemoteFolderPickerStartState(
                    remoteName = remote.name,
                    remoteDisplayName = "My Drive",
                    initialPath = "//drive",
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                    restored =
                        RemoteFolderPickerRestoredState(
                            path = "//drive",
                            items = listOf(folder, beta, alpha),
                        ),
                    loadDirectory = false,
                ),
            )
            viewModel.onItemClicked(folder, 0)
            viewModel.onDirectoryLoaded(
                "//drive/folder",
                listOf(file("child.txt", "child.txt")),
                silent = false,
            )
            testScheduler.advanceUntilIdle()
            assertEquals("//drive/folder", viewModel.state.value.currentPath)

            now += 4 * 60 * 1000L
            gated.gated = true
            viewModel.onBreadcrumbClicked("//drive")
            testScheduler.runCurrent()
            assertTrue(gated.queuedCount > 0)
            val cached = viewModel.state.value
            assertEquals("//drive", cached.currentPath)
            assertTrue(cached.initialized)
            assertFalse(cached.loading)
            assertEquals(setOf("folder", "beta", "alpha"), cached.items.map { it.name }.toSet())

            gated.releaseAll()
            testScheduler.advanceUntilIdle()
            val sorted = viewModel.state.value
            assertEquals(
                listOf("folder", "alpha", "beta"),
                sorted.items.map { it.name },
            )

            now += 60 * 1000L
            viewModel.onStart()
            assertTrue(viewModel.state.value.loading)
        }

    @Test
    fun sortCommitBeforeSilentCachedFailureDoesNotRefreshTimestamp() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val beta = file("beta", "beta")
            val alpha = file("alpha", "alpha")
            var now = 0L
            val directory = DirectoryObject { now }
            val gated = CachedRaceGatedDispatcher(testScheduler)
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = gated,
                    searchDebounceMillis = 0L,
                    scope = this,
                    directory = directory,
                )
            viewModel.initialize(
                RemoteFolderPickerStartState(
                    remoteName = remote.name,
                    remoteDisplayName = "My Drive",
                    initialPath = "//drive",
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                    restored =
                        RemoteFolderPickerRestoredState(
                            path = "//drive",
                            items = listOf(folder, beta, alpha),
                        ),
                    loadDirectory = false,
                ),
            )
            viewModel.onItemClicked(folder, 0)
            viewModel.onDirectoryLoaded(
                "//drive/folder",
                listOf(file("child.txt", "child.txt")),
                silent = false,
            )
            testScheduler.advanceUntilIdle()
            assertEquals("//drive/folder", viewModel.state.value.currentPath)

            now += 10 * 60 * 1000L
            gated.gated = true
            viewModel.onBreadcrumbClicked("//drive")
            testScheduler.runCurrent()
            assertTrue(gated.queuedCount > 0)
            assertTrue(viewModel.state.value.loading)

            gated.releaseAll()
            testScheduler.advanceUntilIdle()
            val sortedWhileLoading = viewModel.state.value
            assertEquals(
                listOf("folder", "alpha", "beta"),
                sortedWhileLoading.items.map { it.name },
            )
            assertTrue(sortedWhileLoading.loading)

            viewModel.onDirectoryLoaded("//drive", null, silent = true)
            val failed = viewModel.state.value
            assertFalse(failed.loading)
            assertEquals(listOf("folder", "alpha", "beta"), failed.items.map { it.name })
            now += 2 * 60 * 1000L
            viewModel.onStart()
            assertTrue(viewModel.state.value.loading)
        }

    @Test
    fun directSortWhileExpiredCacheDoesNotRefreshTimestamp() =
        runTest {
            val alpha = file("alpha", "alpha")
            val beta = file("beta", "beta")
            var now = 0L
            val directory = DirectoryObject { now }
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = StandardTestDispatcher(testScheduler),
                    searchDebounceMillis = 0L,
                    scope = this,
                    directory = directory,
                )
            viewModel.initialize(
                RemoteFolderPickerStartState(
                    remoteName = remote.name,
                    remoteDisplayName = "My Drive",
                    initialPath = "//drive",
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                    restored =
                        RemoteFolderPickerRestoredState(
                            path = "//drive",
                            items = listOf(alpha, beta),
                        ),
                    loadDirectory = false,
                ),
            )
            now += 10 * 60 * 1000L

            viewModel.sortBySelection(R.id.radio_sort_name, R.id.radio_sort_descending)
            testScheduler.advanceUntilIdle()
            val sorted = viewModel.state.value
            assertEquals(listOf("beta", "alpha"), sorted.items.map { it.name })

            now += 2 * 60 * 1000L
            viewModel.onStart()
            assertTrue(viewModel.state.value.loading)
        }

    @Test
    fun silentRefreshFailureReappliesPendingSearchQuery() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val beta = file("beta", "beta")
            val alpha = file("alpha", "alpha")
            var now = 0L
            val directory = DirectoryObject { now }
            val gated = CachedRaceGatedDispatcher(testScheduler)
            val viewModel =
                RemoteFolderPickerViewModel(
                    sortDispatcher = gated,
                    searchDebounceMillis = 0L,
                    scope = this,
                    directory = directory,
                )
            viewModel.initialize(
                RemoteFolderPickerStartState(
                    remoteName = remote.name,
                    remoteDisplayName = "My Drive",
                    initialPath = "//drive",
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                    restored =
                        RemoteFolderPickerRestoredState(
                            path = "//drive",
                            items = listOf(folder, beta, alpha),
                        ),
                    loadDirectory = false,
                ),
            )
            viewModel.onItemClicked(folder, 0)
            viewModel.onDirectoryLoaded(
                "//drive/folder",
                listOf(file("child.txt", "child.txt")),
                silent = false,
            )
            testScheduler.advanceUntilIdle()

            now += 10 * 60 * 1000L
            gated.gated = true
            viewModel.onBreadcrumbClicked("//drive")
            testScheduler.runCurrent()
            assertTrue(gated.queuedCount > 0)
            assertTrue(viewModel.state.value.loading)

            viewModel.toggleSearch()
            viewModel.searchDirContent("al")
            val pending = viewModel.state.value
            assertEquals("al", pending.searchString)
            assertEquals(listOf("folder", "beta", "alpha"), pending.items.map { it.name })

            viewModel.onDirectoryLoaded("//drive", null, silent = true)
            assertFalse(viewModel.state.value.loading)
            gated.releaseAll()
            testScheduler.advanceUntilIdle()

            val finalState = viewModel.state.value
            assertTrue(finalState.searchMode)
            assertEquals("al", finalState.searchString)
            assertEquals(listOf("alpha"), finalState.items.map { it.name })
        }
}
