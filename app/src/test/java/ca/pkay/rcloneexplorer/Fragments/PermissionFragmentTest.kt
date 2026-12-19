@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Fragments

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.latestToastText
import ca.pkay.rcloneexplorer.shell.PermissionHost
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import kotlinx.coroutines.Dispatchers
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.ShadowToast

class PermissionFragmentHostActivity :
    FragmentActivity(),
    PermissionHost {
    var startRemotesCalls = 0
    var failPermissionQuery = false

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

    override fun getSystemService(name: String): Any? {
        if (failPermissionQuery && name == Context.POWER_SERVICE) {
            error("power service unavailable")
        }
        return super.getSystemService(name)
    }

    override fun onStoragePermissionResult() = Unit

    override fun startRemotesFragment() {
        startRemotesCalls++
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PermissionFragmentTest {
    private val application: Application
        get() = RuntimeEnvironment.getApplication()
    private var controller: ActivityController<PermissionFragmentHostActivity>? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowEnvironment.addExternalDir("external")
        ShadowToast.reset()
        shadowOf(application).checkActivities(false)
        shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        shadowOf(application).checkActivities(false)
        ShadowToast.reset()
    }

    private fun launchFragment(
        failPermissionQuery: Boolean = false,
        navigateOnAllGranted: Boolean = true,
        titleRes: Int = R.string.permissionFragment,
    ): Pair<PermissionFragmentHostActivity, PermissionFragment> {
        val next = Robolectric.buildActivity(PermissionFragmentHostActivity::class.java).create()
        controller = next
        val activity = next.get()
        activity.failPermissionQuery = failPermissionQuery
        val fragment =
            PermissionFragment
                .newInstance(
                    navigateOnAllGranted = navigateOnAllGranted,
                    titleRes = titleRes,
                ).apply {
                    permissionDispatcher = Dispatchers.Unconfined
                }
        activity.supportFragmentManager
            .beginTransaction()
            .add(R.id.flFragment, fragment, "permissions")
            .commitNow()
        next.start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
        return activity to fragment
    }

    private fun awaitNode(
        fragment: PermissionFragment,
        description: String,
        predicate: (SemanticsNode) -> Boolean,
    ): SemanticsNode {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            flushComposeTasks(4)
            shadowOf(Looper.getMainLooper()).idle()
            val view = fragment.view as? ComposeView
            val node = view?.semanticsNodes(merged = true)?.firstOrNull(predicate)
            if (node != null) return node
            Thread.sleep(5)
        }
        error("Timed out waiting for $description")
    }

    private fun findNotificationActionButton(fragment: PermissionFragment): SemanticsNode {
        val label = fragment.requireContext().getString(R.string.wave8_permissions_action_allow)
        return awaitNode(fragment, "permission action button") {
            it.hasText(label) && it.config.contains(SemanticsActions.OnClick)
        }
    }

    @Test
    fun permissionDestinationUsesSystemAccessTitle() {
        val (activity, _) = launchFragment()
        assertEquals(
            activity.getString(R.string.wave10_settings_system_access),
            activity.title.toString(),
        )
        assertEquals("System access", activity.title.toString())
    }

    @Test
    fun customTitleResourceOverridesPermissionFragmentTitle() {
        val (activity, _) = launchFragment(titleRes = R.string.wave10_settings_system_access)
        assertEquals(
            activity.getString(R.string.wave10_settings_system_access),
            activity.title.toString(),
        )
    }

    @Test
    fun missingNotificationSettingsActivityShowsErrorInsteadOfCrashing() {
        val (activity, fragment) = launchFragment()
        val button = findNotificationActionButton(fragment)

        shadowOf(application).checkActivities(true)
        button.config[SemanticsActions.OnClick].action?.invoke()
        shadowOf(Looper.getMainLooper()).idle()

        val toastText = latestToastText().orEmpty()
        val expected = application.getString(R.string.no_app_found_for_this_link)
        assertTrue("Expected '$expected', was '$toastText'", toastText.contains(expected))
        assertNull(shadowOf(activity).nextStartedActivity)
        assertTrue(fragment.isAdded)
    }

    @Test
    fun notificationSettingsButtonLaunchesSettingsIntentWhenHandlerExists() {
        val (activity, fragment) = launchFragment()
        val button = findNotificationActionButton(fragment)

        button.config[SemanticsActions.OnClick].action?.invoke()
        shadowOf(Looper.getMainLooper()).idle()

        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("Notification settings intent was not started", started)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started.action)
        assertEquals(activity.packageName, started.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test
    @Config(sdk = [29])
    fun allGrantedNavigatesToRemotesAndUpdatesTitle() {
        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        val powerManager = application.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(application.packageName, true)

        val (activity, _) = launchFragment()

        assertEquals(1, activity.startRemotesCalls)
        assertEquals(activity.getString(R.string.remotes), activity.title.toString())
    }

    @Test
    @Config(sdk = [29])
    fun allGrantedStaysInSettingsHostWhenAutoNavigationIsDisabled() {
        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        val powerManager = application.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(application.packageName, true)

        val (activity, fragment) =
            launchFragment(
                navigateOnAllGranted = false,
                titleRes = R.string.wave10_settings_system_access,
            )

        assertEquals(0, activity.startRemotesCalls)
        assertEquals(
            activity.getString(R.string.wave10_settings_system_access),
            activity.title.toString(),
        )
        val grantedStatus = activity.getString(R.string.wave8_permissions_status_granted)
        awaitNode(fragment, "granted permission row") {
            it.hasText(grantedStatus) && it.config.contains(SemanticsProperties.Heading)
        }
        val notificationsTitle = activity.getString(R.string.permissions_notifications_label)
        awaitNode(fragment, "granted notifications row") {
            it.hasText(notificationsTitle) && it.hasText(grantedStatus)
        }
        val view = fragment.view as? ComposeView
        val nodes = view?.semanticsNodes(merged = true).orEmpty()
        assertTrue(
            "Granted rows should not expose missing-permission actions",
            nodes.none { node ->
                node.hasText(activity.getString(R.string.wave8_permissions_action_allow)) &&
                    node.config.contains(SemanticsActions.OnClick)
            },
        )
    }

    @Test
    @Config(sdk = [29])
    fun settingsHostRecreationPreservesNoAutoNavigationAndCustomTitle() {
        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        val powerManager = application.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(application.packageName, true)

        val (activity, fragment) =
            launchFragment(
                navigateOnAllGranted = false,
                titleRes = R.string.wave10_settings_system_access,
            )
        assertEquals(0, activity.startRemotesCalls)

        controller!!.recreate()
        shadowOf(Looper.getMainLooper()).idle()

        val restoredActivity = controller!!.get()
        val restoredFragment =
            restoredActivity.supportFragmentManager.findFragmentByTag("permissions") as PermissionFragment
        assertTrue(restoredFragment !== fragment)
        assertEquals(0, restoredActivity.startRemotesCalls)
        assertEquals(
            restoredActivity.getString(R.string.wave10_settings_system_access),
            restoredActivity.title.toString(),
        )
        restoredFragment.permissionDispatcher = Dispatchers.Unconfined
        restoredFragment.updateVisibilities()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, restoredActivity.startRemotesCalls)
        val grantedStatus = restoredActivity.getString(R.string.wave8_permissions_status_granted)
        awaitNode(restoredFragment, "restored granted permission row") {
            it.hasText(grantedStatus) && it.config.contains(SemanticsProperties.Heading)
        }
    }

    @Test
    fun permissionQueryFailureClearsLoadingState() {
        val (activity, fragment) = launchFragment(failPermissionQuery = true)
        val needsAttention = activity.getString(R.string.wave8_permissions_status_needs_attention)

        awaitNode(fragment, "permission status after query failure") {
            it.hasText(needsAttention) && it.config.contains(SemanticsProperties.Heading)
        }
        val loadingLabel = activity.getString(R.string.wave8_permissions_loading)
        val view = fragment.view as? ComposeView
        val nodes = view?.semanticsNodes(merged = true).orEmpty()
        assertFalse(nodes.any { it.hasText(loadingLabel) })
        val allowLabel = activity.getString(R.string.wave8_permissions_action_allow)
        assertTrue(
            "Missing notification permission should keep Allow action",
            nodes.any { it.hasText(allowLabel) && it.config.contains(SemanticsActions.OnClick) },
        )
        assertEquals(0, activity.startRemotesCalls)
    }
}
