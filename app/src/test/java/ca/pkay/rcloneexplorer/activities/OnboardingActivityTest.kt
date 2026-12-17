package ca.pkay.rcloneexplorer.activities

import android.Manifest
import android.app.AppOpsManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.Activities.OnboardingActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.onboarding.OnboardingSavedState
import ca.pkay.rcloneexplorer.onboarding.OnboardingSlideId
import ca.pkay.rcloneexplorer.onboarding.TAG_UPDATE_SWITCH
import ca.pkay.rcloneexplorer.onboarding.onboardingResourceIdTag
import ca.pkay.rcloneexplorer.preferences.SettingsKeys
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushCompose
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.testTag
import ca.pkay.rcloneexplorer.shell.textValues
import kotlinx.coroutines.runBlocking
import org.junit.After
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowEnvironment
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class OnboardingActivityTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val application: Application get() = context as Application
    private val preferences
        get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val controllers = mutableListOf<ActivityController<OnboardingActivity>>()

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowEnvironment.addExternalDir("external")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            shadowOf(context.packageManager).setInstallSourceInfo(
                context.packageName,
                "test-installer",
                "test-initiator",
            )
        }
        preferences.edit().clear().commit()
        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        setBatteryExempt(true)
        setAllFilesAccess(true)
    }

    @After
    fun tearDown() {
        controllers.toList().forEach { controller ->
            runCatching { controller.pause().stop().destroy() }
        }
        controllers.clear()
    }

    private fun setBatteryExempt(exempt: Boolean) {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(context.packageName, exempt)
    }

    private fun setAllFilesAccess(granted: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val appOps = context.getSystemService(AppOpsManager::class.java)
        val op = AppOpsManager.permissionToOp(Manifest.permission.MANAGE_EXTERNAL_STORAGE) ?: return
        shadowOf(appOps).setMode(
            op,
            application.applicationInfo.uid,
            context.packageName,
            if (granted) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_ERRORED,
        )
    }

    private fun launch(savedState: Bundle? = null): ActivityController<OnboardingActivity> {
        val intent = Intent(context, OnboardingActivity::class.java)
        val controller = Robolectric.buildActivity(OnboardingActivity::class.java, intent)
        controllers += controller
        return if (savedState == null) controller.setup() else controller.setup(savedState)
    }

    private fun OnboardingActivity.composeView(): ComposeView {
        fun find(view: View): ComposeView? =
            when (view) {
                is ComposeView -> {
                    view
                }

                is ViewGroup -> {
                    (0 until view.childCount).asSequence().mapNotNull { find(view.getChildAt(it)) }.firstOrNull()
                }

                else -> {
                    null
                }
            }
        return checkNotNull(find(window.decorView)) { "Compose view not found in OnboardingActivity" }
    }

    private fun AbstractComposeView.findTag(tag: String) =
        semanticsNodes(merged = true).firstOrNull { it.testTag() == tag }

    private fun tag(
        activity: OnboardingActivity,
        id: Int,
    ): String = onboardingResourceIdTag(activity, id)

    private fun pump(activity: OnboardingActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks(8)
        activity.composeView().flushCompose()
    }

    private fun titleOf(activity: OnboardingActivity): String? {
        pump(activity)
        return activity
            .composeView()
            .findTag(tag(activity, R.id.title))
            ?.textValues()
            ?.firstOrNull()
    }

    private fun clickNext(activity: OnboardingActivity) {
        val next =
            activity.composeView().findTag(tag(activity, R.id.next))
                ?: activity.composeView().findTag(tag(activity, R.id.done))
        assertNotNull("Next/Done control missing", next)
        next!!.click()
        pump(activity)
    }

    private fun clickBack(activity: OnboardingActivity) {
        val back = activity.composeView().findTag(tag(activity, R.id.back))
        assertNotNull("Back control missing", back)
        back!!.click()
        pump(activity)
    }

    private fun waitFor(
        description: String,
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            flushComposeTasks(4)
            if (condition()) return
            if (System.nanoTime() >= deadline) break
            Thread.sleep(5)
        }
        assertTrue(description, condition())
    }

    @Test
    fun freshFlowNavigatesPersistsUpdateOptInAndCompletes() {
        val controller = launch()
        val activity = controller.get()
        assertEquals(context.getString(R.string.intro_welcome_title), titleOf(activity))
        assertNull(activity.composeView().findTag(tag(activity, R.id.back)))

        clickNext(activity)
        assertEquals(context.getString(R.string.intro_community_title), titleOf(activity))
        assertNotNull(activity.composeView().findTag(tag(activity, R.id.back)))
        clickBack(activity)
        assertEquals(context.getString(R.string.intro_welcome_title), titleOf(activity))

        clickNext(activity)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_update_checks_title), titleOf(activity))
        val switchRow = activity.composeView().findTag(TAG_UPDATE_SWITCH)
        assertNotNull("Update switch row missing", switchRow)
        assertEquals(ToggleableState.Off, switchRow!!.config[SemanticsProperties.ToggleableState])
        switchRow.click()
        pump(activity)
        assertEquals(
            ToggleableState.On,
            activity
                .composeView()
                .findTag(TAG_UPDATE_SWITCH)!!
                .config[SemanticsProperties.ToggleableState],
        )

        clickNext(activity)
        assertEquals(context.getString(R.string.intro_success), titleOf(activity))
        val done = activity.composeView().findTag(tag(activity, R.id.done))
        assertNotNull("Done control missing with legacy done resource id", done)
        assertTrue(done!!.hasText(context.getString(R.string.onboarding_done)))
        done.click()

        waitFor("onboarding did not complete") {
            activity.isFinishing &&
                preferences.getBoolean("intro_v1_12_0_completed", false) &&
                preferences.getBoolean("intro_v2_5_2_completed", false)
        }
        assertTrue(preferences.getBoolean(SettingsKeys.APP_UPDATES, false))
        assertTrue(
            runBlocking {
                context.appContainer.settingsStore
                    .get()
                    .appUpdates
            },
        )
        val nextIntent = shadowOf(activity).nextStartedActivity
        assertNotNull("MainActivity was not started", nextIntent)
        assertEquals(MainActivity::class.java.name, nextIntent.component?.className)
    }

    @Test
    fun systemBackIsIgnoredWhileUiBackNavigates() {
        preferences.edit().putBoolean(SettingsKeys.APP_UPDATES, true).commit()
        val activity = launch().get()
        assertEquals(context.getString(R.string.intro_welcome_title), titleOf(activity))

        activity.onBackPressedDispatcher.onBackPressed()
        pump(activity)
        assertEquals(context.getString(R.string.intro_welcome_title), titleOf(activity))
        assertFalse(activity.isFinishing)

        clickNext(activity)
        assertEquals(context.getString(R.string.intro_community_title), titleOf(activity))
        activity.onBackPressedDispatcher.onBackPressed()
        pump(activity)
        assertEquals(context.getString(R.string.intro_community_title), titleOf(activity))
        assertFalse(activity.isFinishing)

        clickBack(activity)
        assertEquals(context.getString(R.string.intro_welcome_title), titleOf(activity))
    }

    @Test
    fun storageSlideRequestsPermissionAndBlocksUntilGranted() {
        shadowOf(application).denyPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        preferences.edit().putBoolean(SettingsKeys.APP_UPDATES, true).commit()
        val activity = launch().get()

        clickNext(activity)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_storage_title), titleOf(activity))

        clickNext(activity)
        val request = shadowOf(activity).lastRequestedPermission
        assertNotNull("Storage permission was not requested", request)
        assertTrue(
            "Storage permission request did not include WRITE_EXTERNAL_STORAGE",
            request!!.requestedPermissions.contains(Manifest.permission.WRITE_EXTERNAL_STORAGE),
        )
        assertEquals(context.getString(R.string.intro_storage_title), titleOf(activity))

        clickNext(activity)
        assertEquals(context.getString(R.string.intro_storage_title), titleOf(activity))

        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_success), titleOf(activity))
    }

    @Test
    @Config(sdk = [33])
    fun storageSlideLaunchesAllFilesAccessIntentOnceAndBlocksUntilGranted() {
        setAllFilesAccess(false)
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        preferences.edit().putBoolean(SettingsKeys.APP_UPDATES, true).commit()
        val activity = launch().get()

        clickNext(activity)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_storage_title), titleOf(activity))

        clickNext(activity)
        val started = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("All-files access settings were not opened", started)
        assertEquals(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            started.intent.action,
        )
        assertEquals("package:${context.packageName}", started.intent.dataString)

        clickNext(activity)
        assertNull(
            "All-files settings must not be launched again while a request is in flight",
            shadowOf(activity).nextStartedActivityForResult,
        )
        assertEquals(context.getString(R.string.intro_storage_title), titleOf(activity))

        setAllFilesAccess(true)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_success), titleOf(activity))
    }

    @Test
    @Config(sdk = [33])
    fun failedStorageSettingsLaunchClearsInFlightGateSoNextRetries() {
        setAllFilesAccess(false)
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        preferences.edit().putBoolean(SettingsKeys.APP_UPDATES, true).commit()
        val activity = launch().get()
        clickNext(activity)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_storage_title), titleOf(activity))

        shadowOf(application).checkActivities(true)
        clickNext(activity)
        assertNull(
            "Unresolvable settings intent should not start an activity",
            shadowOf(activity).nextStartedActivityForResult,
        )

        shadowOf(application).checkActivities(false)
        clickNext(activity)
        val started = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("Retry after failed settings launch did not open settings", started)
        assertEquals(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            started.intent.action,
        )

        clickNext(activity)
        assertNull(
            "Settings must not relaunch while a retried request is in flight",
            shadowOf(activity).nextStartedActivityForResult,
        )

        setAllFilesAccess(true)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_success), titleOf(activity))
    }

    @Test
    fun batterySlideLaunchesExemptionIntentAndAdvancesAfterRequest() {
        setBatteryExempt(false)
        preferences.edit().putBoolean(SettingsKeys.APP_UPDATES, true).commit()
        val activity = launch().get()

        clickNext(activity)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_battery_optimizations_title), titleOf(activity))

        clickNext(activity)
        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("Battery optimization settings were not opened", started)
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, started.action)
        assertEquals("package:${context.packageName}", started.dataString)
        assertEquals(context.getString(R.string.intro_battery_optimizations_title), titleOf(activity))

        clickNext(activity)
        assertEquals(context.getString(R.string.intro_success), titleOf(activity))
    }

    @Test
    @Config(sdk = [33])
    fun notificationSlideRequestsPermissionAndAdvancesAfterRequestOnApi33() {
        setAllFilesAccess(true)
        preferences.edit().putBoolean(SettingsKeys.APP_UPDATES, true).commit()
        val activity = launch().get()

        clickNext(activity)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_notifications_title), titleOf(activity))

        clickNext(activity)
        val request = shadowOf(activity).lastRequestedPermission
        assertNotNull("Notification permission was not requested", request)
        assertTrue(
            "Notification permission request did not include POST_NOTIFICATIONS",
            request!!.requestedPermissions.contains(Manifest.permission.POST_NOTIFICATIONS),
        )
        assertEquals(context.getString(R.string.intro_notifications_title), titleOf(activity))

        clickNext(activity)
        assertEquals(context.getString(R.string.intro_success), titleOf(activity))
    }

    @Test
    fun v1ToV2UpgradeResetsOptInShowsUpdateSlideAndCompletes() {
        preferences
            .edit()
            .putBoolean("intro_v1_12_0_completed", true)
            .putBoolean("intro_v2_5_2_completed", false)
            .putBoolean(SettingsKeys.APP_UPDATES, true)
            .commit()
        val activity = launch().get()

        assertEquals(context.getString(R.string.intro_permission_changed_title), titleOf(activity))
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_update_checks_title), titleOf(activity))
        assertEquals(
            ToggleableState.Off,
            activity
                .composeView()
                .findTag(TAG_UPDATE_SWITCH)!!
                .config[SemanticsProperties.ToggleableState],
        )
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_success), titleOf(activity))
        clickNext(activity)

        waitFor("upgrade onboarding did not complete") {
            activity.isFinishing &&
                preferences.getBoolean("intro_v2_5_2_completed", false)
        }
        assertFalse(preferences.getBoolean(SettingsKeys.APP_UPDATES, false))
        assertFalse(
            runBlocking {
                context.appContainer.settingsStore
                    .get()
                    .appUpdates
            },
        )
        assertEquals(
            MainActivity::class.java.name,
            shadowOf(activity).nextStartedActivity?.component?.className,
        )
    }

    @Test
    fun rotationKeepsUpdateSlideAndOptInSelection() {
        val controller = launch()
        val activity = controller.get()
        clickNext(activity)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_update_checks_title), titleOf(activity))
        val switchRow = activity.composeView().findTag(TAG_UPDATE_SWITCH)
        assertNotNull("Update switch row missing", switchRow)
        switchRow!!.click()
        pump(activity)
        assertEquals(
            ToggleableState.On,
            activity
                .composeView()
                .findTag(TAG_UPDATE_SWITCH)!!
                .config[SemanticsProperties.ToggleableState],
        )

        controller.recreate()
        val recreated = controller.get()
        recreated.composeView().let { pump(recreated) }

        assertEquals(context.getString(R.string.intro_update_checks_title), titleOf(recreated))
        assertEquals(
            ToggleableState.On,
            recreated
                .composeView()
                .findTag(TAG_UPDATE_SWITCH)!!
                .config[SemanticsProperties.ToggleableState],
        )
        waitFor("update opt-in write did not settle") {
            preferences.getBoolean(SettingsKeys.APP_UPDATES, false)
        }
        assertTrue(
            runBlocking {
                context.appContainer.settingsStore
                    .get()
                    .appUpdates
            },
        )
        assertNotNull(recreated.composeView().findTag(tag(recreated, R.id.back)))
    }

    @Test
    fun rotationKeepsPermissionSlideWhenPermissionWasGranted() {
        shadowOf(application).denyPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        preferences.edit().putBoolean(SettingsKeys.APP_UPDATES, true).commit()
        val controller = launch()
        val activity = controller.get()
        clickNext(activity)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_storage_title), titleOf(activity))

        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        controller.recreate()
        val recreated = controller.get()
        recreated.composeView().let { pump(recreated) }

        assertEquals(context.getString(R.string.intro_storage_title), titleOf(recreated))
        clickNext(recreated)
        assertEquals(context.getString(R.string.intro_success), titleOf(recreated))
    }

    @Test
    fun savedStateRestoresUpdateSlideAndSwitchAfterProcessRecreation() {
        val savedState = Bundle()
        OnboardingSavedState(
            currentSlideId = OnboardingSlideId.UPDATE_CHECK,
            currentIndex = 2,
            appUpdatesEnabled = true,
        ).writeTo(savedState)

        val activity = launch(savedState).get()

        assertEquals(context.getString(R.string.intro_update_checks_title), titleOf(activity))
        assertEquals(
            ToggleableState.On,
            activity
                .composeView()
                .findTag(TAG_UPDATE_SWITCH)!!
                .config[SemanticsProperties.ToggleableState],
        )
        waitFor("restored update opt-in was not re-persisted") {
            preferences.getBoolean(SettingsKeys.APP_UPDATES, false)
        }
        assertTrue(
            runBlocking {
                context.appContainer.settingsStore
                    .get()
                    .appUpdates
            },
        )
        assertNotNull(activity.composeView().findTag(tag(activity, R.id.back)))
    }

    @Test
    @Config(sdk = [33])
    fun rotationDuringNotificationSlideDoesNotRelaunchPermission() {
        setAllFilesAccess(true)
        preferences.edit().putBoolean(SettingsKeys.APP_UPDATES, true).commit()
        val controller = launch()
        val activity = controller.get()
        clickNext(activity)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_notifications_title), titleOf(activity))
        clickNext(activity)
        assertNotNull(
            "Notification permission was not requested",
            shadowOf(activity).lastRequestedPermission,
        )

        controller.recreate()
        val recreated = controller.get()
        recreated.composeView().let { pump(recreated) }

        assertEquals(context.getString(R.string.intro_notifications_title), titleOf(recreated))
        assertNull(
            "Recreating the activity must not relaunch notification permission",
            shadowOf(recreated).lastRequestedPermission,
        )
        clickNext(recreated)
        assertEquals(context.getString(R.string.intro_success), titleOf(recreated))
    }

    @Test
    @Config(sdk = [33])
    fun restoredNotificationRequestDoesNotLaunchPermissionAgain() {
        setAllFilesAccess(true)
        preferences.edit().putBoolean(SettingsKeys.APP_UPDATES, true).commit()
        val savedState = Bundle()
        OnboardingSavedState(
            currentSlideId = OnboardingSlideId.NOTIFICATIONS,
            currentIndex = 2,
            notificationsRequested = true,
        ).writeTo(savedState)

        val activity = launch(savedState).get()

        assertEquals(context.getString(R.string.intro_notifications_title), titleOf(activity))
        assertNull(shadowOf(activity).lastRequestedPermission)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_success), titleOf(activity))
        assertNull(
            "Restored request state must not relaunch notification permission",
            shadowOf(activity).lastRequestedPermission,
        )
    }

    @Test
    fun restoredFinishRequestCompletesOnboardingAfterProcessRecreation() {
        preferences.edit().putBoolean(SettingsKeys.APP_UPDATES, true).commit()
        val savedState = Bundle()
        OnboardingSavedState(
            currentSlideId = OnboardingSlideId.SUCCESS,
            currentIndex = 2,
            finishRequested = true,
        ).writeTo(savedState)

        val activity = launch(savedState).get()

        waitFor("restored finish request did not complete") {
            activity.isFinishing &&
                preferences.getBoolean("intro_v1_12_0_completed", false) &&
                preferences.getBoolean("intro_v2_5_2_completed", false)
        }
        val nextIntent = shadowOf(activity).nextStartedActivity
        assertNotNull("MainActivity was not started after restored finish", nextIntent)
        assertEquals(MainActivity::class.java.name, nextIntent.component?.className)
    }
}
