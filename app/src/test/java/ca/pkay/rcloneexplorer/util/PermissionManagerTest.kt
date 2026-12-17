package ca.pkay.rcloneexplorer.util

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class PermissionManagerTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun assertModernNotificationSettingsIntent() {
        val intent = PermissionManager.getNotificationSettingsIntent(context)

        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, intent.action)
        assertEquals(context.packageName, intent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertFalse(intent.hasExtra("app_package"))
        assertFalse(intent.hasExtra("app_uid"))
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    fun notificationSettingsIntentUsesModernPackageExtra() {
        assertModernNotificationSettingsIntent()
    }

    @Test
    @Config(sdk = [26], manifest = Config.NONE)
    fun notificationSettingsIntentUsesModernPackageExtraAtOreoBoundary() {
        assertModernNotificationSettingsIntent()
    }

    @Test
    @Config(sdk = [23], manifest = Config.NONE)
    fun notificationSettingsIntentUsesLegacyExtrasBeforeOreo() {
        val intent = PermissionManager.getNotificationSettingsIntent(context)

        assertEquals("android.settings.APP_NOTIFICATION_SETTINGS", intent.action)
        assertEquals(context.packageName, intent.getStringExtra("app_package"))
        assertEquals(context.applicationInfo.uid, intent.getIntExtra("app_uid", -1))
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }
}
