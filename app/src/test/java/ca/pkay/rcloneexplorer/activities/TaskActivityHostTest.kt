package ca.pkay.rcloneexplorer.activities

import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.ViewModelProvider
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.AppContainer
import ca.pkay.rcloneexplorer.Fragments.RemoteFolderPickerFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteFolderPickerViewModel
import ca.pkay.rcloneexplorer.RemoteRepository
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.shell.click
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

    private fun hostCompose(activity: TaskActivity): ComposeView =
        activity.findViewById<ComposeView>(R.id.task_host_compose)

    private fun pickerContainer(activity: TaskActivity): FrameLayout =
        activity.findViewById<FrameLayout>(R.id.create_task_layout)

    private fun assertPickerHostSemantics(
        host: ComposeView,
        activity: TaskActivity,
        pickerTitle: String,
    ) {
        val nodes = host.semanticsNodes(merged = true)
        assertTrue(nodes.any { it.hasText(pickerTitle) })
        assertTrue(
            "Hidden editor semantics should not remain reachable while the picker is open",
            nodes.none {
                it.hasText(activity.getString(R.string.title_activity_task)) ||
                    it.hasText(activity.getString(R.string.save))
            },
        )
    }

    private fun startRemotePicker(activity: TaskActivity) {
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
    }

    @Test
    fun taskHostUsesComposeEditorWithoutLegacyPickerChromeOrActionBar() {
        val activity = launch()
        val host = hostCompose(activity)
        val pickerContainer = pickerContainer(activity)

        assertEquals(View.GONE, pickerContainer.visibility)
        assertNull(activity.supportActionBar)
        assertNull(activity.findViewById<View>(R.id.toolbar))
        flushComposeTasks()
        host.flushCompose()

        val nodes = host.semanticsNodes(merged = true)
        assertTrue(nodes.any { it.hasText(activity.getString(R.string.title_activity_task)) })
        assertTrue(nodes.any { it.hasText(activity.getString(R.string.save)) })
        assertNull(host.findTagged(R.id.action_search))
    }

    @Test
    fun remotePickerUsesHostTopBarRoutesPickerActionsAndRestoresEditorOnBack() {
        val activity = launch()
        startRemotePicker(activity)

        val host = hostCompose(activity)
        val pickerContainer = pickerContainer(activity)
        val fragment =
            activity.supportFragmentManager.findFragmentByTag("FILE_EXPLORER_FRAGMENT_TAG")
        assertTrue(fragment is RemoteFolderPickerFragment)
        assertEquals(View.VISIBLE, pickerContainer.visibility)
        val pickerParams = pickerContainer.layoutParams as FrameLayout.LayoutParams
        assertTrue("Picker should start below the host top bar", pickerParams.topMargin > 0)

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

        host.flushCompose()
        val pickerTitle = activity.getString(R.string.remote_folder_picker_title)
        assertEquals(pickerTitle, activity.title.toString())
        assertPickerHostSemantics(host, activity, pickerTitle)
        assertNotNull(host.findTagged(R.id.toolbar))
        assertNotNull(host.findTagged(R.id.action_search))
        assertNotNull(host.findTagged(R.id.action_sort))
        assertNotNull(host.findTagged(R.id.action_new_folder))

        val searchAction = host.findTagged(R.id.action_search)!!
        assertTrue(searchAction.click())
        flushComposeTasks()
        val pickerViewModel =
            ViewModelProvider(fragment as RemoteFolderPickerFragment)[RemoteFolderPickerViewModel::class.java]
        assertTrue(pickerViewModel.state.value.searchMode)

        activity.onBackPressedDispatcher.onBackPressed()
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks()

        assertEquals(View.GONE, pickerContainer.visibility)
        assertNull(activity.supportFragmentManager.findFragmentByTag("FILE_EXPLORER_FRAGMENT_TAG"))
        assertEquals(activity.getString(R.string.title_activity_task), activity.title.toString())
        host.flushCompose()
        assertTrue(
            host
                .semanticsNodes(merged = true)
                .any { it.hasText(activity.getString(R.string.title_activity_task)) },
        )
    }

    @Test
    fun activeRemotePickerIsRestoredAfterActivityRecreation() {
        val first = launch()
        startRemotePicker(first)
        val savedController = controller!!
        savedController.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks()
        shadowOf(Looper.getMainLooper()).idle()

        val restored = savedController.get()
        assertNotNull(restored.supportFragmentManager.findFragmentByTag("FILE_EXPLORER_FRAGMENT_TAG"))
        assertEquals(View.VISIBLE, pickerContainer(restored).visibility)
        val host = hostCompose(restored)
        host.flushCompose()
        val pickerTitle = restored.getString(R.string.remote_folder_picker_title)
        assertEquals(pickerTitle, restored.title.toString())
        assertTrue(host.semanticsNodes().any { it.hasText(pickerTitle) })
        assertNotNull(host.findTagged(R.id.action_search))
    }
}
