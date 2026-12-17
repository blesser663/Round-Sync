package ca.pkay.rcloneexplorer.activities

import android.content.Intent
import android.os.Looper
import androidx.compose.ui.platform.ComposeView
import ca.pkay.rcloneexplorer.Activities.TriggerActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.shell.flushCompose
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class TriggerActivityHostTest {
    private val application: RoundSyncApplication
        get() = org.robolectric.RuntimeEnvironment.getApplication() as RoundSyncApplication
    private var controller: ActivityController<TriggerActivity>? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun launch(): TriggerActivity {
        val intent =
            Intent(application, TriggerActivity::class.java).apply {
                putExtra(TriggerActivity.ID_EXTRA, 0L)
            }
        val next = Robolectric.buildActivity(TriggerActivity::class.java, intent)
        controller = next
        next.setup()
        shadowOf(Looper.getMainLooper()).idle()
        return next.get()
    }

    private fun contentComposeView(activity: TriggerActivity): ComposeView =
        activity.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView

    @Test
    fun triggerHostKeepsComposeEditorAndDrawsTitleBar() {
        val activity = launch()
        flushComposeTasks()
        val content = contentComposeView(activity)
        content.flushCompose()

        assertTrue(content.semanticsNodes().any { it.hasText(activity.getString(R.string.title_activity_trigger)) })
    }
}
