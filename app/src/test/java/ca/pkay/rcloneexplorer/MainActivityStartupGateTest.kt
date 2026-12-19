package ca.pkay.rcloneexplorer

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.compose.ui.platform.ComposeView
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.Activities.OnboardingActivity
import ca.pkay.rcloneexplorer.shell.ExplorerNavigationIcon
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.resourceTag
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.testTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MainActivityStartupGateTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val preferences
        get() = PreferenceManager.getDefaultSharedPreferences(context)

    @Before
    fun setUp() {
        preferences.edit().clear().commit()
        shadowOf(context as Application).denyPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    private fun launchForCreate(): MainActivity {
        val intent = Intent(context, MainActivity::class.java)
        return Robolectric.buildActivity(MainActivity::class.java, intent).create().get()
    }

    @Test
    fun incompleteIntroRedirectsToOnboardingEvenWhenStorageIsGranted() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        preferences
            .edit()
            .putBoolean("intro_v1_12_0_completed", true)
            .putBoolean("intro_v2_5_2_completed", false)
            .commit()

        val activity = launchForCreate()

        assertTrue(activity.isFinishing)
        val nextIntent = shadowOf(activity).nextStartedActivity
        assertNotNull(nextIntent)
        assertEquals(OnboardingActivity::class.java.name, nextIntent.component?.className)
    }

    @Test
    fun missingStoragePermissionRedirectsToOnboardingEvenWhenIntroIsComplete() {
        preferences
            .edit()
            .putBoolean("intro_v1_12_0_completed", true)
            .putBoolean("intro_v2_5_2_completed", true)
            .commit()

        val activity = launchForCreate()

        assertTrue(activity.isFinishing)
        val nextIntent = shadowOf(activity).nextStartedActivity
        assertNotNull(nextIntent)
        assertEquals(OnboardingActivity::class.java.name, nextIntent.component?.className)
    }

    @Test
    fun completedIntroAndStoragePermissionContinueWithoutOnboardingRedirect() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        preferences
            .edit()
            .putBoolean("intro_v1_12_0_completed", true)
            .putBoolean("intro_v2_5_2_completed", true)
            .commit()

        val activity = launchForCreate()

        assertFalse(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    private fun hasTopBarTag(
        activity: MainActivity,
        id: Int,
    ): Boolean {
        val topBar = activity.findViewById<ComposeView>(R.id.shell_top_bar)
        val tag = topBar.resourceTag(id)
        return topBar.semanticsNodes(merged = true).any { it.testTag() == tag }
    }

    private fun waitForTopBarTag(
        activity: MainActivity,
        id: Int,
        present: Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (true) {
            flushComposeTasks(4)
            if (hasTopBarTag(activity, id) == present) return
            if (System.nanoTime() >= deadline) break
            Thread.sleep(5)
        }
        assertEquals(present, hasTopBarTag(activity, id))
    }

    @Test
    fun explorerChromeHostOwnsShellSearchVisibilityAndTitle() {
        resetComposeMainDispatcher()
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        preferences
            .edit()
            .putBoolean("intro_v1_12_0_completed", true)
            .putBoolean("intro_v2_5_2_completed", true)
            .commit()

        val controller =
            Robolectric
                .buildActivity(MainActivity::class.java, Intent(context, MainActivity::class.java))
                .create()
        val activity = controller.get()
        controller.start().resume().visible()
        try {
            val chrome = activity.explorerChrome()
            assertSame(chrome, activity.explorerChrome())
            chrome.setSearchButtonVisible(true)
            waitForTopBarTag(activity, R.id.searchButton, present = true)
            assertTrue(hasTopBarTag(activity, R.id.searchButton))
            assertFalse(hasTopBarTag(activity, R.id.search_field))

            chrome.hideSearchButton()
            chrome.setTitle("Explorer")
            chrome.setNavigationIcon(ExplorerNavigationIcon.MENU)

            waitForTopBarTag(activity, R.id.searchButton, present = false)
            assertFalse(hasTopBarTag(activity, R.id.searchButton))
            assertFalse(hasTopBarTag(activity, R.id.search_field))
            assertEquals("Explorer", activity.title.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun completedIntroTreatsManagedInstallationsAsAlreadyOnboarded() {
        @Suppress("DEPRECATION")
        context.packageManager.setInstallerPackageName(context.packageName, "com.android.vending")
        @Suppress("DEPRECATION")
        assertEquals("com.android.vending", context.packageManager.getInstallerPackageName(context.packageName))

        assertTrue(OnboardingActivity.completedIntro(context))
    }

    @Test
    fun completedIntroUsesLatestPreferenceWhenInstalledManually() {
        assertFalse(OnboardingActivity.completedIntro(context))

        preferences.edit().putBoolean("intro_v2_5_2_completed", true).commit()

        assertTrue(OnboardingActivity.completedIntro(context))
    }
}
