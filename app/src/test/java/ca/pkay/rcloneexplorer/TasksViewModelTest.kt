package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Task
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TasksViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun refreshCopyAndDeleteDriveImmutableState() = runTest {
        val original = Task(1).apply {
            title = "Backup"
            remoteId = "gdrive"
            remotePath = "photos"
            localPath = "/sdcard/photos"
        }
        val repository = FakeDataRepository(tasks = mutableListOf(original))
        val viewModel = TasksViewModel(repository)

        viewModel.refresh()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.loading)
        assertEquals(listOf(original), viewModel.state.value.tasks)

        val copy = original.duplicate(newId = 0).apply { title = "Backup copy" }
        viewModel.copyTask(copy)
        advanceUntilIdle()
        val created = viewModel.state.value.tasks.last()
        assertEquals("Backup copy", created.title)
        assertEquals("gdrive", created.remoteId)
        assertTrue(created.id > 0)
        assertEquals(2, viewModel.state.value.tasks.size)

        viewModel.deleteTask(original)
        advanceUntilIdle()
        assertEquals(listOf(created.id), viewModel.state.value.tasks.map { it.id })
    }
}
