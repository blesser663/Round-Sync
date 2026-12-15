package ca.pkay.rcloneexplorer

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.Activities.OnboardingActivity
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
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

    @Test
    fun importErrorMessagesMapEveryFailureReasonAndPreferRollbackMessage() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).get()

        fun message(
            reason: ConfigBackupManager.ImportFailure,
            rollbackFailed: Boolean = false,
        ) = activity.importErrorMessage(
            ConfigBackupManager.ImportResult.Failure(reason, rollbackFailed),
        )

        assertEquals(
            activity.getString(R.string.import_configuration_fail_rclone),
            message(ConfigBackupManager.ImportFailure.RCLONE_CONF_NOT_VALID),
        )
        assertEquals(
            activity.getString(R.string.import_configuration_fail_rclone),
            message(ConfigBackupManager.ImportFailure.ZIP_INVALID_CONF),
        )
        assertEquals(
            activity.getString(R.string.import_configuration_fail_zip_conf_missing),
            message(ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF),
        )
        assertEquals(
            activity.getString(R.string.import_configuration_fail_zip_json_missing),
            message(ConfigBackupManager.ImportFailure.ZIP_NO_JSON),
        )
        assertEquals(
            activity.getString(R.string.import_configuration_fail_zip_json_missing),
            message(ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON),
        )
        assertEquals(
            activity.getString(R.string.copying_rclone_config_fail),
            message(ConfigBackupManager.ImportFailure.UNSPECIFIED),
        )
        assertEquals(
            activity.getString(R.string.import_configuration_fail_rollback),
            message(ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF, rollbackFailed = true),
        )
    }
}
