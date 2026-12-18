// Existing test package convention mirrors production's uppercase package segments.
@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Settings

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.preferences.setEnableSaf
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowToast
import java.io.IOException
import java.util.concurrent.TimeUnit

class FileAccessSettingsHostActivity : FragmentActivity() {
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
}

@RunWith(RobolectricTestRunner::class)
class FileAccessSettingsFragmentTest {
    private val app: RoundSyncApplication
        get() = RuntimeEnvironment.getApplication() as RoundSyncApplication
    private var rcloneInstallation: TestRcloneInstallation? = null
    private var controller: ActivityController<FileAccessSettingsHostActivity>? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowToast.reset()
        runBlocking { app.container.settingsStore.setEnableSaf(false) }
    }

    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        idleMain()
        rcloneInstallation?.close()
        rcloneInstallation = null
    }

    private fun installExecutor(executor: ProcessExecutor) {
        rcloneInstallation = installTestRclone(app, Rclone(app, executor))
    }

    private fun launchFragment(): FileAccessSettingsFragment {
        val fragment = FileAccessSettingsFragment.newInstance()
        val nextController = Robolectric.buildActivity(FileAccessSettingsHostActivity::class.java).create()
        controller = nextController
        nextController
            .get()
            .supportFragmentManager
            .beginTransaction()
            .add(R.id.flFragment, fragment, TAG)
            .commitNow()
        nextController.start().resume().visible()
        idleMain()
        return fragment
    }

    private fun idleMain() {
        repeat(8) {
            shadowOf(Looper.getMainLooper()).idle()
        }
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

    private fun safEnabled(): Boolean =
        app.container.settingsStore
            .current()
            .enableSaf

    private fun latestToastText(): String? {
        val toast = ShadowToast.getLatestToast() ?: return null

        @Suppress("DEPRECATION")
        val root = toast.view
        val texts = mutableListOf<String>()
        if (root != null) {
            fun visit(view: View) {
                if (view is TextView) {
                    view.text
                        ?.toString()
                        ?.takeIf { it.isNotBlank() }
                        ?.let { texts += it }
                }
                if (view is ViewGroup) {
                    for (index in 0 until view.childCount) visit(view.getChildAt(index))
                }
            }
            visit(root)
        }
        return if (root == null) {
            ShadowToast.getTextOfLatestToast()
        } else {
            texts.joinToString(" ").ifBlank { ShadowToast.getTextOfLatestToast() }
        }
    }

    @Test
    fun safDisableFailureKeepsSettingEnabledAndSurfacesError() {
        runBlocking { app.container.settingsStore.setEnableSaf(true) }
        val commands = mutableListOf<List<String>>()
        installExecutor(
            ProcessExecutor { args, _ ->
                commands += args.toList()
                TestProcess(exitCode = 1, errorText = "delete failed")
            },
        )
        val fragment = launchFragment()

        fragment.setSafEnabled(false)
        awaitCondition {
            commands.any { args -> args.contains("delete") } && !latestToastText().isNullOrBlank()
        }

        assertTrue(
            "SAF disable should invoke rclone config delete",
            commands.any { it.contains("delete") && it.contains("local-saf") },
        )
        assertTrue("SAF setting must remain enabled after failed delete", safEnabled())
        val toastText = latestToastText().orEmpty()
        assertTrue(
            "Failure should be surfaced to the user, was '$toastText'",
            toastText.contains("delete", ignoreCase = true),
        )
    }

    @Test
    fun safDisableIoFailureKeepsSettingEnabledAndSurfacesError() {
        runBlocking { app.container.settingsStore.setEnableSaf(true) }
        installExecutor(
            ProcessExecutor { _, _ ->
                throw IOException("cannot start delete")
            },
        )
        val fragment = launchFragment()

        fragment.setSafEnabled(false)
        awaitCondition { !latestToastText().isNullOrBlank() }

        assertTrue("SAF setting must remain enabled after I/O failure", safEnabled())
        val toastText = latestToastText().orEmpty()
        assertTrue(
            "Failure should be surfaced to the user, was '$toastText'",
            toastText.contains("delete", ignoreCase = true),
        )
    }

    @Test
    fun safDisableSuccessDisablesSetting() {
        runBlocking { app.container.settingsStore.setEnableSaf(true) }
        val commands = mutableListOf<List<String>>()
        installExecutor(
            ProcessExecutor { args, _ ->
                commands += args.toList()
                TestProcess(exitCode = 0)
            },
        )
        val fragment = launchFragment()

        fragment.setSafEnabled(false)
        awaitCondition { !safEnabled() }

        assertTrue(commands.any { it.contains("delete") && it.contains("local-saf") })
        assertFalse(safEnabled())
    }

    @Test
    fun safEnableFailureKeepsSettingDisabledAndSurfacesError() {
        installExecutor(
            ProcessExecutor { args, _ ->
                if (args.contains("create")) {
                    TestProcess(exitCode = 1, errorText = "create failed")
                } else {
                    TestProcess(exitCode = 0)
                }
            },
        )
        val fragment = launchFragment()

        fragment.setSafEnabled(true)
        awaitCondition { !latestToastText().isNullOrBlank() }

        assertFalse("SAF setting must remain disabled after failed create", safEnabled())
        val toastText = latestToastText().orEmpty()
        assertTrue("Failure should be surfaced to the user, was '$toastText'", toastText.isNotBlank())
    }

    @Test
    fun safEnableExceptionKeepsSettingDisabledAndSurfacesError() {
        installExecutor(
            ProcessExecutor { args, _ ->
                if (args.contains("create")) {
                    error("create crashed")
                } else {
                    TestProcess(exitCode = 0)
                }
            },
        )
        val fragment = launchFragment()

        fragment.setSafEnabled(true)
        awaitCondition { !latestToastText().isNullOrBlank() }

        assertFalse("SAF setting must remain disabled after create exception", safEnabled())
        val toastText = latestToastText().orEmpty()
        assertTrue("Failure should be surfaced to the user, was '$toastText'", toastText.contains("create crashed"))
    }

    private companion object {
        const val TAG = "file-access-settings"
    }
}
