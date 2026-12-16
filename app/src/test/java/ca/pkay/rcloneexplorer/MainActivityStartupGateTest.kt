package ca.pkay.rcloneexplorer

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.view.View
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.Activities.OnboardingActivity
import ca.pkay.rcloneexplorer.shell.ExplorerNavigationIcon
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

    @Test
    fun explorerChromeHostOwnsShellSearchVisibilityAndTitle() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        preferences
            .edit()
            .putBoolean("intro_v1_12_0_completed", true)
            .putBoolean("intro_v2_5_2_completed", true)
            .commit()

        val activity = launchForCreate()
        val searchButton = activity.findViewById<View>(R.id.searchButton)
        searchButton.visibility = View.VISIBLE

        val chrome = activity.explorerChrome()
        assertSame(chrome, activity.explorerChrome())
        chrome.hideSearchButton()
        chrome.setTitle("Explorer")
        chrome.setNavigationIcon(ExplorerNavigationIcon.MENU)

        assertEquals(View.GONE, searchButton.visibility)
        assertEquals("Explorer", activity.title.toString())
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
