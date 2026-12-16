@file:Suppress("LongMethod", "LongParameterList", "LargeClass")

package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.DirectoryViewModel
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.MainDispatcherRule
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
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

    private fun viewModel() = ExplorerViewModel(Dispatchers.Unconfined)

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
    fun restoredContentRestoresSearchSelectionAndMoveStateWithoutFiltering() =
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
            assertEquals(listOf(folder, photo), state.items)
            assertTrue(state.searchMode)
            assertEquals("ph", state.searchString)
            assertEquals(listOf(photo), state.selectedItems)
            assertTrue(state.initialized)
            assertFalse(state.loading)
            assertTrue(state.startAtRoot)
            assertEquals("//drive", state.moveStartPath)
            assertEquals(SyncDirectionObject.SYNC_REMOTE_TO_LOCAL, state.syncDirection)
            assertEquals("folder", state.syncRemotePath)
            assertEquals(ExplorerEffect.ShowSearch, viewModel.effects.first())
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
                ExplorerEffect.LoadDirectory("drive", "folder/sub", false, false),
                missing.effects.first(),
            )

            val empty = viewModel()
            empty.initialize(start(path = "folder", items = emptyList()))
            assertTrue(empty.state.value.loading)
            assertFalse(empty.state.value.initialized)
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "folder", false, false),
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
    fun nonSilentErrorFlipsSortTokenAndCachesEmptyDirectory() =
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
                    ExplorerEffect.LoadDirectory("drive", "folder", false, false),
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
            viewModel.onEvent(ExplorerEvent.ContentChanged(listOf("folder")))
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
                ),
                viewModel.effects.first(),
            )
        }

    @Test
    fun mutationsEmitWorkEffectsReplayAfterRotationAndReloadOrInvalidateCache() =
        runTest {
            val viewModel = prepareLoaded()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false),
                viewModel.effects.first(),
            )

            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false),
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
            val makeDirectory =
                ExplorerEffect.MakeDirectory(
                    newPath = "child",
                    pathWhenStarted = "//drive",
                )
            assertEquals(makeDirectory, viewModel.effects.first())
            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertEquals(makeDirectory, viewModel.effects.first())

            viewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = "//drive",
                    mutation = ExplorerMutation.MAKE_DIRECTORY,
                    success = true,
                ),
            )
            assertEquals(
                listOf(
                    ExplorerEffect.ShowToast(ExplorerToast.FOLDER_CREATED),
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, true),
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
            assertEquals(
                ExplorerEffect.RenameFile(
                    oldPath = "a.txt",
                    newPath = "b.txt",
                    pathWhenStarted = "//drive",
                ),
                viewModel.effects.first(),
            )
            viewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = "//drive",
                    mutation = ExplorerMutation.RENAME,
                    success = false,
                ),
            )
            assertEquals(
                listOf(
                    ExplorerEffect.ShowToast(ExplorerToast.RENAME_FAILED),
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, true),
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

            viewModel.onEvent(ExplorerEvent.ContentChanged(listOf("//drive")))
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, true),
                ),
                viewModel.effects.take(2).toList(),
            )
            viewModel.onDirectoryLoaded("//drive", listOf(folder, rootFile), silent = true)

            viewModel.onEvent(ExplorerEvent.ContentChanged(listOf("/other")))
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
            viewModel.onEvent(ExplorerEvent.ContentChanged(listOf("//drive", null)))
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
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, false),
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
                    ExplorerEffect.LoadDirectory("drive", "//drive", true, false),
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
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, false),
                    ExplorerEffect.SaveGoToPreference(startAtRoot = false, isSetAsDefault = false),
                ),
                viewModel.effects.take(3).toList(),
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
            val viewModel = ExplorerViewModel(Dispatchers.Unconfined) { now }
            val folder = file("folder", "folder", isDir = true)
            val item = file("a.txt", "a.txt")
            viewModel.initialize(start())
            assertEquals(ExplorerEffect.LoadDirectory("drive", "//drive", false, false), viewModel.effects.first())
            viewModel.onDirectoryLoaded("//drive", listOf(folder, item), silent = false)
            viewModel.onEvent(ExplorerEvent.ItemLongClicked(item))
            now = 6 * 60 * 1000L

            viewModel.onStart()
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                listOf(
                    ExplorerEffect.CancelListing,
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, true),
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
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false),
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
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false),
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
    fun contentChangedIgnoresOtherRemotesButHandlesMatchingRemote() =
        runTest {
            val item = file("a.txt", "a.txt")
            val viewModel = prepareLoaded()
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(item), silent = false)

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
                    ExplorerEffect.LoadDirectory("drive", "//drive", false, true),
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
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false),
                viewModel.effects.first(),
            )
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun unconsumedMutationIsDeliveredOnceWhileConsumedMutationReplays() =
        runTest {
            val viewModel = prepareLoaded()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false),
                viewModel.effects.first(),
            )
            viewModel.onEvent(ExplorerEvent.CreateFolderSubmitted("one"))
            val expected = ExplorerEffect.MakeDirectory("one", "//drive")
            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertEquals(expected, viewModel.effects.first())
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onViewDestroyed()
            viewModel.onViewAvailable()
            assertEquals(expected, viewModel.effects.first())
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun overlappingMutationsAreSerializedAndStaleFinishesIgnored() =
        runTest {
            val viewModel = prepareLoaded()
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false),
                viewModel.effects.first(),
            )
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
            assertEquals(firstEffect, viewModel.effects.first())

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
                ExplorerEffect.LoadDirectory("drive", "//drive", false, true),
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
            assertEquals(secondEffect, viewModel.effects.first())
        }

    @Test
    fun claimedListingSuppressesPendingLoadReplay() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(start())
            assertEquals(
                ExplorerEffect.LoadDirectory("drive", "//drive", false, false),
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
}
