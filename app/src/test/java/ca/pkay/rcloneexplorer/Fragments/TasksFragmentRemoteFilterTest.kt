// Existing test package convention mirrors production's uppercase package segments.
@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Fragments

import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.AppContainer
import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteRepository
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

class TasksFragmentHostActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        val container =
            FrameLayout(this).apply {
                id = R.id.flFragment
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
            }
        setContentView(container)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class TasksFragmentRemoteFilterTest {
    private class InertWorker(
        context: Context,
        params: WorkerParameters,
    ) : Worker(context, params) {
        override fun doWork(): Result = Result.success()
    }

    private companion object {
        const val TAG = "tasks-fragment-test"
    }

    private val application: RoundSyncApplication
        get() = ApplicationProvider.getApplicationContext()

    private val driveTask =
        Task(1).apply {
            title = "Drive backup"
            remoteId = "drive"
            remoteType = RemoteItem.GOOGLE_DRIVE
            remotePath = "photos"
            localPath = "/sdcard/photos"
            direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
        }

    private val dropboxTask =
        Task(2).apply {
            title = "Dropbox backup"
            remoteId = "dropbox"
            remoteType = RemoteItem.DROPBOX
            remotePath = "docs"
            localPath = "/sdcard/docs"
            direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
        }

    private var controller: ActivityController<TasksFragmentHostActivity>? = null
    private var restoreContainer: (() -> Unit)? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        initializeWorkManager()
        injectContainer(
            tasks = mutableListOf(driveTask, dropboxTask),
            remotes = listOf(RemoteItem("drive", "drive"), RemoteItem("dropbox", "dropbox")),
        )
    }

    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        shadowOf(Looper.getMainLooper()).idle()
        restoreContainer?.invoke()
        restoreContainer = null
    }

    private fun initializeWorkManager() {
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

    private fun injectContainer(
        tasks: MutableList<Task>,
        remotes: List<RemoteItem>,
    ) {
        val container = application.container
        val dataField = AppContainer::class.java.getDeclaredField("dataRepository\$delegate")
        dataField.isAccessible = true
        val remoteField = AppContainer::class.java.getDeclaredField("remoteRepository\$delegate")
        remoteField.isAccessible = true
        val triggerField = AppContainer::class.java.getDeclaredField("triggerService\$delegate")
        triggerField.isAccessible = true
        if (restoreContainer == null) {
            val originalData = dataField.get(container)
            val originalRemotes = remoteField.get(container)
            val originalTriggerService = triggerField.get(container)
            restoreContainer = {
                dataField.set(container, originalData)
                remoteField.set(container, originalRemotes)
                triggerField.set(container, originalTriggerService)
            }
        }
        dataField.set(container, lazyOf(FakeDataRepository(tasks = tasks)))
        remoteField.set(container, lazyOf(RemoteRepository { remotes }))
    }

    private fun launch(fragment: TasksFragment): TasksFragmentHostActivity {
        val next = Robolectric.buildActivity(TasksFragmentHostActivity::class.java).create()
        controller = next
        val activity = next.get()
        activity.supportFragmentManager
            .beginTransaction()
            .add(R.id.flFragment, fragment, TAG)
            .commitNow()
        next.start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
        return activity
    }

    private fun composeView(fragment: TasksFragment): ComposeView = fragment.requireView() as ComposeView

    private fun relayoutCompose(fragment: TasksFragment) {
        val view = composeView(fragment)
        val width = if (view.width > 0) view.width else 1080
        val height = if (view.height > 0) view.height else 1920
        forceLayoutRecursive(view)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
    }

    private fun forceLayoutRecursive(view: View) {
        view.forceLayout()
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                forceLayoutRecursive(view.getChildAt(index))
            }
        }
    }

    private fun awaitNode(
        fragment: TasksFragment,
        description: String,
        predicate: (SemanticsNode) -> Boolean,
    ): SemanticsNode {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            flushComposeTasks(4)
            shadowOf(Looper.getMainLooper()).idle()
            relayoutCompose(fragment)
            val node =
                composeView(fragment)
                    .semanticsNodes(merged = true)
                    .firstOrNull(predicate)
            if (node != null) return node
            Thread.sleep(5)
        }
        error("Timed out waiting for $description")
    }

    private fun awaitNoNode(
        fragment: TasksFragment,
        description: String,
        predicate: (SemanticsNode) -> Boolean,
    ) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            flushComposeTasks(4)
            shadowOf(Looper.getMainLooper()).idle()
            relayoutCompose(fragment)
            val nodes = composeView(fragment).semanticsNodes(merged = true)
            if (nodes.none(predicate)) return
            Thread.sleep(5)
        }
        error("Timed out waiting for $description")
    }

    @Test
    fun initialRemoteFilterFiltersTasksAndClearRemovesPersistedArgument() {
        val activity = launch(TasksFragment.newInstance("drive"))
        val fragment =
            activity.supportFragmentManager.findFragmentByTag(TAG) as TasksFragment

        awaitNode(fragment, "filtered Drive task") { it.hasText("Drive backup") }
        awaitNoNode(fragment, "hidden Dropbox task") { it.hasText("Dropbox backup") }
        assertEquals(
            "drive",
            fragment.arguments?.getString(TasksFragment.ARG_REMOTE_FILTER_ID),
        )
        val clearLabel = activity.getString(R.string.tasks_clear_remote_filter)
        val clearButton =
            awaitNode(fragment, "Clear filter action") { node ->
                node.hasText(clearLabel) &&
                    node.config.contains(SemanticsActions.OnClick)
            }
        assertTrue(clearButton.click())
        awaitNode(fragment, "unfiltered Dropbox task") { it.hasText("Dropbox backup") }
        awaitNode(fragment, "unfiltered Drive task") { it.hasText("Drive backup") }
        assertFalse(
            "Clearing the filter should remove the fragment argument",
            fragment.arguments?.containsKey(TasksFragment.ARG_REMOTE_FILTER_ID) == true,
        )
    }

    @Test
    fun selectedRemoteFilterSurvivesActivityRecreation() {
        val activity = launch(TasksFragment.newInstance())
        val fragment =
            activity.supportFragmentManager.findFragmentByTag(TAG) as TasksFragment
        val filterLabel = activity.getString(R.string.tasks_filter_by_remote)
        val filterChip =
            awaitNode(fragment, "remote filter control") { node ->
                node.hasText(filterLabel) &&
                    node.config.contains(SemanticsActions.OnClick)
            }
        assertTrue(filterChip.click())
        val remoteOption =
            awaitNode(fragment, "Drive remote option") { node ->
                node.hasText("drive") &&
                    node.config.contains(SemanticsActions.OnClick)
            }
        assertTrue(remoteOption.click())
        awaitNode(fragment, "filtered Drive task") { it.hasText("Drive backup") }
        // Robolectric's LazyColumn retains semantics for items removed from its data set even
        // after forced relayout, so hidden-row assertions run after recreation below.
        val selectedChip =
            awaitNode(fragment, "selected Drive filter chip") { node ->
                node.hasText("drive") &&
                    node.config.contains(SemanticsProperties.Selected) &&
                    node.config[SemanticsProperties.Selected]
            }
        assertNotNull(selectedChip)

        val savedState = Bundle()
        val savedController = checkNotNull(controller)
        savedController.saveInstanceState(savedState)
        savedController.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()

        val restoredController =
            Robolectric
                .buildActivity(TasksFragmentHostActivity::class.java)
                .create(savedState)
        controller = restoredController
        restoredController.start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks()
        val restoredActivity = restoredController.get()
        val restoredFragment =
            restoredActivity.supportFragmentManager.findFragmentByTag(TAG) as TasksFragment
        awaitNode(restoredFragment, "restored filtered Drive task") { it.hasText("Drive backup") }
        awaitNoNode(restoredFragment, "restored hidden Dropbox task") { it.hasText("Dropbox backup") }
        val restoredChip =
            awaitNode(restoredFragment, "restored selected filter chip") { node ->
                node.hasText("drive") &&
                    node.config.contains(SemanticsProperties.Selected) &&
                    node.config[SemanticsProperties.Selected]
            }
        assertNotNull(restoredChip)
    }
}
