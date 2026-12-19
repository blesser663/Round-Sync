package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.MainDispatcherRule
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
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

@Suppress("LargeClass")
@RunWith(RobolectricTestRunner::class)
class ShareDestinationViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val remote = RemoteItem("drive", "drive")

    private fun item(
        name: String,
        path: String,
        isDir: Boolean = false,
        size: Long = 0,
        modTime: String = "2026-06-01T00:00:00Z",
    ) = FileItem(remote, path, name, size, modTime, "text/plain", isDir, false)

    private fun viewModel() = ShareDestinationViewModel(Dispatchers.Unconfined)

    @Test
    fun restoredContentIsRenderedWithoutReloadAndRestoresBreadcrumbs() =
        runTest {
            val items =
                listOf(
                    item("b", "a/b/b", isDir = true),
                    item("a.txt", "a/b/a.txt"),
                )
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "a/b",
                    pathStack = listOf("//drive", "a"),
                    items = items,
                    sortOrder = SortOrder.MOD_TIME_ASCENDING,
                    startAtRoot = true,
                    loadDirectory = false,
                ),
            )

            val state = viewModel.state.value
            assertEquals("a/b", state.currentPath)
            assertEquals(listOf("//drive", "a"), state.pathStack)
            assertEquals(
                listOf(
                    ShareBreadcrumb("drive", "//drive"),
                    ShareBreadcrumb("a", "a"),
                    ShareBreadcrumb("b", "a/b"),
                ),
                state.breadcrumbs,
            )
            assertEquals(items, state.items)
            assertTrue(state.initialized)
            assertFalse(state.loading)
            assertEquals(SortOrder.MOD_TIME_ASCENDING, state.sortOrder)
            assertTrue(state.startAtRoot)
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })
        }

    @Test
    fun restoredPathWithoutContentRequestsLoadWithSavedStack() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "a/b",
                    pathStack = listOf("//drive", "a"),
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                    startAtRoot = true,
                    loadDirectory = true,
                ),
            )

            val state = viewModel.state.value
            assertEquals("a/b", state.currentPath)
            assertEquals(listOf("//drive", "a"), state.pathStack)
            assertTrue(state.loading)
            assertFalse(state.initialized)
            assertEquals(
                ShareDestinationEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "a/b",
                    startAtRoot = true,
                ),
                viewModel.effects.first(),
            )
        }

    @Test
    fun initializeIgnoresSecondCall() {
        val viewModel = viewModel()
        viewModel.initialize(ShareDestinationInitialState(remoteName = "drive", path = "//drive"))
        viewModel.initialize(ShareDestinationInitialState(remoteName = "other", path = "//other"))
        assertEquals("drive", viewModel.state.value.remoteName)
        assertEquals("//drive", viewModel.state.value.currentPath)
    }

    @Test
    fun directoryClickLoadsChildAndUpdatesStackBreadcrumbsForRelativePaths() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "//drive",
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                    loadDirectory = true,
                ),
            )
            val initialLoad = ShareDestinationEffect.LoadDirectory("drive", "//drive", false)
            assertEquals(initialLoad, viewModel.effects.first())
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(item("a", "a", isDir = true), item("b.txt", "b.txt")),
            )
            assertEquals(
                listOf("a", "b.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )

            viewModel.onEvent(ShareDestinationEvent.DirectoryClicked("a"))
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "a",
                        startAtRoot = false,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )
            val childState = viewModel.state.value
            assertEquals("a", childState.currentPath)
            assertEquals(listOf("//drive"), childState.pathStack)
            assertEquals(
                listOf(
                    ShareBreadcrumb("drive", "//drive"),
                    ShareBreadcrumb("a", "a"),
                ),
                childState.breadcrumbs,
            )
            assertTrue(childState.loading)
            assertFalse(childState.initialized)

            viewModel.onDirectoryLoaded("a", listOf(item("c.txt", "a/c.txt")))
            assertEquals(
                listOf("c.txt"),
                viewModel.state.value.items
                    .map { it.name },
            )
            assertTrue(viewModel.state.value.initialized)
            assertFalse(viewModel.state.value.loading)
        }

    @Test
    fun backRestoresValidCachedParentWithoutReload() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "//drive",
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                    loadDirectory = true,
                ),
            )
            viewModel.effects.first()
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(item("a", "a", isDir = true), item("b.txt", "b.txt")),
            )
            viewModel.onEvent(ShareDestinationEvent.DirectoryClicked("a"))
            viewModel.effects.take(2).toList()
            viewModel.onDirectoryLoaded("a", listOf(item("c.txt", "a/c.txt")))

            assertTrue(viewModel.onBackPressed())
            assertEquals(ShareDestinationEffect.CancelListing, viewModel.effects.first())
            val parentState = viewModel.state.value
            assertEquals("//drive", parentState.currentPath)
            assertTrue(parentState.pathStack.isEmpty())
            assertEquals(listOf(ShareBreadcrumb("drive", "//drive")), parentState.breadcrumbs)
            assertFalse(parentState.loading)
            assertTrue(parentState.initialized)
            val names =
                parentState.items
                    .map { it.name }
            assertEquals(listOf("a", "b.txt"), names)
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })
        }

    @Test
    fun backAtRootReturnsFalse() {
        val viewModel = viewModel()
        viewModel.initialize(ShareDestinationInitialState(remoteName = "drive", path = "//drive"))
        assertFalse(viewModel.onBackPressed())
        assertEquals("//drive", viewModel.state.value.currentPath)
    }

    @Test
    fun breadcrumbClickTruncatesRelativePathAndStackWithoutCrashing() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "a/b",
                    items = listOf(item("c.txt", "a/b/c.txt")),
                ),
            )
            viewModel.onEvent(ShareDestinationEvent.BreadcrumbClicked("a/b"))
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })

            viewModel.onEvent(ShareDestinationEvent.BreadcrumbClicked("a"))
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "a",
                        startAtRoot = false,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )
            val state = viewModel.state.value
            assertEquals("a", state.currentPath)
            assertEquals(listOf("//drive"), state.pathStack)
            assertEquals(
                listOf(
                    ShareBreadcrumb("drive", "//drive"),
                    ShareBreadcrumb("a", "a"),
                ),
                state.breadcrumbs,
            )
            assertTrue(state.loading)
            assertFalse(state.initialized)

            viewModel.onEvent(ShareDestinationEvent.BreadcrumbClicked("//drive"))
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive",
                        startAtRoot = false,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )
            assertEquals(emptyList<String>(), viewModel.state.value.pathStack)
            assertEquals(
                listOf(ShareBreadcrumb("drive", "//drive")),
                viewModel.state.value.breadcrumbs,
            )
        }

    @Test
    fun directoryLoadErrorShowsErrorAndClearsItems() =
        runTest {
            val path = "a"
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = path,
                    items = listOf(item("a.txt", "$path/a.txt")),
                    sortOrder = SortOrder.MOD_TIME_DESCENDING,
                ),
            )
            viewModel.onDirectoryLoaded(path, null)
            val state = viewModel.state.value
            assertTrue(state.items.isEmpty())
            assertTrue(state.initialized)
            assertFalse(state.loading)
            assertEquals(SortOrder.MOD_TIME_ASCENDING, state.sortOrder)
            assertEquals(ShareDestinationEffect.ShowDirectoryError, viewModel.effects.first())
        }

    @Test
    fun freshSftpWithoutDefaultWaitsForGoToDialogChoice() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "sftp",
                    path = "//sftp",
                    loadDirectory = false,
                ),
            )
            val state = viewModel.state.value
            assertEquals("//sftp", state.currentPath)
            assertFalse(state.loading)
            assertFalse(state.initialized)
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })

            viewModel.onEvent(ShareDestinationEvent.GoToRoot(isSetAsDefault = true))
            assertTrue(viewModel.state.value.loading)
            assertTrue(viewModel.state.value.startAtRoot)
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory(
                        remoteName = "sftp",
                        path = "//sftp",
                        startAtRoot = true,
                    ),
                    ShareDestinationEffect.SaveGoToPreference(
                        startAtRoot = true,
                        isSetAsDefault = true,
                    ),
                ),
                viewModel.effects.take(3).toList(),
            )
        }

    @Test
    fun legacySortTokenFlipIsAppliedWhenDirectoryLoads() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "//drive",
                    sortOrder = SortOrder.MOD_TIME_DESCENDING,
                    loadDirectory = true,
                ),
            )
            assertEquals(
                ShareDestinationEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "//drive",
                    startAtRoot = false,
                ),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded(
                "//drive",
                listOf(
                    item("b", "b", modTime = "2026-06-01T00:00:10Z"),
                    item("a", "a", modTime = "2026-06-01T00:00:30Z"),
                    item("c", "c", modTime = "2026-06-01T00:00:20Z"),
                ),
            )
            val state = viewModel.state.value
            assertEquals(listOf("a", "c", "b"), state.items.map { it.name })
            assertEquals(SortOrder.MOD_TIME_ASCENDING, state.sortOrder)
            assertTrue(state.initialized)
            assertFalse(state.loading)
        }

    @Test
    fun newFolderPathRulesPreserveRootAndIgnoreBlankInput() {
        val viewModel = viewModel()
        viewModel.initialize(
            ShareDestinationInitialState(
                remoteName = "drive",
                path = "a",
                items = listOf(item("b.txt", "a/b.txt")),
            ),
        )
        runTest {
            viewModel.onEvent(ShareDestinationEvent.NewFolderNameSubmitted("   "))
            assertFalse(viewModel.state.value.loading)
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })

            viewModel.onEvent(ShareDestinationEvent.NewFolderNameSubmitted(" child "))
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                ShareDestinationEffect.MakeDirectory(
                    newPath = "a/ child ",
                    pathWhenStarted = "a",
                ),
                viewModel.effects.first(),
            )

            val rootViewModel = viewModel()
            rootViewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "//drive",
                    items = listOf(item("b.txt", "b.txt")),
                ),
            )
            rootViewModel.onEvent(ShareDestinationEvent.NewFolderNameSubmitted(" child "))
            assertEquals(
                ShareDestinationEffect.MakeDirectory(
                    newPath = " child ",
                    pathWhenStarted = "//drive",
                ),
                rootViewModel.effects.first(),
            )
        }
    }

    @Test
    fun rootModeIsCarriedByConfirmAndFolderCreation() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "sftp",
                    path = "//sftp",
                    items = emptyList(),
                    startAtRoot = true,
                    initialized = true,
                ),
            )
            viewModel.onEvent(ShareDestinationEvent.NewFolderNameSubmitted("child"))
            assertEquals(
                ShareDestinationEffect.MakeDirectory(
                    newPath = "/child",
                    pathWhenStarted = "//sftp",
                    startAtRoot = true,
                ),
                viewModel.effects.first(),
            )
            viewModel.onEvent(ShareDestinationEvent.Confirm)
            assertEquals(
                ShareDestinationEffect.DestinationSelected(
                    path = "//sftp",
                    startAtRoot = true,
                ),
                viewModel.effects.first(),
            )

            viewModel.onEvent(ShareDestinationEvent.GoToHome(isSetAsDefault = false))
            viewModel.effects.take(3).toList()
            viewModel.onEvent(ShareDestinationEvent.Confirm)
            assertEquals(
                ShareDestinationEffect.DestinationSelected(
                    path = "//sftp",
                    startAtRoot = false,
                ),
                viewModel.effects.first(),
            )
        }

    @Test
    fun makeDirectoryCompletionRefreshesOnlyCurrentDirectory() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "a",
                    items = listOf(item("b.txt", "a/b.txt")),
                ),
            )
            viewModel.onEvent(ShareDestinationEvent.NewFolderNameSubmitted("child"))
            assertEquals(
                ShareDestinationEffect.MakeDirectory(
                    newPath = "a/child",
                    pathWhenStarted = "a",
                ),
                viewModel.effects.first(),
            )
            viewModel.onMakeDirectoryFinished("a")
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "a",
                        startAtRoot = false,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )

            viewModel.onEvent(ShareDestinationEvent.GoToRoot(isSetAsDefault = false))
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive",
                        startAtRoot = true,
                    ),
                    ShareDestinationEffect.SaveGoToPreference(
                        startAtRoot = true,
                        isSetAsDefault = false,
                    ),
                ),
                viewModel.effects.take(3).toList(),
            )
            viewModel.onMakeDirectoryFinished("a")
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })
        }

    @Test
    fun sortSelectedSortsOffMainAndPersistsToken() =
        runTest {
            val path = "//drive"
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = path,
                    items =
                        listOf(
                            item("b", "b", size = 20),
                            item("a", "a", size = 30),
                            item("c", "c", size = 10),
                        ),
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                ),
            )
            viewModel.onEvent(
                ShareDestinationEvent.SortSelected(
                    R.id.radio_sort_size,
                    R.id.radio_sort_descending,
                ),
            )
            val names =
                viewModel.state.value.items
                    .map { it.name }
            assertEquals(listOf("a", "b", "c"), names)
            assertEquals(SortOrder.SIZE_DESCENDING, viewModel.state.value.sortOrder)
            assertEquals(
                ShareDestinationEffect.SaveSortOrder(SortOrder.SIZE_DESCENDING),
                viewModel.effects.first(),
            )

            val emptyViewModel = viewModel()
            emptyViewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = path,
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                ),
            )
            emptyViewModel.onEvent(
                ShareDestinationEvent.SortSelected(
                    R.id.radio_sort_size,
                    R.id.radio_sort_descending,
                ),
            )
            assertEquals(SortOrder.ALPHA_ASCENDING, emptyViewModel.state.value.sortOrder)
            assertNull(withTimeoutOrNull(50) { emptyViewModel.effects.first() })
        }

    @Test
    fun cachedNavigationDoesNotExtendCachedDirectoryLifetime() =
        runTest {
            var now = 0L
            val viewModel = ShareDestinationViewModel(Dispatchers.Unconfined, now = { now })
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "//drive",
                    items =
                        listOf(
                            item("folder", "//drive/folder", isDir = true),
                            item("b.txt", "//drive/b.txt"),
                            item("a.txt", "//drive/a.txt"),
                        ),
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                ),
            )
            viewModel.onEvent(ShareDestinationEvent.DirectoryClicked("folder"))
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory("drive", "folder", false),
                ),
                viewModel.effects.take(2).toList(),
            )
            viewModel.onDirectoryLoaded(
                "folder",
                listOf(item("child.txt", "//drive/folder/child.txt")),
            )

            now = 4 * 60 * 1000L
            viewModel.onEvent(ShareDestinationEvent.NavigateUp)
            assertEquals(ShareDestinationEffect.CancelListing, viewModel.effects.first())
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })
            assertEquals("//drive", viewModel.state.value.currentPath)
            assertFalse(viewModel.state.value.loading)

            now = 6 * 60 * 1000L
            viewModel.onEvent(ShareDestinationEvent.DirectoryClicked("folder"))
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory("drive", "folder", false),
                ),
                viewModel.effects.take(2).toList(),
            )
            viewModel.onDirectoryLoaded(
                "folder",
                listOf(item("child.txt", "//drive/folder/child.txt")),
            )
            viewModel.onEvent(ShareDestinationEvent.NavigateUp)
            assertEquals(ShareDestinationEffect.CancelListing, viewModel.effects.first())
            assertEquals(
                ShareDestinationEffect.LoadDirectory("drive", "//drive", false),
                withTimeoutOrNull(50) { viewModel.effects.first() },
            )
            assertTrue(viewModel.state.value.loading)
        }

    @Test
    fun sortSelectedDoesNotExtendCachedDirectoryLifetime() =
        runTest {
            var now = 0L
            val viewModel = ShareDestinationViewModel(Dispatchers.Unconfined, now = { now })
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "//drive",
                    items =
                        listOf(
                            item("folder", "//drive/folder", isDir = true),
                            item("b.txt", "//drive/b.txt", size = 20),
                            item("a.txt", "//drive/a.txt", size = 30),
                        ),
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                ),
            )
            now = 4 * 60 * 1000L
            viewModel.onEvent(
                ShareDestinationEvent.SortSelected(
                    R.id.radio_sort_size,
                    R.id.radio_sort_descending,
                ),
            )
            assertEquals(
                ShareDestinationEffect.SaveSortOrder(SortOrder.SIZE_DESCENDING),
                viewModel.effects.first(),
            )
            assertEquals(SortOrder.SIZE_DESCENDING, viewModel.state.value.sortOrder)

            now = 6 * 60 * 1000L
            viewModel.onEvent(ShareDestinationEvent.DirectoryClicked("folder"))
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory("drive", "folder", false),
                ),
                viewModel.effects.take(2).toList(),
            )
            viewModel.onDirectoryLoaded(
                "folder",
                listOf(item("child.txt", "//drive/folder/child.txt")),
            )
            viewModel.onEvent(ShareDestinationEvent.NavigateUp)
            assertEquals(ShareDestinationEffect.CancelListing, viewModel.effects.first())
            assertEquals(
                ShareDestinationEffect.LoadDirectory("drive", "//drive", false),
                withTimeoutOrNull(50) { viewModel.effects.first() },
            )
            assertTrue(viewModel.state.value.loading)
        }

    @Test
    fun refreshKeepsVisibleItemsAndReloadsCurrentPath() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "a",
                    items = listOf(item("b.txt", "a/b.txt")),
                ),
            )
            viewModel.onEvent(ShareDestinationEvent.Refresh)
            assertTrue(viewModel.state.value.loading)
            val names =
                viewModel.state.value.items
                    .map { it.name }
            assertEquals(listOf("b.txt"), names)
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "a",
                        startAtRoot = false,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )
        }

    @Test
    fun goToRootAndHomeResetStackBreadcrumbsAndPersistPreference() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "sftp",
                    path = "a/b",
                    items = listOf(item("c.txt", "a/b/c.txt")),
                ),
            )
            viewModel.onEvent(ShareDestinationEvent.GoToRoot(isSetAsDefault = true))
            var state = viewModel.state.value
            assertEquals("//sftp", state.currentPath)
            assertTrue(state.pathStack.isEmpty())
            assertEquals(listOf(ShareBreadcrumb("sftp", "//sftp")), state.breadcrumbs)
            assertTrue(state.startAtRoot)
            assertTrue(state.loading)
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory(
                        remoteName = "sftp",
                        path = "//sftp",
                        startAtRoot = true,
                    ),
                    ShareDestinationEffect.SaveGoToPreference(
                        startAtRoot = true,
                        isSetAsDefault = true,
                    ),
                ),
                viewModel.effects.take(3).toList(),
            )

            viewModel.onEvent(ShareDestinationEvent.GoToHome(isSetAsDefault = true))
            state = viewModel.state.value
            assertEquals("//sftp", state.currentPath)
            assertFalse(state.startAtRoot)
            assertEquals(
                listOf(
                    ShareDestinationEffect.CancelListing,
                    ShareDestinationEffect.LoadDirectory(
                        remoteName = "sftp",
                        path = "//sftp",
                        startAtRoot = false,
                    ),
                    ShareDestinationEffect.SaveGoToPreference(
                        startAtRoot = false,
                        isSetAsDefault = true,
                    ),
                ),
                viewModel.effects.take(3).toList(),
            )
        }

    @Test
    fun confirmCancelAndNewFolderEmitExpectedEffects() =
        runTest {
            val viewModel = viewModel()
            viewModel.initialize(
                ShareDestinationInitialState(
                    remoteName = "drive",
                    path = "folder",
                    items = listOf(item("child", "folder/child", isDir = true)),
                ),
            )
            viewModel.onEvent(ShareDestinationEvent.NewFolder)
            viewModel.onEvent(ShareDestinationEvent.Confirm)
            viewModel.onEvent(ShareDestinationEvent.Cancel)
            assertEquals(
                listOf(
                    ShareDestinationEffect.ShowNewFolderDialog,
                    ShareDestinationEffect.DestinationSelected("folder"),
                    ShareDestinationEffect.Finish,
                ),
                viewModel.effects.take(3).toList(),
            )
        }
}
