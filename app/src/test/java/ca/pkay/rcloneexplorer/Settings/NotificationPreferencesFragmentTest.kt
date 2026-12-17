@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Settings

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.latestToastText
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

class NotificationPreferencesHostActivity : FragmentActivity() {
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
@Config(sdk = [34])
class NotificationPreferencesFragmentTest {
    private val application: Application
        get() = RuntimeEnvironment.getApplication()
    private var controller: ActivityController<NotificationPreferencesHostActivity>? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowToast.reset()
        shadowOf(application).checkActivities(false)
        shadowOf(application.packageManager).setInstallSourceInfo(
            application.packageName,
            "test-installer",
            "test-initiator",
        )
    }

    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        shadowOf(application).checkActivities(false)
        ShadowToast.reset()
    }

    private fun launchFragment(): Pair<NotificationPreferencesHostActivity, NotificationPreferencesFragment> {
        val next = Robolectric.buildActivity(NotificationPreferencesHostActivity::class.java).create()
        controller = next
        val activity = next.get()
        val fragment = NotificationPreferencesFragment()
        activity.supportFragmentManager
            .beginTransaction()
            .add(R.id.flFragment, fragment, "notifications")
            .commitNow()
        next.start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
        return activity to fragment
    }

    private fun findOpenButton(fragment: NotificationPreferencesFragment): SemanticsNode {
        val label = fragment.requireContext().getString(R.string.open_notification_settings_button)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            flushComposeTasks(4)
            shadowOf(Looper.getMainLooper()).idle()
            val view = fragment.view as? ComposeView
            val node =
                view
                    ?.semanticsNodes(merged = true)
                    ?.firstOrNull { it.hasText(label) && it.config.contains(SemanticsActions.OnClick) }
            if (node != null) return node
            Thread.sleep(5)
        }
        error("Timed out waiting for open notification settings button")
    }

    @Test
    fun missingNotificationSettingsActivityShowsErrorInsteadOfCrashing() {
        val (activity, fragment) = launchFragment()
        val button = findOpenButton(fragment)

        shadowOf(application).checkActivities(true)
        button.config[SemanticsActions.OnClick].action?.invoke()
        shadowOf(Looper.getMainLooper()).idle()

        val toastText = latestToastText().orEmpty()
        assertTrue(
            "Expected missing-activity feedback, was '$toastText'",
            toastText.contains("Couldn't find activity to start"),
        )
        assertNull(shadowOf(activity).nextStartedActivity)
        assertTrue(fragment.isAdded)
    }

    @Test
    fun openButtonLaunchesNotificationSettingsIntentWhenHandlerExists() {
        val (activity, fragment) = launchFragment()
        val button = findOpenButton(fragment)

        button.config[SemanticsActions.OnClick].action?.invoke()
        shadowOf(Looper.getMainLooper()).idle()

        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("Notification settings intent was not started", started)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started.action)
        assertEquals(activity.packageName, started.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertEquals(activity.packageName, started.getStringExtra("app_package"))
    }
}
