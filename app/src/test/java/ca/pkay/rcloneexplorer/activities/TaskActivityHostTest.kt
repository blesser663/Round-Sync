package ca.pkay.rcloneexplorer.activities

import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.widget.Toolbar
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.AppContainer
import ca.pkay.rcloneexplorer.Fragments.RemoteFolderPickerFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteRepository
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class TaskActivityHostTest {
    private val application: RoundSyncApplication
        get() = ApplicationProvider.getApplicationContext()
    private var controller: ActivityController<TaskActivity>? = null
    private var rcloneInstallation: TestRcloneInstallation? = null
    private var remoteRepositoryRestore: (() -> Unit)? = null
    private val remote = RemoteItem("drive", "drive")

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        PreferenceManager
            .getDefaultSharedPreferences(application)
            .edit()
            .remove("locale")
            .commit()
        injectRemoteRepository(listOf(remote))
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
    }

    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        shadowOf(Looper.getMainLooper()).idle()
        remoteRepositoryRestore?.invoke()
        remoteRepositoryRestore = null
        rcloneInstallation?.close()
        rcloneInstallation = null
    }

    private fun injectRemoteRepository(remotes: List<RemoteItem>) {
        val container = application.container
        val field = AppContainer::class.java.getDeclaredField("remoteRepository\$delegate")
        field.isAccessible = true
        if (remoteRepositoryRestore == null) {
            val original = field.get(container)
            remoteRepositoryRestore = { field.set(container, original) }
        }
        field.set(container, lazyOf(RemoteRepository { remotes }))
    }

    private fun launch(): TaskActivity {
        val intent = Intent(application, TaskActivity::class.java)
        val next = Robolectric.buildActivity(TaskActivity::class.java, intent)
        controller = next
        next.setup()
        shadowOf(Looper.getMainLooper()).idle()
        return next.get()
    }

    private fun pickerTopBar(activity: TaskActivity): ComposeView {
        val chrome = activity.findViewById<LinearLayout>(R.id.picker_chrome)
        return chrome.getChildAt(0) as ComposeView
    }

    @Test
    fun taskHostUsesComposeEditorAndPreservesHiddenCompatPickerChrome() {
        val activity = launch()
        val editor = activity.findViewById<FrameLayout>(R.id.task_editor_container)
        val chrome = activity.findViewById<LinearLayout>(R.id.picker_chrome)
        val pickerContainer = activity.findViewById<FrameLayout>(R.id.create_task_layout)
        val toolbar = activity.findViewById<Toolbar>(R.id.toolbar)

        assertEquals(View.VISIBLE, editor.visibility)
        assertTrue(editor.getChildAt(0) is ComposeView)
        assertEquals(View.GONE, chrome.visibility)
        assertEquals(View.GONE, pickerContainer.visibility)
        assertEquals(View.GONE, toolbar.visibility)
        assertTrue(activity.supportActionBar != null)

        val topBar = pickerTopBar(activity)
        flushComposeTasks()
        topBar.flushCompose()
        assertNotNull(topBar.findTagged(R.id.toolbar))
        assertTrue(topBar.semanticsNodes().any { it.hasText(activity.getString(R.string.title_activity_task)) })
    }

    @Test
    fun remotePickerUpdatesComposeChromeTitleActionsAndRestoresEditorOnBack() {
        val activity = launch()
        val startPicker =
            TaskActivity::class.java.getDeclaredMethod(
                "startRemotePicker",
                RemoteItem::class.java,
                String::class.java,
                Boolean::class.javaObjectType,
            )
        startPicker.isAccessible = true
        startPicker.invoke(activity, remote, "/", null)
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()

        val chrome = activity.findViewById<LinearLayout>(R.id.picker_chrome)
        val editor = activity.findViewById<FrameLayout>(R.id.task_editor_container)
        val pickerContainer = activity.findViewById<FrameLayout>(R.id.create_task_layout)
        val toolbar = activity.findViewById<Toolbar>(R.id.toolbar)
        val fragment = activity.supportFragmentManager.findFragmentByTag("FILE_EXPLORER_FRAGMENT_TAG")
        assertTrue(fragment is RemoteFolderPickerFragment)
        assertEquals(View.VISIBLE, chrome.visibility)
        assertEquals(View.GONE, editor.visibility)
        val pickerCompose = pickerContainer.getChildAt(0) as ComposeView
        flushComposeTasks()
        pickerCompose.flushCompose()
        assertTrue(
            "Picker breadcrumbs should expose the remote root as a heading",
            pickerCompose
                .semanticsNodes(merged = false)
                .any { it.config.contains(SemanticsProperties.Heading) },
        )
        val rootBreadcrumb =
            pickerCompose
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText("drive") }
        assertNotNull("Picker breadcrumbs should show the remote root", rootBreadcrumb)
        assertTrue(
            "Picker root breadcrumb should be clickable",
            rootBreadcrumb!!.config.contains(SemanticsActions.OnClick),
        )

        val topBar = pickerTopBar(activity)
        topBar.flushCompose()
        val pickerTitle = activity.getString(R.string.remote_folder_picker_title)
        assertEquals(pickerTitle, activity.title.toString())
        assertTrue(topBar.semanticsNodes().any { it.hasText(pickerTitle) })
        assertNotNull(toolbar.menu.findItem(R.id.action_search))
        assertNotNull(toolbar.menu.findItem(R.id.action_sort))
        assertNotNull(toolbar.menu.findItem(R.id.action_new_folder))
        assertNotNull(topBar.findTagged(R.id.action_search))
        assertNotNull(topBar.findTagged(R.id.action_sort))

        activity.onBackPressedDispatcher.onBackPressed()
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks()

        assertEquals(View.GONE, chrome.visibility)
        assertEquals(View.VISIBLE, editor.visibility)
        assertNull(activity.supportFragmentManager.findFragmentByTag("FILE_EXPLORER_FRAGMENT_TAG"))
        assertEquals(activity.getString(R.string.title_activity_task), activity.title.toString())
    }
}
