package ca.pkay.rcloneexplorer.activities

import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.compose.ui.platform.ComposeView
import ca.pkay.rcloneexplorer.Activities.SettingsActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Settings.GeneralPreferencesFragment
import ca.pkay.rcloneexplorer.Settings.SettingsFragment
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushCompose
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SettingsActivityHostTest {
    private var controller: ActivityController<SettingsActivity>? = null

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

    private fun launch(savedState: Bundle? = null): SettingsActivity {
        val next = Robolectric.buildActivity(SettingsActivity::class.java)
        controller = next
        if (savedState == null) {
            next.create()
        } else {
            next.create(savedState)
        }
        next.start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
        return next.get()
    }

    private fun topBarOf(activity: SettingsActivity): ComposeView {
        val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as LinearLayout
        return root.getChildAt(0) as ComposeView
    }

    private fun findFirstComposeView(view: View): ComposeView? =
        when (view) {
            is ComposeView -> view
            is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findFirstComposeView(view.getChildAt(it)) }
            else -> null
        }

    @Test
    fun settingsHostRendersComposeToolbarAndRetainsFragmentContainerContract() {
        val activity = launch()
        val topBar = topBarOf(activity)
        flushComposeTasks()
        topBar.flushCompose()

        assertNotNull(activity.findViewById<View>(R.id.flFragment))
        assertTrue(
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is SettingsFragment,
        )
        assertNotNull(topBar.findTagged(R.id.toolbar))
        val settingsTitle = activity.getString(R.string.settings)
        assertTrue(topBar.semanticsNodes().any { it.hasText(settingsTitle) })

        val result = shadowOf(activity)
        assertEquals(android.app.Activity.RESULT_OK, result.resultCode)
        assertEquals(false, result.resultIntent?.getBooleanExtra(SettingsActivity.THEME_CHANGED, true))

        val content = findFirstComposeView(activity.findViewById(R.id.flFragment))
        assertNotNull("Settings content should remain Compose", content)
    }

    @Test
    fun categoryNavigationUpdatesBackStackAndComposeToolbarTitle() {
        val activity = launch()
        activity.onSettingCategoryClicked(SettingsFragment.GENERAL_SETTINGS)
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks()
        val topBar = topBarOf(activity)
        topBar.flushCompose()

        val expectedTitle = activity.getString(R.string.pref_header_general)
        assertEquals(1, activity.supportFragmentManager.backStackEntryCount)
        assertTrue(activity.supportFragmentManager.findFragmentById(R.id.flFragment) is GeneralPreferencesFragment)
        assertEquals(expectedTitle, activity.title.toString())
        assertTrue(topBar.semanticsNodes().any { it.hasText(expectedTitle) })
    }

    @Test
    fun savedThemeChangedFlagRestoresThemeResult() {
        val state =
            Bundle().apply {
                putBoolean("ca.pkay.rcexplorer.SettingsActivity.OUTSTATE_THEME_CHANGED", true)
            }
        val activity = launch(state)
        val result = shadowOf(activity)
        assertEquals(android.app.Activity.RESULT_OK, result.resultCode)
        assertEquals(true, result.resultIntent?.getBooleanExtra(SettingsActivity.THEME_CHANGED, false))
        assertNotNull(activity.findViewById<View>(R.id.flFragment))
        assertNotNull(topBarOf(activity).findTagged(R.id.toolbar))
    }
}
