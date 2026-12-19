package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEffect
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerRestoredState
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerStartState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@Suppress("LargeClass")
@RunWith(RobolectricTestRunner::class)
class RemoteFolderPickerViewModelTest {
    private val remote = RemoteItem("drive", "drive")

    private fun testViewModel(): RemoteFolderPickerViewModel =
        RemoteFolderPickerViewModel(
            sortDispatcher = Dispatchers.Unconfined,
            searchDebounceMillis = 0L,
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

    private fun file(
        name: String,
        path: String,
        isDir: Boolean = false,
        size: Long = 10,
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

    private fun startState(
        initialPath: String = "/",
        sortOrder: Int = SortOrder.ALPHA_ASCENDING,
        startAtRoot: Boolean = false,
        restored: RemoteFolderPickerRestoredState? = null,
        loadDirectory: Boolean = true,
    ) = RemoteFolderPickerStartState(
        remoteName = remote.name,
        remoteDisplayName = "My Drive",
        initialPath = initialPath,
        sortOrder = sortOrder,
        startAtRoot = startAtRoot,
        restored = restored,
        loadDirectory = loadDirectory,
    )

    @Test
    fun thumbnailAndWrapSettingsUpdateReactiveState() {
        val viewModel = testViewModel()
        val initial = viewModel.state.value
        assertFalse(initial.thumbnailsVisible)
        assertEquals(SettingsSnapshot().thumbnailSizeLimit, initial.thumbnailSizeLimit)
        assertTrue(initial.wrapFileNames)

        viewModel.setDisplaySettings(
            wrapFileNames = false,
            thumbnailsVisible = true,
            thumbnailSizeLimit = 5_000_000L,
        )

        val updated = viewModel.state.value
        assertTrue(updated.thumbnailsVisible)
        assertEquals(5_000_000L, updated.thumbnailSizeLimit)
        assertFalse(updated.wrapFileNames)
    }

    @Test
    fun initializeNormalizesInitialPathAndEmitsLoad() =
        runTest {
            val viewModel = testViewModel()
            viewModel.initialize(
                startState(
                    initialPath = "/drive/a/b",
                    sortOrder = SortOrder.MOD_TIME_ASCENDING,
                    startAtRoot = true,
                ),
            )
            val state = viewModel.state.value
            assertEquals("//drive/a/b", state.currentPath)
            assertEquals(listOf("//drive", "//drive/a"), state.pathStack)
            assertEquals(
                listOf(
                    ca.pkay.rcloneexplorer.ui
                        .RemoteFolderPickerBreadcrumb("My Drive", "//drive"),
                    ca.pkay.rcloneexplorer.ui
                        .RemoteFolderPickerBreadcrumb("a", "//drive/a"),
                    ca.pkay.rcloneexplorer.ui
                        .RemoteFolderPickerBreadcrumb("b", "//drive/a/b"),
                ),
                state.breadcrumbs,
            )
            assertEquals(SortOrder.MOD_TIME_ASCENDING, state.sortOrder)
            assertTrue(state.startAtRoot)
            assertTrue(state.loading)
            assertFalse(state.initialized)
            assertEquals(
                RemoteFolderPickerEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "//drive/a/b",
                    startAtRoot = true,
                    silent = false,
                ),
                viewModel.effects.first(),
            )

            viewModel.initialize(startState(initialPath = "/other"))
            assertEquals("//drive/a/b", viewModel.state.value.currentPath)
        }

    @Test
    fun initializeWithoutLoadWaitsForGoToSelection() =
        runTest {
            val viewModel = testViewModel()
            viewModel.initialize(startState(initialPath = "/", loadDirectory = false))
            val state = viewModel.state.value
            assertEquals("//drive", state.currentPath)
            assertFalse(state.loading)
            assertFalse(state.initialized)
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })
        }

    @Test
    fun restoredContentSearchAndSelectionSkipListing() =
        runTest {
            val viewModel = testViewModel()
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "folder/photo.txt")
            viewModel.initialize(
                startState(
                    restored =
                        RemoteFolderPickerRestoredState(
                            path = "//drive/folder",
                            items = listOf(folder, photo),
                            searchMode = true,
                            searchString = "ph",
                            selectedItems = listOf(photo),
                            startAtRoot = true,
                        ),
                ),
            )
            val state = viewModel.state.value
            assertEquals("//drive/folder", state.currentPath)
            assertEquals(listOf(photo), state.items)
            assertTrue(state.searchMode)
            assertEquals("ph", state.searchString)
            assertEquals(listOf(photo), state.selectedItems)
            assertTrue(state.initialized)
            assertFalse(state.loading)
            assertTrue(state.startAtRoot)
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })
        }

    @Test
    fun restoredPathWithoutContentLoadsAndAppliesSavedSelection() =
        runTest {
            val viewModel = testViewModel()
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "folder/photo.txt")
            viewModel.initialize(
                startState(
                    restored =
                        RemoteFolderPickerRestoredState(
                            path = "//drive/folder",
                            items = null,
                            selectedItems = listOf(folder, photo),
                            startAtRoot = true,
                        ),
                ),
            )
            assertEquals("//drive/folder", viewModel.state.value.currentPath)
            assertTrue(viewModel.state.value.loading)
            assertFalse(viewModel.state.value.initialized)
            assertEquals(
                RemoteFolderPickerEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "//drive/folder",
                    startAtRoot = true,
                    silent = false,
                ),
                viewModel.effects.first(),
            )

            viewModel.onDirectoryLoaded("folder", listOf(folder, photo), silent = false)
            val state = viewModel.state.value
            assertTrue(state.initialized)
            assertFalse(state.loading)
            assertEquals(setOf(folder, photo), state.items.toSet())
            assertEquals(setOf(folder, photo), state.selectedItems.toSet())
        }

    @Test
    fun staleListingResultIsIgnored() =
        runTest {
            val viewModel = testViewModel()
            viewModel.initialize(startState(initialPath = "//drive/folder"))
            viewModel.effects.first()

            viewModel.onDirectoryLoaded("//drive/other", listOf(file("x", "x")), silent = false)
            assertTrue(viewModel.state.value.loading)
            assertFalse(viewModel.state.value.initialized)
            assertTrue(
                viewModel.state.value.items
                    .isEmpty(),
            )

            val photo = file("photo.txt", "folder/photo.txt")
            viewModel.onDirectoryLoaded("//drive/folder", listOf(photo), silent = false)
            val state = viewModel.state.value
            assertFalse(state.loading)
            assertTrue(state.initialized)
            assertEquals(listOf(photo), state.items)
        }

    @Test
    fun directoryClickAndSelectionSemanticsMatchLegacyPicker() =
        runTest {
            val viewModel = testViewModel()
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "photo.txt")
            viewModel.initialize(startState())
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder, photo), silent = false)
            val rootItems = viewModel.state.value.items
            val folderPosition = rootItems.indexOf(folder)

            viewModel.onItemClicked(photo, rootItems.indexOf(photo))
            assertEquals("//drive", viewModel.state.value.currentPath)
            assertEquals(rootItems, viewModel.state.value.items)

            viewModel.onItemClicked(folder, folderPosition)
            assertEquals("//drive/folder", viewModel.state.value.currentPath)
            assertEquals(listOf("//drive"), viewModel.state.value.pathStack)
            assertTrue(viewModel.state.value.loading)
            assertFalse(viewModel.state.value.initialized)
            assertEquals(
                listOf(
                    RemoteFolderPickerEffect.CancelListing,
                    RemoteFolderPickerEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive/folder",
                        startAtRoot = false,
                        silent = false,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )

            viewModel.onItemLongClicked(photo)
            assertTrue(viewModel.state.value.hasSelection)
            assertEquals(listOf(photo), viewModel.state.value.selectedItems)

            viewModel.onItemClicked(folder, 0)
            assertEquals("//drive/folder", viewModel.state.value.currentPath)
            assertEquals(
                setOf(photo, folder),
                viewModel.state.value.selectedItems
                    .toSet(),
            )

            viewModel.onItemLongClicked(photo)
            viewModel.onItemLongClicked(folder)
            assertFalse(viewModel.state.value.hasSelection)
        }

    @Test
    fun confirmReturnsNormalizedSelectionResult() =
        runTest {
            val rootViewModel = testViewModel()
            rootViewModel.initialize(startState(initialPath = "/"))
            rootViewModel.effects.first()
            rootViewModel.confirm()
            assertEquals(
                RemoteFolderPickerEffect.DirectorySelected("/drive"),
                rootViewModel.effects.first(),
            )

            val nestedViewModel = testViewModel()
            nestedViewModel.initialize(startState(initialPath = "/drive/folder"))
            nestedViewModel.effects.first()
            nestedViewModel.confirm()
            assertEquals(
                RemoteFolderPickerEffect.DirectorySelected("/folder"),
                nestedViewModel.effects.first(),
            )

            val deepViewModel = testViewModel()
            deepViewModel.initialize(startState(initialPath = "//drive/a/b/"))
            deepViewModel.effects.first()
            deepViewModel.confirm()
            assertEquals(
                RemoteFolderPickerEffect.DirectorySelected("/a/b"),
                deepViewModel.effects.first(),
            )
        }

    @Test
    fun breadcrumbUsesCacheAndRestoresDirectoryPosition() =
        runTest {
            val viewModel = testViewModel()
            val file = file("z.txt", "z.txt")
            val folder = file("folder", "folder", isDir = true)
            val child = file("child.txt", "folder/child.txt")
            viewModel.initialize(startState())
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder, file), silent = false)
            val folderPosition =
                viewModel.state.value.items
                    .indexOf(folder)

            viewModel.onItemClicked(folder, folderPosition)
            viewModel.effects.take(2).toList()
            viewModel.onDirectoryLoaded("//drive/folder", listOf(child), silent = false)

            viewModel.onBreadcrumbClicked("//drive")
            val state = viewModel.state.value
            assertEquals("//drive", state.currentPath)
            assertTrue(state.pathStack.isEmpty())
            assertEquals(setOf(folder, file), state.items.toSet())
            assertFalse(state.loading)
            assertTrue(state.initialized)
            assertEquals(folderPosition, state.scrollPosition)
            assertEquals(1, state.scrollToken)
            assertEquals(RemoteFolderPickerEffect.CancelListing, viewModel.effects.first())
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })
        }

    @Test
    fun newFolderCreationShowsProgressAndRefreshesAfterCompletion() =
        runTest {
            val viewModel = testViewModel()
            viewModel.initialize(startState(initialPath = "//drive/folder"))
            viewModel.effects.first()

            viewModel.createFolder("   ")
            assertFalse(viewModel.state.value.creatingFolder)

            viewModel.createFolder("child")
            assertTrue(viewModel.state.value.creatingFolder)
            assertEquals(
                RemoteFolderPickerEffect.MakeDirectory(
                    newPath = "//drive/folder/child",
                    pathWhenStarted = "//drive/folder",
                ),
                viewModel.effects.first(),
            )

            viewModel.createFolder("ignored")
            assertTrue(viewModel.state.value.creatingFolder)
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })

            viewModel.onMakeDirectoryFinished("//drive/folder", success = true)
            assertFalse(viewModel.state.value.creatingFolder)
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                listOf(
                    RemoteFolderPickerEffect.FolderCreated,
                    RemoteFolderPickerEffect.CancelListing,
                    RemoteFolderPickerEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive/folder",
                        startAtRoot = false,
                        silent = false,
                    ),
                ),
                viewModel.effects.take(3).toList(),
            )
        }

    @Test
    fun rootFolderCreationUsesCanonicalPathAndReportsFailure() =
        runTest {
            val viewModel = testViewModel()
            viewModel.initialize(startState(initialPath = "/"))
            viewModel.effects.first()

            viewModel.createFolder("child")
            assertEquals(
                RemoteFolderPickerEffect.MakeDirectory(
                    newPath = "//drive/child",
                    pathWhenStarted = "//drive",
                ),
                viewModel.effects.first(),
            )

            viewModel.onMakeDirectoryFinished("//drive", success = false)
            assertEquals(
                listOf(
                    RemoteFolderPickerEffect.FolderCreationFailed,
                    RemoteFolderPickerEffect.CancelListing,
                    RemoteFolderPickerEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive",
                        startAtRoot = false,
                        silent = false,
                    ),
                ),
                viewModel.effects.take(3).toList(),
            )
        }

    @Test
    fun cancelledFolderCreationRefreshesOnNextStartWithoutToast() =
        runTest {
            val viewModel = testViewModel()
            viewModel.initialize(startState(initialPath = "//drive/folder"))
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive/folder", emptyList(), silent = false)
            viewModel.createFolder("child")
            viewModel.effects.first()

            viewModel.onMakeDirectoryCancelled("//drive/folder")
            assertFalse(viewModel.state.value.creatingFolder)
            assertFalse(viewModel.state.value.loading)
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })

            viewModel.onStart()
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                listOf(
                    RemoteFolderPickerEffect.CancelListing,
                    RemoteFolderPickerEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive/folder",
                        startAtRoot = false,
                        silent = true,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )
        }

    @Test
    fun refreshAndErrorsPreserveOrClearListingState() =
        runTest {
            val viewModel = testViewModel()
            val photo = file("photo.txt", "photo.txt")
            viewModel.initialize(startState())
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(photo), silent = false)
            viewModel.onItemLongClicked(photo)
            assertTrue(viewModel.state.value.hasSelection)

            viewModel.onRefresh()
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                listOf(
                    RemoteFolderPickerEffect.CancelListing,
                    RemoteFolderPickerEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive",
                        startAtRoot = false,
                        silent = true,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )

            viewModel.onDirectoryLoaded("//drive", null, silent = true)
            assertFalse(viewModel.state.value.loading)
            assertTrue(viewModel.state.value.initialized)
            assertEquals(listOf(photo), viewModel.state.value.items)
            assertEquals(listOf(photo), viewModel.state.value.selectedItems)
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })

            viewModel.onRefresh()
            viewModel.effects.take(2).toList()
            viewModel.onDirectoryLoaded("//drive", null, silent = false)
            val state = viewModel.state.value
            assertFalse(state.loading)
            assertTrue(state.initialized)
            assertTrue(state.items.isEmpty())
            assertTrue(state.selectedItems.isEmpty())
            assertEquals(RemoteFolderPickerEffect.ShowDirectoryError, viewModel.effects.first())
        }

    @Test
    fun contentChangeRefreshesCurrentPathOnly() =
        runTest {
            val viewModel = testViewModel()
            viewModel.initialize(startState(initialPath = "//drive/folder"))
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive/folder", emptyList(), silent = false)

            viewModel.onContentChanged("/drive/other", null)
            assertFalse(viewModel.state.value.loading)
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })

            viewModel.onContentChanged("/drive/folder", null)
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                listOf(
                    RemoteFolderPickerEffect.CancelListing,
                    RemoteFolderPickerEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive/folder",
                        startAtRoot = false,
                        silent = true,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )
        }

    @Test
    fun sortSelectionUpdatesVisibleItemsAndPersistsOrder() =
        runTest {
            val viewModel = RemoteFolderPickerViewModel(StandardTestDispatcher(testScheduler), scope = this)
            val beta = file("beta", "beta")
            val alpha = file("alpha", "alpha")
            viewModel.initialize(startState(sortOrder = SortOrder.ALPHA_ASCENDING))
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(beta, alpha), silent = false)
            testScheduler.advanceUntilIdle()
            assertEquals(listOf(alpha, beta), viewModel.state.value.items)

            viewModel.sortBySelection(
                R.id.radio_sort_name,
                R.id.radio_sort_descending,
            )
            testScheduler.advanceUntilIdle()
            assertEquals(listOf(beta, alpha), viewModel.state.value.items)
            assertEquals(SortOrder.ALPHA_DESCENDING, viewModel.state.value.sortOrder)
            assertEquals(
                RemoteFolderPickerEffect.SaveSortOrder(SortOrder.ALPHA_DESCENDING),
                viewModel.effects.first(),
            )
        }

    @Test
    fun searchModeFiltersAndClearsSelectionWhenItemsChange() =
        runTest {
            val viewModel = RemoteFolderPickerViewModel(StandardTestDispatcher(testScheduler), scope = this)
            val folder = file("folder", "folder", isDir = true)
            val photo = file("photo.txt", "photo.txt")
            val doc = file("doc.txt", "doc.txt")
            viewModel.initialize(startState())
            viewModel.effects.first()
            viewModel.onDirectoryLoaded("//drive", listOf(folder, photo, doc), silent = false)
            testScheduler.advanceUntilIdle()
            viewModel.onItemLongClicked(photo)

            viewModel.toggleSearch()
            assertTrue(viewModel.state.value.searchMode)
            viewModel.searchDirContent("ph")
            testScheduler.advanceUntilIdle()
            val filtered = viewModel.state.value
            assertTrue(filtered.searchMode)
            assertEquals("ph", filtered.searchString)
            assertEquals(listOf(photo), filtered.items)
            assertTrue(filtered.selectedItems.isEmpty())

            viewModel.onItemLongClicked(photo)
            assertEquals(listOf(photo), viewModel.state.value.selectedItems)
            viewModel.toggleSearch()
            val restored = viewModel.state.value
            assertFalse(restored.searchMode)
            assertNull(restored.searchString)
            assertEquals(3, restored.items.size)
            assertTrue(restored.selectedItems.isEmpty())
        }

    @Test
    fun replayedDirectoryListingFromRetainedViewModelIsClaimedOnlyOnce() {
        val viewModel = testViewModel()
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
    fun confirmInRootModeReturnsAbsoluteFilesystemRoot() =
        runTest {
            val viewModel = testViewModel()
            viewModel.initialize(startState(initialPath = "//drive", startAtRoot = true))
            viewModel.effects.first()
            viewModel.confirm()
            assertEquals(
                RemoteFolderPickerEffect.DirectorySelected("/"),
                viewModel.effects.first(),
            )

            val nested = testViewModel()
            nested.initialize(startState(initialPath = "//drive/folder", startAtRoot = true))
            nested.effects.first()
            nested.confirm()
            assertEquals(
                RemoteFolderPickerEffect.DirectorySelected("/folder"),
                nested.effects.first(),
            )
        }

    @Test
    fun goToRootAndHomeResetPathAndPersistPreference() =
        runTest {
            val viewModel = testViewModel()
            viewModel.initialize(startState(initialPath = "//drive/a/b"))
            viewModel.effects.first()
            viewModel.onItemLongClicked(file("x", "x"))

            viewModel.goToRoot(isSetAsDefault = true)
            var state = viewModel.state.value
            assertEquals("//drive", state.currentPath)
            assertTrue(state.pathStack.isEmpty())
            assertTrue(state.startAtRoot)
            assertTrue(state.loading)
            assertTrue(state.items.isEmpty())
            assertTrue(state.selectedItems.isEmpty())
            assertEquals(
                listOf(
                    RemoteFolderPickerEffect.CancelListing,
                    RemoteFolderPickerEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive",
                        startAtRoot = true,
                        silent = false,
                    ),
                    RemoteFolderPickerEffect.SaveGoToPreference(
                        startAtRoot = true,
                        isSetAsDefault = true,
                    ),
                ),
                viewModel.effects.take(3).toList(),
            )

            viewModel.goToHome(isSetAsDefault = false)
            state = viewModel.state.value
            assertFalse(state.startAtRoot)
            assertEquals(
                listOf(
                    RemoteFolderPickerEffect.CancelListing,
                    RemoteFolderPickerEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive",
                        startAtRoot = false,
                        silent = false,
                    ),
                    RemoteFolderPickerEffect.SaveGoToPreference(
                        startAtRoot = false,
                        isSetAsDefault = false,
                    ),
                ),
                viewModel.effects.take(3).toList(),
            )
        }
}
