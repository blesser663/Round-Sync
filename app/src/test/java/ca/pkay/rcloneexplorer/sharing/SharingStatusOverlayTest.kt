package ca.pkay.rcloneexplorer.sharing

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.testTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.compose.ui.platform.testTag as composeTestTag

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SharingStatusOverlayTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchOverlay(
        state: SharingStatusUiState,
        onCancel: () -> Unit = {},
        onCloseError: () -> Unit = {},
        onRetry: () -> Unit = {},
    ): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.showContent {
                    RoundSyncTheme(darkTheme = false) {
                        SharingStatusOverlay(
                            state = state,
                            onCancel = onCancel,
                            onCloseError = onCloseError,
                            onRetry = onRetry,
                        )
                    }
                }
            }

    private fun AbstractComposeView.node(tag: String): SemanticsNode? =
        semanticsNodes(merged = true).firstOrNull { it.testTag() == tag }

    private fun AbstractComposeView.hasAnyText(text: String): Boolean =
        semanticsNodes(merged = true).any { it.hasText(text) }

    private fun SemanticsNode.isFocused(): Boolean =
        config.contains(SemanticsProperties.Focused) && config[SemanticsProperties.Focused]

    private fun SemanticsNode.requestFocus(): Boolean =
        config.contains(SemanticsActions.RequestFocus) &&
            config[SemanticsActions.RequestFocus].action?.invoke() == true

    private fun preparingState(
        destination: ShareDestinationSummary? =
            ShareDestinationSummary(
                remoteName = "drive",
                remoteDisplayName = "local",
                path = "/photos",
            ),
    ): SharingStatusUiState =
        SharingStatusUiState(
            destination = destination,
            totalFiles = 3,
            preparedFiles = 1,
            currentFileName = "photo.jpg",
            isPreparing = true,
        )

    @Test
    fun preparingShowsDestinationFileCountCurrentNameProgressAndCancel() {
        var cancelCalls = 0
        val activity = launchOverlay(preparingState(), onCancel = { cancelCalls++ })

        assertNotNull(activity.composeView.node(SharingStatusTags.ROOT))
        assertNotNull(activity.composeView.node(SharingStatusTags.PROGRESS))
        val destination = activity.composeView.node(SharingStatusTags.DESTINATION)
        assertNotNull(destination)
        assertTrue(
            destination!!.hasText(
                activity.getString(R.string.share_status_destination_value, "local", "/photos"),
            ),
        )
        val count = activity.composeView.node(SharingStatusTags.PROGRESS_COUNT)
        assertNotNull(count)
        assertTrue(count!!.hasText(activity.getString(R.string.share_status_progress_count, 1, 3)))
        val current = activity.composeView.node(SharingStatusTags.CURRENT_FILE)
        assertNotNull(current)
        assertTrue(current!!.hasText(activity.getString(R.string.share_status_progress_current, "photo.jpg")))
        assertTrue(
            activity.composeView
                .semanticsNodes(merged = true)
                .any { it.config.contains(SemanticsProperties.ProgressBarRangeInfo) },
        )
        val cancel = activity.composeView.node(SharingStatusTags.CANCEL)
        assertNotNull(cancel)
        assertTrue(cancel!!.click())
        assertEquals(1, cancelCalls)
    }

    @Test
    fun queuingShowsDestinationCountAndCancel() {
        var cancelCalls = 0
        val state =
            SharingStatusUiState(
                destination =
                    ShareDestinationSummary(
                        remoteName = "drive",
                        remoteDisplayName = "Cloud",
                        path = "Backups/Phone",
                    ),
                totalFiles = 2,
                isQueuing = true,
            )
        val activity = launchOverlay(state, onCancel = { cancelCalls++ })

        assertTrue(activity.composeView.hasAnyText(activity.getString(R.string.share_status_title_uploading)))
        val destination = activity.composeView.node(SharingStatusTags.DESTINATION)
        assertTrue(
            destination!!.hasText(
                activity.getString(R.string.share_status_destination_value, "Cloud", "Backups/Phone"),
            ),
        )
        val count = activity.composeView.node(SharingStatusTags.PROGRESS_COUNT)
        assertTrue(count!!.hasText(activity.getString(R.string.share_status_uploading_count, 2)))
        val cancel = activity.composeView.node(SharingStatusTags.CANCEL)
        assertNotNull(cancel)
        assertTrue(cancel!!.click())
        assertEquals(1, cancelCalls)
    }

    @Test
    fun everyFailureShowsActionableMessageCloseAndOnlyPreflightRetry() {
        val cases =
            listOf(
                ShareFailure.PermissionLost to R.string.share_error_permission,
                ShareFailure.DuplicateNames to R.string.share_error_duplicates,
                ShareFailure.CopyFailed to R.string.share_error_copy_failed,
                ShareFailure.EnqueueFailed to R.string.share_error_enqueue_failed,
                ShareFailure.PreflightFailed to R.string.share_error_preflight_failed,
            )
        for ((failure, messageRes) in cases) {
            var closeCalls = 0
            var retryCalls = 0
            val state =
                SharingStatusUiState(
                    failure = failure,
                    failedFileName = if (failure == ShareFailure.PermissionLost) "secret.pdf" else null,
                )
            val activity =
                launchOverlay(
                    state,
                    onCloseError = { closeCalls++ },
                    onRetry = { retryCalls++ },
                )

            assertNotNull("Missing error node for $failure", activity.composeView.node(SharingStatusTags.ERROR))
            assertTrue(
                "Missing message for $failure",
                activity.composeView.hasAnyText(activity.getString(messageRes)),
            )
            val close = activity.composeView.node(SharingStatusTags.ERROR_CLOSE)
            assertNotNull(close)
            assertTrue(close!!.click())
            assertEquals(1, closeCalls)

            val retry = activity.composeView.node(SharingStatusTags.ERROR_RETRY)
            if (failure == ShareFailure.PreflightFailed) {
                assertNotNull(retry)
                assertTrue(retry!!.click())
                assertEquals(1, retryCalls)
            } else {
                assertNull("Unexpected retry action for $failure", retry)
                assertEquals(0, retryCalls)
            }
            val failedFile = activity.composeView.node(SharingStatusTags.ERROR_FILE)
            if (failure == ShareFailure.PermissionLost) {
                assertNotNull(failedFile)
                assertTrue(failedFile!!.hasText(activity.getString(R.string.share_error_file, "secret.pdf")))
            } else {
                assertNull(failedFile)
            }
        }
    }

    @Test
    @Suppress("LongMethod")
    fun failureClearsExistingComposeFocusAndKeepsModalActionFocusAcrossUpdates() {
        // Android accessibility focus cannot be reliably placed or observed from Robolectric's
        // Compose host, so assert native Compose focus state here. SharingHostChromeFocusTest
        // covers the host-level focus and accessibility importance blocking.
        val underlyingTag = "sharing_underlying_focus"
        var state by mutableStateOf(preparingState())
        val activity =
            Robolectric
                .buildActivity(ShellHostActivity::class.java)
                .setup()
                .get()
                .also { host ->
                    host.showContent {
                        RoundSyncTheme(darkTheme = false) {
                            Box(Modifier.fillMaxSize()) {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .composeTestTag(underlyingTag)
                                            .focusable(),
                                )
                                SharingStatusOverlay(
                                    state = state,
                                    onCancel = {},
                                    onCloseError = {},
                                    onRetry = {},
                                )
                            }
                        }
                    }
                }

        val underlying = activity.composeView.node(underlyingTag)
        assertNotNull("Underlying focusable content missing", underlying)
        assertTrue("Underlying content should accept focus", underlying!!.requestFocus())
        flushComposeTasks(24)
        assertTrue(
            "Underlying content should hold focus before failure",
            activity.composeView.node(underlyingTag)!!.isFocused(),
        )

        state = SharingStatusUiState(failure = ShareFailure.CopyFailed)
        flushComposeTasks(24)
        assertFalse(
            "Failure modal activation must clear existing descendant focus",
            activity.composeView.node(underlyingTag)!!.isFocused(),
        )
        val close = activity.composeView.node(SharingStatusTags.ERROR_CLOSE)
        assertNotNull("Error close action missing", close)
        assertTrue("Modal error action should accept focus", close!!.requestFocus())
        flushComposeTasks(24)
        assertTrue(
            "Modal error action should remain focused after activation",
            activity.composeView.node(SharingStatusTags.ERROR_CLOSE)!!.isFocused(),
        )

        state = state.copy(failedFileName = "later.txt")
        flushComposeTasks(24)
        assertTrue(
            "Later status recomposition must not steal modal action focus",
            activity.composeView.node(SharingStatusTags.ERROR_CLOSE)!!.isFocused(),
        )
    }

    @Test
    fun idleStateDoesNotRenderStatusRoot() {
        val activity = launchOverlay(SharingStatusUiState())

        assertNull(activity.composeView.node(SharingStatusTags.ROOT))
        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(nodes.none { it.testTag() == SharingStatusTags.ROOT })
        assertTrue(nodes.none { it.config.contains(SemanticsProperties.Text) })
    }
}
