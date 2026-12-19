@file:Suppress("LongMethod")

package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteDestinationViewModelTest {
    private val remote = RemoteItem("drive", "drive")

    private fun item(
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
    fun cachedNavigationDoesNotExtendCachedDirectoryLifetime() =
        runTest {
            var now = 0L
            val viewModel = RemoteDestinationViewModel(now = { now })
            viewModel.initialize(
                RemoteDestinationInitialState(
                    remoteName = "drive",
                    path = "//drive",
                    items =
                        listOf(
                            item("folder", "//drive/folder", isDir = true),
                            item("a.txt", "//drive/a.txt"),
                        ),
                ),
            )
            viewModel.onEvent(RemoteDestinationEvent.DirectoryClicked("//drive/folder"))
            assertEquals(
                listOf(
                    RemoteDestinationEffect.CancelListing,
                    RemoteDestinationEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive/folder",
                        startAtRoot = false,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )
            viewModel.onDirectoryLoaded(
                "//drive/folder",
                listOf(item("child.txt", "//drive/folder/child.txt")),
            )

            now = 4 * 60 * 1000L
            viewModel.onEvent(RemoteDestinationEvent.NavigateUp)
            assertEquals(RemoteDestinationEffect.CancelListing, viewModel.effects.first())
            assertNull(withTimeoutOrNull(50) { viewModel.effects.first() })
            assertEquals("//drive", viewModel.state.value.currentPath)
            assertFalse(viewModel.state.value.loading)

            now = 6 * 60 * 1000L
            viewModel.onEvent(RemoteDestinationEvent.DirectoryClicked("//drive/folder"))
            assertEquals(
                listOf(
                    RemoteDestinationEffect.CancelListing,
                    RemoteDestinationEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive/folder",
                        startAtRoot = false,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )
            viewModel.onDirectoryLoaded(
                "//drive/folder",
                listOf(item("child.txt", "//drive/folder/child.txt")),
            )
            viewModel.onEvent(RemoteDestinationEvent.NavigateUp)
            assertEquals(RemoteDestinationEffect.CancelListing, viewModel.effects.first())
            assertEquals(
                RemoteDestinationEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "//drive",
                    startAtRoot = false,
                ),
                withTimeoutOrNull(50) { viewModel.effects.first() },
            )
            assertTrue(viewModel.state.value.loading)
        }

    @Test
    fun initializeLoadsFreshDirectoryAndIgnoresSecondInitialization() =
        runTest {
            val viewModel = RemoteDestinationViewModel()
            viewModel.initialize(
                RemoteDestinationInitialState(
                    remoteName = "drive",
                    path = "//drive",
                    sortOrder = SortOrder.ALPHA_ASCENDING,
                    loadDirectory = true,
                ),
            )
            val state = viewModel.state.value
            assertEquals("//drive", state.currentPath)
            assertTrue(state.pathStack.isEmpty())
            assertTrue(state.loading)
            assertFalse(state.initialized)
            assertEquals(
                RemoteDestinationEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "//drive",
                    startAtRoot = false,
                ),
                viewModel.effects.first(),
            )
            viewModel.initialize(RemoteDestinationInitialState(remoteName = "other", path = "//other"))
            assertEquals("drive", viewModel.state.value.remoteName)
        }

    @Test
    fun restoredPathWithoutContentKeepsBlankInitialState() {
        val viewModel = RemoteDestinationViewModel()
        viewModel.initialize(
            RemoteDestinationInitialState(
                remoteName = "sftp",
                path = "//sftp/a/b",
                previousDirLabel = "sftp/a",
                loadDirectory = false,
            ),
        )
        val state = viewModel.state.value
        assertEquals("//sftp/a/b", state.currentPath)
        assertEquals(listOf("//sftp", "//sftp/a"), state.pathStack)
        assertEquals("sftp/a", state.previousDirLabel)
        assertFalse(state.loading)
        assertFalse(state.initialized)
    }

    @Test
    fun directoryClicksAndRestoredCacheFollowNavigationStack() =
        runTest {
            val viewModel = RemoteDestinationViewModel()
            viewModel.initialize(
                RemoteDestinationInitialState(
                    remoteName = "drive",
                    path = "//drive",
                    loadDirectory = true,
                ),
            )
            assertEquals(
                RemoteDestinationEffect.LoadDirectory(
                    remoteName = "drive",
                    path = "//drive",
                    startAtRoot = false,
                ),
                viewModel.effects.first(),
            )
            viewModel.onDirectoryLoaded("//drive", emptyList())
            assertTrue(viewModel.state.value.initialized)
            assertFalse(viewModel.state.value.loading)

            viewModel.onEvent(RemoteDestinationEvent.DirectoryClicked("//drive/folder"))
            assertEquals(
                listOf(
                    RemoteDestinationEffect.CancelListing,
                    RemoteDestinationEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive/folder",
                        startAtRoot = false,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )
            assertEquals("drive", viewModel.state.value.previousDirLabel)
            assertEquals(listOf("//drive"), viewModel.state.value.pathStack)
            assertTrue(viewModel.state.value.loading)
            assertFalse(viewModel.state.value.initialized)

            viewModel.onDirectoryLoaded("//drive/folder", emptyList())
            assertEquals("drive", viewModel.state.value.previousDirLabel)

            viewModel.onEvent(RemoteDestinationEvent.NavigateUp)
            assertEquals(RemoteDestinationEffect.CancelListing, viewModel.effects.first())
            val state = viewModel.state.value
            assertEquals("//drive", state.currentPath)
            assertTrue(state.pathStack.isEmpty())
            assertNull(state.previousDirLabel)
            assertFalse(state.loading)
            assertTrue(state.initialized)
        }

    @Test
    fun navigateUpAtRootDismissesDialog() =
        runTest {
            val viewModel = RemoteDestinationViewModel()
            viewModel.initialize(RemoteDestinationInitialState(remoteName = "drive", path = "//drive"))
            viewModel.onEvent(RemoteDestinationEvent.NavigateUp)
            assertEquals(RemoteDestinationEffect.Dismiss, viewModel.effects.first())
        }

    @Test
    fun confirmCancelAndNewFolderEmitExpectedEffects() =
        runTest {
            val viewModel = RemoteDestinationViewModel()
            viewModel.initialize(RemoteDestinationInitialState(remoteName = "drive", path = "//drive/folder"))
            viewModel.onEvent(RemoteDestinationEvent.NewFolder)
            viewModel.onEvent(RemoteDestinationEvent.Confirm)
            viewModel.onEvent(RemoteDestinationEvent.Cancel)
            assertEquals(
                listOf(
                    RemoteDestinationEffect.ShowNewFolderDialog,
                    RemoteDestinationEffect.DestinationSelected("//drive/folder"),
                    RemoteDestinationEffect.Dismiss,
                    RemoteDestinationEffect.Dismiss,
                ),
                viewModel.effects.take(4).toList(),
            )
        }

    @Test
    fun createFolderBuildsPathAndIgnoresBlankInput() =
        runTest {
            val viewModel = RemoteDestinationViewModel()
            viewModel.initialize(RemoteDestinationInitialState(remoteName = "drive", path = "//drive/folder"))
            viewModel.createFolder("   ")
            assertFalse(viewModel.state.value.loading)
            viewModel.createFolder("child")
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                RemoteDestinationEffect.MakeDirectory(
                    newPath = "//drive/folder/child",
                    pathWhenStarted = "//drive/folder",
                ),
                viewModel.effects.first(),
            )

            val rootViewModel = RemoteDestinationViewModel()
            rootViewModel.initialize(RemoteDestinationInitialState(remoteName = "drive", path = "//drive"))
            rootViewModel.createFolder(" child ")
            assertEquals(
                RemoteDestinationEffect.MakeDirectory(
                    newPath = " child ",
                    pathWhenStarted = "//drive",
                ),
                rootViewModel.effects.first(),
            )
        }

    @Test
    fun rootModeIsCarriedByConfirmAndFolderCreation() =
        runTest {
            val viewModel = RemoteDestinationViewModel()
            viewModel.initialize(
                RemoteDestinationInitialState(
                    remoteName = "sftp",
                    path = "//sftp",
                    startAtRoot = true,
                ),
            )
            viewModel.createFolder("child")
            assertEquals(
                RemoteDestinationEffect.MakeDirectory(
                    newPath = "/child",
                    pathWhenStarted = "//sftp",
                    startAtRoot = true,
                ),
                viewModel.effects.first(),
            )
            viewModel.onEvent(RemoteDestinationEvent.Confirm)
            assertEquals(
                RemoteDestinationEffect.DestinationSelected(
                    path = "//sftp",
                    startAtRoot = true,
                ),
                viewModel.effects.first(),
            )
            assertEquals(RemoteDestinationEffect.Dismiss, viewModel.effects.first())
        }

    @Test
    fun makeDirectoryCompletionRefreshesCurrentDirectory() =
        runTest {
            val viewModel = RemoteDestinationViewModel()
            viewModel.initialize(RemoteDestinationInitialState(remoteName = "drive", path = "//drive/a"))
            viewModel.createFolder("child")
            assertEquals(
                RemoteDestinationEffect.MakeDirectory(
                    newPath = "//drive/a/child",
                    pathWhenStarted = "//drive/a",
                ),
                viewModel.effects.first(),
            )
            viewModel.onMakeDirectoryFinished("//drive/a")
            assertTrue(viewModel.state.value.loading)
            assertEquals(
                listOf(
                    RemoteDestinationEffect.CancelListing,
                    RemoteDestinationEffect.LoadDirectory(
                        remoteName = "drive",
                        path = "//drive/a",
                        startAtRoot = false,
                    ),
                ),
                viewModel.effects.take(2).toList(),
            )
        }

    @Test
    fun goToRootResetsStackAndPersistsPreference() =
        runTest {
            val viewModel = RemoteDestinationViewModel()
            viewModel.initialize(
                RemoteDestinationInitialState(
                    remoteName = "sftp",
                    path = "//sftp/a/b",
                    previousDirLabel = "sftp/a",
                    loadDirectory = false,
                ),
            )
            viewModel.onEvent(RemoteDestinationEvent.GoToRoot(isSetAsDefault = true))
            val state = viewModel.state.value
            assertEquals("//sftp", state.currentPath)
            assertTrue(state.pathStack.isEmpty())
            assertNull(state.previousDirLabel)
            assertTrue(state.startAtRoot)
            assertTrue(state.loading)
            assertEquals(
                listOf(
                    RemoteDestinationEffect.CancelListing,
                    RemoteDestinationEffect.LoadDirectory(
                        remoteName = "sftp",
                        path = "//sftp",
                        startAtRoot = true,
                    ),
                    RemoteDestinationEffect.SaveGoToPreference(
                        startAtRoot = true,
                        isSetAsDefault = true,
                    ),
                ),
                viewModel.effects.take(3).toList(),
            )
        }

    @Test
    fun goToHomeClearsRootFlagAndPersistsPreference() =
        runTest {
            val viewModel = RemoteDestinationViewModel()
            viewModel.initialize(
                RemoteDestinationInitialState(
                    remoteName = "sftp",
                    path = "//sftp/a",
                    startAtRoot = true,
                    loadDirectory = false,
                ),
            )
            viewModel.onEvent(RemoteDestinationEvent.GoToHome(isSetAsDefault = true))
            val state = viewModel.state.value
            assertEquals("//sftp", state.currentPath)
            assertFalse(state.startAtRoot)
            assertEquals(
                listOf(
                    RemoteDestinationEffect.CancelListing,
                    RemoteDestinationEffect.LoadDirectory(
                        remoteName = "sftp",
                        path = "//sftp",
                        startAtRoot = false,
                    ),
                    RemoteDestinationEffect.SaveGoToPreference(
                        startAtRoot = false,
                        isSetAsDefault = true,
                    ),
                ),
                viewModel.effects.take(3).toList(),
            )
        }
}
