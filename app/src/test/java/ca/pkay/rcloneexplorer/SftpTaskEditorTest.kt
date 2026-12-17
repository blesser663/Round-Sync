package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerLogic
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SftpTaskEditorTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val sftpRemotes =
        listOf(
            RemoteItem("drive", "sftp"),
            RemoteItem("backup", "sftp"),
        )

    private fun sftpTask(
        path: String,
        rootMode: Boolean?,
    ): Task =
        Task(9).apply {
            title = "Existing"
            remoteId = "drive"
            remoteType = RemoteItem.SFTP
            remotePath = path
            remoteRootMode = rootMode
            localPath = "/local"
            direction = 1
        }

    @Test
    fun pickedFoldersKeepExplicitRootModeThroughSaveAndReopen() =
        runTest {
            val cases =
                listOf(
                    Triple("//drive", false, "/drive"),
                    Triple("//drive", true, "/"),
                    Triple("//drive/photos", false, "/photos"),
                    Triple("//drive/photos", true, "/photos"),
                    Triple("//drive/drive", false, "//drive/drive"),
                    Triple("//drive/drive", true, "//drive/drive"),
                    Triple("//drive/a/b", false, "/a/b"),
                    Triple("//drive/a/b", true, "/a/b"),
                    Triple("//drive/photo ", false, "/photo "),
                    Triple("//drive/photo ", true, "/photo "),
                    Triple("//drive/ spaced /trail ", true, "/ spaced /trail "),
                )
            for ((canonicalPath, rootMode, expectedPath) in cases) {
                val pickerPath = RemoteFolderPickerLogic.resultPath("drive", canonicalPath, rootMode)
                assertEquals(canonicalPath, expectedPath, pickerPath)

                val repository = FakeDataRepository()
                val viewModel = TaskEditorViewModel(repository, 0L, { sftpRemotes })
                advanceUntilIdle()
                viewModel.setTitle("SFTP $canonicalPath $rootMode")
                viewModel.setLocalPath("/local/photos")
                viewModel.applyRemotePickerResult("drive", pickerPath, rootMode)
                assertEquals(pickerPath, viewModel.state.value.remotePath)
                assertEquals(rootMode, viewModel.state.value.remoteRootMode)
                viewModel.save()
                advanceUntilIdle()
                assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())

                val saved = repository.tasks.single()
                assertEquals(pickerPath, saved.remotePath)
                assertEquals(rootMode, saved.remoteRootMode)
                assertEquals(RemoteItem.SFTP, saved.remoteType)

                val reopened = TaskEditorViewModel(repository, saved.id, { sftpRemotes })
                advanceUntilIdle()
                assertEquals(pickerPath, reopened.state.value.remotePath)
                assertEquals(rootMode, reopened.state.value.remoteRootMode)
                reopened.setTitle("Saved after reopen")
                reopened.save()
                advanceUntilIdle()
                assertEquals(TaskEditorViewModel.Effect.Finished, reopened.effects.first())
                val afterReopen = repository.getTask(saved.id)!!
                assertEquals(pickerPath, afterReopen.remotePath)
                assertEquals(rootMode, afterReopen.remoteRootMode)
                assertEquals("Saved after reopen", afterReopen.title)
            }
        }

    @Test
    fun ambiguousLegacySftpPathsRequireReselectionBeforeSave() =
        runTest {
            val ambiguousPaths = listOf("/drive", "/photos", "//drive/drive", "//drive/photos")
            for (path in ambiguousPaths) {
                val existing = sftpTask(path, rootMode = null)
                val repository = FakeDataRepository(tasks = mutableListOf(existing))
                val viewModel = TaskEditorViewModel(repository, existing.id, { sftpRemotes })
                advanceUntilIdle()
                assertNull(viewModel.state.value.remoteRootMode)

                viewModel.setTitle("Changed")
                viewModel.save()
                advanceUntilIdle()
                val rejected = viewModel.effects.first()
                assertTrue(rejected is TaskEditorViewModel.Effect.ValidationError)
                assertEquals(
                    R.string.task_data_validation_error_reselect_remote_path,
                    (rejected as TaskEditorViewModel.Effect.ValidationError).messageRes,
                )
                val untouched = repository.getTask(existing.id)!!
                assertEquals("Existing", untouched.title)
                assertEquals(path, untouched.remotePath)
                assertNull(untouched.remoteRootMode)

                viewModel.applyRemotePickerResult("drive", path, rootMode = false)
                viewModel.save()
                advanceUntilIdle()
                assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
                val reselected = repository.getTask(existing.id)!!
                assertEquals(path, reselected.remotePath)
                assertEquals(false, reselected.remoteRootMode)
            }
        }

    @Test
    fun unambiguousLegacyPathsStillSaveWithoutInventingARootMode() =
        runTest {
            val legacyCases =
                listOf(
                    Triple("drive", "/", RemoteItem.SFTP),
                    Triple("drive", "photos", RemoteItem.SFTP),
                    Triple("drive", "photo ", RemoteItem.SFTP),
                    Triple("gdrive", "/photos", RemoteItem.GOOGLE_DRIVE),
                )
            for ((remoteId, path, remoteType) in legacyCases) {
                val existing =
                    sftpTask(path, rootMode = null).apply {
                        this.remoteId = remoteId
                        this.remoteType = remoteType
                    }
                val repository = FakeDataRepository(tasks = mutableListOf(existing))
                val remotes =
                    listOf(
                        RemoteItem("drive", "sftp"),
                        RemoteItem("gdrive", "drive"),
                    )
                val viewModel = TaskEditorViewModel(repository, existing.id, { remotes })
                advanceUntilIdle()
                viewModel.setTitle("Updated")
                viewModel.save()
                advanceUntilIdle()
                assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
                val stored = repository.getTask(existing.id)!!
                assertEquals("Updated", stored.title)
                assertEquals(path, stored.remotePath)
                assertNull(stored.remoteRootMode)
            }
        }

    @Test
    fun switchingRemotesKeepsOwnFolderAndRootModeAndRejectsLatePickerResult() =
        runTest {
            val existing = sftpTask("/one", rootMode = false)
            val repository = FakeDataRepository(tasks = mutableListOf(existing))
            val viewModel = TaskEditorViewModel(repository, existing.id, { sftpRemotes })
            advanceUntilIdle()
            assertEquals("drive", viewModel.state.value.remoteId)
            assertEquals("/one", viewModel.state.value.remotePath)
            assertEquals(false, viewModel.state.value.remoteRootMode)

            viewModel.onRemoteSelected("backup")
            assertEquals("", viewModel.state.value.remotePath)
            assertNull(viewModel.state.value.remoteRootMode)
            viewModel.applyRemotePickerResult("backup", "/two", rootMode = true)
            assertEquals("/two", viewModel.state.value.remotePath)
            assertEquals(true, viewModel.state.value.remoteRootMode)

            viewModel.applyRemotePickerResult("drive", "/stale", rootMode = true)
            assertEquals("/two", viewModel.state.value.remotePath)
            assertEquals(true, viewModel.state.value.remoteRootMode)

            viewModel.onRemoteSelected("drive")
            assertEquals("drive", viewModel.state.value.remoteId)
            assertEquals("/one", viewModel.state.value.remotePath)
            assertEquals(false, viewModel.state.value.remoteRootMode)
            viewModel.applyRemotePickerResult("backup", "/late", rootMode = false)
            assertEquals("/one", viewModel.state.value.remotePath)
            assertEquals(false, viewModel.state.value.remoteRootMode)

            viewModel.onRemoteSelected("backup")
            assertEquals("/two", viewModel.state.value.remotePath)
            assertEquals(true, viewModel.state.value.remoteRootMode)
            viewModel.onRemoteSelected("drive")
            viewModel.setTitle("Saved on drive")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())

            val stored = repository.getTask(existing.id)!!
            assertEquals("drive", stored.remoteId)
            assertEquals("/one", stored.remotePath)
            assertEquals(false, stored.remoteRootMode)

            val reopened = TaskEditorViewModel(repository, existing.id, { sftpRemotes })
            advanceUntilIdle()
            assertEquals("drive", reopened.state.value.remoteId)
            assertEquals("/one", reopened.state.value.remotePath)
            assertEquals(false, reopened.state.value.remoteRootMode)
            reopened.setTitle("Reopened")
            reopened.save()
            advanceUntilIdle()
            assertEquals(TaskEditorViewModel.Effect.Finished, reopened.effects.first())
            val afterReopen = repository.getTask(existing.id)!!
            assertEquals("drive", afterReopen.remoteId)
            assertEquals("/one", afterReopen.remotePath)
            assertEquals(false, afterReopen.remoteRootMode)
        }

    @Test
    fun manualSftpPathEditClearsRootModeAndAmbiguousLeadingSlashNeedsPicker() =
        runTest {
            val repository = FakeDataRepository()
            val viewModel = TaskEditorViewModel(repository, 0L, { sftpRemotes })
            advanceUntilIdle()
            viewModel.setTitle("Manual")
            viewModel.setLocalPath("/local")
            viewModel.applyRemotePickerResult("drive", "/", rootMode = true)
            assertEquals(true, viewModel.state.value.remoteRootMode)
            viewModel.setRemotePath("/photos")
            assertNull(viewModel.state.value.remoteRootMode)
            viewModel.save()
            advanceUntilIdle()
            val rejected = viewModel.effects.first()
            assertEquals(
                R.string.task_data_validation_error_reselect_remote_path,
                (rejected as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )
            assertTrue(repository.tasks.isEmpty())

            viewModel.applyRemotePickerResult("drive", "/photos", rootMode = true)
            viewModel.save()
            advanceUntilIdle()
            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val saved = repository.tasks.single()
            assertEquals("/photos", saved.remotePath)
            assertEquals(true, saved.remoteRootMode)
        }
}
