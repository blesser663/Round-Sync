package ca.pkay.rcloneexplorer.activities

import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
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
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class TaskActivityHostTest {
    private val application: RoundSyncApplication
        get() = ApplicationProvider.getApplicationContext()
    private var controller: ActivityController<TaskActivity>? = null
    private var rcloneInstallation: TestRcloneInstallation? = null
    private var remoteRepositoryRestore: (() -> Unit)? = null
    private var listingJson = "[]"
    private val remote = RemoteItem("drive", "drive")
    private val pickerListingJson =
        """[{"Path":"folder","Name":"folder","Size":0,"ModTime":"2026-06-01T00:00:00Z",""" +
            """"IsDir":true,"MimeType":"inode/directory"},""" +
            """{"Path":"photo.txt","Name":"photo.txt","Size":10,"ModTime":"2026-06-01T00:00:00Z",""" +
            """"IsDir":false,"MimeType":"text/plain"},""" +
            """{"Path":"doc.txt","Name":"doc.txt","Size":10,"ModTime":"2026-06-01T00:00:00Z",""" +
            """"IsDir":false,"MimeType":"text/plain"}]"""

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        listingJson = "[]"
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
                        TestProcess(exitCode = 0, outputText = listingJson)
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

    private fun pickerFragment(activity: TaskActivity): RemoteFolderPickerFragment =
        activity.supportFragmentManager.findFragmentByTag("FILE_EXPLORER_FRAGMENT_TAG")
            as RemoteFolderPickerFragment

    private fun pickerViewModel(activity: TaskActivity): RemoteFolderPickerViewModel =
        ViewModelProvider(pickerFragment(activity))[RemoteFolderPickerViewModel::class.java]

    private fun pickerCompose(activity: TaskActivity): ComposeView =
        pickerContainer(activity).getChildAt(0) as ComposeView

    private fun awaitCondition(
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            flushComposeTasks(16)
            if (System.nanoTime() >= deadline) error("Timed out waiting for condition")
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun settlePicker(activity: TaskActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks(24)
        hostCompose(activity).flushCompose()
        val container = pickerContainer(activity)
        if (container.childCount > 0) {
            (container.getChildAt(0) as? ComposeView)?.flushCompose()
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun setSearchText(
        host: ComposeView,
        query: String,
    ) {
        val field = host.findTagged(R.id.search_field)
        assertNotNull("Search field should be exposed while search is visible", field)
        val setText = field!!.config[SemanticsActions.SetText].action
        assertNotNull("Search field should expose SetText", setText)
        assertTrue("Search field should accept typed text", setText!!.invoke(AnnotatedString(query)))
        flushComposeTasks(16)
        host.flushCompose()
    }

    private fun hostSearchText(host: ComposeView): String? =
        host
            .findTagged(R.id.search_field)
            ?.config
            ?.get(SemanticsProperties.EditableText)
            ?.text
            ?.toString()

    private fun openPickerSearch(
        activity: TaskActivity,
        host: ComposeView,
    ): RemoteFolderPickerViewModel {
        val searchAction = host.findTagged(R.id.action_search)!!
        assertTrue(searchAction.click())
        flushComposeTasks()
        settlePicker(activity)
        val viewModel = pickerViewModel(activity)
        assertTrue(viewModel.state.value.searchMode)
        assertNotNull(host.findTagged(R.id.search_bar))
        assertNotNull(host.findTagged(R.id.search_field))
        assertNotNull(host.findTagged(R.id.search_clear))
        assertNull(host.findTagged(R.id.action_search))
        return viewModel
    }

    private fun clickFilteredEmptyClearAction(
        activity: TaskActivity,
        pickerCompose: ComposeView,
        query: String,
    ) {
        assertNotNull(pickerCompose.findTagged(R.id.no_search_results_view, merged = false))
        val emptyNodes = pickerCompose.semanticsNodes(merged = true)
        assertTrue(emptyNodes.any { it.hasText("No results for “$query”") })
        assertTrue(
            emptyNodes.any { it.hasText(activity.getString(R.string.explorer_no_search_results_hint)) },
        )
        val clearAction =
            emptyNodes.firstOrNull {
                it.hasText(activity.getString(R.string.explorer_clear_search_action))
            }
        assertNotNull("Filtered empty state should offer Clear search", clearAction)
        assertTrue(clearAction!!.click())
    }

    private fun pressBackAndSettle(activity: TaskActivity) {
        activity.onBackPressedDispatcher.onBackPressed()
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks()
        settlePicker(activity)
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

        val pickerViewModel = openPickerSearch(activity, host)

        pressBackAndSettle(activity)
        assertNotNull(
            "Back should collapse active picker search before closing the picker",
            activity.supportFragmentManager.findFragmentByTag("FILE_EXPLORER_FRAGMENT_TAG"),
        )
        assertEquals(View.VISIBLE, pickerContainer.visibility)
        assertFalse(pickerViewModel.state.value.searchMode)
        assertNull(host.findTagged(R.id.search_field))
        assertNotNull(host.findTagged(R.id.action_search))

        pressBackAndSettle(activity)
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
    fun pickerSearchFieldFiltersShowsEmptyStateAndClearsThenExitsSearch() {
        listingJson = pickerListingJson
        val activity = launch()
        startRemotePicker(activity)
        val host = hostCompose(activity)
        val vm = pickerViewModel(activity)
        awaitCondition { vm.state.value.initialized && vm.state.value.items.size == 3 }
        settlePicker(activity)

        assertTrue(host.findTagged(R.id.action_search)!!.click())
        awaitCondition { host.findTagged(R.id.search_field) != null }
        settlePicker(activity)
        assertNotNull(host.findTagged(R.id.search_bar))
        assertNotNull(host.findTagged(R.id.search_field))
        assertNotNull(host.findTagged(R.id.search_clear))
        assertNull(host.findTagged(R.id.action_search))

        setSearchText(host, "photo")
        awaitCondition {
            vm.state.value.searchString == "photo" &&
                vm.state.value.items
                    .map { it.name } == listOf("photo.txt")
        }
        settlePicker(activity)
        assertEquals("photo", hostSearchText(host))
        val pickerCompose = pickerCompose(activity)

        setSearchText(host, "missing")
        awaitCondition {
            vm.state.value.searchString == "missing" &&
                vm.state.value.items
                    .isEmpty()
        }
        settlePicker(activity)
        assertEquals("missing", hostSearchText(host))
        clickFilteredEmptyClearAction(activity, pickerCompose, "missing")
        awaitCondition {
            vm.state.value.searchMode &&
                vm.state.value.searchString == "" &&
                vm.state.value.items.size == 3
        }
        settlePicker(activity)
        assertNotNull(
            "Clearing a non-empty query should keep picker search open",
            host.findTagged(R.id.search_field),
        )
        assertEquals("", hostSearchText(host))
        assertNotNull(host.findTagged(R.id.search_clear))

        assertTrue(host.findTagged(R.id.search_clear)!!.click())
        awaitCondition { !vm.state.value.searchMode }
        settlePicker(activity)
        assertNull(host.findTagged(R.id.search_field))
        assertNotNull(host.findTagged(R.id.action_search))
    }

    @Test
    fun pickerEmptyFolderClearSearchActionTogglesSearchOff() {
        listingJson = "[]"
        val activity = launch()
        startRemotePicker(activity)
        val host = hostCompose(activity)
        val vm = pickerViewModel(activity)
        awaitCondition { vm.state.value.initialized }
        settlePicker(activity)
        val pickerCompose = pickerCompose(activity)
        assertNotNull(pickerCompose.findTagged(R.id.empty_folder_view, merged = false))

        assertTrue(host.findTagged(R.id.action_search)!!.click())
        awaitCondition { vm.state.value.searchMode && host.findTagged(R.id.search_field) != null }
        settlePicker(activity)
        assertNotNull(pickerCompose.findTagged(R.id.no_search_results_view, merged = false))
        val nodes = pickerCompose.semanticsNodes(merged = true)
        assertTrue(nodes.any { it.hasText(activity.getString(R.string.no_search_results)) })
        val clearAction =
            nodes.firstOrNull {
                it.hasText(activity.getString(R.string.explorer_clear_search_action))
            }
        assertNotNull("Empty-query search state should offer Clear search", clearAction)
        assertTrue(clearAction!!.click())
        awaitCondition { !vm.state.value.searchMode }
        settlePicker(activity)
        assertNull(host.findTagged(R.id.search_field))
        assertNotNull(host.findTagged(R.id.action_search))
        assertNotNull(pickerCompose.findTagged(R.id.empty_folder_view, merged = false))
    }

    @Test
    fun pickerSearchVisibilityAndQueryAreRestoredAfterActivityRecreation() {
        listingJson = pickerListingJson
        val first = launch()
        startRemotePicker(first)
        val host = hostCompose(first)
        val vm = pickerViewModel(first)
        awaitCondition { vm.state.value.initialized && vm.state.value.items.size == 3 }
        settlePicker(first)

        assertTrue(host.findTagged(R.id.action_search)!!.click())
        awaitCondition { vm.state.value.searchMode && host.findTagged(R.id.search_field) != null }
        settlePicker(first)
        setSearchText(host, "photo")
        awaitCondition {
            vm.state.value.searchString == "photo" &&
                vm.state.value.items
                    .map { it.name } == listOf("photo.txt")
        }
        settlePicker(first)

        val savedController = controller!!
        savedController.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks(24)
        shadowOf(Looper.getMainLooper()).idle()

        val restored = savedController.get()
        val restoredHost = hostCompose(restored)
        val restoredVm = pickerViewModel(restored)
        awaitCondition {
            restoredVm.state.value.initialized &&
                restoredVm.state.value.searchMode &&
                restoredVm.state.value.searchString == "photo"
        }
        settlePicker(restored)
        assertEquals(View.VISIBLE, pickerContainer(restored).visibility)
        assertNotNull("Restored search should expose the search field", restoredHost.findTagged(R.id.search_field))
        assertEquals("photo", hostSearchText(restoredHost))
        assertNull(restoredHost.findTagged(R.id.action_search))
        assertEquals(
            listOf("photo.txt"),
            restoredVm.state.value.items
                .map { it.name },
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
