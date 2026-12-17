@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Dialogs

import android.os.Bundle
import android.os.Looper
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.ui.RemoteDestinationEvent
import ca.pkay.rcloneexplorer.ui.RemoteDestinationViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import java.util.Collections
import java.util.concurrent.TimeUnit

class RemoteDestinationHostActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
    }
}

@RunWith(RobolectricTestRunner::class)
class RemoteDestinationDialogLifecycleTest {
    private val commands: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
    private var rcloneInstallation: TestRcloneInstallation? = null

    private val application: RoundSyncApplication
        get() = org.robolectric.RuntimeEnvironment.getApplication() as RoundSyncApplication

    @Before
    fun setUp() {
        commands.clear()
        PreferenceManager
            .getDefaultSharedPreferences(application)
            .edit()
            .clear()
            .commit()
        val executor =
            ProcessExecutor { args, _ ->
                val list = args.toList()
                commands += list
                if (list.any { it == "lsjson" }) {
                    TestProcess(exitCode = 0, outputText = "[]")
                } else {
                    TestProcess()
                }
            }
        rcloneInstallation = installTestRclone(application, Rclone(application, executor))
    }

    @After
    fun tearDown() {
        rcloneInstallation?.close()
        rcloneInstallation = null
    }

    private fun idleMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun awaitCondition(
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            idleMain()
            if (System.nanoTime() >= deadline) error("Timed out waiting for condition")
            Thread.sleep(5)
        }
        idleMain()
    }

    private fun listingTargets(): List<String> = commands.filter { it.any { arg -> arg == "lsjson" } }.map { it.last() }

    private fun launchDialog(
        remote: RemoteItem,
    ): Pair<ActivityController<RemoteDestinationHostActivity>, RemoteDestinationDialog> {
        val controller =
            Robolectric
                .buildActivity(RemoteDestinationHostActivity::class.java)
                .create()
                .start()
                .resume()
        val dialog = RemoteDestinationDialog().setRemote(remote)
        dialog.show(controller.get().supportFragmentManager, TAG)
        idleMain()
        return controller to dialog
    }

    private fun setGoToRootPreference() {
        PreferenceManager
            .getDefaultSharedPreferences(application)
            .edit()
            .putBoolean(application.getString(R.string.pref_key_go_to_default_set), true)
            .putBoolean(application.getString(R.string.pref_key_start_at_root), true)
            .commit()
    }

    private fun viewModelOf(dialog: RemoteDestinationDialog): RemoteDestinationViewModel =
        ViewModelProvider(dialog)[RemoteDestinationViewModel::class.java]

    private fun cleanup(controller: ActivityController<RemoteDestinationHostActivity>) {
        idleMain()
        controller.pause().stop().destroy()
    }

    @Test
    fun persistedStartAtRootPreferenceDoesNotApplyToNonSftpDestination() {
        setGoToRootPreference()
        val (controller, dialog) = launchDialog(RemoteItem("drive", "drive"))
        try {
            val vm = viewModelOf(dialog)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            assertFalse(vm.state.value.startAtRoot)
            assertEquals(listOf("drive:"), listingTargets())
        } finally {
            cleanup(controller)
        }
    }

    @Test
    fun sftpDestinationHonorsPersistedRootPreference() {
        setGoToRootPreference()
        val (controller, dialog) = launchDialog(RemoteItem("drive", "sftp"))
        try {
            val vm = viewModelOf(dialog)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            assertTrue(vm.state.value.startAtRoot)
            assertTrue(listingTargets().isNotEmpty())
            assertTrue(listingTargets().all { it == "drive:/" })
        } finally {
            cleanup(controller)
        }
    }

    @Test
    fun nonSftpDestinationDoesNotPersistGoToPreferenceOrUseRootMode() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(application)
        val (controller, dialog) = launchDialog(RemoteItem("drive", "drive"))
        try {
            val vm = viewModelOf(dialog)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val callsBefore = listingTargets().size
            vm.onEvent(RemoteDestinationEvent.GoToRoot(isSetAsDefault = true))
            awaitCondition {
                listingTargets().size > callsBefore &&
                    !vm.state.value.loading &&
                    vm.state.value.initialized
            }
            assertEquals("drive:", listingTargets().last())
            assertFalse(prefs.contains(application.getString(R.string.pref_key_go_to_default_set)))
            assertFalse(prefs.contains(application.getString(R.string.pref_key_start_at_root)))
        } finally {
            cleanup(controller)
        }
    }

    private companion object {
        const val TAG = "destination"
    }
}
