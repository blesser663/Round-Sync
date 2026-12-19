// Existing test package convention mirrors production's uppercase package segments.
@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Settings

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.ui.SystemAccessStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import kotlin.coroutines.CoroutineContext

class SettingsFragmentHostActivity : FragmentActivity() {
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
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SettingsFragmentTest {
    private val application: Application
        get() = RuntimeEnvironment.getApplication()
    private var controller: ActivityController<SettingsFragmentHostActivity>? = null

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

    private fun launchFragment(
        failPermissionQuery: Boolean = false,
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): Pair<SettingsFragmentHostActivity, SettingsFragment> {
        val next = Robolectric.buildActivity(SettingsFragmentHostActivity::class.java).create()
        controller = next
        val activity = next.get()
        activity.failPermissionQuery = failPermissionQuery
        val fragment = SettingsFragment().apply { permissionDispatcher = dispatcher }
        activity.supportFragmentManager
            .beginTransaction()
            .add(R.id.flFragment, fragment, "settings")
            .commitNow()
        next.start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
        return activity to fragment
    }

    private fun awaitStatus(
        fragment: SettingsFragment,
        expected: SystemAccessStatus,
    ) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (fragment.systemAccessStatus != expected && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertEquals(expected, fragment.systemAccessStatus)
    }

    private fun grantStorageAndBatteryExemption() {
        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        val powerManager = application.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(application.packageName, true)
    }

    @Test
    fun resumeRefreshSetsAllGrantedStatus() {
        grantStorageAndBatteryExemption()

        val (_, fragment) = launchFragment()

        awaitStatus(fragment, SystemAccessStatus.AllGranted)
    }

    @Test
    fun resumeRefreshReflectsPermissionChanges() {
        shadowOf(application).denyPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        val powerManager = application.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(application.packageName, false)

        val (_, fragment) = launchFragment()
        awaitStatus(fragment, SystemAccessStatus.NeedsAttention(1))

        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        shadowOf(powerManager).setIgnoringBatteryOptimizations(application.packageName, true)
        controller!!.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()

        awaitStatus(fragment, SystemAccessStatus.AllGranted)
    }

    @Test
    fun permissionQueryFailureSetsUnavailableStatus() {
        val (_, fragment) = launchFragment(failPermissionQuery = true)

        awaitStatus(fragment, SystemAccessStatus.Unavailable)
    }

    @Test
    fun destroyingViewCancelsInFlightRefreshAndKeepsLoadingStatus() {
        val dispatcher = QueuedDispatcher()
        val (_, fragment) = launchFragment(dispatcher = dispatcher)
        assertEquals(SystemAccessStatus.Loading, fragment.systemAccessStatus)
        assertEquals(1, dispatcher.pendingCount)

        controller?.pause()?.stop()?.destroy()
        controller = null
        shadowOf(Looper.getMainLooper()).idle()
        dispatcher.runAll()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(SystemAccessStatus.Loading, fragment.systemAccessStatus)
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val queue = mutableListOf<Runnable>()

        val pendingCount: Int
            get() = queue.size

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            queue += block
        }

        fun runAll() {
            while (queue.isNotEmpty()) {
                queue.removeAt(0).run()
            }
        }
    }
}
