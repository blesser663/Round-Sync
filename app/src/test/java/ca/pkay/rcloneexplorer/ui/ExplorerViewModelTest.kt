@file:Suppress("LongMethod", "LongParameterList", "LargeClass")

package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.DirectoryListingError
import ca.pkay.rcloneexplorer.DirectoryViewModel
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.MainDispatcherRule
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerSearchController
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.coroutines.CoroutineContext

/** A StandardTestDispatcher that can hold dispatched work so tests can interleave events mid-flight. */
private class GatedStandardDispatcher(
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ExplorerViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        path: String,
        isDir: Boolean = false,
        size: Long = 10,
        modTime: String = "2026-06-01T00:00:00Z",
    ) = FileItem(remote, path, name, size, modTime, if (isDir) "inode/directory" else "text/plain", isDir, false)

    private fun viewModel() = ExplorerViewModel(Dispatchers.Unconfined, searchDebounceMillis = 0L)

    private fun start(
        path: String? = null,
        items: List<FileItem>? = null,
        searchMode: Boolean = false,
        searchString: String? = null,
        selectedItems: List<FileItem> = emptyList(),
        moveMode: Boolean = false,
        startAtRoot: Boolean = false,
        moveStartPath: String? = null,
        syncDirection: Int = -1,
        syncRemotePath: String? = null,
        loadDirectory: Boolean = true,
        sortOrder: Int = SortOrder.ALPHA_ASCENDING,
    ) = ExplorerStartState(
        remoteName = remote.name,
        remoteDisplayName = "My Drive",
        sortOrder = sortOrder,
        startAtRoot = startAtRoot,
        restored =
            if (path != null) {
                ExplorerRestoredState(
                    path = path,
                    items = items,
                    searchMode = searchMode,
                    searchString = searchString,
                    selectedItems = selectedItems,
                    moveMode = moveMode,
                    startAtRoot = startAtRoot,
                    moveStartPath = moveStartPath,
                    syncDirection = syncDirection,
                    syncRemotePath = syncRemotePath,
                )
            } else {
                null
            },
        loadDirectory = loadDirectory,
    )

    private fun prepareLoaded(sortOrder: Int = SortOrder.ALPHA_ASCENDING): ExplorerViewModel {
        val viewModel = viewModel()
        viewModel.initialize(start(sortOrder = sortOrder))
        return viewModel
    }

    @Test
    fun freshInitializeStartsAtRootAndEmitsInitialLoad() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(start())
            val state = viewModel.state.value
            assertEquals("//drive", state.currentPath)
            assertEquals("My Drive", state.remoteDisplayName)
            assertTrue(state.pathStack.isEmpty())
            assertEquals(listOf(ExplorerBreadcrumb("My Drive", "//drive")), state.breadcrumbs)
            assertTrue(state.loading)
            assertFalse(state.initialized)
            assertFalse(state.searchMode)
            assertEquals(SortOrder.ALPHA_ASCENDING, state.sortOrder)
            assertEquals(0, state.syncDirection)
            assertEquals(
                ExplorerEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "//drive",
                    startAtRoot = false,
                    silent = false,
                    requestId = 1,
                ),
                viewModel.effects.first(),
            )
            viewModel.initialize(start(path = "ignored"))
            assertEquals("//drive", viewModel.state.value.currentPath)
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun freshInitializeWithoutLoadWaitsForGoToSelection() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(start(loadDirectory = false))
            assertFalse(viewModel.state.value.loading)
            assertFalse(viewModel.state.value.initialized)
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun restoredContentRestoresSearchQueryFilteredItemsSelectionAndMoveState() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "folder/photo.txt")
            val viewModel = viewModel()
            viewModel.initialize(
                start(
                    path = "folder",
                    items = listOf(folder, photo),
                    searchMode = true,
                    searchString = "ph",
                    selectedItems = listOf(photo),
                    startAtRoot = true,
                    moveStartPath = "//drive",
                    syncDirection = SyncDirectionObject.SYNC_REMOTE_TO_LOCAL,
                    syncRemotePath = "folder",
                ),
            )
            val state = viewModel.state.value
            assertEquals("folder", state.currentPath)
            assertEquals(listOf("//drive"), state.pathStack)
            assertEquals(
                listOf(
                    ExplorerBreadcrumb("My Drive", "//drive"),
                    ExplorerBreadcrumb("folder", "folder"),
                ),
                state.breadcrumbs,
            )
            assertEquals(listOf(photo), state.items)
            assertEquals(listOf(folder, photo), viewModel.snapshotForSave().items)
            assertTrue(state.searchMode)
            assertEquals("ph", state.searchString)
            assertEquals(listOf(photo), state.selectedItems)
            assertTrue(state.initialized)
            assertFalse(state.loading)
            assertTrue(state.startAtRoot)
            assertEquals("//drive", state.moveStartPath)
            assertEquals(SyncDirectionObject.SYNC_REMOTE_TO_LOCAL, state.syncDirection)
            assertEquals("folder", state.syncRemotePath)
            assertEquals(
                listOf(ExplorerEffect.SetSearchQuery("ph"), ExplorerEffect.ShowSearch),
                viewModel.effects.take(2).toList(),
            )
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            val moveViewModel = viewModel()
            moveViewModel.initialize(
                start(
                    path = "folder",
                    items = listOf(folder, photo),
                    selectedItems = listOf(photo),
                    moveMode = true,
                ),
            )
            val moveState = moveViewModel.state.value
            assertTrue(moveState.moveMode)
            assertTrue(moveState.selectedItems.isEmpty())
            assertEquals(listOf(photo), moveState.moveItems)
            assertEquals(ExplorerChromeMode.MOVE, moveState.chromeMode)
        }

    @Test
    fun restoredSearchDefersUnfilteredContentAndReconcilesSelectionOffMain() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "folder/photo.txt")
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(
                start(
                    path = "folder",
                    items = listOf(folder, photo),
                    searchMode = true,
                    searchString = "ph",
                    selectedItems = listOf(folder, photo),
                ),
            )
            val pending = viewModel.state.value
            assertTrue(pending.searchMode)
            assertEquals("ph", pending.searchString)
            assertTrue(
                "Restored search must not expose unfiltered rows while filtering",
                pending.items.isEmpty(),
            )
            assertFalse(pending.initialized)
            assertTrue(pending.selectedItems.isEmpty())

            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(listOf("photo.txt"), state.items.map { it.name })
            assertTrue(state.initialized)
            assertEquals(listOf("photo.txt"), state.selectedItems.map { it.name })
        }

    @Test
    fun restoredSearchSelectAllBeforeFilterResultCannotSelectHiddenItems() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "folder/photo.txt")
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(
                start(
                    path = "folder",
                    items = listOf(folder, photo),
                    searchMode = true,
                    searchString = "ph",
                    selectedItems = listOf(photo),
                ),
            )
            viewModel.onEvent(ExplorerEvent.SelectAll)
            assertTrue(
                viewModel.state.value.selectedItems
                    .isEmpty(),
            )

            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(listOf("photo.txt"), state.items.map { it.name })
            assertTrue(state.initialized)
            assertTrue(state.selectedItems.isEmpty())
        }

    @Test
    fun restoredSearchSnapshotForSaveKeepsRestoredSelectionWhileFiltering() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "folder/photo.txt")
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(
                start(
                    path = "folder",
                    items = listOf(folder, photo),
                    searchMode = true,
                    searchString = "ph",
                    selectedItems = listOf(folder, photo),
                ),
            )
            assertTrue(
                viewModel.state.value.items
                    .isEmpty(),
            )
            val snapshot = viewModel.snapshotForSave()
            assertEquals(listOf(folder, photo), snapshot.items)
            assertEquals(listOf(folder, photo), snapshot.selectedItems)
        }

    @Test
    fun restoredSearchSortDuringPendingReconcilesRestoredSelection() =
        runTest {
            val folder = file("folder", "folder", isDir = true, size = 1)
            val photo = file("photo.txt", "folder/photo.txt", size = 20)
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(
                start(
                    path = "folder",
                    items = listOf(folder, photo),
                    searchMode = true,
                    searchString = "ph",
                    selectedItems = listOf(folder, photo),
                ),
            )
            viewModel.onEvent(
                ExplorerEvent.SortSelected(R.id.radio_sort_size, R.id.radio_sort_descending),
            )
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(SortOrder.SIZE_DESCENDING, state.sortOrder)
            assertTrue(state.initialized)
            assertEquals(listOf("photo.txt"), state.items.map { it.name })
            assertEquals(listOf("photo.txt"), state.selectedItems.map { it.name })
        }

    @Test
    fun restoredSearchRefreshDuringPendingReconcilesRestoredSelection() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "folder/photo.txt")
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(
                start(
                    path = "folder",
                    items = listOf(folder, photo),
                    searchMode = true,
                    searchString = "ph",
                    selectedItems = listOf(folder, photo),
                ),
            )
            viewModel.onEvent(ExplorerEvent.Refresh)
            assertEquals(
                listOf(folder, photo),
                viewModel.snapshotForSave().selectedItems,
            )
            val refreshedFolder = file("folder", "folder", isDir = true)
            val refreshedPhoto =
                file(
                    "photo.txt",
                    "folder/photo.txt",
                    modTime = "2026-06-03T00:00:00Z",
                )
            viewModel.onDirectoryLoaded(
                "folder",
                listOf(refreshedFolder, refreshedPhoto),
                silent = true,
            )
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertTrue(state.initialized)
            assertEquals(listOf("photo.txt"), state.items.map { it.name })
            assertEquals(listOf("photo.txt"), state.selectedItems.map { it.name })
            assertEquals(listOf(refreshedPhoto), state.selectedItems)
        }

    @Test
    fun restoredSearchCancelSelectionDuringPendingClearsRestoredSelection() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "folder/photo.txt")
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(
                start(
                    path = "folder",
                    items = listOf(folder, photo),
                    searchMode = true,
                    searchString = "ph",
                    selectedItems = listOf(photo),
                ),
            )
            viewModel.onEvent(ExplorerEvent.CancelSelection)
            assertTrue(viewModel.snapshotForSave().selectedItems.isEmpty())
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertTrue(state.initialized)
            assertEquals(listOf("photo.txt"), state.items.map { it.name })
            assertTrue(state.selectedItems.isEmpty())
        }

    @Test
    fun restoredSearchSnapshotDuringPendingListingOmitsSelectionWithItems() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "folder/photo.txt")
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(
                start(
                    path = "folder",
                    items = listOf(folder, photo),
                    searchMode = true,
                    searchString = "ph",
                    selectedItems = listOf(folder, photo),
                ),
            )
            viewModel.onDirectoryLoaded("folder", listOf(folder, photo), silent = true)
            val snapshot = viewModel.snapshotForSave()
            assertTrue(snapshot.items.isEmpty())
            assertTrue(snapshot.selectedItems.isEmpty())
        }

    @Test
    fun restoredSearchSilentListingFailureResumesFilterAndReconcilesSelection() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "folder/photo.txt")
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(
                start(
                    path = "folder",
                    items = listOf(folder, photo),
                    searchMode = true,
                    searchString = "ph",
                    selectedItems = listOf(folder, photo),
                ),
            )
            viewModel.onDirectoryLoaded("folder", null, silent = true)
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertTrue(state.initialized)
            assertEquals(listOf("photo.txt"), state.items.map { it.name })
            assertEquals(listOf("photo.txt"), state.selectedItems.map { it.name })
            assertEquals(listOf(folder, photo), viewModel.snapshotForSave().items)
            assertEquals(listOf(photo), viewModel.snapshotForSave().selectedItems)
        }

    @Test
    fun restoredMissingOrEmptyContentReloadsSavedPathAndPreservesLegacySyncDefault() =
        runTest {
            val missing = viewModel()
            missing.initialize(start(path = "folder/sub", items = null))
            val missingState = missing.state.value
            assertEquals("folder/sub", missingState.currentPath)
            assertEquals(listOf("//drive", "folder"), missingState.pathStack)
            assertTrue(missingState.loading)
            assertFalse(missingState.initialized)
            assertEquals(-1, missingState.syncDirection)
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "folder/sub", false, false, 1),
                missing.effects.first(),
            )

            val empty = viewModel()
            empty.initialize(start(path = "folder", items = emptyList()))
            assertTrue(empty.state.value.loading)
            assertFalse(empty.state.value.initialized)
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "folder", false, false, 1),
                empty.effects.first(),
            )
        }

    @Test
    fun directoryLoadsSortOffMainAndApplyLegacySortTokenFlip() =
        runTest {
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(start(sortOrder = SortOrder.MOD_TIME_DESCENDING))
            viewModel.effects.first()

            val b = file("b.txt", "b.txt", modTime = "2026-06-03T00:00:00Z")
            val a = file("a.txt", "a.txt", modTime = "2026-06-01T00:00:00Z")
            viewModel.onDirectoryLoaded("//drive", listOf(b, a), silent = false)
            assertTrue(
                viewModel.state.value.items
                    .isEmpty(),
            )
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(listOf("b.txt", "a.txt"), state.items.map { it.name })
            assertEquals(SortOrder.MOD_TIME_ASCENDING, state.sortOrder)
            assertTrue(state.initialized)
            assertFalse(state.loading)
        }

    @Test
    fun staleAndSilentResultsMatchLegacySelectionAndErrorSemantics() =
        runTest {
            val a = file("a.txt", "a.txt")
            val b = file("b.txt", "b.txt")
            val c = file("c.txt", "c.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()

            viewModel.onDirectoryLoaded("//other", listOf(a), silent = false)
            assertTrue(
                viewModel.state.value.items
                    .isEmpty(),
            )
            assertTrue(viewModel.state.value.loading)

            viewModel.onDirectoryLoaded("//drive", listOf(b, a), silent = false)
            assertEquals(
                listOf("a.txt", "b.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )

            viewModel.onEvent(ExplorerEvent.ItemLongClicked(a))
            assertEquals(listOf(a), viewModel.state.value.selectedItems)
            assertEquals(ExplorerChromeMode.SELECTION, viewModel.state.value.chromeMode)
            assertTrue(viewModel.state.value.renameEnabled)

            viewModel.onDirectoryLoaded("//drive", listOf(b, a, c), silent = true)
            assertEquals(
                listOf("a.txt"),
                viewModel.state.value.selectedItems
                    .map { it.name },
            )
            assertEquals(3, viewModel.state.value.items.size)

            viewModel.onDirectoryLoaded("//drive", listOf(b, c), silent = true)
            assertTrue(
                viewModel.state.value.selectedItems
                    .isEmpty(),
            )

            viewModel.onEvent(ExplorerEvent.ItemLongClicked(c))
            assertEquals(listOf(c), viewModel.state.value.selectedItems)
            viewModel.onDirectoryLoaded("//drive", null, silent = true)
            assertFalse(viewModel.state.value.loading)
            assertEquals(listOf(c), viewModel.state.value.selectedItems)
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onDirectoryLoaded("//drive", null, silent = false)
            val errored = viewModel.state.value
            assertTrue(errored.items.isEmpty())
            assertTrue(errored.selectedItems.isEmpty())
            assertTrue(errored.initialized)
            assertFalse(errored.loading)
            assertEquals(ExplorerEffect.ShowDirectoryError, viewModel.effects.first())
        }

    @Test
    fun nonSilentErrorFlipsSortTokenAndInvalidatesFailedDirectoryCache() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(start(sortOrder = SortOrder.SIZE_DESCENDING))
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(file("a.txt", "a.txt")), silent = false)
            viewModel.onEvent(ExplorerEvent.ItemLongClicked(file("a.txt", "a.txt")))
            val beforeError = viewModel.state.value
            assertTrue(beforeError.selectedItems.isNotEmpty())

            viewModel.onDirectoryLoaded("//drive", null, silent = false)
            val state = viewModel.state.value
            assertEquals(SortOrder.SIZE_DESCENDING, state.sortOrder)
            assertTrue(state.items.isEmpty())
            assertTrue(state.selectedItems.isEmpty())
            assertEquals(ExplorerEffect.ShowDirectoryError, viewModel.effects.first())

            viewModel.onStart()
            val resumed = viewModel.state.value
            assertEquals(ExplorerDirectoryError.GENERIC, resumed.directoryError)
            assertFalse(resumed.loading)
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun failedDirectoryIsNotRestoredAsEmptyAfterNavigatingAwayAndBack() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val viewModel = viewModel()
            viewModel.initialize(start())
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder), silent = false)

            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            viewModel.effects.take(3).toList()
            viewModel.onDirectoryLoaded("folder", null, silent = false)
            assertEquals(ExplorerDirectoryError.GENERIC, viewModel.state.value.directoryError)
            assertEquals(ExplorerEffect.ShowDirectoryError, viewModel.effects.first())

            viewModel.onEvent(ExplorerEvent.BreadcrumbClicked("//drive"))
            viewModel.effects.take(3).toList()
            assertEquals("//drive", viewModel.state.value.currentPath)
            assertNull(viewModel.state.value.directoryError)

            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            val retry = viewModel.effects.take(3).toList()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "folder", false, false, 3),
                retry.last(),
            )
            viewModel.onDirectoryLoaded("folder", null, silent = false)
            val errored = viewModel.state.value
            assertEquals("folder", errored.currentPath)
            assertEquals(ExplorerDirectoryError.GENERIC, errored.directoryError)
            assertEquals(ExplorerBodyState.ERROR, explorerBodyState(errored))
            assertEquals(ExplorerEffect.ShowDirectoryError, viewModel.effects.first())
        }

    @Test
    fun silentRefreshFailureWithNoContentSurfacesErrorInsteadOfEmptyFolder() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(start())
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", emptyList(), silent = false)
            val loaded = viewModel.state.value
            assertTrue(loaded.initialized)
            assertFalse(loaded.loading)
            assertNull(loaded.directoryError)

            viewModel.onEvent(ExplorerEvent.Refresh)
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, true, 2),
                ),
                viewModel.effects.take(2).toList(),
            )
            viewModel.onDirectoryLoaded("//drive", null, silent = true)
            val errored = viewModel.state.value
            assertEquals(ExplorerDirectoryError.GENERIC, errored.directoryError)
            assertEquals(ExplorerBodyState.ERROR, explorerBodyState(errored))
            assertFalse(errored.loading)
            assertEquals(ExplorerEffect.ShowDirectoryError, viewModel.effects.first())
        }

    @Test
    fun contentChangeWhileShowingErrorRetriesVisibly() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(start())
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", null, silent = false)
            assertEquals(ExplorerDirectoryError.GENERIC, viewModel.state.value.directoryError)
            assertEquals(ExplorerEffect.ShowDirectoryError, viewModel.effects.first())

            viewModel.onEvent(ExplorerEvent.ContentChanged(listOf("//drive"), remoteName = "drive"))
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 2),
                ),
                viewModel.effects.take(2).toList(),
            )
            assertTrue(viewModel.state.value.loading)
            assertNull(viewModel.state.value.directoryError)

            viewModel.onDirectoryLoaded("//drive", null, silent = false)
            assertEquals(ExplorerDirectoryError.GENERIC, viewModel.state.value.directoryError)
        }

    @Test
    fun mutationStartedFromErrorClearsErrorSoProgressIsVisible() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(start())
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", null, silent = false)
            assertEquals(ExplorerEffect.ShowDirectoryError, viewModel.effects.first())

            viewModel.onEvent(ExplorerEvent.CreateFolderSubmitted("new"))
            val state = viewModel.state.value
            assertTrue(state.loading)
            assertNull(state.directoryError)
            assertEquals(ExplorerBodyState.LOADING, explorerBodyState(state))
            assertTrue(viewModel.effects.first() is ExplorerEffect.MakeDirectory)
        }

    @Test
    fun nonSilentLocalStorageErrorEmitsActionableEffect() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(start())
            viewModel.effects.first()

            viewModel.onDirectoryLoaded(
                "//drive",
                null,
                silent = false,
                error = DirectoryListingError.LOCAL_STORAGE_UNAVAILABLE,
            )

            val state = viewModel.state.value
            assertTrue(state.items.isEmpty())
            assertTrue(state.initialized)
            assertFalse(state.loading)
            assertEquals(ExplorerEffect.ShowLocalStorageUnavailable, viewModel.effects.first())
        }

    @Test
    fun selectionSelectAllAndMoveChromeMatchLegacyTransitions() =
        runTest {
            val a = file("a.txt", "a.txt")
            val b = file("b.txt", "b.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(a, b), silent = false)

            viewModel.onEvent(ExplorerEvent.ItemLongClicked(a))
            val oneSelected = viewModel.state.value
            assertEquals(ExplorerChromeMode.SELECTION, oneSelected.chromeMode)
            assertTrue(oneSelected.renameEnabled)
            viewModel.onEvent(ExplorerEvent.ItemLongClicked(b))
            assertFalse(viewModel.state.value.renameEnabled)
            assertEquals(2, viewModel.state.value.selectedItems.size)

            viewModel.onEvent(ExplorerEvent.SelectAll)
            assertTrue(
                viewModel.state.value.selectedItems
                    .isEmpty(),
            )
            viewModel.onEvent(ExplorerEvent.SelectAll)
            assertEquals(2, viewModel.state.value.selectedItems.size)
            viewModel.onEvent(ExplorerEvent.ItemClicked(a, 0))
            assertEquals(listOf(b), viewModel.state.value.selectedItems)

            viewModel.onEvent(ExplorerEvent.CancelSelection)
            assertTrue(
                viewModel.state.value.selectedItems
                    .isEmpty(),
            )
            assertEquals(ExplorerChromeMode.NORMAL, viewModel.state.value.chromeMode)

            viewModel.onEvent(ExplorerEvent.SelectAll)
            viewModel.onEvent(ExplorerEvent.MoveSelected)
            val moving = viewModel.state.value
            assertTrue(moving.selectedItems.isEmpty())
            assertTrue(moving.moveMode)
            assertEquals(listOf(a, b), moving.moveItems)
            assertEquals("//drive", moving.moveStartPath)
            assertEquals(ExplorerChromeMode.MOVE, moving.chromeMode)

            viewModel.onEvent(ExplorerEvent.ItemLongClicked(a))
            assertTrue(
                viewModel.state.value.selectedItems
                    .isEmpty(),
            )

            viewModel.onEvent(ExplorerEvent.CancelMove)
            val cancelled = viewModel.state.value
            assertFalse(cancelled.moveMode)
            assertTrue(cancelled.moveItems.isEmpty())
            // Legacy only clears moveStartPath when cancelling after navigating elsewhere.
            assertEquals("//drive", cancelled.moveStartPath)
        }

    @Test
    fun searchEventsFilterRestoreAndExitSearchWithLegacyEffects() =
        runTest {
            val alpha = file("Alpha.txt", "Alpha.txt")
            val alpine = file("Alpine.txt", "Alpine.txt")
            val beta = file("Beta.txt", "Beta.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(alpha, alpine, beta), silent = false)

            viewModel.onEvent(ExplorerEvent.ItemLongClicked(alpha))
            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertTrue(viewModel.state.value.searchMode)
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())

            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("al"))
            assertEquals(
                listOf("Alpha.txt", "Alpine.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )
            assertTrue(
                viewModel.state.value.selectedItems
                    .isEmpty(),
            )
            assertEquals("al", viewModel.state.value.searchString)

            viewModel.onEvent(ExplorerEvent.SearchClearClicked(queryEmpty = false))
            assertEquals(
                listOf("Alpha.txt", "Alpine.txt", "Beta.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )
            assertTrue(viewModel.state.value.searchMode)
            assertEquals(
                listOf(ExplorerEffect.SetSearchQuery(""), ExplorerEffect.HideSearchKeyboard),
                viewModel.effects.take(2).toList(),
            )

            viewModel.onEvent(ExplorerEvent.SearchClearClicked(queryEmpty = true))
            val exited = viewModel.state.value
            assertFalse(exited.searchMode)
            assertEquals("", exited.searchString)
            assertEquals(3, exited.items.size)
            assertEquals(ExplorerEffect.HideSearch, viewModel.effects.first())

            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = false))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("be"))
            assertEquals(
                listOf("Beta.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )
            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = false))
            assertEquals(
                listOf(ExplorerEffect.HideSearch, ExplorerEffect.SetSearchQuery("")),
                viewModel.effects.take(2).toList(),
            )
        }

    @Test
    fun directoryNavigationBreadcrumbCacheAndBackRestoreScrollPosition() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val rootFile = file("z.txt", "z.txt")
            val child = file("child.txt", "folder/child.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder, rootFile), silent = false)
            val folderPosition =
                viewModel.state.value.items
                    .indexOf(folder)

            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, folderPosition))
            assertEquals("folder", viewModel.state.value.currentPath)
            assertEquals(listOf("//drive"), viewModel.state.value.pathStack)
            assertEquals(
                listOf(
                    ExplorerBreadcrumb("My Drive", "//drive"),
                    ExplorerBreadcrumb("folder", "folder"),
                ),
                viewModel.state.value.breadcrumbs,
            )
            assertTrue(viewModel.state.value.loading)
            assertFalse(viewModel.state.value.initialized)
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.ReplaceBreadcrumbs(viewModel.state.value.breadcrumbs),
                    ExplorerEffect.LoadDirectory("drive", "folder", false, false, 2),
                ),
                viewModel.effects.take(3).toList(),
            )

            viewModel.onDirectoryLoaded("folder", listOf(child), silent = false)
            assertEquals(listOf(child), viewModel.state.value.items)

            viewModel.onEvent(ExplorerEvent.BreadcrumbClicked("//drive"))
            val rootState = viewModel.state.value
            assertEquals("//drive", rootState.currentPath)
            assertTrue(rootState.pathStack.isEmpty())
            assertEquals(listOf("folder", "z.txt"), rootState.items.map { it.name })
            assertTrue(rootState.initialized)
            assertFalse(rootState.loading)
            assertEquals(folderPosition, rootState.scrollPosition)
            assertEquals(10, rootState.scrollOffset)
            assertEquals(1, rootState.scrollToken)
            assertEquals(
                listOf(
                    ExplorerEffect.CloseFab,
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.ReplaceBreadcrumbs(listOf(ExplorerBreadcrumb("My Drive", "//drive"))),
                ),
                viewModel.effects.take(3).toList(),
            )

            val rootPosition = rootState.items.indexOf(folder)
            viewModel.onEvent(ExplorerEvent.ContentChanged(listOf("folder"), remoteName = "drive"))
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, rootPosition))
            viewModel.effects.take(3).toList()
            viewModel.onDirectoryLoaded("folder", listOf(child), silent = false)
            assertTrue(viewModel.onBackPressed())
            val backState = viewModel.state.value
            assertEquals("//drive", backState.currentPath)
            assertTrue(backState.pathStack.isEmpty())
            assertEquals(listOf(ExplorerBreadcrumb("My Drive", "//drive")), backState.breadcrumbs)
            assertEquals(rootPosition, backState.scrollPosition)
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.ReplaceBreadcrumbs(listOf(ExplorerBreadcrumb("My Drive", "//drive"))),
                ),
                viewModel.effects.take(3).toList(),
            )
            assertFalse(viewModel.onBackPressed())
        }

    @Test
    fun backPrecedenceClearsSelectionSearchAndFabBeforePathStack() =
        runTest {
            val a = file("a.txt", "a.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(a), silent = false)

            viewModel.onEvent(ExplorerEvent.ItemLongClicked(a))
            assertTrue(viewModel.onBackPressed())
            assertTrue(
                viewModel.state.value.selectedItems
                    .isEmpty(),
            )

            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            viewModel.effects.first()
            assertTrue(viewModel.onBackPressed())
            assertFalse(viewModel.state.value.searchMode)
            assertEquals(ExplorerEffect.HideSearch, viewModel.effects.first())

            assertTrue(viewModel.onBackPressed(fabOpen = true))
            assertEquals(ExplorerEffect.CloseFab, viewModel.effects.first())
            assertFalse(viewModel.onBackPressed())
        }

    @Test
    fun backInMoveModeCancelsMoveBeforeNavigatingParentOrLeaving() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val rootFile = file("a.txt", "a.txt")
            val child = file("child.txt", "folder/child.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder, rootFile), silent = false)

            viewModel.onEvent(ExplorerEvent.MoveRequested(listOf(rootFile)))
            assertTrue(viewModel.state.value.moveMode)
            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            viewModel.effects.take(3).toList()
            viewModel.onDirectoryLoaded("folder", listOf(child), silent = false)
            assertEquals("folder", viewModel.state.value.currentPath)

            assertTrue(viewModel.onBackPressed())
            val cancelled = viewModel.state.value
            assertFalse(cancelled.moveMode)
            assertTrue(cancelled.moveItems.isEmpty())
            assertEquals("//drive", cancelled.currentPath)
            assertEquals(listOf("folder", "a.txt"), cancelled.items.map { it.name })
            assertEquals(listOf(ExplorerBreadcrumb("My Drive", "//drive")), cancelled.breadcrumbs)
            assertTrue(cancelled.pathStack.isEmpty())
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.ReplaceBreadcrumbs(listOf(ExplorerBreadcrumb("My Drive", "//drive"))),
                ),
                viewModel.effects.take(2).toList(),
            )

            viewModel.onEvent(ExplorerEvent.MoveRequested(listOf(rootFile)))
            assertTrue(viewModel.state.value.moveMode)
            assertTrue(viewModel.onBackPressed())
            assertFalse(viewModel.state.value.moveMode)
            assertFalse(viewModel.onBackPressed())
        }

    @Test
    fun cancelMoveRestoresCachedStartDirectoryAndBreadcrumbs() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val rootFile = file("a.txt", "a.txt")
            val child = file("child.txt", "folder/child.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder, rootFile), silent = false)

            viewModel.onEvent(ExplorerEvent.MoveRequested(listOf(rootFile)))
            assertTrue(viewModel.state.value.moveMode)
            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            assertEquals("folder", viewModel.state.value.currentPath)
            assertEquals(
                3,
                viewModel.effects
                    .take(3)
                    .toList()
                    .size,
            )
            viewModel.onDirectoryLoaded("folder", listOf(child), silent = false)

            viewModel.onEvent(ExplorerEvent.CancelMove)
            val state = viewModel.state.value
            assertEquals("//drive", state.currentPath)
            assertFalse(state.moveMode)
            assertTrue(state.moveItems.isEmpty())
            assertTrue(state.selectedItems.isEmpty())
            assertNull(state.moveStartPath)
            assertEquals(listOf("folder", "a.txt"), state.items.map { it.name })
            assertTrue(state.pathStack.isEmpty())
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.ReplaceBreadcrumbs(listOf(ExplorerBreadcrumb("My Drive", "//drive"))),
                ),
                viewModel.effects.take(2).toList(),
            )
        }

    @Test
    fun confirmMoveQueuesItemsWithDestinationAndSourceParent() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val rootFile = file("a.txt", "a.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder, rootFile), silent = false)

            viewModel.onEvent(ExplorerEvent.MoveRequested(listOf(rootFile)))
            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            assertEquals(
                3,
                viewModel.effects
                    .take(3)
                    .toList()
                    .size,
            )
            viewModel.onDirectoryLoaded("folder", listOf(file("child.txt", "folder/child.txt")), silent = false)
            viewModel.onEvent(ExplorerEvent.ConfirmMove)
            val state = viewModel.state.value
            assertFalse(state.moveMode)
            assertTrue(state.moveItems.isEmpty())
            assertEquals(
                listOf(
                    ExplorerEffect.QueueMove(
                        items = listOf(rootFile),
                        destinationPath = "folder",
                        sourceParentPath = "//drive",
                    ),
                    ExplorerEffect.ShowToast(ExplorerToast.MOVING_INFO),
                ),
                viewModel.effects.take(2).toList(),
            )
        }

    @Test
    fun cancelMoveWithoutNavigationPreservesExistingSourceError() =
        runTest {
            val rootFile = file("a.txt", "a.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(rootFile), silent = false)

            viewModel.onEvent(ExplorerEvent.MoveRequested(listOf(rootFile)))
            viewModel.onDirectoryLoaded("//drive", null, silent = false)
            assertEquals(ExplorerDirectoryError.GENERIC, viewModel.state.value.directoryError)

            viewModel.onEvent(ExplorerEvent.CancelMove)
            val state = viewModel.state.value
            assertFalse(state.moveMode)
            assertTrue(state.moveItems.isEmpty())
            assertEquals(ExplorerDirectoryError.GENERIC, state.directoryError)
        }

    @Test
    fun cancelMoveAfterFailedDestinationRestoresCachedSourceAndClearsError() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val rootFile = file("a.txt", "a.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder, rootFile), silent = false)

            viewModel.onEvent(ExplorerEvent.MoveRequested(listOf(rootFile)))
            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            viewModel.effects.take(3).toList()
            viewModel.onDirectoryLoaded("folder", null, silent = false)
            assertEquals(ExplorerEffect.ShowDirectoryError, viewModel.effects.first())
            assertEquals(ExplorerDirectoryError.GENERIC, viewModel.state.value.directoryError)

            viewModel.onEvent(ExplorerEvent.CancelMove)
            val state = viewModel.state.value
            assertEquals("//drive", state.currentPath)
            assertFalse(state.moveMode)
            assertTrue(state.moveItems.isEmpty())
            assertNull(state.directoryError)
            assertFalse(state.loading)
            assertTrue(state.initialized)
            assertEquals(listOf("folder", "a.txt"), state.items.map { it.name })
            assertEquals(listOf(ExplorerBreadcrumb("My Drive", "//drive")), state.breadcrumbs)
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.ReplaceBreadcrumbs(listOf(ExplorerBreadcrumb("My Drive", "//drive"))),
                ),
                viewModel.effects.take(2).toList(),
            )
        }

    @Test
    fun backAfterFailedDestinationRestoresCachedSourceAndClearsError() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val rootFile = file("a.txt", "a.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder, rootFile), silent = false)

            viewModel.onEvent(ExplorerEvent.MoveRequested(listOf(rootFile)))
            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            viewModel.effects.take(3).toList()
            viewModel.onDirectoryLoaded("folder", null, silent = false)
            assertEquals(ExplorerEffect.ShowDirectoryError, viewModel.effects.first())
            assertEquals(ExplorerDirectoryError.GENERIC, viewModel.state.value.directoryError)

            assertTrue(viewModel.onBackPressed())
            val state = viewModel.state.value
            assertEquals("//drive", state.currentPath)
            assertFalse(state.moveMode)
            assertTrue(state.moveItems.isEmpty())
            assertNull(state.directoryError)
            assertFalse(state.loading)
            assertEquals(listOf("folder", "a.txt"), state.items.map { it.name })
            assertEquals(listOf(ExplorerBreadcrumb("My Drive", "//drive")), state.breadcrumbs)
        }

    @Test
    fun confirmMoveIsGuardedForFailedDestinationAndWorksAfterRetry() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val rootFile = file("a.txt", "a.txt")
            val child = file("child.txt", "folder/child.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder, rootFile), silent = false)

            viewModel.onEvent(ExplorerEvent.MoveRequested(listOf(rootFile)))
            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            viewModel.effects.take(3).toList()
            viewModel.onDirectoryLoaded("folder", null, silent = false)
            assertEquals(ExplorerEffect.ShowDirectoryError, viewModel.effects.first())

            viewModel.onEvent(ExplorerEvent.ConfirmMove)
            val failed = viewModel.state.value
            assertTrue(failed.moveMode)
            assertEquals(listOf(rootFile), failed.moveItems)
            assertEquals(ExplorerDirectoryError.GENERIC, failed.directoryError)
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(ExplorerEvent.Refresh)
            assertTrue(viewModel.state.value.loading)
            assertNull(viewModel.state.value.directoryError)
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.LoadDirectory("drive", "folder", false, false, 3),
                ),
                viewModel.effects.take(2).toList(),
            )

            viewModel.onDirectoryLoaded("folder", listOf(child), silent = false)
            val loaded = viewModel.state.value
            assertFalse(loaded.loading)
            assertNull(loaded.directoryError)
            assertEquals(listOf(child), loaded.items)

            viewModel.onEvent(ExplorerEvent.ConfirmMove)
            assertFalse(viewModel.state.value.moveMode)
            assertEquals(
                listOf(
                    ExplorerEffect.QueueMove(
                        items = listOf(rootFile),
                        destinationPath = "folder",
                        sourceParentPath = "//drive",
                    ),
                    ExplorerEffect.ShowToast(ExplorerToast.MOVING_INFO),
                ),
                viewModel.effects.take(2).toList(),
            )
        }

    @Test
    fun deleteDownloadUploadAndSyncEventsEmitQueueContracts() =
        runTest {
            val item = file("a.txt", "a.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(item), silent = false)

            viewModel.onEvent(ExplorerEvent.ItemLongClicked(item))
            viewModel.onEvent(ExplorerEvent.DeleteSelected)
            assertEquals(ExplorerEffect.ShowDeleteDialog(listOf(item)), viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.DeleteConfirmed(listOf(item)))
            assertTrue(
                viewModel.state.value.selectedItems
                    .isEmpty(),
            )
            assertEquals(
                listOf(
                    ExplorerEffect.QueueDelete(listOf(item), "//drive"),
                    ExplorerEffect.ShowToast(ExplorerToast.DELETING_INFO),
                ),
                viewModel.effects.take(2).toList(),
            )

            viewModel.onEvent(ExplorerEvent.ItemLongClicked(item))
            viewModel.onEvent(ExplorerEvent.DownloadSelected)
            assertEquals(listOf(item), viewModel.state.value.downloadList)
            assertEquals(ExplorerEffect.LaunchDownloadPicker, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.DownloadCancelled)
            assertTrue(
                viewModel.state.value.downloadList
                    .isEmpty(),
            )
            assertEquals(listOf(item), viewModel.state.value.selectedItems)

            viewModel.onEvent(ExplorerEvent.DownloadSelected)
            assertEquals(ExplorerEffect.LaunchDownloadPicker, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.DownloadDestinationSelected("/tmp/out"))
            assertTrue(
                viewModel.state.value.selectedItems
                    .isEmpty(),
            )
            assertTrue(
                viewModel.state.value.downloadList
                    .isEmpty(),
            )
            assertEquals(
                ExplorerEffect.QueueDownloads(listOf(item), "/tmp/out"),
                viewModel.effects.first(),
            )

            viewModel.onEvent(ExplorerEvent.UploadRequested)
            assertEquals(ExplorerEffect.LaunchUploadPicker, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.UploadFilesSelected(listOf("/tmp/a.txt", "/tmp/b.txt")))
            assertEquals(
                ExplorerEffect.QueueUploads(listOf("/tmp/a.txt", "/tmp/b.txt"), "//drive"),
                viewModel.effects.first(),
            )

            viewModel.onEvent(ExplorerEvent.SyncRequested("folder"))
            assertEquals("folder", viewModel.state.value.syncRemotePath)
            assertEquals(ExplorerEffect.ShowSyncDialog("folder"), viewModel.effects.first())
            viewModel.onEvent(
                ExplorerEvent.SyncDirectionSelected(SyncDirectionObject.SYNC_REMOTE_TO_LOCAL),
            )
            assertEquals(
                SyncDirectionObject.SYNC_REMOTE_TO_LOCAL,
                viewModel.state.value.syncDirection,
            )
            assertEquals(ExplorerEffect.LaunchSyncPicker, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SyncDestinationSelected("/tmp/local"))
            assertEquals(
                ExplorerEffect.QueueSync(
                    remoteName = "drive",
                    localPath = "/tmp/local",
                    direction = SyncDirectionObject.SYNC_REMOTE_TO_LOCAL,
                    remotePath = "folder",
                    syncTarget =
                        SyncRemoteTarget.create(
                            remoteName = "drive",
                            rootMode = false,
                            relativeSegments = listOf("folder"),
                        ),
                ),
                viewModel.effects.first(),
            )
        }

    @Test
    fun mutationsEmitWorkEffectsReplayAfterRotationAndReloadOrInvalidateCache() =
        runTest {
            val viewModel = prepareLoaded()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )

            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )

            viewModel.onDirectoryLoaded("//drive", emptyList(), silent = false)
            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(ExplorerEvent.CreateFolderSubmitted("   "))
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(ExplorerEvent.CreateFolderSubmitted("child"))
            assertTrue(viewModel.state.value.loading)
            val makeDirectory = viewModel.effects.first() as ExplorerEffect.MakeDirectory
            assertEquals("child", makeDirectory.newPath)
            assertEquals("//drive", makeDirectory.pathWhenStarted)
            assertTrue(makeDirectory.requestId > 0)
            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = "//drive",
                    requestId = makeDirectory.requestId,
                    mutation = ExplorerMutation.MAKE_DIRECTORY,
                    success = true,
                ),
            )
            assertEquals(
                listOf(
                    ExplorerEffect.ShowToast(ExplorerToast.FOLDER_CREATED),
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, true, 3),
                ),
                viewModel.effects.take(3).toList(),
            )
            assertTrue(viewModel.state.value.loading)

            val item = file("a.txt", "a.txt")
            viewModel.onDirectoryLoaded("//drive", listOf(item), silent = true)
            viewModel.onEvent(ExplorerEvent.RenameRequested(item))
            assertEquals(
                "a.txt",
                viewModel.state.value.renameItem
                    ?.name,
            )
            assertEquals(ExplorerEffect.ShowRenameDialog("a.txt"), viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.RenameSubmitted("a.txt"))
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
            viewModel.onEvent(ExplorerEvent.RenameSubmitted("b.txt"))
            assertNull(viewModel.state.value.renameItem)
            val renameEffect = viewModel.effects.first() as ExplorerEffect.RenameFile
            assertEquals("a.txt", renameEffect.oldPath)
            assertEquals("b.txt", renameEffect.newPath)
            assertEquals("//drive", renameEffect.pathWhenStarted)
            assertTrue(renameEffect.requestId > 0)
            viewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = "//drive",
                    requestId = renameEffect.requestId,
                    mutation = ExplorerMutation.RENAME,
                    success = false,
                ),
            )
            assertEquals(
                listOf(
                    ExplorerEffect.ShowToast(ExplorerToast.RENAME_FAILED),
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, true, 5),
                ),
                viewModel.effects.take(3).toList(),
            )
        }

    @Test
    fun contentChangedReloadsCurrentPathAndInvalidatesOtherCachedDirectories() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val rootFile = file("a.txt", "a.txt")
            val child = file("child.txt", "folder/child.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder, rootFile), silent = false)

            viewModel.onEvent(ExplorerEvent.ContentChanged(listOf("//drive"), remoteName = "drive"))
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, true, 2),
                ),
                viewModel.effects.take(2).toList(),
            )
            viewModel.onDirectoryLoaded("//drive", listOf(folder, rootFile), silent = true)

            viewModel.onEvent(ExplorerEvent.ContentChanged(listOf("/other"), remoteName = "drive"))
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            assertEquals(
                3,
                viewModel.effects
                    .take(3)
                    .toList()
                    .size,
            )
            viewModel.onDirectoryLoaded("folder", listOf(child), silent = false)
            viewModel.onEvent(ExplorerEvent.ContentChanged(listOf("//drive", null), remoteName = "drive"))
            assertFalse(viewModel.state.value.loading)
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(ExplorerEvent.BreadcrumbClicked("//drive"))
            val state = viewModel.state.value
            assertEquals("//drive", state.currentPath)
            assertTrue(state.loading)
            assertEquals(
                listOf(
                    ExplorerEffect.CloseFab,
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.ReplaceBreadcrumbs(listOf(ExplorerBreadcrumb("My Drive", "//drive"))),
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 4),
                ),
                viewModel.effects.take(4).toList(),
            )
        }

    @Test
    fun goToRootAndHomeClearCacheAndPersistPreference() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder), silent = false)
            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            viewModel.effects.take(3).toList()
            viewModel.onDirectoryLoaded("folder", emptyList(), silent = false)

            viewModel.onEvent(ExplorerEvent.GoToRoot(isSetAsDefault = true))
            val state = viewModel.state.value
            assertEquals("//drive", state.currentPath)
            assertTrue(state.pathStack.isEmpty())
            assertEquals(listOf(ExplorerBreadcrumb("My Drive", "//drive")), state.breadcrumbs)
            assertTrue(state.startAtRoot)
            assertTrue(state.items.isEmpty())
            assertFalse(state.initialized)
            assertTrue(state.loading)
            assertEquals(
                listOf(
                    ExplorerEffect.ReplaceBreadcrumbs(listOf(ExplorerBreadcrumb("My Drive", "//drive"))),
                    ExplorerEffect.LoadDirectory("drive", "//drive", true, false, 3),
                    ExplorerEffect.SaveGoToPreference(startAtRoot = true, isSetAsDefault = true),
                ),
                viewModel.effects.take(3).toList(),
            )

            viewModel.onEvent(ExplorerEvent.GoToHome(isSetAsDefault = false))
            val home = viewModel.state.value
            assertFalse(home.startAtRoot)
            assertEquals(
                listOf(
                    ExplorerEffect.ReplaceBreadcrumbs(listOf(ExplorerBreadcrumb("My Drive", "//drive"))),
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 4),
                    ExplorerEffect.SaveGoToPreference(startAtRoot = false, isSetAsDefault = false),
                ),
                viewModel.effects.take(3).toList(),
            )
        }

    @Test
    fun goToWhileSearchingEmitsSearchExitEffectsBeforeNavigation() =
        runTest {
            val item = file("Alpha.txt", "Alpha.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(item), silent = false)

            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("Alpha"))
            viewModel.onEvent(ExplorerEvent.GoToRoot(isSetAsDefault = false))
            val state = viewModel.state.value
            assertFalse(state.searchMode)
            assertEquals("", state.searchString)
            assertEquals(
                listOf(
                    ExplorerEffect.HideSearch,
                    ExplorerEffect.SetSearchQuery(""),
                    ExplorerEffect.ReplaceBreadcrumbs(
                        listOf(ExplorerBreadcrumb("My Drive", "//drive")),
                    ),
                    ExplorerEffect.LoadDirectory("drive", "//drive", true, false, 2),
                    ExplorerEffect.SaveGoToPreference(startAtRoot = true, isSetAsDefault = false),
                ),
                viewModel.effects.take(5).toList(),
            )

            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.GoToHome(isSetAsDefault = false))
            assertEquals(
                listOf(
                    ExplorerEffect.HideSearch,
                    ExplorerEffect.ReplaceBreadcrumbs(
                        listOf(ExplorerBreadcrumb("My Drive", "//drive")),
                    ),
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 3),
                    ExplorerEffect.SaveGoToPreference(startAtRoot = false, isSetAsDefault = false),
                ),
                viewModel.effects.take(4).toList(),
            )
        }

    @Test
    fun menuDialogAndDisplayEventsForwardEffectsAndUpdateSettings() =
        runTest {
            val item = file("a.txt", "a.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()

            viewModel.onEvent(ExplorerEvent.SetDisplaySettings(true, true, 5_000_000L))
            assertTrue(viewModel.state.value.thumbnailsVisible)
            assertTrue(viewModel.state.value.wrapFileNames)
            assertEquals(5_000_000L, viewModel.state.value.thumbnailSizeLimit)

            viewModel.onEvent(ExplorerEvent.SortDialogRequested)
            assertEquals(
                ExplorerEffect.ShowSortDialog(SortOrder.ALPHA_ASCENDING),
                viewModel.effects.first(),
            )
            viewModel.onEvent(ExplorerEvent.NewFolderDialogRequested)
            assertEquals(ExplorerEffect.ShowNewFolderDialog, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.ServeDialogRequested)
            assertEquals(ExplorerEffect.ShowServeDialog, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.GoToDialogRequested)
            assertEquals(ExplorerEffect.ShowGoToDialog, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.EmptyTrashRequested)
            assertEquals(ExplorerEffect.ShowEmptyTrashDialog, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.EmptyTrashConfirmed)
            assertEquals(ExplorerEffect.EmptyTrash, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.EmptyTrashFinished(success = false))
            assertEquals(ExplorerEffect.ShowToast(ExplorerToast.TRASH_EMPTY_FAILED), viewModel.effects.first())

            viewModel.onEvent(ExplorerEvent.ItemOptionsClicked(item))
            assertEquals(ExplorerEffect.ShowFileMenu(item), viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.LinkRequested("a.txt"))
            assertEquals(ExplorerEffect.GenerateLink("a.txt"), viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.PropertiesRequested(item))
            assertEquals(ExplorerEffect.ShowFileProperties(item), viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.OpenAsDialogRequested(item))
            assertEquals(ExplorerEffect.ShowOpenAsDialog(item), viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.OpenAsOptionSelected(item, ExplorerOpenMode.IMAGE))
            assertEquals(ExplorerEffect.OpenFile(item, ExplorerOpenMode.IMAGE), viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.FileServeRequested(item))
            assertEquals(ExplorerEffect.ShowFileServeDialog(item), viewModel.effects.first())

            viewModel.onEvent(ExplorerEvent.ItemClicked(item, 0))
            assertEquals(ExplorerEffect.OpenFile(item), viewModel.effects.first())
        }

    @Test
    fun claimListingRejectsReplayedInstancesAndAcceptsNewListings() {
        val viewModel = viewModel()
        val listing =
            DirectoryViewModel.Listing(
                remote = "drive",
                path = "//drive",
                silent = false,
                loading = false,
                items = emptyList(),
            )
        assertTrue(viewModel.claimListing(listing))
        assertFalse(viewModel.claimListing(listing))
        assertTrue(
            viewModel.claimListing(
                DirectoryViewModel.Listing(
                    remote = "drive",
                    path = "//drive",
                    silent = false,
                    loading = false,
                    items = emptyList(),
                ),
            ),
        )
    }

    @Test
    fun onStartRefreshesExpiredCacheAndSavesLegacySnapshot() =
        runTest {
            var now = 0L
            val viewModel = ExplorerViewModel(Dispatchers.Unconfined, now = { now })
            val folder = file("folder", "folder", isDir = true)
            val item = file("a.txt", "a.txt")
            viewModel.initialize(start())
            assertEquals(ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1), viewModel.effects.first())
            viewModel.onDirectoryLoaded("//drive", listOf(folder, item), silent = false)
            viewModel.onEvent(ExplorerEvent.ItemLongClicked(item))
            now = 6 * 60 * 1000L

            viewModel.onStart()
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, true, 2),
                ),
                viewModel.effects.take(2).toList(),
            )

            val snapshot = viewModel.snapshotForSave()
            assertEquals("//drive", snapshot.path)
            assertEquals(listOf("folder", "a.txt"), snapshot.items.map { it.name })
            assertEquals(listOf(item), snapshot.selectedItems)
            assertEquals(0, snapshot.syncDirection)
            assertFalse(snapshot.moveMode)
        }

    @Test
    fun breadcrumbClickWhileSearchingCommitsExitOnCurrentAndParentPaths() =
        runTest {
            val folder = file("folder", "folder", isDir = true)
            val alpha = file("Alpha.txt", "folder/Alpha.txt")
            val beta = file("Beta.txt", "folder/Beta.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder), silent = false)
            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            viewModel.effects.take(3).toList()
            viewModel.onDirectoryLoaded("folder", listOf(alpha, beta), silent = false)

            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("Alpha"))
            assertEquals(
                listOf("Alpha.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )
            assertTrue(viewModel.state.value.searchMode)

            viewModel.onEvent(ExplorerEvent.BreadcrumbClicked("folder"))
            val exited = viewModel.state.value
            assertEquals("folder", exited.currentPath)
            assertFalse(exited.searchMode)
            assertEquals("", exited.searchString)
            assertEquals(listOf("Alpha.txt", "Beta.txt"), exited.items.map { it.name })
            assertEquals(
                listOf(
                    ExplorerEffect.CloseFab,
                    ExplorerEffect.HideSearch,
                    ExplorerEffect.SetSearchQuery(""),
                ),
                viewModel.effects.take(3).toList(),
            )
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("Beta"))
            assertEquals(
                listOf("Beta.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )

            viewModel.onEvent(ExplorerEvent.BreadcrumbClicked("//drive"))
            val parent = viewModel.state.value
            assertEquals("//drive", parent.currentPath)
            assertFalse(parent.searchMode)
            assertEquals("", parent.searchString)
            assertEquals(listOf("folder"), parent.items.map { it.name })
            assertTrue(parent.initialized)
            assertFalse(parent.loading)
            assertEquals(
                listOf(
                    ExplorerEffect.CloseFab,
                    ExplorerEffect.HideSearch,
                    ExplorerEffect.SetSearchQuery(""),
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.ReplaceBreadcrumbs(
                        listOf(ExplorerBreadcrumb("My Drive", "//drive")),
                    ),
                ),
                viewModel.effects.take(5).toList(),
            )
        }

    @Test
    fun directoryLoadKeepsLoadingAndSnapshotCoherentUntilSortedCommit() =
        runTest {
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(start(sortOrder = SortOrder.MOD_TIME_DESCENDING))
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            val b = file("b.txt", "b.txt", modTime = "2026-06-03T00:00:00Z")
            val a = file("a.txt", "a.txt", modTime = "2026-06-01T00:00:00Z")

            viewModel.onDirectoryLoaded("//drive", listOf(a, b), silent = false)
            val mid = viewModel.state.value
            assertTrue(mid.loading)
            assertFalse(mid.initialized)
            assertTrue(mid.items.isEmpty())
            val midSnapshot = viewModel.snapshotForSave()
            assertEquals("//drive", midSnapshot.path)
            assertTrue(midSnapshot.items.isEmpty())

            testScheduler.advanceUntilIdle()
            val done = viewModel.state.value
            assertFalse(done.loading)
            assertTrue(done.initialized)
            assertEquals(listOf("b.txt", "a.txt"), done.items.map { it.name })
            assertEquals(SortOrder.MOD_TIME_ASCENDING, done.sortOrder)
            val doneSnapshot = viewModel.snapshotForSave()
            assertEquals(listOf("b.txt", "a.txt"), doneSnapshot.items.map { it.name })
        }

    @Test
    fun saveDuringOffMainRefreshKeepsCommittedContentUntilNewListingCommits() =
        runTest {
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(start(sortOrder = SortOrder.MOD_TIME_DESCENDING))
            viewModel.effects.first()
            val old = file("old.txt", "old.txt", modTime = "2026-06-01T00:00:00Z")
            viewModel.onDirectoryLoaded("//drive", listOf(old), silent = false)
            testScheduler.advanceUntilIdle()

            val fresh = file("fresh.txt", "fresh.txt", modTime = "2026-06-05T00:00:00Z")
            viewModel.onDirectoryLoaded("//drive", listOf(fresh), silent = true)
            val mid = viewModel.state.value
            assertTrue(mid.loading)
            assertEquals(listOf("old.txt"), mid.items.map { it.name })
            val midSnapshot = viewModel.snapshotForSave()
            assertTrue(midSnapshot.items.isEmpty())
            val restored = viewModel()
            restored.initialize(start(path = "//drive", items = midSnapshot.items))
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                restored.effects.first(),
            )

            testScheduler.advanceUntilIdle()
            val done = viewModel.state.value
            assertFalse(done.loading)
            assertEquals(listOf("fresh.txt"), done.items.map { it.name })
            assertEquals(listOf("fresh.txt"), viewModel.snapshotForSave().items.map { it.name })
        }

    @Test
    fun sortSelectedWinsOverInFlightDirectoryAndCachedSorts() =
        runTest {
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(start(sortOrder = SortOrder.ALPHA_ASCENDING))
            viewModel.effects.first()
            val folder = file("folder", "folder", isDir = true, size = 1)
            val a = file("a.txt", "a.txt", size = 5)
            val b = file("b.txt", "b.txt", size = 20)
            viewModel.onDirectoryLoaded("//drive", listOf(folder, a, b), silent = false)
            testScheduler.advanceUntilIdle()

            val freshSmall = file("fresh-small.txt", "fresh-small.txt", size = 2)
            val freshLarge = file("fresh-large.txt", "fresh-large.txt", size = 30)
            viewModel.onDirectoryLoaded("//drive", listOf(freshSmall, freshLarge), silent = true)
            assertTrue(viewModel.state.value.loading)

            viewModel.onEvent(
                ExplorerEvent.SortSelected(R.id.radio_sort_size, R.id.radio_sort_descending),
            )
            assertEquals(SortOrder.SIZE_DESCENDING, viewModel.state.value.sortOrder)
            assertEquals(
                ExplorerEffect.SaveSortOrder(SortOrder.SIZE_DESCENDING),
                viewModel.effects.first(),
            )
            testScheduler.advanceUntilIdle()
            val sorted = viewModel.state.value
            assertFalse(sorted.loading)
            assertTrue(sorted.initialized)
            assertEquals(SortOrder.SIZE_DESCENDING, sorted.sortOrder)
            assertEquals(listOf("fresh-large.txt", "fresh-small.txt"), sorted.items.map { it.name })
            assertEquals(
                listOf("fresh-large.txt", "fresh-small.txt"),
                viewModel.snapshotForSave().items.map { it.name },
            )
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun sortSelectedWinsOverInFlightCachedSort() =
        runTest {
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(start(sortOrder = SortOrder.ALPHA_ASCENDING))
            viewModel.effects.first()
            val folder = file("folder", "folder", isDir = true, size = 1)
            val a = file("a.txt", "a.txt", size = 5)
            val b = file("b.txt", "b.txt", size = 20)
            viewModel.onDirectoryLoaded("//drive", listOf(folder, a, b), silent = false)
            testScheduler.advanceUntilIdle()

            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            viewModel.effects.take(3).toList()
            viewModel.onDirectoryLoaded(
                "folder",
                listOf(file("child.txt", "folder/child.txt", size = 3)),
                silent = false,
            )
            testScheduler.advanceUntilIdle()

            viewModel.onEvent(ExplorerEvent.BreadcrumbClicked("//drive"))
            assertEquals("//drive", viewModel.state.value.currentPath)
            assertEquals(
                listOf(ExplorerEffect.CloseFab, ExplorerEffect.CancelListing),
                viewModel.effects.take(2).toList(),
            )
            assertEquals(
                ExplorerEffect.ReplaceBreadcrumbs(
                    listOf(ExplorerBreadcrumb("My Drive", "//drive")),
                ),
                viewModel.effects.first(),
            )
            viewModel.onEvent(
                ExplorerEvent.SortSelected(R.id.radio_sort_size, R.id.radio_sort_ascending),
            )
            assertEquals(
                ExplorerEffect.SaveSortOrder(SortOrder.SIZE_ASCENDING),
                viewModel.effects.first(),
            )
            testScheduler.advanceUntilIdle()
            val cachedSorted = viewModel.state.value
            assertFalse(cachedSorted.loading)
            assertEquals(SortOrder.SIZE_ASCENDING, cachedSorted.sortOrder)
            assertEquals(listOf("folder", "a.txt", "b.txt"), cachedSorted.items.map { it.name })
            assertEquals(
                listOf("folder", "a.txt", "b.txt"),
                viewModel.snapshotForSave().items.map { it.name },
            )
        }

    @Test
    fun cachedSortBeforeSilentFailureDoesNotRefreshTimestamp() =
        runTest {
            var now = 0L
            val gated = GatedStandardDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(gated, now = { now }, searchDebounceMillis = 0L)
            val folder = file("folder", "folder", isDir = true)
            val beta = file("beta.txt", "beta.txt", size = 20)
            val alpha = file("alpha.txt", "alpha.txt", size = 10)
            viewModel.initialize(start(sortOrder = SortOrder.ALPHA_ASCENDING))
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded("//drive", listOf(folder, beta, alpha), silent = false)
            testScheduler.advanceUntilIdle()
            val loaded = viewModel.state.value
            assertEquals(
                listOf("folder", "alpha.txt", "beta.txt"),
                loaded.items.map { it.name },
            )

            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            val openEffects = viewModel.effects.take(3).toList()
            assertEquals(3, openEffects.size)
            viewModel.onDirectoryLoaded("folder", emptyList(), silent = false)
            testScheduler.advanceUntilIdle()

            now = 10 * 60 * 1000L
            gated.gated = true
            viewModel.onEvent(ExplorerEvent.BreadcrumbClicked("//drive"))
            val cachedEffects = viewModel.effects.take(3).toList()
            assertEquals(3, cachedEffects.size)
            testScheduler.runCurrent()
            assertTrue(gated.queuedCount > 0)
            assertTrue(viewModel.state.value.loading)

            gated.releaseAll()
            testScheduler.advanceUntilIdle()
            val sorted = viewModel.state.value
            assertTrue(sorted.loading)
            assertEquals(
                listOf("folder", "alpha.txt", "beta.txt"),
                sorted.items.map { it.name },
            )

            viewModel.onDirectoryLoaded("//drive", null, silent = true)
            val failed = viewModel.state.value
            assertFalse(failed.loading)
            assertEquals(
                listOf("folder", "alpha.txt", "beta.txt"),
                failed.items.map { it.name },
            )

            viewModel.onStart()
            assertTrue(viewModel.state.value.loading)
            val reload = viewModel.effects.take(2).toList()
            assertEquals(ExplorerEffect.CancelListing, reload[0])
            val load = reload[1] as ExplorerEffect.LoadDirectory
            assertEquals("//drive", load.path)
            assertTrue(load.silent)
        }

    @Test
    fun sortSelectedAfterExpiredCachedFailureDoesNotRefreshTimestamp() =
        runTest {
            var now = 0L
            val gated = GatedStandardDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(gated, now = { now }, searchDebounceMillis = 0L)
            val folder = file("folder", "folder", isDir = true)
            val beta = file("beta.txt", "beta.txt", size = 20)
            val alpha = file("alpha.txt", "alpha.txt", size = 10)
            viewModel.initialize(start(sortOrder = SortOrder.ALPHA_ASCENDING))
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded("//drive", listOf(folder, beta, alpha), silent = false)
            testScheduler.advanceUntilIdle()
            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            val openEffects = viewModel.effects.take(3).toList()
            assertEquals(3, openEffects.size)
            viewModel.onDirectoryLoaded("folder", emptyList(), silent = false)
            testScheduler.advanceUntilIdle()

            now = 10 * 60 * 1000L
            gated.gated = true
            viewModel.onEvent(ExplorerEvent.BreadcrumbClicked("//drive"))
            val cachedSortEffects = viewModel.effects.take(3).toList()
            assertEquals(3, cachedSortEffects.size)
            testScheduler.runCurrent()
            assertTrue(gated.queuedCount > 0)
            viewModel.onDirectoryLoaded("//drive", null, silent = true)
            assertFalse(viewModel.state.value.loading)
            gated.releaseAll()
            testScheduler.advanceUntilIdle()

            viewModel.onEvent(
                ExplorerEvent.SortSelected(R.id.radio_sort_size, R.id.radio_sort_descending),
            )
            assertEquals(
                ExplorerEffect.SaveSortOrder(SortOrder.SIZE_DESCENDING),
                viewModel.effects.first(),
            )
            testScheduler.advanceUntilIdle()
            val sorted = viewModel.state.value
            assertEquals(SortOrder.SIZE_DESCENDING, sorted.sortOrder)
            assertEquals(
                listOf("folder", "beta.txt", "alpha.txt"),
                sorted.items.map { it.name },
            )

            viewModel.onStart()
            assertTrue(viewModel.state.value.loading)
            val reload = viewModel.effects.take(2).toList()
            assertEquals(ExplorerEffect.CancelListing, reload[0])
            val load = reload[1] as ExplorerEffect.LoadDirectory
            assertEquals("//drive", load.path)
            assertTrue(load.silent)
        }

    @Test
    fun contentChangedIgnoresOtherRemotesButHandlesMatchingRemote() =
        runTest {
            val item = file("a.txt", "a.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(item), silent = false)

            viewModel.onEvent(
                ExplorerEvent.ContentChanged(listOf("//drive"), remoteName = null),
            )
            assertFalse(viewModel.state.value.loading)
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(
                ExplorerEvent.ContentChanged(listOf("//drive"), remoteName = "other"),
            )
            assertFalse(viewModel.state.value.loading)
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(
                ExplorerEvent.ContentChanged(listOf("//drive"), remoteName = "drive"),
            )
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, true, 2),
                ),
                viewModel.effects.take(2).toList(),
            )
        }

    @Test
    fun unconsumedLoadEffectIsNotDuplicatedAfterViewRecreation() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(start())
            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun unconsumedMutationIsDeliveredOnceAndConsumedMutationIsNeverReplayed() =
        runTest {
            val viewModel = prepareLoaded()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded("//drive", emptyList(), silent = false)
            viewModel.onEvent(ExplorerEvent.CreateFolderSubmitted("one"))
            val expected = ExplorerEffect.MakeDirectory("one", "//drive", requestId = 2)
            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertEquals(expected, viewModel.effects.first())
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun consumedRenameEffectIsNeverReplayedAcrossViewRecreation() =
        runTest {
            val item = file("a.txt", "a.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(item), silent = false)
            viewModel.onEvent(ExplorerEvent.RenameRequested(item))
            assertEquals(ExplorerEffect.ShowRenameDialog("a.txt"), viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.RenameSubmitted("b.txt"))
            val rename = viewModel.effects.first() as ExplorerEffect.RenameFile
            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
            viewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = "//drive",
                    requestId = rename.requestId,
                    mutation = ExplorerMutation.RENAME,
                    success = true,
                ),
            )
            assertEquals(
                ExplorerEffect.ShowToast(ExplorerToast.FILE_RENAMED),
                viewModel.effects.first(),
            )
        }

    @Test
    fun overlappingMutationsAreSerializedAndStaleFinishesIgnored() =
        runTest {
            val viewModel = prepareLoaded()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded("//drive", emptyList(), silent = false)
            viewModel.onEvent(ExplorerEvent.CreateFolderSubmitted("one"))
            val firstEffect = viewModel.effects.first() as ExplorerEffect.MakeDirectory
            assertEquals("one", firstEffect.newPath)
            assertTrue(firstEffect.requestId > 0)

            viewModel.onEvent(ExplorerEvent.CreateFolderSubmitted("two"))
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = "//drive",
                    mutation = ExplorerMutation.MAKE_DIRECTORY,
                    success = true,
                    requestId = firstEffect.requestId + 99,
                ),
            )
            assertTrue(viewModel.state.value.loading)
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = "//drive",
                    mutation = ExplorerMutation.MAKE_DIRECTORY,
                    success = true,
                    requestId = firstEffect.requestId,
                ),
            )
            val afterFinish = viewModel.effects.take(4).toList()
            assertEquals(ExplorerEffect.ShowToast(ExplorerToast.FOLDER_CREATED), afterFinish[0])
            assertEquals(ExplorerEffect.CancelListing, afterFinish[1])
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, true, 4),
                afterFinish[2],
            )
            val secondEffect = afterFinish[3] as ExplorerEffect.MakeDirectory
            assertEquals("two", secondEffect.newPath)
            assertTrue(secondEffect.requestId > firstEffect.requestId)

            viewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = "//drive",
                    mutation = ExplorerMutation.MAKE_DIRECTORY,
                    success = true,
                    requestId = firstEffect.requestId,
                ),
            )
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, true, 4),
                viewModel.effects.first(),
            )
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun claimedListingSuppressesPendingLoadReplay() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(start())
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            val listing =
                DirectoryViewModel.Listing(
                    remote = "drive",
                    path = "//drive",
                    silent = false,
                    loading = true,
                )
            assertTrue(viewModel.claimListing(listing))
            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun refreshSearchQueryChangeDuringFollowUpFilterCommitsTerminalState() =
        runTest {
            val gated = GatedStandardDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(gated, searchDebounceMillis = 0L)
            viewModel.initialize(start(sortOrder = SortOrder.ALPHA_ASCENDING))
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(file("alpha-old.txt", "alpha-old.txt"), file("beta-old.txt", "beta-old.txt")),
                silent = false,
            )
            testScheduler.advanceUntilIdle()
            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("alpha"))
            testScheduler.advanceUntilIdle()
            assertEquals(
                listOf("alpha-old.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )

            gated.gated = true
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(file("beta-new.txt", "beta-new.txt"), file("alpha-new.txt", "alpha-new.txt")),
                silent = true,
            )
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("new"))
            gated.releaseOne()
            testScheduler.runCurrent()
            assertTrue(viewModel.state.value.loading)
            assertTrue(viewModel.state.value.initialized)

            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("alpha"))
            gated.releaseAll()
            testScheduler.advanceUntilIdle()
            val state = viewModel.state.value
            assertFalse(state.loading)
            assertTrue(state.initialized)
            assertEquals(SortOrder.ALPHA_ASCENDING, state.sortOrder)
            assertEquals(listOf("alpha-new.txt"), state.items.map { it.name })
            assertEquals(
                listOf("alpha-new.txt", "beta-new.txt"),
                viewModel.snapshotForSave().items.map { it.name },
            )
        }

    @Test
    fun refreshSearchExitDuringFollowUpFilterCommitsTerminalState() =
        runTest {
            val gated = GatedStandardDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(gated, searchDebounceMillis = 0L)
            viewModel.initialize(start(sortOrder = SortOrder.ALPHA_ASCENDING))
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(file("alpha-old.txt", "alpha-old.txt"), file("beta-old.txt", "beta-old.txt")),
                silent = false,
            )
            testScheduler.advanceUntilIdle()
            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("alpha"))
            testScheduler.advanceUntilIdle()

            gated.gated = true
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(file("beta-new.txt", "beta-new.txt"), file("alpha-new.txt", "alpha-new.txt")),
                silent = true,
            )
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("new"))
            gated.releaseOne()
            testScheduler.runCurrent()
            assertTrue(viewModel.state.value.loading)
            assertTrue(viewModel.state.value.initialized)

            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = false))
            gated.releaseAll()
            testScheduler.advanceUntilIdle()
            val state = viewModel.state.value
            assertFalse(state.loading)
            assertTrue(state.initialized)
            assertFalse(state.searchMode)
            assertEquals(SortOrder.ALPHA_ASCENDING, state.sortOrder)
            assertEquals(listOf("alpha-new.txt", "beta-new.txt"), state.items.map { it.name })
        }

    @Test
    fun sortSelectedDuringFollowUpRefreshFilterWinsAndCommitsTerminalState() =
        runTest {
            val gated = GatedStandardDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(gated, searchDebounceMillis = 0L)
            viewModel.initialize(start(sortOrder = SortOrder.ALPHA_ASCENDING))
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(file("alpha-old.txt", "alpha-old.txt"), file("beta-old.txt", "beta-old.txt")),
                silent = false,
            )
            testScheduler.advanceUntilIdle()
            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("alpha"))
            testScheduler.advanceUntilIdle()

            gated.gated = true
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(
                    file("alpha-new.txt", "alpha-new.txt", size = 10),
                    file("beta-new.txt", "beta-new.txt", size = 30),
                ),
                silent = true,
            )
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("new"))
            gated.releaseOne()
            testScheduler.runCurrent()
            assertTrue(viewModel.state.value.loading)

            viewModel.onEvent(
                ExplorerEvent.SortSelected(R.id.radio_sort_size, R.id.radio_sort_descending),
            )
            assertEquals(
                ExplorerEffect.SaveSortOrder(SortOrder.SIZE_DESCENDING),
                viewModel.effects.first(),
            )
            gated.releaseAll()
            testScheduler.advanceUntilIdle()
            val state = viewModel.state.value
            assertFalse(state.loading)
            assertTrue(state.initialized)
            assertEquals(SortOrder.SIZE_DESCENDING, state.sortOrder)
            assertEquals(listOf("beta-new.txt", "alpha-new.txt"), state.items.map { it.name })
            assertEquals(
                listOf("beta-new.txt", "alpha-new.txt"),
                viewModel.snapshotForSave().items.map { it.name },
            )
        }

    @Test
    fun sortSelectedPendingBranchHandlesQueryChangeDuringFollowUpFilter() =
        runTest {
            val gated = GatedStandardDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(gated, searchDebounceMillis = 0L)
            viewModel.initialize(start(sortOrder = SortOrder.ALPHA_ASCENDING))
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(file("alpha-old.txt", "alpha-old.txt"), file("beta-old.txt", "beta-old.txt")),
                silent = false,
            )
            testScheduler.advanceUntilIdle()
            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("alpha"))
            testScheduler.advanceUntilIdle()

            gated.gated = true
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(
                    file("alpha-new.txt", "alpha-new.txt", size = 10),
                    file("beta-new.txt", "beta-new.txt", size = 30),
                ),
                silent = true,
            )
            viewModel.onEvent(
                ExplorerEvent.SortSelected(R.id.radio_sort_size, R.id.radio_sort_descending),
            )
            assertEquals(
                ExplorerEffect.SaveSortOrder(SortOrder.SIZE_DESCENDING),
                viewModel.effects.first(),
            )
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("new"))
            gated.releaseOne()
            testScheduler.runCurrent()
            gated.releaseOne()
            testScheduler.runCurrent()
            assertTrue(viewModel.state.value.loading)

            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("alpha"))
            gated.releaseAll()
            testScheduler.advanceUntilIdle()
            val state = viewModel.state.value
            assertFalse(state.loading)
            assertTrue(state.initialized)
            assertEquals(SortOrder.SIZE_DESCENDING, state.sortOrder)
            assertEquals(listOf("alpha-new.txt"), state.items.map { it.name })
        }

    @Test
    fun sortSelectedPendingBranchHandlesSearchExitDuringFollowUpFilter() =
        runTest {
            val gated = GatedStandardDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(gated, searchDebounceMillis = 0L)
            viewModel.initialize(start(sortOrder = SortOrder.ALPHA_ASCENDING))
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(file("alpha-old.txt", "alpha-old.txt"), file("beta-old.txt", "beta-old.txt")),
                silent = false,
            )
            testScheduler.advanceUntilIdle()
            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("alpha"))
            testScheduler.advanceUntilIdle()

            gated.gated = true
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(
                    file("alpha-new.txt", "alpha-new.txt", size = 10),
                    file("beta-new.txt", "beta-new.txt", size = 30),
                ),
                silent = true,
            )
            viewModel.onEvent(
                ExplorerEvent.SortSelected(R.id.radio_sort_size, R.id.radio_sort_descending),
            )
            assertEquals(
                ExplorerEffect.SaveSortOrder(SortOrder.SIZE_DESCENDING),
                viewModel.effects.first(),
            )
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("new"))
            gated.releaseOne()
            testScheduler.runCurrent()
            gated.releaseOne()
            testScheduler.runCurrent()
            assertTrue(viewModel.state.value.loading)

            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = false))
            gated.releaseAll()
            testScheduler.advanceUntilIdle()
            val state = viewModel.state.value
            assertFalse(state.loading)
            assertTrue(state.initialized)
            assertFalse(state.searchMode)
            assertEquals(SortOrder.SIZE_DESCENDING, state.sortOrder)
            assertEquals(listOf("beta-new.txt", "alpha-new.txt"), state.items.map { it.name })
        }

    @Test
    fun cachedSortCommitsSortTokenWhenSearchExitsDuringFollowUpFilter() =
        runTest {
            val gated = GatedStandardDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(gated, searchDebounceMillis = 0L)
            val folder = file("folder", "folder", isDir = true, modTime = "2026-06-03T00:00:00Z")
            val early = file("alpha.txt", "alpha.txt", modTime = "2026-06-01T00:00:00Z")
            val late = file("beta.txt", "beta.txt", modTime = "2026-06-02T00:00:00Z")
            viewModel.initialize(start(sortOrder = SortOrder.MOD_TIME_DESCENDING))
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded("//drive", listOf(early, late, folder), silent = false)
            testScheduler.advanceUntilIdle()
            assertEquals(SortOrder.MOD_TIME_ASCENDING, viewModel.state.value.sortOrder)

            viewModel.onEvent(ExplorerEvent.ItemClicked(folder, 0))
            assertEquals(
                3,
                viewModel.effects
                    .take(3)
                    .toList()
                    .size,
            )
            viewModel.onDirectoryLoaded("folder", emptyList(), silent = false)
            testScheduler.advanceUntilIdle()

            gated.gated = true
            viewModel.onEvent(ExplorerEvent.BreadcrumbClicked("//drive"))
            assertEquals(
                3,
                viewModel.effects
                    .take(3)
                    .toList()
                    .size,
            )
            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("a"))
            gated.releaseOne()
            testScheduler.runCurrent()
            assertFalse(viewModel.state.value.loading)

            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = false))
            gated.releaseAll()
            testScheduler.advanceUntilIdle()
            val state = viewModel.state.value
            assertFalse(state.loading)
            assertTrue(state.initialized)
            assertFalse(state.searchMode)
            assertEquals(SortOrder.MOD_TIME_ASCENDING, state.sortOrder)
            assertEquals(listOf("folder", "beta.txt", "alpha.txt"), state.items.map { it.path })
        }

    @Test
    fun searchQueryChangesDebounceAndCoalesceBeforeFiltering() =
        runTest {
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(start(sortOrder = SortOrder.ALPHA_ASCENDING))
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            val alpha = file("Alpha.txt", "Alpha.txt")
            val beta = file("Beta.txt", "Beta.txt")
            viewModel.onDirectoryLoaded("//drive", listOf(alpha, beta), silent = false)
            testScheduler.advanceUntilIdle()
            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())

            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("be"))
            testScheduler.advanceTimeBy(100)
            testScheduler.runCurrent()
            assertEquals(
                listOf("Alpha.txt", "Beta.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )

            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("al"))
            testScheduler.advanceTimeBy(ExplorerSearchController.DEFAULT_SEARCH_DEBOUNCE_MILLIS - 1)
            testScheduler.runCurrent()
            assertEquals("al", viewModel.state.value.searchString)
            assertEquals(
                listOf("Alpha.txt", "Beta.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )

            testScheduler.advanceTimeBy(1)
            testScheduler.runCurrent()
            assertEquals(
                listOf("Alpha.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )
        }

    @Test
    fun emptySearchQuerySkipsDebounceAndRestoresContent() =
        runTest {
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(start(sortOrder = SortOrder.ALPHA_ASCENDING))
            viewModel.effects.first()
            val alpha = file("Alpha.txt", "Alpha.txt")
            val beta = file("Beta.txt", "Beta.txt")
            viewModel.onDirectoryLoaded("//drive", listOf(alpha, beta), silent = false)
            testScheduler.advanceUntilIdle()
            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("al"))
            testScheduler.advanceTimeBy(ExplorerSearchController.DEFAULT_SEARCH_DEBOUNCE_MILLIS)
            testScheduler.runCurrent()
            assertEquals(
                listOf("Alpha.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )

            viewModel.onEvent(ExplorerEvent.SearchQueryChanged(""))
            testScheduler.runCurrent()
            assertEquals("", viewModel.state.value.searchString)
            assertEquals(
                listOf("Alpha.txt", "Beta.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )
        }

    @Test
    fun sortSelectedDuringSearchDebounceAppliesPendingQuery() =
        runTest {
            val sortDispatcher = StandardTestDispatcher(testScheduler)
            val viewModel = ExplorerViewModel(sortDispatcher)
            viewModel.initialize(start(sortOrder = SortOrder.ALPHA_ASCENDING))
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            val alpha = file("Alpha.txt", "Alpha.txt")
            val beta = file("Beta.txt", "Beta.txt")
            viewModel.onDirectoryLoaded("//drive", listOf(alpha, beta), silent = false)
            testScheduler.advanceUntilIdle()
            viewModel.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
            viewModel.onEvent(ExplorerEvent.SearchQueryChanged("be"))
            testScheduler.advanceTimeBy(ExplorerSearchController.DEFAULT_SEARCH_DEBOUNCE_MILLIS - 1)
            testScheduler.runCurrent()
            assertEquals("be", viewModel.state.value.searchString)
            assertEquals(
                listOf("Alpha.txt", "Beta.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )

            viewModel.onEvent(
                ExplorerEvent.SortSelected(R.id.radio_sort_name, R.id.radio_sort_descending),
            )
            assertEquals(
                ExplorerEffect.SaveSortOrder(SortOrder.ALPHA_DESCENDING),
                viewModel.effects.first(),
            )
            testScheduler.advanceUntilIdle()
            val state = viewModel.state.value
            assertEquals(SortOrder.ALPHA_DESCENDING, state.sortOrder)
            assertEquals("be", state.searchString)
            assertEquals(
                listOf("Beta.txt"),
                state.items.map { it.name },
            )
            assertEquals(
                listOf("Beta.txt", "Alpha.txt"),
                viewModel.snapshotForSave().items.map { it.name },
            )

            testScheduler.advanceTimeBy(ExplorerSearchController.DEFAULT_SEARCH_DEBOUNCE_MILLIS)
            testScheduler.advanceUntilIdle()
            assertEquals(
                listOf("Beta.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )
        }

    @Test
    fun mutationFinishedRequiresActiveNonZeroRequestIdAndCopyCarriesId() =
        runTest {
            val viewModel = prepareLoaded()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded("//drive", emptyList(), silent = false)
            viewModel.onEvent(ExplorerEvent.CreateFolderSubmitted("one"))
            val effect = viewModel.effects.first() as ExplorerEffect.MakeDirectory
            assertEquals("one", effect.newPath)
            assertTrue(effect.requestId > 0)
            assertEquals(effect.requestId, effect.copy().requestId)

            viewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = "//drive",
                    requestId = 0,
                    mutation = ExplorerMutation.MAKE_DIRECTORY,
                    success = true,
                ),
            )
            assertTrue(viewModel.state.value.loading)
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = "//drive",
                    requestId = effect.requestId + 1,
                    mutation = ExplorerMutation.MAKE_DIRECTORY,
                    success = true,
                ),
            )
            assertTrue(viewModel.state.value.loading)
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = "//drive",
                    requestId = effect.requestId,
                    mutation = ExplorerMutation.MAKE_DIRECTORY,
                    success = true,
                ),
            )
            assertEquals(
                ExplorerEffect.ShowToast(ExplorerToast.FOLDER_CREATED),
                viewModel.effects.first(),
            )
        }

    @Test
    fun consumedReloadReplaysWhileQueuedMutationIsNotReplayedAfterRotation() =
        runTest {
            val viewModel = prepareLoaded()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false, 1),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded("//drive", emptyList(), silent = false)
            viewModel.onEvent(ExplorerEvent.CreateFolderSubmitted("one"))
            val first = viewModel.effects.first() as ExplorerEffect.MakeDirectory
            viewModel.onEvent(ExplorerEvent.CreateFolderSubmitted("two"))
            viewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = "//drive",
                    requestId = first.requestId,
                    mutation = ExplorerMutation.MAKE_DIRECTORY,
                    success = true,
                ),
            )
            val emitted = viewModel.effects.take(4).toList()
            assertEquals(ExplorerEffect.ShowToast(ExplorerToast.FOLDER_CREATED), emitted[0])
            assertEquals(ExplorerEffect.CancelListing, emitted[1])
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, true, 4),
                emitted[2],
            )
            val second = emitted[3] as ExplorerEffect.MakeDirectory
            assertEquals("two", second.newPath)
            assertTrue(second.requestId > first.requestId)

            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, true, 4),
                viewModel.effects.first(),
            )
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }
}
