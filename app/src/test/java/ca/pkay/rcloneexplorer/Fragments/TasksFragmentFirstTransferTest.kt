// Existing test package convention mirrors production's uppercase package segments.
@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Fragments

import android.app.Dialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.AppContainer
import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteRepository
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.After
import org.junit.Assert.assertEquals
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
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class TasksFragmentFirstTransferTest {
    private class InertWorker(
        context: Context,
        params: WorkerParameters,
    ) : Worker(context, params) {
        override fun doWork(): Result = Result.success()
    }

    private companion object {
        const val TAG = "tasks-first-transfer-test"
        const val TASK_ID = 99001L
    }

    private val application: RoundSyncApplication
        get() = ApplicationProvider.getApplicationContext()

    private var controller: ActivityController<TasksFragmentHostActivity>? = null
    private var restoreContainer: (() -> Unit)? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowDialog.reset()
        initializeWorkManager()
    }

    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        shadowOf(Looper.getMainLooper()).idle()
        restoreContainer?.invoke()
        restoreContainer = null
        ShadowDialog.reset()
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

    private fun injectContainer(task: Task) {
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
        dataField.set(container, lazyOf(FakeDataRepository(tasks = mutableListOf(task))))
        remoteField.set(container, lazyOf(RemoteRepository { listOf(RemoteItem("drive", "drive")) }))
    }

    private fun task(
        title: String,
        localPath: String = "/sdcard/photos",
    ) = Task(TASK_ID).apply {
        this.title = title
        remoteId = "drive"
        remoteType = RemoteItem.GOOGLE_DRIVE
        remotePath = "photos"
        this.localPath = localPath
        direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
    }

    private fun launch(): TasksFragmentHostActivity {
        val next = Robolectric.buildActivity(TasksFragmentHostActivity::class.java).create()
        controller = next
        val activity = next.get()
        activity.supportFragmentManager
            .beginTransaction()
            .add(R.id.flFragment, TasksFragment.newInstance(), TAG)
            .commitNow()
        next.start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
        return activity
    }

    private fun fragment(activity: TasksFragmentHostActivity): TasksFragment =
        activity.supportFragmentManager.findFragmentByTag(TAG) as TasksFragment

    private fun composeView(activity: TasksFragmentHostActivity): ComposeView =
        fragment(activity).requireView() as ComposeView

    private fun relayout(view: View) {
        val width = if (view.width > 0) view.width else 1080
        val height = if (view.height > 0) view.height else 1920

        fun forceLayoutRecursive(current: View) {
            current.forceLayout()
            if (current is ViewGroup) {
                for (index in 0 until current.childCount) {
                    forceLayoutRecursive(current.getChildAt(index))
                }
            }
        }
        forceLayoutRecursive(view)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
    }

    private fun awaitNode(
        activity: TasksFragmentHostActivity,
        description: String,
        nodesProvider: () -> List<SemanticsNode>,
        predicate: (SemanticsNode) -> Boolean,
    ): SemanticsNode {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            flushComposeTasks(4)
            shadowOf(Looper.getMainLooper()).idle()
            relayout(composeView(activity))
            val node = nodesProvider().firstOrNull(predicate)
            if (node != null) return node
            Thread.sleep(5)
        }
        error("Timed out waiting for $description")
    }

    private fun dialog(): Dialog {
        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull("Expected transfer review dialog", dialog)
        assertTrue("Expected transfer review dialog to be showing", dialog.isShowing)
        return dialog
    }

    private fun dialogNodes(): List<SemanticsNode> {
        val latest = ShadowDialog.getLatestDialog()
        if (latest == null || !latest.isShowing) return emptyList()
        val decor = requireNotNull(latest.window).decorView

        fun findOwnerView(view: View): View? =
            if (view.javaClass.methods.any { it.name == "getSemanticsOwner" }) {
                view
            } else if (view is ViewGroup) {
                (0 until view.childCount)
                    .asSequence()
                    .mapNotNull { findOwnerView(view.getChildAt(it)) }
                    .firstOrNull()
            } else {
                null
            }
        val ownerView = findOwnerView(decor) ?: error("Dialog semantics owner not found")
        val owner =
            ownerView.javaClass.getMethod("getSemanticsOwner").invoke(ownerView) as SemanticsOwner
        val root = owner.unmergedRootSemanticsNode

        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return flatten(root)
    }

    /**
     * Compose DropdownMenu content lives in a Popup window added directly to WindowManager,
     * so it is not reachable from the fragment's ComposeView semantics root.
     */
    private fun popupNodes(): List<SemanticsNode> {
        val windowManagerClass = Class.forName("android.view.WindowManagerGlobal")
        val instance = windowManagerClass.getMethod("getInstance").invoke(null)
        val viewsField =
            windowManagerClass.getDeclaredField("mViews").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val views = viewsField.get(instance) as List<View>

        fun findOwner(view: View): SemanticsOwner? =
            when {
                view.javaClass.methods.any { it.name == "getSemanticsOwner" } -> {
                    view.javaClass.getMethod("getSemanticsOwner").invoke(view) as SemanticsOwner
                }

                view is ViewGroup -> {
                    (0 until view.childCount)
                        .asSequence()
                        .mapNotNull { findOwner(view.getChildAt(it)) }
                        .firstOrNull()
                }

                else -> {
                    null
                }
            }

        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)

        return views.flatMap { view ->
            findOwner(view)?.unmergedRootSemanticsNode?.let(::flatten).orEmpty()
        }
    }

    private fun clickableForText(
        nodes: List<SemanticsNode>,
        text: String,
    ): SemanticsNode {
        val label =
            nodes.firstOrNull { node -> node.hasText(text) }
                ?: error("No node found with text '$text'")
        var current: SemanticsNode? = label
        while (current != null) {
            if (current.config.contains(SemanticsActions.OnClick)) return current
            current = current.parent
        }
        error("No clickable ancestor found for '$text'")
    }

    private fun openStartReview(
        activity: TasksFragmentHostActivity,
        taskTitle: String,
    ) {
        awaitNode(
            activity,
            "task row",
            { composeView(activity).semanticsNodes(merged = true) },
        ) { it.hasText(taskTitle) }
        val optionsLabel = activity.getString(R.string.agent1_task_options_content_description)
        val options =
            awaitNode(
                activity,
                "task options",
                { composeView(activity).semanticsNodes(merged = true) },
            ) { node ->
                node.contentDescriptions().contains(optionsLabel) &&
                    node.config.contains(SemanticsActions.OnClick)
            }
        assertTrue(options.click())
        val startLabel = activity.getString(R.string.start_task)
        awaitNode(
            activity,
            "start task action",
            { popupNodes() },
        ) { node -> node.hasText(startLabel) }
        val start = clickableForText(popupNodes(), startLabel)
        assertTrue(start.click())
        awaitNode(
            activity,
            "review dialog title",
            { dialogNodes() },
        ) { it.hasText(activity.getString(R.string.first_transfer_review_title)) }
    }

    @Test
    fun startTaskOpensReviewBeforeEnqueueingAndConfirmStartsTransfer() {
        injectContainer(task("Photo copy"))
        val activity = launch()
        openStartReview(activity, "Photo copy")
        val workManager = WorkManager.getInstance(application)
        assertTrue(
            "Opening the review must not enqueue work before confirmation",
            workManager
                .getWorkInfosByTag(TASK_ID.toString())
                .get(5, TimeUnit.SECONDS)
                .none { it.state == WorkInfo.State.ENQUEUED },
        )
        val dialogNodes = dialogNodes()
        val dialogTexts = dialogNodes.flatMap { it.textValues() }
        assertTrue(dialogTexts.contains("/sdcard/photos"))
        assertTrue(dialogTexts.contains("Copy local to remote"))
        assertTrue(clickableForText(dialogNodes, activity.getString(R.string.first_transfer_start)).click())
        val deadline = System.currentTimeMillis() + 5_000
        var enqueued = false
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            enqueued =
                workManager
                    .getWorkInfosByTag(TASK_ID.toString())
                    .get(5, TimeUnit.SECONDS)
                    .any { it.state == WorkInfo.State.ENQUEUED }
            if (enqueued) break
            Thread.sleep(10)
        }
        assertTrue("Confirming review should enqueue the transfer", enqueued)
        flushComposeTasks(8)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "Review dialog should close after queueing",
            ShadowDialog.getLatestDialog()?.isShowing != true,
        )
    }

    @Test
    fun reviewDialogSurvivesFragmentRecreationWithoutStarting() {
        injectContainer(task("Photo copy"))
        val activity = launch()
        openStartReview(activity, "Photo copy")

        controller!!.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        val restored = controller!!.get()

        val title = restored.getString(R.string.first_transfer_review_title)
        awaitNode(restored, "restored review dialog", { dialogNodes() }) { it.hasText(title) }
        val nodes = dialogNodes()
        assertTrue(nodes.flatMap { it.textValues() }.contains("/sdcard/photos"))
        assertTrue(
            "Recreating the fragment must not enqueue work before confirmation",
            WorkManager
                .getInstance(application)
                .getWorkInfosByTag(TASK_ID.toString())
                .get(5, TimeUnit.SECONDS)
                .none { it.state == WorkInfo.State.ENQUEUED },
        )
    }

    @Test
    fun queueFailureSurvivesFragmentRecreationAndRetryRecovers() {
        injectContainer(task("Photo copy"))
        val activity = launch()
        fragment(activity).startTransfer = { error("queue failed") }
        openStartReview(activity, "Photo copy")
        val start = clickableForText(dialogNodes(), activity.getString(R.string.first_transfer_start))
        assertTrue(start.click())
        val failureText = activity.getString(R.string.first_transfer_start_failed)
        awaitNode(activity, "queue failure banner", { dialogNodes() }) { it.hasText(failureText) }

        controller!!.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        val restored = controller!!.get()
        awaitNode(restored, "restored failure banner", { dialogNodes() }) { it.hasText(failureText) }
        val restoredNodes = dialogNodes()
        assertTrue(restoredNodes.flatMap { it.textValues() }.contains("Photo copy"))
        val retry = clickableForText(restoredNodes, restored.getString(R.string.first_transfer_retry))
        assertTrue(retry.click())

        val workManager = WorkManager.getInstance(application)
        val deadline = System.currentTimeMillis() + 5_000
        var enqueued = false
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            enqueued =
                workManager
                    .getWorkInfosByTag(TASK_ID.toString())
                    .get(5, TimeUnit.SECONDS)
                    .any { it.state == WorkInfo.State.ENQUEUED }
            if (enqueued) break
            Thread.sleep(10)
        }
        assertTrue("Retry after recreation should enqueue the transfer", enqueued)
    }

    @Test
    fun invalidTaskReviewOffersEditTaskWithoutStarting() {
        injectContainer(task("Incomplete copy", localPath = ""))
        val activity = launch()
        openStartReview(activity, "Incomplete copy")
        val nodes = dialogNodes()
        val invalidText = activity.getString(R.string.task_data_validation_error_no_local_path)
        assertTrue(nodes.any { it.hasText(invalidText) })
        assertTrue(clickableForText(nodes, activity.getString(R.string.first_transfer_edit_task)).click())
        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("Edit task should open the task editor", started)
        assertEquals(TaskActivity::class.java.name, started.component?.className)
        assertEquals(TASK_ID, started.getLongExtra(TaskActivity.ID_EXTRA, -1L))
        assertTrue(
            "Invalid task must not be queued",
            WorkManager
                .getInstance(application)
                .getWorkInfosByTag(TASK_ID.toString())
                .get(5, TimeUnit.SECONDS)
                .none { it.state == WorkInfo.State.ENQUEUED },
        )
    }
}
