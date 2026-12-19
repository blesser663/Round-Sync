package ca.pkay.rcloneexplorer.preferences

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.notifications.SyncServiceNotifications
import ca.pkay.rcloneexplorer.rcd.RcdEnvironment
import ca.pkay.rcloneexplorer.rclone.RcloneProcessRunner
import ca.pkay.rcloneexplorer.util.ActivityHelper
import de.felixnuesse.extract.updates.UpdateChecker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsConsumerMigrationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPreferences() {
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun rcloneRunnerAndRcdEnvironmentReadProxyLoggingAndNoProxyThroughSettingsStore() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val store = SettingsStore(context)
            store.setLogs(true)
            store.setUseProxy(true)
            store.setProxyProtocol("https")
            store.setProxyHost("proxy.example")
            store.setProxyPort(3128)
            store.setProxyUsername("user")
            store.setProxyPassword("secret")
            store.setNoProxyHosts("localhost,internal.example")

            val runner = RcloneProcessRunner(context)
            assertTrue(runner.isLoggingEnabled())
            assertTrue(runner.createCommand("lsjson", "drive:/").contains("-vvv"))
            val runnerEnv = runner.getRcloneEnv().toList()
            assertTrue(
                runnerEnv.contains("http_proxy=https://user:secret@proxy.example:3128"),
            )
            assertTrue(
                runnerEnv.contains("https_proxy=https://user:secret@proxy.example:3128"),
            )
            assertTrue(runnerEnv.contains("no_proxy=localhost,internal.example"))

            val rcdEnv = RcdEnvironment.build(context).toList()
            assertTrue(rcdEnv.contains("http_proxy=https://user:secret@proxy.example:3128"))
            assertTrue(rcdEnv.contains("https_proxy=https://user:secret@proxy.example:3128"))
            assertTrue(rcdEnv.contains("no_proxy=localhost,internal.example"))

            store.setLogs(false)
            assertFalse(runner.isLoggingEnabled())
            assertFalse(runner.createCommand("lsjson", "drive:/").contains("-vvv"))
        }

    @Test
    fun activityHelperThemeReadsSettingsStore() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val store = SettingsStore(context)
            store.setTheme(ActivityHelper.DARK.toString())
            assertTrue(ActivityHelper.isDarkTheme(context))

            store.setTheme(ActivityHelper.LIGHT.toString())
            assertFalse(ActivityHelper.isDarkTheme(context))

            // Older installations stored the theme in the legacy theme key.
            PreferenceManager
                .getDefaultSharedPreferences(context)
                .edit()
                .remove(SettingsKeys.THEME)
                .putInt(SettingsKeys.THEME_OLD, ActivityHelper.DARK)
                .commit()
            assertTrue(ActivityHelper.isDarkTheme(context))
        }

    @Test
    fun syncNotificationReportsReadSettingsStore() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val store = SettingsStore(context)
            val notifications = SyncServiceNotifications(context)

            store.setAppNotificationReports(false)
            assertFalse(notifications.useReports())

            store.setAppNotificationReports(true)
            assertTrue(notifications.useReports())
        }

    @Test
    fun updateCheckerReadsAppUpdatesFromSettingsStore() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val store = SettingsStore(context)
            val checker = UpdateChecker(context)

            store.setAppUpdates(true)
            assertEquals(!checker.isManagedInstallation(), checker.isUpdateCheckEnabled())

            store.setAppUpdates(false)
            assertFalse(checker.isUpdateCheckEnabled())
        }

    @Test
    fun wifiOnlyWorkerSettingAndServeDialogDefaultUseCompatibilitySnapshot() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val store = SettingsStore(context)
            store.setWifiOnlyTransfers(true)
            store.setServeAllowRemoteAccess(true)

            assertTrue(store.current().wifiOnlyTransfers)
            assertTrue(store.current().serveAllowRemoteAccess)
            assertTrue(store.get().wifiOnlyTransfers)
            assertTrue(store.get().serveAllowRemoteAccess)
        }
}
