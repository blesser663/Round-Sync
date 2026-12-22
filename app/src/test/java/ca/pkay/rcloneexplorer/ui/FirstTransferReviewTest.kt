package ca.pkay.rcloneexplorer.ui

import android.app.Dialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.textValues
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstTransferReviewTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun task(
        direction: Int,
        title: String = "Backup",
    ) = Task(1).apply {
        this.title = title
        remoteId = "gdrive"
        remoteType = 3
        remotePath = "photos"
        localPath = "/sdcard/photos"
        this.direction = direction
    }

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowDialog.reset()
    }

    @After
    fun tearDown() {
        ShadowDialog.reset()
    }

    @Test
    fun copyReviewIdentifiesRemoteLabelPathsAndDestinationOnlyFilesAreKept() {
        val review = firstTransferUi(task(SyncDirectionObject.COPY_LOCAL_TO_REMOTE))
        assertEquals(R.string.sync_direction_copy_local_remote, review.directionLabelRes)
        assertEquals(null, review.sourceRemoteId)
        assertEquals("/sdcard/photos", review.sourcePath)
        assertEquals("gdrive:", review.destinationRemoteId)
        assertEquals("photos", review.destinationPath)
        assertEquals(R.string.first_transfer_risk_copy, review.riskRes)
        assertEquals(RoundSyncBannerTone.Warning, review.riskTone)
        assertEquals(null, review.validationErrorRes)
    }

    @Test
    fun syncReviewWarnsAboutDestinationDeletionInTheCorrectDirection() {
        val review = firstTransferUi(task(SyncDirectionObject.SYNC_REMOTE_TO_LOCAL))
        assertEquals(R.string.sync_direction_remote_local, review.directionLabelRes)
        assertEquals("gdrive:", review.sourceRemoteId)
        assertEquals("photos", review.sourcePath)
        assertEquals(null, review.destinationRemoteId)
        assertEquals("/sdcard/photos", review.destinationPath)
        assertEquals(R.string.first_transfer_risk_sync, review.riskRes)
        assertEquals(RoundSyncBannerTone.Error, review.riskTone)
    }

    @Test
    fun bisyncReviewUsesPathsAndBidirectionalRisk() {
        val review = firstTransferUi(task(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL))
        assertEquals(R.string.first_transfer_direction_bisync, review.directionLabelRes)
        assertEquals("gdrive:", review.sourceRemoteId)
        assertEquals("photos", review.sourcePath)
        assertEquals("/sdcard/photos", review.destinationPath)
        assertEquals(R.string.first_transfer_risk_bisync, review.riskRes)
        assertEquals(RoundSyncBannerTone.Error, review.riskTone)
    }

    private fun sftpTask(
        direction: Int,
        path: String,
        rootMode: Boolean?,
    ) = Task(2).apply {
        title = "SFTP backup"
        remoteId = "files"
        remoteType = ca.pkay.rcloneexplorer.Items.RemoteItem.SFTP
        remotePath = path
        remoteRootMode = rootMode
        localPath = "/sdcard/photos"
        this.direction = direction
    }

    @Test
    fun sftpReviewDistinguishesLoginHomeFromFilesystemRootInBothDirections() {
        val homeCopy =
            firstTransferUi(
                sftpTask(SyncDirectionObject.COPY_LOCAL_TO_REMOTE, "/photos", rootMode = false),
            )
        assertEquals("files:photos", homeCopy.destinationPath)
        val rootCopy =
            firstTransferUi(
                sftpTask(SyncDirectionObject.COPY_LOCAL_TO_REMOTE, "/photos", rootMode = true),
            )
        assertEquals("files:/photos", rootCopy.destinationPath)
        val homeDownload =
            firstTransferUi(
                sftpTask(SyncDirectionObject.COPY_REMOTE_TO_LOCAL, "/photos", rootMode = false),
            )
        assertEquals("files:photos", homeDownload.sourcePath)
        val rootDownload =
            firstTransferUi(
                sftpTask(SyncDirectionObject.COPY_REMOTE_TO_LOCAL, "/photos", rootMode = true),
            )
        assertEquals("files:/photos", rootDownload.sourcePath)
        val homeSync =
            firstTransferUi(
                sftpTask(SyncDirectionObject.SYNC_REMOTE_TO_LOCAL, "/photos", rootMode = false),
            )
        assertEquals("files:photos", homeSync.sourcePath)
        val rootSync =
            firstTransferUi(
                sftpTask(SyncDirectionObject.SYNC_REMOTE_TO_LOCAL, "/photos", rootMode = true),
            )
        assertEquals("files:/photos", rootSync.sourcePath)
        val homeBisync =
            firstTransferUi(
                sftpTask(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, "/photos", rootMode = false),
            )
        assertEquals("files:photos", homeBisync.sourcePath)
        val rootBisync =
            firstTransferUi(
                sftpTask(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, "/photos", rootMode = true),
            )
        assertEquals("files:/photos", rootBisync.sourcePath)
    }

    @Test
    fun sftpReviewShowsRootFoldersAndRequiresReselectionForAmbiguousLegacyPaths() {
        assertEquals(
            "files:",
            firstTransferUi(
                sftpTask(SyncDirectionObject.COPY_LOCAL_TO_REMOTE, "/", rootMode = false),
            ).destinationPath,
        )
        assertEquals(
            "files:/",
            firstTransferUi(
                sftpTask(SyncDirectionObject.COPY_LOCAL_TO_REMOTE, "/", rootMode = true),
            ).destinationPath,
        )
        val legacyRoot =
            firstTransferUi(
                sftpTask(SyncDirectionObject.COPY_LOCAL_TO_REMOTE, "/", rootMode = null),
            )
        assertEquals("files:/", legacyRoot.destinationPath)
        assertEquals(null, legacyRoot.validationErrorRes)
        val legacyRelative =
            firstTransferUi(
                sftpTask(SyncDirectionObject.COPY_LOCAL_TO_REMOTE, "photos", rootMode = null),
            )
        assertEquals("files:photos", legacyRelative.destinationPath)
        assertEquals(null, legacyRelative.validationErrorRes)
        val ambiguous =
            firstTransferUi(
                sftpTask(SyncDirectionObject.COPY_LOCAL_TO_REMOTE, "/photos", rootMode = null),
            )
        assertEquals(R.string.task_data_validation_error_reselect_remote_path, ambiguous.validationErrorRes)
        val ambiguousNested =
            firstTransferUi(
                sftpTask(SyncDirectionObject.SYNC_REMOTE_TO_LOCAL, "//files/docs", rootMode = null),
            )
        assertEquals(R.string.task_data_validation_error_reselect_remote_path, ambiguousNested.validationErrorRes)
    }

    @Test
    fun validationReportsMissingPathsRemoteAndInvalidDirection() {
        assertEquals(
            R.string.task_data_validation_error_no_local_path,
            firstTransferValidationErrorRes(task(SyncDirectionObject.COPY_LOCAL_TO_REMOTE).apply { localPath = "" }),
        )
        assertEquals(
            R.string.task_data_validation_error_no_remote_path,
            firstTransferValidationErrorRes(task(SyncDirectionObject.COPY_LOCAL_TO_REMOTE).apply { remotePath = " " }),
        )
        assertEquals(
            R.string.first_transfer_validation_missing_remote,
            firstTransferValidationErrorRes(task(SyncDirectionObject.COPY_LOCAL_TO_REMOTE).apply { remoteId = "" }),
        )
        assertEquals(
            R.string.first_transfer_validation_invalid_direction,
            firstTransferValidationErrorRes(
                task(SyncDirectionObject.COPY_LOCAL_TO_REMOTE).apply { direction = 99 },
            ),
        )
    }

    @Test
    fun copyReviewDialogShowsAllTransferDetailsBeforeConfirmation() {
        var confirmed = 0
        var dismissed = 0
        val review = firstTransferUi(task(SyncDirectionObject.COPY_LOCAL_TO_REMOTE, "Family photos"))
        launch {
            FirstTransferReviewDialog(
                review = review,
                onDismiss = { dismissed += 1 },
                onConfirm = { confirmed += 1 },
                onEdit = {},
            )
        }
        val dialog = latestDialog()
        val nodes = dialogNodes(dialog)
        val texts = nodes.flatMap { it.textValues() }
        assertTrue(texts.contains(context.getString(R.string.first_transfer_review_title)))
        assertTrue(texts.contains("Family photos"))
        assertTrue(texts.contains("/sdcard/photos"))
        assertTrue(texts.contains("gdrive:"))
        assertTrue(texts.contains("photos"))
        assertTrue(texts.contains(context.getString(R.string.sync_direction_copy_local_remote)))
        assertTrue(texts.contains(context.getString(R.string.first_transfer_risk_copy)))
        assertEquals(0, confirmed)

        val start = clickableForText(nodes, context.getString(R.string.first_transfer_start))
        assertTrue(start.click())
        assertEquals(1, confirmed)
        val cancel = clickableForText(dialogNodes(dialog), context.getString(R.string.cancel))
        assertTrue(cancel.click())
        assertEquals(1, dismissed)
    }

    @Test
    fun syncReviewDialogWarnsAboutDeletionBeforeStarting() {
        val review = firstTransferUi(task(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, "Delete risk"))
        launch {
            FirstTransferReviewDialog(
                review = review,
                onDismiss = {},
                onConfirm = {},
                onEdit = {},
            )
        }
        val dialog = latestDialog()
        val texts = dialogNodes(dialog).flatMap { it.textValues() }
        assertTrue(texts.contains(context.getString(R.string.sync_direction_local_remote)))
        assertTrue(texts.contains(context.getString(R.string.first_transfer_risk_sync)))
        val nodes = dialogNodes(dialog)
        assertNotNull(
            "Sync review must require an explicit Start transfer action",
            nodes.firstOrNull { it.hasText(context.getString(R.string.first_transfer_start)) },
        )
    }

    @Test
    fun invalidTaskShowsRecoverableErrorAndEditTaskInsteadOfStarting() {
        var edited = 0
        var dismissed = 0
        val invalid = task(SyncDirectionObject.COPY_LOCAL_TO_REMOTE, "Incomplete draft").apply { localPath = "" }
        launch {
            FirstTransferReviewDialog(
                review = firstTransferUi(invalid),
                onDismiss = { dismissed += 1 },
                onConfirm = {},
                onEdit = { edited += 1 },
            )
        }
        val dialog = latestDialog()
        val nodes = dialogNodes(dialog)
        val texts = nodes.flatMap { it.textValues() }
        assertTrue(texts.contains(context.getString(R.string.task_data_validation_error_no_local_path)))
        assertFalse(texts.contains(context.getString(R.string.first_transfer_start)))
        val edit = clickableForText(nodes, context.getString(R.string.first_transfer_edit_task))
        assertTrue(edit.click())
        assertEquals(1, edited)
        val cancel = clickableForText(dialogNodes(dialog), context.getString(R.string.cancel))
        assertTrue(cancel.click())
        assertEquals(1, dismissed)
    }

    @Test
    fun startFailureOffersRetryEditAndCancelRecoveryActions() {
        var confirmed = 0
        var edited = 0
        var dismissed = 0
        launch {
            FirstTransferReviewDialog(
                review = firstTransferUi(task(SyncDirectionObject.COPY_LOCAL_TO_REMOTE)),
                startFailed = true,
                onDismiss = { dismissed += 1 },
                onConfirm = { confirmed += 1 },
                onEdit = { edited += 1 },
            )
        }
        val dialog = latestDialog()
        var nodes = dialogNodes(dialog)
        var texts = nodes.flatMap { it.textValues() }
        assertTrue(texts.contains(context.getString(R.string.first_transfer_start_failed)))
        assertTrue(clickableForText(nodes, context.getString(R.string.first_transfer_retry)).click())
        assertEquals(1, confirmed)
        nodes = dialogNodes(dialog)
        assertTrue(clickableForText(nodes, context.getString(R.string.first_transfer_edit_task)).click())
        assertEquals(1, edited)
        nodes = dialogNodes(dialog)
        assertTrue(clickableForText(nodes, context.getString(R.string.cancel)).click())
        assertEquals(1, dismissed)
    }

    @Test
    @Config(qualifiers = "w320dp-h320dp")
    fun compactDarkLargeFontReviewKeepsScrollableDetailsAndActionsReachable() {
        val review =
            firstTransferUi(
                task(
                    SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                    "Family archive / northern region / holiday photos / very long task title",
                ).apply {
                    remotePath =
                        "very/long/destination/path/with/many/segments/" +
                        "that/must/wrap/inside/the/transfer/review/dialog"
                    localPath = "/storage/emulated/0/Download/round-sync/long/source/folder/path"
                },
            )
        var retried = 0
        launch(dark = true, fontScale = 2f) {
            FirstTransferReviewDialog(
                review = review,
                startFailed = true,
                onDismiss = {},
                onConfirm = { retried += 1 },
                onEdit = {},
            )
        }
        val dialog = latestDialog()
        val decor = dialogDecor(dialog)
        val initialNodes = dialogNodes(dialog)
        val initialRoot = initialNodes.first()
        val title = initialNodes.first { it.hasText(context.getString(R.string.first_transfer_review_title)) }
        assertInsideRoot(title, initialRoot, "Review title")
        scrollToEnd(decor, initialNodes)
        val nodes = dialogNodes(dialog)
        val root = nodes.first()
        val retry = clickableForText(nodes, context.getString(R.string.first_transfer_retry))
        val edit = clickableForText(nodes, context.getString(R.string.first_transfer_edit_task))
        val cancel = clickableForText(nodes, context.getString(R.string.cancel))
        assertInsideRoot(retry, root, "Retry action")
        assertInsideRoot(edit, root, "Edit action")
        assertInsideRoot(cancel, root, "Cancel action")
        assertTrue(retry.click())
        assertEquals(1, retried)
    }

    @Test
    @Config(qualifiers = "w320dp-h320dp")
    fun sftpCompactDarkLargeFontReviewShowsRootAndKeepsActionsReachable() {
        val longPath =
            "/" +
                (1..8).joinToString("/") { index ->
                    "destination-segment-$index-with-a-long-name"
                }
        val review =
            firstTransferUi(
                sftpTask(
                    SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                    longPath,
                    rootMode = true,
                ).apply {
                    localPath = "/storage/emulated/0/Download/round-sync/long/source/folder/path"
                    title = "Long SFTP archive transfer title for compact screens"
                },
            )
        assertEquals("files:$longPath", review.destinationPath)
        assertEquals(R.string.first_transfer_sftp_filesystem_root, review.destinationBaseRes)
        var edited = 0
        launch(dark = true, fontScale = 2f) {
            FirstTransferReviewDialog(
                review = review,
                startFailed = true,
                onDismiss = {},
                onConfirm = {},
                onEdit = { edited += 1 },
            )
        }
        val dialog = latestDialog()
        val decor = dialogDecor(dialog)
        val initialNodes = dialogNodes(dialog)
        val initialTexts = initialNodes.flatMap { it.textValues() }
        assertTrue(initialTexts.contains(context.getString(R.string.first_transfer_sftp_filesystem_root)))
        assertTrue(initialTexts.contains("files:$longPath"))
        scrollToEnd(decor, initialNodes)
        val nodes = dialogNodes(dialog)
        val root = nodes.first()
        val edit = clickableForText(nodes, context.getString(R.string.first_transfer_edit_task))
        val cancel = clickableForText(nodes, context.getString(R.string.cancel))
        assertInsideRoot(edit, root, "SFTP edit action")
        assertInsideRoot(cancel, root, "SFTP cancel action")
        assertTrue(edit.click())
        assertEquals(1, edited)
    }

    @Test
    fun reviewWarnsAboutAutomaticFollowupsOnlyWhenConfigured() {
        val task = task(SyncDirectionObject.COPY_LOCAL_TO_REMOTE)
        task.onSuccessFollowup = -1L
        assertFalse(firstTransferUi(task).hasFollowup)
        task.onFailFollowup = 42L
        assertTrue(firstTransferUi(task).hasFollowup)
        task.onFailFollowup = null
        task.onSuccessFollowup = 43L
        launch {
            FirstTransferReviewDialog(
                review = firstTransferUi(task),
                onDismiss = {},
                onConfirm = {},
                onEdit = {},
            )
        }
        val warning = context.getString(R.string.first_transfer_followup_warning)
        assertTrue(dialogNodes(latestDialog()).any { it.hasText(warning) })
    }

    @Test
    fun startIsDisabledWhileTheOriginalFilterSnapshotLoads() {
        launch {
            FirstTransferReviewDialog(
                review = firstTransferUi(task(SyncDirectionObject.COPY_LOCAL_TO_REMOTE)),
                confirmEnabled = false,
                onDismiss = {},
                onConfirm = { error("must not enqueue before capture") },
                onEdit = {},
            )
        }
        val nodes = dialogNodes(latestDialog())
        val start = clickableForText(nodes, context.getString(R.string.first_transfer_start))
        assertTrue(start.config.contains(SemanticsProperties.Disabled))
    }

    @Test
    fun staleReviewExplainsChangeAndOffersReviewAgainOrEdit() {
        var reviewedAgain = 0
        var edited = 0
        var dismissed = 0
        launch {
            FirstTransferReviewDialog(
                review = firstTransferUi(task(SyncDirectionObject.COPY_LOCAL_TO_REMOTE)),
                staleMessageRes = R.string.first_transfer_review_stale,
                onDismiss = { dismissed += 1 },
                onConfirm = {},
                onReviewAgain = { reviewedAgain += 1 },
                onEdit = { edited += 1 },
            )
        }
        val dialog = latestDialog()
        var nodes = dialogNodes(dialog)
        var texts = nodes.flatMap { it.textValues() }
        assertTrue(texts.contains(context.getString(R.string.first_transfer_review_stale)))
        assertFalse(
            "Stale review must not offer a stale Start action",
            texts.contains(context.getString(R.string.first_transfer_start)),
        )
        assertTrue(clickableForText(nodes, context.getString(R.string.first_transfer_review_again)).click())
        assertEquals(1, reviewedAgain)
        nodes = dialogNodes(dialog)
        assertTrue(clickableForText(nodes, context.getString(R.string.first_transfer_edit_task)).click())
        assertEquals(1, edited)
        nodes = dialogNodes(dialog)
        assertTrue(clickableForText(nodes, context.getString(R.string.cancel)).click())
        assertEquals(1, dismissed)
    }

    private fun launch(
        dark: Boolean = false,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    val currentDensity = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(currentDensity.density, fontScale = fontScale),
                    ) {
                        RoundSyncTheme(darkTheme = dark, dynamicColor = false) {
                            content()
                        }
                    }
                }
                pump()
            }

    private fun pump(tasks: Int = 24) {
        flushComposeTasks(tasks)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun latestDialog(): Dialog {
        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull("Expected a dialog window", dialog)
        assertTrue("Expected the dialog to be showing", dialog.isShowing)
        return dialog
    }

    private fun dialogDecor(dialog: Dialog): View = requireNotNull(dialog.window).decorView

    private fun dialogNodes(dialog: Dialog): List<SemanticsNode> {
        val decor = dialogDecor(dialog)
        val ownerView =
            findSemanticsOwnerView(decor)
                ?: error("Compose semantics owner view not found in dialog")
        val owner =
            ownerView.javaClass.getMethod("getSemanticsOwner").invoke(ownerView) as SemanticsOwner
        val root = owner.unmergedRootSemanticsNode

        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return flatten(root)
    }

    private fun findSemanticsOwnerView(view: View): View? =
        if (view.javaClass.methods.any { it.name == "getSemanticsOwner" }) {
            view
        } else if (view is ViewGroup) {
            (0 until view.childCount)
                .asSequence()
                .mapNotNull { findSemanticsOwnerView(view.getChildAt(it)) }
                .firstOrNull()
        } else {
            null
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

    private fun assertInsideRoot(
        node: SemanticsNode,
        root: SemanticsNode,
        label: String,
    ) {
        val bounds = node.boundsInRoot
        val rootBounds = root.boundsInRoot
        assertTrue("$label should have positive width: $bounds", bounds.width > 0f)
        assertTrue("$label should have positive height: $bounds", bounds.height > 0f)
        assertTrue(
            "$label should stay inside horizontal bounds $rootBounds, was $bounds",
            bounds.left >= rootBounds.left - 1f && bounds.right <= rootBounds.right + 1f,
        )
        assertTrue(
            "$label should stay inside vertical bounds $rootBounds, was $bounds",
            bounds.top >= rootBounds.top - 1f && bounds.bottom <= rootBounds.bottom + 1f,
        )
    }

    private fun verticalScrollNode(nodes: List<SemanticsNode>): SemanticsNode =
        nodes.firstOrNull {
            it.config.contains(SemanticsActions.ScrollBy) &&
                it.config.contains(SemanticsProperties.VerticalScrollAxisRange)
        } ?: error("Expected a vertically scrollable node")

    private fun scrollToEnd(
        view: View,
        nodes: List<SemanticsNode>,
    ) {
        val scrollable = verticalScrollNode(nodes)
        val range = scrollable.config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("Content should overflow the compact viewport", range.maxValue() > 0f)
        val scrolled = scrollable.config[SemanticsActions.ScrollBy].action?.invoke(0f, 10_000f)
        assertTrue("ScrollBy should move the content", scrolled == true)
        pump(12)
        relayoutForTest(view)
    }

    private fun relayoutForTest(view: View) {
        fun forceLayoutRecursive(current: View) {
            current.forceLayout()
            if (current is ViewGroup) {
                for (index in 0 until current.childCount) {
                    forceLayoutRecursive(current.getChildAt(index))
                }
            }
        }
        forceLayoutRecursive(view)
        val width = view.measuredWidth
        val height = view.measuredHeight
        if (width > 0 && height > 0) {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            view.layout(view.left, view.top, view.left + width, view.top + height)
        }
    }
}
