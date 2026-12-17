package ca.pkay.rcloneexplorer

import android.content.Intent
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.Database.DatabaseInfo
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class TaskEditorRotationTest {
    private val application: RoundSyncApplication
        get() = ApplicationProvider.getApplicationContext()
    private val context get() = application
    private val controllers = mutableListOf<ActivityController<TaskActivity>>()
    private var remoteRepositoryRestore: (() -> Unit)? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
        injectRemoteRepository(
            listOf(
                RemoteItem("drive", "sftp"),
                RemoteItem("backup", "sftp"),
            ),
        )
    }

    @After
    fun tearDown() {
        controllers.toList().forEach { controller ->
            runCatching { controller.pause().stop().destroy() }
        }
        controllers.clear()
        remoteRepositoryRestore?.invoke()
        remoteRepositoryRestore = null
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
    }

    private fun injectRemoteRepository(remotes: List<RemoteItem>) {
        val container = application.container
        val field = AppContainer::class.java.getDeclaredField("remoteRepository\$delegate")
        field.isAccessible = true
        if (remoteRepositoryRestore == null) {
            val originalDelegate = field.get(container)
            remoteRepositoryRestore = { field.set(container, originalDelegate) }
        }
        field.set(container, lazyOf(RemoteRepository { remotes }))
    }

    private fun launch(taskId: Long): ActivityController<TaskActivity> {
        val intent =
            Intent(context, TaskActivity::class.java).apply {
                putExtra(TaskActivity.ID_EXTRA, taskId)
            }
        val controller = Robolectric.buildActivity(TaskActivity::class.java, intent).setup()
        controllers += controller
        return controller
    }

    private fun viewModelOf(activity: TaskActivity): TaskEditorViewModel =
        ViewModelProvider(activity)[TaskEditorViewModel::class.java]

    private fun waitFor(
        description: String,
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            flushComposeTasks(4)
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            if (System.nanoTime() >= deadline) break
            Thread.sleep(5)
        }
        assertTrue(description, condition())
    }

    private fun existingTask(): Task =
        Task(9).apply {
            title = "Existing"
            remoteId = "drive"
            remoteType = RemoteItem.SFTP
            remotePath = "/one"
            remoteRootMode = false
            localPath = "/local"
            direction = 1
        }

    private fun createTask(
        repository: LocalDataRepository,
        task: Task = existingTask(),
    ): Long = runBlocking(Dispatchers.IO) { repository.createTask(task, withId = true).id }

    @Test
    fun remoteSelectionsAndSavedOperandSurviveRotation() {
        val repository = LocalDataRepository(context)
        val taskId = createTask(repository)
        val controller = launch(taskId)
        val firstViewModel = viewModelOf(controller.get())
        waitFor("task editor did not load") {
            !firstViewModel.state.value.loading && firstViewModel.state.value.remotes.size == 2
        }
        assertEquals("drive", firstViewModel.state.value.remoteId)
        assertEquals("/one", firstViewModel.state.value.remotePath)
        assertEquals(false, firstViewModel.state.value.remoteRootMode)

        firstViewModel.onRemoteSelected("backup")
        assertEquals("", firstViewModel.state.value.remotePath)
        firstViewModel.applyRemotePickerResult("backup", "/two", rootMode = true)
        firstViewModel.onRemoteSelected("drive")
        assertEquals("/one", firstViewModel.state.value.remotePath)
        assertEquals(false, firstViewModel.state.value.remoteRootMode)

        controller.recreate()
        val restoredViewModel = viewModelOf(controller.get())
        waitFor("restored task editor did not load") {
            !restoredViewModel.state.value.loading &&
                restoredViewModel.state.value.remoteId == "drive" &&
                restoredViewModel.state.value.remotePath == "/one"
        }
        assertEquals(false, restoredViewModel.state.value.remoteRootMode)
        restoredViewModel.onRemoteSelected("backup")
        assertEquals("/two", restoredViewModel.state.value.remotePath)
        assertEquals(true, restoredViewModel.state.value.remoteRootMode)
        restoredViewModel.onRemoteSelected("drive")
        restoredViewModel.setTitle("Rotated")
        restoredViewModel.save()

        waitFor("rotated task was not saved") {
            runBlocking(Dispatchers.IO) { repository.getTask(taskId)?.title == "Rotated" }
        }
        val saved = runBlocking(Dispatchers.IO) { repository.getTask(taskId)!! }
        assertEquals("drive", saved.remoteId)
        assertEquals("/one", saved.remotePath)
        assertEquals(false, saved.remoteRootMode)
        assertEquals("Rotated", saved.title)
    }

    @Test
    fun reopenedTaskRestoresSftpPathAndRootMode() {
        val repository = LocalDataRepository(context)
        val taskId = createTask(repository)
        val controller = launch(taskId)
        val viewModel = viewModelOf(controller.get())
        waitFor("reopened task editor did not load") {
            !viewModel.state.value.loading && viewModel.state.value.remoteId == "drive"
        }
        assertEquals("/one", viewModel.state.value.remotePath)
        assertEquals(false, viewModel.state.value.remoteRootMode)
    }
}
