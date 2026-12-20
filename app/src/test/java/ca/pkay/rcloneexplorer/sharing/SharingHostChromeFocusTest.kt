package ca.pkay.rcloneexplorer.sharing

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.flushCompose
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.testTag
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
import androidx.compose.ui.platform.testTag as composeTestTag

private const val CONTENT_FOCUS_TAG = "sharing_host_underlying_focus"

class SharingChromeHostActivity : AppCompatActivity() {
    internal lateinit var chrome: SharingHostChrome
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        chrome =
            SharingHostChrome(
                activity = this,
                onBack = {},
                onMenuAction = {},
                onCancelStatus = {},
                onCloseError = {},
                onRetryPreflight = {},
            )
        chrome.updateTitle("Sharing")
        setContentView(chrome.createContentView())
        val restored = SharingStatusStateStore.restore(savedInstanceState)
        if (restored.failure != null) {
            chrome.updateStatus(restored)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SharingHostChromeFocusTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun SemanticsNode.isFocused(): Boolean =
        config.contains(SemanticsProperties.Focused) && config[SemanticsProperties.Focused]

    private fun SemanticsNode.requestFocus(): Boolean =
        config.contains(SemanticsActions.RequestFocus) &&
            config[SemanticsActions.RequestFocus].action?.invoke() == true

    private fun ComposeView.showFocusableContent() {
        setContent {
            FocusableHostContent()
        }
        flushCompose()
    }

    private fun ComposeView.focusableContentNode(): SemanticsNode? =
        semanticsNodes(merged = true).firstOrNull { it.testTag() == CONTENT_FOCUS_TAG }

    private fun addFocusableContent(
        activity: AppCompatActivity,
        container: ViewGroup,
    ): ComposeView {
        val compose =
            ComposeView(activity).apply {
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            }
        container.addView(compose)
        compose.showFocusableContent()
        return compose
    }

    @Composable
    private fun FocusableHostContent() {
        RoundSyncTheme(darkTheme = false) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .composeTestTag(CONTENT_FOCUS_TAG)
                        .focusable(),
            )
        }
    }

    @Test
    @Suppress("LongMethod")
    fun failureActivationClearsTopBarAndContentFocusWhileModalActionKeepsFocus() {
        // Compose focus is asserted through semantics Focused state. Android accessibility focus
        // clearing is asserted through the host views' accessibility importance while modal.
        val activity =
            Robolectric
                .buildActivity(SharingChromeHostActivity::class.java)
                .setup()
                .get()
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()

        val topBar = activity.findViewById<ComposeView>(R.id.sharing_top_bar)
        assertNotNull("Sharing top bar ComposeView not found", topBar)
        topBar.flushCompose()
        val container = activity.findViewById<ViewGroup>(R.id.flFragment)
        val contentCompose = addFocusableContent(activity, container)

        fun contentNode(): SemanticsNode? = contentCompose.focusableContentNode()

        val initial = contentNode()
        assertNotNull("Underlying focusable content missing", initial)
        assertTrue("Underlying content should accept focus", initial!!.requestFocus())
        flushComposeTasks()
        assertTrue(
            "Underlying content should hold focus before failure",
            contentNode()!!.isFocused(),
        )

        activity.chrome.updateStatus(SharingStatusUiState(failure = ShareFailure.CopyFailed))
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(
            "Failure overlay must clear focus from fragment content",
            contentNode()!!.isFocused(),
        )
        assertFalse("Fragment container should be disabled during failure", container.isEnabled)
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, container.descendantFocusability)
        assertEquals(
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
            container.importantForAccessibility,
        )
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, topBar.descendantFocusability)
        assertEquals(
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
            topBar.importantForAccessibility,
        )

        val close = statusNode(activity, SharingStatusTags.ERROR_CLOSE)
        assertNotNull("Error close action missing", close)
        assertTrue("Modal error action should accept focus", close!!.requestFocus())
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "Modal error action should hold focus",
            statusNode(activity, SharingStatusTags.ERROR_CLOSE)!!.isFocused(),
        )

        activity.chrome.updateStatus(
            SharingStatusUiState(
                failure = ShareFailure.CopyFailed,
                failedFileName = "later.txt",
            ),
        )
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "Repeated status updates must not steal modal action focus",
            statusNode(activity, SharingStatusTags.ERROR_CLOSE)!!.isFocused(),
        )

        activity.chrome.updateStatus(SharingStatusUiState())
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Fragment container should be re-enabled after failure clears", container.isEnabled)
        assertEquals(ViewGroup.FOCUS_BEFORE_DESCENDANTS, container.descendantFocusability)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, container.importantForAccessibility)
        assertEquals(ViewGroup.FOCUS_BEFORE_DESCENDANTS, topBar.descendantFocusability)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, topBar.importantForAccessibility)

        val backAction =
            topBar
                .semanticsNodes(merged = true)
                .firstOrNull { it.config.contains(SemanticsActions.RequestFocus) }
        assertNotNull("Top bar focusable action missing", backAction)
        assertTrue("Top bar action should accept focus when modal is closed", backAction!!.requestFocus())
        flushComposeTasks()
        assertTrue(
            "Top bar action should hold focus before failure",
            topBar.semanticsNodes(merged = true).any { it.isFocused() },
        )

        activity.chrome.updateStatus(SharingStatusUiState(failure = ShareFailure.PreflightFailed))
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(
            "Failure overlay must clear focus from the top bar",
            topBar.semanticsNodes(merged = true).any { it.isFocused() },
        )
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, topBar.descendantFocusability)
    }

    @Test
    @Suppress("LongMethod")
    fun recreatedRestoredFailureBlocksUnderlyingFocusAndKeepsOverlayActionFocusable() {
        val firstController =
            Robolectric
                .buildActivity(SharingChromeHostActivity::class.java)
                .setup()
        val first = firstController.get()
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()
        val firstContainer = first.findViewById<ViewGroup>(R.id.flFragment)
        val firstContent = addFocusableContent(first, firstContainer)
        val firstNode = firstContent.focusableContentNode()
        assertNotNull("Underlying focusable content missing", firstNode)
        assertTrue("Underlying content should accept focus", firstNode!!.requestFocus())
        flushComposeTasks()
        assertTrue(
            "Underlying content should hold focus before recreation",
            firstContent.focusableContentNode()!!.isFocused(),
        )

        val savedState = Bundle()
        firstController.saveInstanceState(savedState)
        // Model a failure persisted alongside the focused hierarchy before rotation.
        SharingStatusStateStore.save(savedState, SharingStatusUiState(failure = ShareFailure.CopyFailed))
        firstController.pause().stop().destroy()

        val secondController =
            Robolectric
                .buildActivity(SharingChromeHostActivity::class.java)
                .create(savedState)
                .start()
                .resume()
                .visible()
        try {
            flushComposeTasks()
            shadowOf(Looper.getMainLooper()).idle()
            val restored = secondController.get()
            val container = restored.findViewById<ViewGroup>(R.id.flFragment)
            val topBar = restored.findViewById<ComposeView>(R.id.sharing_top_bar)
            topBar.flushCompose()
            assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, container.descendantFocusability)
            assertEquals(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
                container.importantForAccessibility,
            )
            assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, topBar.descendantFocusability)
            assertEquals(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
                topBar.importantForAccessibility,
            )

            val restoredContent = addFocusableContent(restored, container)
            val restoredNode = restoredContent.focusableContentNode()
            assertNotNull("Restored underlying content missing", restoredNode)
            assertFalse(
                "Restored failure must block focus on underlying content",
                restoredNode!!.requestFocus(),
            )
            flushComposeTasks()
            assertFalse(
                "Underlying content must remain unfocused after restored failure",
                restoredContent.focusableContentNode()!!.isFocused(),
            )

            val close = statusNode(restored, SharingStatusTags.ERROR_CLOSE)
            assertNotNull("Error close action missing", close)
            assertTrue("Error overlay action should accept focus", close!!.requestFocus())
            flushComposeTasks()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(
                "Error overlay action should remain focused after recreation",
                statusNode(restored, SharingStatusTags.ERROR_CLOSE)!!.isFocused(),
            )
        } finally {
            secondController.pause().stop().destroy()
        }
    }

    @Test
    fun failureBeforeViewCreationCreatesBlockedChromeWithFullHeightStatus() {
        val activity =
            Robolectric
                .buildActivity(SharingChromeHostActivity::class.java)
                .setup()
                .get()
        val chrome =
            SharingHostChrome(
                activity = activity,
                onBack = {},
                onMenuAction = {},
                onCancelStatus = {},
                onCloseError = {},
                onRetryPreflight = {},
            )
        chrome.updateStatus(SharingStatusUiState(failure = ShareFailure.CopyFailed))
        val view = chrome.createContentView()
        val topBar = view.findViewById<ComposeView>(R.id.sharing_top_bar)
        val status = view.findViewById<ComposeView>(R.id.sharing_status)
        val container = view.findViewById<ViewGroup>(R.id.flFragment)
        assertNotNull("Sharing top bar ComposeView missing", topBar)
        assertNotNull("Sharing status ComposeView missing", status)
        assertNotNull("Sharing fragment container missing", container)
        assertEquals(View.VISIBLE, status.visibility)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, status.layoutParams.height)
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, topBar.descendantFocusability)
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, container.descendantFocusability)
        assertFalse(container.isEnabled)
    }
}
