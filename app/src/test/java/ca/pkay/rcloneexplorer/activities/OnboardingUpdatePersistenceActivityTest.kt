package ca.pkay.rcloneexplorer.activities

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.Activities.OnboardingActivity
import ca.pkay.rcloneexplorer.AppContainer
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.onboarding.TAG_UPDATE_ERROR
import ca.pkay.rcloneexplorer.onboarding.TAG_UPDATE_KEEP_SAVED
import ca.pkay.rcloneexplorer.onboarding.TAG_UPDATE_RETRY
import ca.pkay.rcloneexplorer.onboarding.TAG_UPDATE_SWITCH
import ca.pkay.rcloneexplorer.onboarding.onboardingResourceIdTag
import ca.pkay.rcloneexplorer.preferences.SettingsKeys
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.TestPreferencesDataStore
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
class OnboardingUpdatePersistenceActivityTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val application: Application get() = context as Application
    private val preferences
        get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val controllers = mutableListOf<ActivityController<OnboardingActivity>>()
    private var settingsStoreRestore: (() -> Unit)? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowEnvironment.addExternalDir("external")
        preferences.edit().clear().commit()
        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(context.packageName, true)
    }

    @After
    fun tearDown() {
        controllers.toList().forEach { controller ->
            runCatching { controller.pause().stop().destroy() }
        }
        controllers.clear()
        settingsStoreRestore?.invoke()
        settingsStoreRestore = null
    }

    private fun installTestSettingsStore(): TestPreferencesDataStore {
        val dataStore = TestPreferencesDataStore()
        val store = SettingsStore(dataStore, PreferenceManager.getDefaultSharedPreferences(context))
        val container = context.appContainer
        val field = AppContainer::class.java.getDeclaredField("settingsStore\$delegate")
        field.isAccessible = true
        if (settingsStoreRestore == null) {
            val originalDelegate = field.get(container)
            settingsStoreRestore = { field.set(container, originalDelegate) }
        }
        field.set(container, lazyOf(store))
        return dataStore
    }

    private fun savedAppUpdates(): Boolean =
        runBlocking {
            context.appContainer.settingsStore
                .get()
                .appUpdates
        }

    private fun updateError(activity: OnboardingActivity) = activity.composeView().findTag(TAG_UPDATE_ERROR)

    private fun updateRetry(activity: OnboardingActivity) = activity.composeView().findTag(TAG_UPDATE_RETRY)

    private fun updateKeepSaved(activity: OnboardingActivity) = activity.composeView().findTag(TAG_UPDATE_KEEP_SAVED)

    private fun switchState(activity: OnboardingActivity): ToggleableState? =
        activity
            .composeView()
            .findTag(TAG_UPDATE_SWITCH)
            ?.config
            ?.get(SemanticsProperties.ToggleableState)

    private fun assertErrorBannerAccessible(activity: OnboardingActivity) {
        val banner = updateError(activity)
        assertNotNull("Update save error banner missing", banner)
        val message = activity.getString(R.string.onboarding_update_save_failed)
        assertTrue(
            "Update save error text missing",
            activity
                .composeView()
                .semanticsNodes(merged = false)
                .any { it.hasText(message) },
        )
        assertEquals(
            LiveRegionMode.Polite,
            banner!!.config[SemanticsProperties.LiveRegion],
        )
        val retry = updateRetry(activity)
        assertNotNull("Update save retry action missing", retry)
        assertTrue(retry!!.hasText(activity.getString(R.string.retry_failed_sync)))
        val keepSaved = updateKeepSaved(activity)
        assertNotNull("Update save keep-saved action missing", keepSaved)
        assertTrue(keepSaved!!.hasText(activity.getString(R.string.onboarding_update_keep_saved)))
    }

    private fun launch(): ActivityController<OnboardingActivity> {
        val intent = Intent(context, OnboardingActivity::class.java)
        val controller = Robolectric.buildActivity(OnboardingActivity::class.java, intent)
        controllers += controller
        return controller.setup()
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
    fun failedUpdateWriteRevertsSelectionSurvivesRotationAndRecoversThroughRetry() {
        val dataStore = installTestSettingsStore()
        val controller = launch()
        val activity = controller.get()
        clickNext(activity)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_update_checks_title), titleOf(activity))

        dataStore.failUpdates = true
        activity.composeView().findTag(TAG_UPDATE_SWITCH)!!.click()
        waitFor("failed update write did not revert and surface feedback") {
            pump(activity)
            switchState(activity) == ToggleableState.Off && updateError(activity) != null
        }
        assertErrorBannerAccessible(activity)
        assertFalse(savedAppUpdates())
        assertFalse(preferences.getBoolean(SettingsKeys.APP_UPDATES, false))
        assertEquals(1, dataStore.updateAttempts.get())

        controller.recreate()
        val recreated = controller.get()
        pump(recreated)
        assertEquals(context.getString(R.string.intro_update_checks_title), titleOf(recreated))
        assertEquals(ToggleableState.Off, switchState(recreated))
        assertErrorBannerAccessible(recreated)
        assertEquals("Rotation must not enqueue another write", 1, dataStore.updateAttempts.get())

        dataStore.failUpdates = false
        updateRetry(recreated)!!.click()
        waitFor("retry did not save and clear feedback") {
            pump(recreated)
            switchState(recreated) == ToggleableState.On &&
                updateError(recreated) == null &&
                preferences.getBoolean(SettingsKeys.APP_UPDATES, false)
        }
        assertTrue(savedAppUpdates())
        assertEquals(2, dataStore.updateAttempts.get())

        clickNext(recreated)
        assertEquals(context.getString(R.string.intro_success), titleOf(recreated))
        clickNext(recreated)
        waitFor("onboarding did not complete after recovered write") {
            recreated.isFinishing &&
                preferences.getBoolean("intro_v2_5_2_completed", false)
        }
        assertEquals(
            MainActivity::class.java.name,
            shadowOf(recreated).nextStartedActivity?.component?.className,
        )
    }

    @Test
    fun pendingWriteFailureAfterDoneKeepsOnboardingIncompleteUntilRetrySucceeds() {
        val dataStore = installTestSettingsStore()
        val controller = launch()
        val activity = controller.get()
        clickNext(activity)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_update_checks_title), titleOf(activity))

        val gate = dataStore.gateNextWrite()
        dataStore.enqueueWrite(false)
        activity.composeView().findTag(TAG_UPDATE_SWITCH)!!.click()
        waitFor("update write did not reach the gate") {
            pump(activity)
            gate.started.isCompleted
        }
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_success), titleOf(activity))

        clickNext(activity)
        pump(activity)
        assertFalse("Completion must wait for the pending write", activity.isFinishing)
        assertFalse(preferences.getBoolean("intro_v2_5_2_completed", false))

        gate.release.complete(Unit)
        waitFor("late write failure did not block completion and show feedback") {
            pump(activity)
            !activity.isFinishing && updateError(activity) != null
        }
        assertFalse(activity.isFinishing)
        assertFalse(preferences.getBoolean("intro_v1_12_0_completed", false))
        assertFalse(preferences.getBoolean("intro_v2_5_2_completed", false))
        assertNull(shadowOf(activity).nextStartedActivity)
        assertErrorBannerAccessible(activity)
        val done = activity.composeView().findTag(tag(activity, R.id.done))
        assertNotNull("Done control missing", done)
        assertTrue(
            "Done must report disabled while the preference is unsaved",
            done!!.config.contains(SemanticsProperties.Disabled),
        )

        dataStore.failUpdates = false
        updateRetry(activity)!!.click()
        waitFor("retry on success slide did not recover") {
            pump(activity)
            updateError(activity) == null &&
                preferences.getBoolean(SettingsKeys.APP_UPDATES, false)
        }
        assertTrue(savedAppUpdates())
        val recoveredDone = activity.composeView().findTag(tag(activity, R.id.done))
        assertNotNull(recoveredDone)
        assertFalse(recoveredDone!!.config.contains(SemanticsProperties.Disabled))
        recoveredDone.click()
        waitFor("onboarding did not complete after late write recovery") {
            activity.isFinishing &&
                preferences.getBoolean("intro_v2_5_2_completed", false)
        }
        assertEquals(
            MainActivity::class.java.name,
            shadowOf(activity).nextStartedActivity?.component?.className,
        )
    }

    @Test
    fun persistentUpdateWriteFailureCanKeepSavedSettingAndFinishOnboarding() {
        val dataStore = installTestSettingsStore()
        val controller = launch()
        val activity = controller.get()
        clickNext(activity)
        clickNext(activity)
        assertEquals(context.getString(R.string.intro_update_checks_title), titleOf(activity))

        dataStore.failUpdates = true
        activity.composeView().findTag(TAG_UPDATE_SWITCH)!!.click()
        waitFor("persistent update failure did not revert and surface feedback") {
            pump(activity)
            switchState(activity) == ToggleableState.Off && updateError(activity) != null
        }
        assertErrorBannerAccessible(activity)
        assertFalse(savedAppUpdates())
        assertFalse(preferences.getBoolean(SettingsKeys.APP_UPDATES, false))

        clickNext(activity)
        assertEquals(context.getString(R.string.intro_success), titleOf(activity))
        val blockedDone = activity.composeView().findTag(tag(activity, R.id.done))
        assertNotNull("Done control missing", blockedDone)
        assertTrue(
            "Done must wait for recover or explicit keep-saved choice",
            blockedDone!!.config.contains(SemanticsProperties.Disabled),
        )

        updateKeepSaved(activity)!!.click()
        waitFor("keep saved did not clear error and enable Done") {
            pump(activity)
            val doneAfterKeep =
                activity
                    .composeView()
                    .findTag(tag(activity, R.id.done))
            updateError(activity) == null &&
                doneAfterKeep
                    ?.config
                    ?.contains(SemanticsProperties.Disabled) == false
        }
        assertEquals("Keeping saved value must not retry the failed write", 1, dataStore.updateAttempts.get())
        assertFalse(savedAppUpdates())
        assertFalse(preferences.getBoolean(SettingsKeys.APP_UPDATES, false))

        clickNext(activity)
        waitFor("onboarding did not complete after keeping saved value") {
            activity.isFinishing &&
                preferences.getBoolean("intro_v2_5_2_completed", false)
        }
        assertEquals(
            MainActivity::class.java.name,
            shadowOf(activity).nextStartedActivity?.component?.className,
        )
    }
}
