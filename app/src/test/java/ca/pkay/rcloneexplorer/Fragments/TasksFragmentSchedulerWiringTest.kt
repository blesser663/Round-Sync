// Existing test package convention mirrors production's uppercase package segments.
@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Fragments

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.Services.TriggerScheduling
import ca.pkay.rcloneexplorer.TasksViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class TasksFragmentSchedulerWiringTest {
    private class InertWorker(
        context: Context,
        params: WorkerParameters,
    ) : Worker(context, params) {
        override fun doWork(): Result = Result.success()
    }

    private val application: RoundSyncApplication
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun initializeWorkManager() {
        try {
            WorkManager.initialize(
                application,
                Configuration
                    .Builder()
                    .setExecutor { it.run() }
                    .setWorkerFactory(
                        object : WorkerFactory() {
                            override fun createWorker(
                                appContext: Context,
                                workerClassName: String,
                                workerParameters: WorkerParameters,
                            ): ListenableWorker = InertWorker(appContext, workerParameters)
                        },
                    ).build(),
            )
        } catch (_: IllegalStateException) {
            // WorkManager is a process singleton and may already be initialized in this sandbox.
        }
    }

    @Test
    fun fragmentFactoryInjectsSchedulerSoDeletingTaskCancelsWorkImmediately() =
        runBlocking {
            val repository = application.container.dataRepository
            val task = repository.createTask(Task(0).apply { title = "Fragment wiring task" })
            val targetMinutes =
                ZonedDateTime
                    .now()
                    .plusHours(2)
                    .let { it.hour * 60 + it.minute }
            val trigger =
                repository.createTrigger(
                    Trigger(0).apply {
                        title = "Fragment wiring trigger"
                        isEnabled = true
                        type = Trigger.TRIGGER_TYPE_SCHEDULE
                        time = targetMinutes
                        triggerTarget = task.id
                    },
                )
            application.container.triggerService.queueSingleTrigger(trigger)
            val workManager = WorkManager.getInstance(application)
            val workName = TriggerScheduling.scheduleName(trigger.id)
            val queued =
                workManager
                    .getWorkInfosForUniqueWork(workName)
                    .get(5, TimeUnit.SECONDS)
            assertTrue("Trigger work should be queued", queued.any { it.state == WorkInfo.State.ENQUEUED })

            val viewModel =
                TasksFragment
                    .viewModelFactory(application)
                    .create(TasksViewModel::class.java)
            viewModel.deleteTask(task)

            awaitUntil {
                val stored = runBlocking { repository.getTrigger(trigger.id) }
                val infos =
                    workManager
                        .getWorkInfosForUniqueWork(workName)
                        .get(5, TimeUnit.SECONDS)
                stored?.isEnabled == false && infos.all { it.state == WorkInfo.State.CANCELLED }
            }
            assertFalse(repository.getTrigger(trigger.id)!!.isEnabled)
        }

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() >= deadline) {
                throw AssertionError("Timed out waiting for task deletion cleanup")
            }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }
}
