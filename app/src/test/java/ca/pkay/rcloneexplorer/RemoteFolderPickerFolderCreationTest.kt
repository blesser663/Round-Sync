package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEffect
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerStartState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteFolderPickerFolderCreationTest {
    private val remote = RemoteItem("drive", "drive")

    private fun testViewModel(): RemoteFolderPickerViewModel =
        RemoteFolderPickerViewModel(
            sortDispatcher = Dispatchers.Unconfined,
            searchDebounceMillis = 0L,
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

    private fun startState(
        initialPath: String = "/",
        sortOrder: Int = SortOrder.ALPHA_ASCENDING,
        startAtRoot: Boolean = false,
        loadDirectory: Boolean = true,
    ) = RemoteFolderPickerStartState(
        remoteName = remote.name,
        remoteDisplayName = "My Drive",
        initialPath = initialPath,
        sortOrder = sortOrder,
        startAtRoot = startAtRoot,
        loadDirectory = loadDirectory,
    )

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
}
