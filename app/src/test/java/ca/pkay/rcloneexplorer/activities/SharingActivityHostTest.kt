package ca.pkay.rcloneexplorer.activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.widget.Toolbar
import androidx.compose.ui.platform.ComposeView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import ca.pkay.rcloneexplorer.Activities.SharingActivity
import ca.pkay.rcloneexplorer.Activities.SharingUploadState
import ca.pkay.rcloneexplorer.Activities.SharingUploadStateStore
import ca.pkay.rcloneexplorer.Fragments.ShareFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushCompose
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SharingActivityHostTest {
    private val application: RoundSyncApplication
        get() = ApplicationProvider.getApplicationContext()
    private val configFile: File get() = File(application.filesDir, "rclone.conf")
    private var controller: ActivityController<SharingActivity>? = null
    private var rcloneInstallation: TestRcloneInstallation? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        configFile.delete()
        PreferenceManager
            .getDefaultSharedPreferences(application)
            .edit()
            .clear()
            .commit()
        try {
            WorkManager.initialize(
                application,
                Configuration.Builder().setExecutor { it.run() }.build(),
            )
        } catch (e: IllegalStateException) {
            Log.d("SharingActivityHostTest", "WorkManager already initialized", e)
        }
    }

    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        shadowOf(Looper.getMainLooper()).idle()
        rcloneInstallation?.close()
        rcloneInstallation = null
        configFile.delete()
    }

    private fun readyState(): Bundle =
        Bundle().apply {
            putBoolean("ca.pkay.rcexplorer.SharingActivity.PREFLIGHT_READY", true)
            SharingUploadStateStore.save(
                this,
                SharingUploadState(
                    uploadList = emptyList(),
                    isDataReady = true,
                ),
            )
        }

    private fun launch(): SharingActivity {
        val rclone =
            Rclone(
                application,
                ProcessExecutor { args, _ ->
                    if (args.contains("lsjson")) {
                        TestProcess(exitCode = 0, outputText = "[]")
                    } else {
                        TestProcess(exitCode = 0)
                    }
                },
            )
        rcloneInstallation = installTestRclone(application, rclone)
        configFile.writeText("[drive]\ntype = local\n")
        val intent =
            Intent(application, SharingActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, Uri.parse("content://share/host-test.txt"))
            }
        val next = Robolectric.buildActivity(SharingActivity::class.java, intent)
        controller = next
        next
            .create(readyState())
            .start()
            .resume()
            .visible()
        shadowOf(Looper.getMainLooper()).idle()
        return next.get()
    }

    private fun topBarOf(activity: SharingActivity): ComposeView {
        val content = activity.findViewById<View>(android.R.id.content) as android.view.ViewGroup
        val root = content.getChildAt(0) as FrameLayout
        val column = root.getChildAt(0) as LinearLayout
        return column.getChildAt(0) as ComposeView
    }

    @Test
    fun sharingHostUsesVisibleComposeTopBarAndHiddenCompatToolbar() {
        val activity = launch()
        val toolbar = activity.findViewById<Toolbar>(R.id.toolbar)
        val fragmentContainer = activity.findViewById<FrameLayout>(R.id.flFragment)
        val loading = activity.findViewById<View>(R.id.sharing_loading)

        assertNotNull(toolbar)
        assertEquals(View.GONE, toolbar.visibility)
        assertNotNull(activity.supportActionBar)
        assertNotNull(fragmentContainer)
        assertEquals(View.GONE, loading.visibility)
        assertEquals(View.VISIBLE, loading.parent?.let { (it as View).visibility })

        val topBar = topBarOf(activity)
        flushComposeTasks()
        topBar.flushCompose()
        val title = activity.getString(R.string.remotes_toolbar_title)
        assertEquals(title, activity.title.toString())
        assertNotNull(topBar.findTagged(R.id.toolbar))
        assertTrue(topBar.semanticsNodes().any { it.hasText(title) })
    }

    @Test
    fun destinationFragmentSyncsSortActionIntoComposeTopBar() {
        val activity = launch()
        activity.onRemoteClick(RemoteItem("drive", "local"))
        shadowOf(Looper.getMainLooper()).idle()
        activity.invalidateOptionsMenu()
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()

        val fragment = activity.supportFragmentManager.findFragmentById(R.id.flFragment)
        assertTrue(fragment is ShareFragment)
        val toolbar = activity.findViewById<Toolbar>(R.id.toolbar)
        assertNotNull(toolbar.menu.findItem(R.id.action_sort))

        val topBar = topBarOf(activity)
        topBar.flushCompose()
        val title = activity.getString(R.string.select_destination)
        assertEquals(title, activity.title.toString())
        assertTrue(topBar.semanticsNodes().any { it.hasText(title) })
        assertNotNull(topBar.findTagged(R.id.action_sort))
    }

    @Test
    @Config(sdk = [30])
    fun contentContainerAppliesImeAndNavigationBarInsets() {
        val activity = launch()
        val fragmentContainer = activity.findViewById<View>(R.id.flFragment)
        val content = fragmentContainer.parent as View
        val withIme =
            WindowInsetsCompat
                .Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(4, 0, 6, 24))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 320))
                .build()
        ViewCompat.dispatchApplyWindowInsets(content, withIme)
        assertEquals(4, content.paddingLeft)
        assertEquals(0, content.paddingTop)
        assertEquals(6, content.paddingRight)
        assertEquals(320, content.paddingBottom)

        val barsOnly =
            WindowInsetsCompat
                .Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(4, 0, 6, 24))
                .build()
        ViewCompat.dispatchApplyWindowInsets(content, barsOnly)
        assertEquals(24, content.paddingBottom)
    }
}
