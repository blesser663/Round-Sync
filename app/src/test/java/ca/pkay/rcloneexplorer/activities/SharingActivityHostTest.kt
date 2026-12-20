package ca.pkay.rcloneexplorer.activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.widget.Toolbar
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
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
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.Fragments.ShareFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.sharing.ShareFailure
import ca.pkay.rcloneexplorer.sharing.SharingStatusStateStore
import ca.pkay.rcloneexplorer.sharing.SharingStatusTags
import ca.pkay.rcloneexplorer.sharing.SharingStatusUiState
import ca.pkay.rcloneexplorer.sharing.statusNode
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushCompose
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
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
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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
        ShadowDialog.reset()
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
        ShadowDialog.reset()
    }

    private fun readyState(preflightReady: Boolean = true): Bundle =
        Bundle().apply {
            if (preflightReady) {
                putBoolean("ca.pkay.rcexplorer.SharingActivity.PREFLIGHT_READY", true)
            }
            SharingUploadStateStore.save(
                this,
                SharingUploadState(
                    uploadList = emptyList(),
                    isDataReady = true,
                ),
            )
        }

    private fun launch(
        state: Bundle = readyState(),
        executor: ProcessExecutor =
            ProcessExecutor { args, _ ->
                if (args.contains("lsjson")) {
                    TestProcess(exitCode = 0, outputText = "[]")
                } else {
                    TestProcess(exitCode = 0)
                }
            },
    ): SharingActivity {
        val rclone = Rclone(application, executor)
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
            .create(state)
            .start()
            .resume()
            .visible()
        shadowOf(Looper.getMainLooper()).idle()
        return next.get()
    }

    private fun topBarOf(activity: SharingActivity): ComposeView =
        activity.findViewById<ComposeView>(R.id.sharing_top_bar)
            ?: error("Sharing top bar ComposeView not found")

    private fun assertLoadingOverlaySizing(loading: View) {
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, loading.layoutParams.width)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, loading.layoutParams.height)
    }

    private fun SemanticsNode.isFocused(): Boolean =
        config.contains(SemanticsProperties.Focused) && config[SemanticsProperties.Focused]

    private fun SemanticsNode.requestFocus(): Boolean =
        config.contains(SemanticsActions.RequestFocus) &&
            config[SemanticsActions.RequestFocus].action?.invoke() == true

    private fun awaitCondition(
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.nanoTime() < deadline) { "Timed out waiting for condition" }
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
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
        assertEquals(View.VISIBLE, (loading.parent as View).visibility)
        assertLoadingOverlaySizing(loading)

        val topBar = topBarOf(activity)
        flushComposeTasks()
        topBar.flushCompose()
        val title = activity.getString(R.string.remotes_toolbar_title)
        assertEquals(title, activity.title.toString())
        assertNotNull(topBar.findTagged(R.id.toolbar))
        assertTrue(topBar.semanticsNodes().any { it.hasText(title) })
    }

    @Test(timeout = 15_000)
    fun preflightShowsLoadingOverlayThenHidesItWhenRemotesAreReady() {
        val dumpStarted = CountDownLatch(1)
        val releaseDump = CountDownLatch(1)
        val executor =
            ProcessExecutor { args, _ ->
                if (args.contains("dump")) {
                    dumpStarted.countDown()
                    TestProcess(
                        outputText = """{"drive":{"type":"local"}}""",
                        onWait = { releaseDump.await(5, TimeUnit.SECONDS) },
                    )
                } else {
                    TestProcess(outputText = "")
                }
            }
        val activity = launch(readyState(preflightReady = false), executor)
        try {
            assertTrue("Catalog dump should start off main", dumpStarted.await(5, TimeUnit.SECONDS))
            val loading = activity.findViewById<View>(R.id.sharing_loading)
            assertNotNull(loading)
            // createLoadingView() starts GONE; startPreflight() shows it before the dump completes.
            assertEquals(View.VISIBLE, loading.visibility)
            assertLoadingOverlaySizing(loading)

            releaseDump.countDown()
            awaitCondition {
                loading.visibility == View.GONE &&
                    activity.supportFragmentManager.findFragmentById(R.id.flFragment) != null
            }
            assertEquals(View.GONE, loading.visibility)
            assertLoadingOverlaySizing(loading)
        } finally {
            releaseDump.countDown()
        }
    }

    @Test
    fun destinationFragmentSyncsAndDispatchesSortActionFromComposeTopBar() {
        val activity = launch()
        activity.onRemoteClick(RemoteItem("drive", "local"))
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
        val sortAction = topBar.findTagged(R.id.action_sort)
        assertNotNull("Compose sort action missing", sortAction)
        assertTrue("Compose sort action should dispatch", sortAction!!.click())
        shadowOf(Looper.getMainLooper()).idle()

        val sortDialog = (fragment as ShareFragment).childFragmentManager.findFragmentByTag("sort dialog")
        assertTrue("Sort action should open SortDialog", sortDialog is SortDialog)
    }

    @Test
    fun activeErrorOverlayBlocksBehindOverlayMenuAndFragmentInteractions() {
        val state =
            readyState(preflightReady = true).apply {
                SharingStatusStateStore.save(
                    this,
                    SharingStatusUiState(failure = ShareFailure.CopyFailed),
                )
            }
        val activity = launch(state)
        val fragment = ShareFragment.newInstance(RemoteItem("drive", "local"))
        activity.supportFragmentManager
            .beginTransaction()
            .replace(R.id.flFragment, fragment)
            .commitNow()
        activity.invalidateOptionsMenu()
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()

        assertNotNull("Full-size blocking scrim missing", statusNode(activity, SharingStatusTags.SCRIM))
        val toolbar = activity.findViewById<Toolbar>(R.id.toolbar)
        assertNotNull(
            "Destination sort action should be present behind the error overlay",
            toolbar.menu.findItem(R.id.action_sort),
        )
        val topBar = topBarOf(activity)
        topBar.flushCompose()
        val sortAction = topBar.findTagged(R.id.action_sort)
        assertNotNull("Compose sort action missing", sortAction)
        sortAction!!.click()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(
            "Top bar action behind the error overlay must not open SortDialog",
            fragment.childFragmentManager.findFragmentByTag("sort dialog"),
        )

        val container = activity.findViewById<ViewGroup>(R.id.flFragment)
        assertFalse("Fragment container should be disabled while an error is shown", container.isEnabled)
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, container.descendantFocusability)
        val touch = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        try {
            assertTrue("Fragment container should consume blocked touch events", container.dispatchTouchEvent(touch))
        } finally {
            touch.recycle()
        }
    }

    @Test
    fun restoredFailureBlocksUnderlyingFocusAndKeepsOverlayActionFocusable() {
        val state =
            readyState(preflightReady = true).apply {
                SharingStatusStateStore.save(
                    this,
                    SharingStatusUiState(failure = ShareFailure.CopyFailed),
                )
            }
        val activity = launch(state)
        val fragment = ShareFragment.newInstance(RemoteItem("drive", "local"))
        activity.supportFragmentManager
            .beginTransaction()
            .replace(R.id.flFragment, fragment)
            .commitNow()
        activity.invalidateOptionsMenu()
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()

        val container = activity.findViewById<ViewGroup>(R.id.flFragment)
        val topBar = topBarOf(activity)
        topBar.flushCompose()
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, container.descendantFocusability)
        assertEquals(
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
            container.importantForAccessibility,
        )
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, topBar.descendantFocusability)
        assertEquals(
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
            topBar.importantForAccessibility,
        )

        val sortAction = topBar.findTagged(R.id.action_sort)
        assertNotNull("Compose sort action missing", sortAction)
        assertFalse(
            "Underlying top bar action must not take focus while restored failure is active",
            sortAction!!.requestFocus(),
        )
        val close = statusNode(activity, SharingStatusTags.ERROR_CLOSE)
        assertNotNull("Error close action missing", close)
        assertTrue("Error overlay action should accept focus", close!!.requestFocus())
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "Error overlay action should remain focused after startup failure",
            statusNode(activity, SharingStatusTags.ERROR_CLOSE)!!.isFocused(),
        )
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
