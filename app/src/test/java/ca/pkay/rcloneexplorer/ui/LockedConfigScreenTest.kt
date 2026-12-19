package ca.pkay.rcloneexplorer.ui

import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.composeOwnerView
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushCompose
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.testTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.math.pow

class LockedConfigTouchHostActivity : ComponentActivity() {
    lateinit var composeView: ComposeView
        private set

    var underlyingClicks = 0
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        val underlying =
            View(this).apply {
                isClickable = true
                contentDescription = "Underlying shell control"
                setOnClickListener { underlyingClicks++ }
            }
        root.addView(
            underlying,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        composeView = ComposeView(this)
        root.addView(
            composeView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        setContentView(root)
    }

    fun showContent(content: @Composable () -> Unit) {
        composeView.setContent { content() }
        composeView.flushCompose()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@Suppress("TooManyFunctions")
class LockedConfigScreenTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchHost(): ShellHostActivity = Robolectric.buildActivity(ShellHostActivity::class.java).setup().get()

    private fun launchTouchHost(): LockedConfigTouchHostActivity =
        Robolectric.buildActivity(LockedConfigTouchHostActivity::class.java).setup().get()

    private fun showScreen(
        activity: ShellHostActivity,
        darkTheme: Boolean = false,
        onUnlockClick: () -> Unit,
    ) {
        activity.showContent {
            RoundSyncHostTheme(darkTheme = darkTheme) {
                LockedConfigScreen(onUnlockClick = onUnlockClick)
            }
        }
    }

    private fun forceLayout(view: View) {
        view.forceLayout()
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                forceLayout(view.getChildAt(index))
            }
        }
    }

    private fun layoutFullScreen(activity: ComponentActivity): Pair<Int, Int> {
        val width = 360
        val height = 640
        val decor = activity.window.decorView
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, width, height)
        return width to height
    }

    private fun applySystemBarInsets(
        activity: ComponentActivity,
        composeView: ComposeView,
        contentInsets: Insets,
    ) {
        val insets =
            WindowInsetsCompat
                .Builder()
                .setInsets(
                    WindowInsetsCompat.Type.statusBars(),
                    Insets.of(contentInsets.left, contentInsets.top, contentInsets.right, 0),
                ).setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, contentInsets.bottom))
                .build()
        // Compose registers its WindowInsetsHolder listener on AndroidComposeView, the owner
        // view created by ComposeView, so dispatch there and force a fresh layout pass.
        ViewCompat.dispatchApplyWindowInsets(composeView.composeOwnerView(), insets)
        flushComposeTasks(16)
        forceLayout(activity.window.decorView)
        layoutFullScreen(activity)
        composeView.flushCompose()
    }

    private fun tap(
        view: View,
        x: Float,
        y: Float,
    ) {
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        view.dispatchTouchEvent(down)
        down.recycle()
        val up = MotionEvent.obtain(downTime, downTime + 16, MotionEvent.ACTION_UP, x, y, 0)
        view.dispatchTouchEvent(up)
        up.recycle()
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks(8)
    }

    private fun relativeLuminance(color: Color): Float {
        val argb = color.toArgb()

        fun channel(shift: Int): Float {
            val value = ((argb ushr shift) and 0xFF) / 255f
            return if (value <= 0.03928f) value / 12.92f else ((value + 0.055f) / 1.055f).pow(2.4f)
        }
        return 0.2126f * channel(16) + 0.7152f * channel(8) + 0.0722f * channel(0)
    }

    @Test
    fun lockedConfigScreenExposesMessageHeadingUnlockActionAndDecorativeVisual() {
        val activity = launchHost()
        var unlockClicks = 0
        showScreen(activity, onUnlockClick = { unlockClicks++ })

        val message = activity.getString(R.string.configuration_is_password_protected)
        val action = activity.getString(R.string.press_to_unlock)
        val nodes = activity.composeView.semanticsNodes(merged = true)
        val messageNode = nodes.firstOrNull { it.hasText(message) }
        assertNotNull("Locked config message missing", messageNode)
        assertTrue(
            "Locked config message should expose heading semantics",
            messageNode!!.config.contains(SemanticsProperties.Heading),
        )
        assertTrue(
            "Locked config message should rely on its text for accessibility",
            messageNode.contentDescriptions().isEmpty(),
        )

        val unlockNode = nodes.firstOrNull { it.hasText(action) }
        assertNotNull("Unlock action missing", unlockNode)
        assertEquals(Role.Button, unlockNode!!.config[SemanticsProperties.Role])
        assertTrue("Unlock action should be clickable", unlockNode.config.contains(SemanticsActions.OnClick))
        assertTrue(
            "Unlock action should rely on its visible text",
            unlockNode.contentDescriptions().isEmpty(),
        )
        assertTrue(unlockNode.click())
        assertEquals(1, unlockClicks)

        assertNotNull(
            "Locked config root should expose the screen resource tag",
            activity.composeView.findTagged(R.id.locked_config),
        )
        val unlockTagged =
            activity.composeView
                .semanticsNodes(merged = false)
                .firstOrNull { it.testTag() == LOCKED_CONFIG_UNLOCK_TAG }
        assertNotNull("Unlock action tag missing", unlockTagged)
        assertTrue(
            "Decorative lock visual should not be announced",
            activity.composeView.semanticsNodes(merged = false).all { it.contentDescriptions().isEmpty() },
        )
    }

    @Test
    fun lockedConfigScreenUsesHostThemeInDarkMode() {
        val activity = launchHost()
        var unlockClicks = 0
        var background = Color.Unspecified
        var contentColor = Color.Unspecified
        activity.showContent {
            RoundSyncHostTheme(darkTheme = true) {
                background = MaterialTheme.colorScheme.background
                contentColor = MaterialTheme.colorScheme.onBackground
                LockedConfigScreen(onUnlockClick = { unlockClicks++ })
            }
        }

        assertEquals(activity.getColor(R.color.md_theme_dark_background), background.toArgb())
        assertEquals(activity.getColor(R.color.md_theme_dark_onBackground), contentColor.toArgb())
        assertTrue(
            "Dark locked config background should have low luminance",
            relativeLuminance(background) < 0.1f,
        )

        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(
            nodes.any { it.hasText(activity.getString(R.string.configuration_is_password_protected)) },
        )
        val unlockNode = nodes.first { it.hasText(activity.getString(R.string.press_to_unlock)) }
        assertTrue(unlockNode.click())
        assertEquals(1, unlockClicks)
    }

    @Test
    fun lockedConfigContentRespectsSafeDrawingInsetsWhileSurfaceFillsRoot() {
        val activity = launchHost()
        showScreen(activity, onUnlockClick = {})
        layoutFullScreen(activity)
        activity.composeView.flushCompose()
        applySystemBarInsets(activity, activity.composeView, Insets.of(96, 48, 0, 40))
        val width = activity.composeView.width
        val height = activity.composeView.height
        assertTrue("Compose surface should be laid out", width > 0 && height > 0)

        val root = activity.composeView.findTagged(R.id.locked_config)
        assertNotNull("Locked config root tag missing", root)
        assertEquals("Surface should cover the full width", width.toFloat(), root!!.boundsInRoot.width, 1f)
        assertEquals("Surface should cover the full height", height.toFloat(), root.boundsInRoot.height, 1f)

        val unlock =
            activity.composeView
                .semanticsNodes(merged = false)
                .firstOrNull { it.testTag() == LOCKED_CONFIG_UNLOCK_TAG }
        assertNotNull("Unlock action tag missing", unlock)
        val bounds = unlock!!.boundsInRoot
        assertTrue("Unlock action should clear the left inset, bounds=$bounds", bounds.left >= 96f)
        assertTrue("Unlock action should stay within the right edge, bounds=$bounds", bounds.right <= width + 0.5f)
        assertTrue("Unlock action should clear the top inset, bounds=$bounds", bounds.top >= 48f)
        assertTrue("Unlock action should clear the bottom inset, bounds=$bounds", bounds.bottom <= height - 40f + 0.5f)
    }

    @Test
    fun lockedConfigScrimBlocksTouchesAcrossInsetStripsAndContentArea() {
        val activity = launchTouchHost()
        activity.showContent {
            RoundSyncHostTheme(darkTheme = false) {
                LockedConfigScreen(onUnlockClick = {})
            }
        }
        layoutFullScreen(activity)
        activity.composeView.flushCompose()
        applySystemBarInsets(activity, activity.composeView, Insets.of(72, 40, 0, 48))
        val width = activity.composeView.width
        val height = activity.composeView.height
        assertTrue("Overlay surface should be laid out", width > 0 && height > 0)
        val root = activity.composeView.parent as View

        tap(root, width / 2f, 10f)
        tap(root, 10f, height / 2f)
        tap(root, width / 2f, height - 10f)
        tap(root, width / 2f, height / 2f)

        assertEquals(
            "Touches on the locked overlay must not reach the covered shell",
            0,
            activity.underlyingClicks,
        )
    }
}
