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
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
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
import ca.pkay.rcloneexplorer.workmanager.ApprovalChange
import ca.pkay.rcloneexplorer.workmanager.ManualRunOutcome
import ca.pkay.rcloneexplorer.workmanager.ManualRunPhase
import ca.pkay.rcloneexplorer.workmanager.ManualRunStatus
import ca.pkay.rcloneexplorer.workmanager.ManualRunStatusStore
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
    private var repository: FakeDataRepository? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowDialog.reset()
        ConfigurationGeneration.resetForTest(application)
        ManualRunStatusStore.resetForTest(application)
        initializeWorkManager()
    }

    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        shadowOf(Looper.getMainLooper()).idle()
        restoreContainer?.invoke()
        restoreContainer = null
        ConfigurationGeneration.resetForTest(application)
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
        val dataRepository = FakeDataRepository(tasks = mutableListOf(task))
        repository = dataRepository
        dataField.set(container, lazyOf(dataRepository))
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
    fun startTaskReviewsBeforeEnqueueingAndRecreatedStaleEditNeedsFreshConfirmationOnce() {
        injectContainer(task("Photo copy"))
        val activity = launch()
        val workManager = confirmReviewedTransferOnce(activity, "Photo copy")
        val baseline = workIds(workManager)
        openStartReview(activity, "Photo copy")
        assertEquals(
            "Reopening the review must not enqueue another run",
            baseline,
            workIds(workManager),
        )

        controller!!.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        val restored = controller!!.get()
        val title = restored.getString(R.string.first_transfer_review_title)
        awaitNode(restored, "restored review dialog", { dialogNodes() }) { it.hasText(title) }
        assertTrue(dialogNodes().flatMap { it.textValues() }.contains("/sdcard/photos"))
        assertEquals(
            "Recreating the fragment must not enqueue work before confirmation",
            baseline,
            workIds(workManager),
        )
        assertStaleReviewRefreshStartsOnce(restored, workManager, baseline)
    }

    private fun confirmReviewedTransferOnce(
        activity: TasksFragmentHostActivity,
        taskTitle: String,
    ): WorkManager {
        openStartReview(activity, taskTitle)
        val workManager = WorkManager.getInstance(application)
        assertTrue(
            "Opening the review must not enqueue work before confirmation",
            workManager
                .getWorkInfosByTag(TASK_ID.toString())
                .get(5, TimeUnit.SECONDS)
                .none { it.state == WorkInfo.State.ENQUEUED },
        )
        val initialNodes = dialogNodes()
        val dialogTexts = initialNodes.flatMap { it.textValues() }
        assertTrue(dialogTexts.contains("/sdcard/photos"))
        assertTrue(dialogTexts.contains("Copy local to remote"))
        assertTrue(clickableForText(initialNodes, activity.getString(R.string.first_transfer_start)).click())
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
        return workManager
    }

    private fun assertStaleReviewRefreshStartsOnce(
        activity: TasksFragmentHostActivity,
        workManager: WorkManager,
        baseline: Set<java.util.UUID>,
    ) {
        repository!!.tasks.replaceAll { existing ->
            existing.duplicate().apply {
                direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
                remotePath = "changed"
            }
        }
        assertTrue(
            clickableForText(dialogNodes(), activity.getString(R.string.first_transfer_start)).click(),
        )
        val staleText = activity.getString(R.string.first_transfer_review_stale)
        awaitNode(activity, "stale review explanation", { dialogNodes() }) { it.hasText(staleText) }
        assertTrue(
            "Stale confirmation must launch nothing",
            workIds(workManager).none { it !in baseline },
        )
        assertTrue(
            dialogNodes().any { it.hasText(activity.getString(R.string.first_transfer_edit_task)) },
        )
        assertTrue(
            clickableForText(dialogNodes(), activity.getString(R.string.first_transfer_review_again)).click(),
        )
        val refreshedDirection = activity.getString(R.string.sync_direction_local_remote)
        val refreshedTexts = awaitReviewTexts(refreshedDirection)
        assertTrue(
            "Refreshed review must show the edited direction, saw $refreshedTexts",
            refreshedTexts.contains(refreshedDirection),
        )
        assertTrue("Refreshed review must show the edited path", refreshedTexts.contains("changed"))
        assertTrue(
            clickableForText(dialogNodes(), activity.getString(R.string.first_transfer_start)).click(),
        )
        val newWorkIds = awaitNewWorkIds(workManager, baseline)
        assertEquals("Fresh confirmation should enqueue exactly one run", 1, newWorkIds.size)
    }

    @Test
    fun importWithIdenticalTaskDuringReviewRequiresNewConfirmationAfterRotation() {
        injectContainer(task("Photo copy"))
        val activity = launch()
        val workManager = WorkManager.getInstance(application)
        val baseline = workIds(workManager)
        openStartReview(activity, "Photo copy")
        ConfigurationGeneration.advance(application)
        controller!!.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        val restored = controller!!.get()
        val start = restored.getString(R.string.first_transfer_start)
        awaitNode(restored, "restored confirmation", { dialogNodes() }) { it.hasText(start) }
        assertTrue(clickableForText(dialogNodes(), start).click())
        val stale = restored.getString(R.string.first_transfer_review_stale)
        awaitNode(restored, "import invalidated approval", { dialogNodes() }) { it.hasText(stale) }
        assertEquals(baseline, workIds(workManager))
        assertTrue(clickableForText(dialogNodes(), restored.getString(R.string.first_transfer_review_again)).click())
        awaitNode(restored, "new confirmation", { dialogNodes() }) { it.hasText(start) }
        assertEquals(baseline, workIds(workManager))
        assertTrue(clickableForText(dialogNodes(), start).click())
        assertEquals(1, awaitNewWorkIds(workManager, baseline).size)
    }

    @Test
    fun delayedQueueFailureOffersReviewWithoutAutomaticallyRetrying() {
        injectContainer(task("Photo copy"))
        val activity = launch()
        val workManager = WorkManager.getInstance(application)
        val baseline = workIds(workManager)
        ManualRunStatusStore.get(application).put(
            ManualRunStatus("failed", TASK_ID, ManualRunPhase.TERMINAL, ManualRunOutcome.ENQUEUE_FAILED),
        )
        val failed = activity.getString(R.string.first_transfer_start_failed)
        awaitNode(activity, "work queue error", { dialogNodes() }) { it.hasText(failed) }
        assertTrue(clickableForText(dialogNodes(), activity.getString(R.string.first_transfer_review_again)).click())
        val start = activity.getString(R.string.first_transfer_start)
        awaitNode(activity, "fresh confirmation", { dialogNodes() }) { it.hasText(start) }
        assertEquals(baseline, workIds(workManager))
    }

    @Test
    fun queueFailureSurvivesFragmentRecreationAndRetryRecovers() {
        injectContainer(task("Photo copy"))
        val activity = launch()
        fragment(activity).startTransfer = { _, _, _ -> throw IllegalArgumentException("queue failed") }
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
        assertStaleRunStatusDialogsRecoverWithoutEnqueueing(restored, workManager)
    }

    private fun assertStaleRunStatusDialogsRecoverWithoutEnqueueing(
        activity: TasksFragmentHostActivity,
        workManager: WorkManager,
    ) {
        val store = ManualRunStatusStore.get(application)
        val baseline = workIds(workManager)
        store.put(
            ManualRunStatus(
                requestId = "stale-run",
                taskId = TASK_ID,
                phase = ManualRunPhase.TERMINAL,
                outcome = ManualRunOutcome.STALE_APPROVAL,
                changedFields = listOf(ApprovalChange.DIRECTION.name),
                updatedAt = System.currentTimeMillis() + 1_000,
            ),
        )
        val staleText = activity.getString(R.string.first_transfer_review_stale)
        awaitNode(activity, "post-enqueue stale dialog", { dialogNodes() }) { it.hasText(staleText) }
        val nodes = dialogNodes()
        assertTrue(nodes.any { it.hasText(activity.getString(R.string.first_transfer_review_again)) })
        assertTrue(clickableForText(nodes, activity.getString(R.string.first_transfer_edit_task)).click())
        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("Edit task should open the task editor", started)
        assertEquals(TaskActivity::class.java.name, started.component?.className)
        assertEquals(TASK_ID, started.getLongExtra(TaskActivity.ID_EXTRA, -1L))
        assertEquals(null, store.get(TASK_ID))

        store.put(
            ManualRunStatus(
                requestId = "stale-deleted",
                taskId = TASK_ID,
                phase = ManualRunPhase.TERMINAL,
                outcome = ManualRunOutcome.STALE_APPROVAL,
                changedFields = listOf(ApprovalChange.TASK_DELETED.name),
                updatedAt = System.currentTimeMillis() + 2_000,
            ),
        )
        val deletedText = activity.getString(R.string.first_transfer_review_deleted)
        awaitNode(activity, "deleted task stale dialog", { dialogNodes() }) { it.hasText(deletedText) }
        assertTrue(
            clickableForText(dialogNodes(), activity.getString(R.string.first_transfer_review_again)).click(),
        )
        val title = activity.getString(R.string.first_transfer_review_title)
        awaitNode(activity, "fresh review after stale run", { dialogNodes() }) { it.hasText(title) }
        assertTrue(
            "Reviewing again must not enqueue until the user confirms",
            workIds(workManager).none { it !in baseline },
        )
    }

    private fun workIds(workManager: WorkManager): Set<java.util.UUID> =
        workManager
            .getWorkInfosByTag(TASK_ID.toString())
            .get(5, TimeUnit.SECONDS)
            .map { it.id }
            .toSet()

    private fun awaitReviewTexts(expected: String): List<String> {
        val deadline = System.currentTimeMillis() + 5_000
        var texts = emptyList<String>()
        while (System.currentTimeMillis() < deadline) {
            flushComposeTasks(4)
            shadowOf(Looper.getMainLooper()).idle()
            texts = dialogNodes().flatMap { it.textValues() }
            if (texts.contains(expected)) break
            Thread.sleep(10)
        }
        return texts
    }

    private fun awaitNewWorkIds(
        workManager: WorkManager,
        baseline: Set<java.util.UUID>,
    ): List<java.util.UUID> {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            val newIds = workIds(workManager).filter { it !in baseline }
            if (newIds.isNotEmpty()) return newIds
            Thread.sleep(10)
        }
        return emptyList()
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
