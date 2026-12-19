package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.DirectoryListingError
import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.MainDispatcherRule
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteFolderPickerViewModel
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.TriggerEditorViewModel
import ca.pkay.rcloneexplorer.setLocalPath
import ca.pkay.rcloneexplorer.setTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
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
class BlueUiEditorPickerViewModelTest {
    private fun testPickerViewModel(): RemoteFolderPickerViewModel =
        RemoteFolderPickerViewModel(
            sortDispatcher = Dispatchers.Unconfined,
            searchDebounceMillis = 0L,
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        isDir: Boolean = false,
    ) = FileItem(
        remote = remote,
        path = name,
        name = name,
        size = 0,
        modTime = "2026-06-01T00:00:00Z",
        mimeType = if (isDir) "inode/directory" else "text/plain",
        isDir = isDir,
        startAtRoot = false,
    )

    @Test
    fun taskValidationStateIsInlineAndClearedByFieldEdits() =
        runTest {
            val repository = FakeDataRepository()
            val viewModel =
                TaskEditorViewModel(
                    repository = repository,
                    taskId = 0L,
                    loadRemotes = { listOf(remote) },
                )
            advanceUntilIdle()

            viewModel.setTitle("Backup")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(
                R.string.task_data_validation_error_no_local_path,
                viewModel.state.value.validationMessageRes,
            )
            assertFalse(viewModel.state.value.saving)
            assertEquals(
                R.string.task_data_validation_error_no_local_path,
                (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )
            assertTrue(repository.tasks.isEmpty())

            viewModel.setLocalPath("/sdcard/photos")
            assertNull(viewModel.state.value.validationMessageRes)

            viewModel.save()
            advanceUntilIdle()
            assertEquals(
                R.string.task_data_validation_error_no_remote_path,
                viewModel.state.value.validationMessageRes,
            )
            assertEquals(
                R.string.task_data_validation_error_no_remote_path,
                (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )
        }

    @Test
    fun triggerValidationStateIsInlineAndClearedByFieldEdits() =
        runTest {
            val viewModel =
                TriggerEditorViewModel(
                    repository = FakeDataRepository(),
                    triggerId = 0L,
                    queueTrigger = { _ -> },
                )
            advanceUntilIdle()
            assertFalse(viewModel.state.value.loading)

            viewModel.save()
            advanceUntilIdle()
            assertEquals(
                R.string.trigger_save_notitle,
                viewModel.state.value.validationMessageRes,
            )
            assertFalse(viewModel.state.value.saving)
            assertEquals(
                R.string.trigger_save_notitle,
                (viewModel.effects.first() as TriggerEditorViewModel.Effect.ValidationError).messageRes,
            )

            viewModel.setTitle("Run backup")
            assertNull(viewModel.state.value.validationMessageRes)
        }

    @Test
    fun remotePickerDirectoryErrorClearsOnLoadRetryAndSuccess() =
        runTest {
            val viewModel = testPickerViewModel()
            viewModel.initialize(
                RemoteFolderPickerStartState(
                    remoteName = remote.name,
                    remoteDisplayName = "My Drive",
                    initialPath = "//drive",
                ),
            )
            val initial = viewModel.effects.first { it is RemoteFolderPickerEffect.LoadDirectory }
            assertFalse((initial as RemoteFolderPickerEffect.LoadDirectory).silent)

            viewModel.onDirectoryLoaded("//drive", null, silent = false)
            assertTrue(viewModel.state.value.directoryError)
            assertEquals(RemoteFolderPickerEffect.ShowDirectoryError, viewModel.effects.first())

            viewModel.onRefresh()
            assertTrue(viewModel.state.value.loading)
            assertFalse(viewModel.state.value.directoryError)
            val retry = viewModel.effects.first { it is RemoteFolderPickerEffect.LoadDirectory }
            assertFalse(
                "Retrying after an inline error should not stay silent",
                (retry as RemoteFolderPickerEffect.LoadDirectory).silent,
            )

            viewModel.onDirectoryLoaded("//drive", listOf(file("folder", isDir = true)), silent = false)
            assertFalse(viewModel.state.value.directoryError)
            assertEquals(
                listOf("folder"),
                viewModel.state.value.items
                    .map { it.name },
            )
        }

    @Test
    fun remotePickerFailedDirectoryIsNotRestoredAsEmptyAfterNavigatingAwayAndBack() =
        runTest {
            val folder = file("folder", isDir = true)
            val viewModel = testPickerViewModel()
            viewModel.initialize(
                RemoteFolderPickerStartState(
                    remoteName = remote.name,
                    remoteDisplayName = "My Drive",
                    initialPath = "//drive",
                ),
            )
            val initial =
                viewModel.effects.first { it is RemoteFolderPickerEffect.LoadDirectory }
            assertFalse((initial as RemoteFolderPickerEffect.LoadDirectory).silent)
            viewModel.onDirectoryLoaded("//drive", listOf(folder), silent = false)

            viewModel.onItemClicked(folder, 0)
            val open =
                viewModel.effects.first { it is RemoteFolderPickerEffect.LoadDirectory }
                    as RemoteFolderPickerEffect.LoadDirectory
            assertEquals("//drive/folder", open.path)
            assertFalse(open.silent)
            viewModel.onDirectoryLoaded("//drive/folder", null, silent = false)
            assertTrue(viewModel.state.value.directoryError)
            assertEquals(RemoteFolderPickerEffect.ShowDirectoryError, viewModel.effects.first())

            viewModel.confirm()
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })

            viewModel.onBreadcrumbClicked("//drive")
            val root = viewModel.state.value
            assertFalse(root.directoryError)
            assertEquals("//drive", root.currentPath)
            assertEquals(listOf("folder"), root.items.map { it.name })

            viewModel.onItemClicked(folder, 0)
            val retry =
                viewModel.effects.first { it is RemoteFolderPickerEffect.LoadDirectory }
                    as RemoteFolderPickerEffect.LoadDirectory
            assertEquals("//drive/folder", retry.path)
            assertFalse("Failed folder must not be served from the cache", retry.silent)
            viewModel.onDirectoryLoaded("//drive/folder", null, silent = false)
            assertTrue(viewModel.state.value.directoryError)
            assertEquals(RemoteFolderPickerEffect.ShowDirectoryError, viewModel.effects.first())
        }

    @Test
    fun remotePickerSilentRefreshFailureWithoutContentSurfacesError() =
        runTest {
            val viewModel = testPickerViewModel()
            viewModel.initialize(
                RemoteFolderPickerStartState(
                    remoteName = remote.name,
                    remoteDisplayName = "My Drive",
                    initialPath = "//drive",
                ),
            )
            viewModel.effects.first { it is RemoteFolderPickerEffect.LoadDirectory }
            viewModel.onDirectoryLoaded("//drive", emptyList(), silent = false)
            assertFalse(viewModel.state.value.directoryError)
            assertFalse(viewModel.state.value.loading)

            viewModel.onRefresh()
            assertTrue(viewModel.state.value.loading)
            val refresh =
                viewModel.effects.first { it is RemoteFolderPickerEffect.LoadDirectory }
                    as RemoteFolderPickerEffect.LoadDirectory
            assertTrue(refresh.silent)

            viewModel.onDirectoryLoaded("//drive", null, silent = true)
            assertTrue(viewModel.state.value.directoryError)
            assertTrue(viewModel.state.value.initialized)
            assertFalse(viewModel.state.value.loading)
            assertEquals(RemoteFolderPickerEffect.ShowDirectoryError, viewModel.effects.first())

            viewModel.confirm()
            assertNull(withTimeoutOrNull(20) { viewModel.effects.first() })
        }

    @Test
    fun explorerDirectoryErrorIsExposedAsStateAndRetryLoadsNonSilently() =
        runTest {
            val viewModel = ExplorerViewModel(Dispatchers.Unconfined)
            viewModel.initialize(
                ExplorerStartState(
                    remoteName = remote.name,
                    remoteDisplayName = "My Drive",
                    restored =
                        ExplorerRestoredState(
                            path = "//drive",
                            items = listOf(file("folder", isDir = true)),
                        ),
                    loadDirectory = false,
                ),
            )

            viewModel.onDirectoryLoaded("//drive", null, silent = false)
            advanceUntilIdle()
            assertEquals(ExplorerDirectoryError.GENERIC, viewModel.state.value.directoryError)
            assertEquals(ExplorerBodyState.ERROR, explorerBodyState(viewModel.state.value))
            assertEquals(ExplorerEffect.ShowDirectoryError, viewModel.effects.first())

            viewModel.onEvent(ExplorerEvent.Refresh)
            assertTrue(viewModel.state.value.loading)
            assertNull(viewModel.state.value.directoryError)
            val retry = viewModel.effects.first { it is ExplorerEffect.LoadDirectory }
            assertFalse(
                "Retrying an explorer error should load visibly",
                (retry as ExplorerEffect.LoadDirectory).silent,
            )

            viewModel.onDirectoryLoaded("//drive", listOf(file("folder", isDir = true)), silent = false)
            advanceUntilIdle()
            assertNull(viewModel.state.value.directoryError)
            assertEquals(
                listOf("folder"),
                viewModel.state.value.items
                    .map { it.name },
            )
        }

    @Test
    fun explorerLocalStorageErrorUsesSpecificErrorState() =
        runTest {
            val viewModel = ExplorerViewModel(Dispatchers.Unconfined)
            viewModel.initialize(
                ExplorerStartState(
                    remoteName = remote.name,
                    remoteDisplayName = "My Drive",
                    restored =
                        ExplorerRestoredState(
                            path = "//drive",
                            items = listOf(file("folder", isDir = true)),
                        ),
                    loadDirectory = false,
                ),
            )

            viewModel.onDirectoryLoaded(
                "//drive",
                null,
                silent = false,
                error = DirectoryListingError.LOCAL_STORAGE_UNAVAILABLE,
            )
            advanceUntilIdle()
            assertEquals(
                ExplorerDirectoryError.LOCAL_STORAGE_UNAVAILABLE,
                viewModel.state.value.directoryError,
            )
            assertEquals(ExplorerEffect.ShowLocalStorageUnavailable, viewModel.effects.first())
        }
}
