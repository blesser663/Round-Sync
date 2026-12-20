package ca.pkay.rcloneexplorer.fragments

import android.os.Bundle
import android.os.Looper
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Fragments.RemoteFolderPickerFragment
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteFolderPickerViewModel
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerHostState
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerStateBundle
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
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class RemoteFolderPickerFragmentLifecycleTest {
    private val remote = RemoteItem("drive", "drive")
    private val commands: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
    private var listingCalls = AtomicInteger()
    private var mkdirResult: (List<String>) -> ProcessExecutor.Output = { _ ->
        ProcessExecutor.Output(0, "", "")
    }
    private var throwingMkdir = false
    private var mkdirWait: (() -> Unit)? = null
    private var lastMkdirProcess: TestProcess? = null
    private var rcloneInstallation: TestRcloneInstallation? = null

    @Before
    fun setUp() {
        commands.clear()
        listingCalls = AtomicInteger()
        throwingMkdir = false
        mkdirWait = null
        lastMkdirProcess = null
        mkdirResult = { _ -> ProcessExecutor.Output(0, "", "") }
        @Suppress("UNCHECKED_CAST")
        val app = org.robolectric.RuntimeEnvironment.getApplication() as RoundSyncApplication
        rcloneInstallation = installTestRclone(app, Rclone(app, createProcessExecutor()))
    }

    private fun createProcessExecutor(): ProcessExecutor =
        ProcessExecutor { args, _ ->
            val list = args.toList()
            commands += list
            when {
                list.any { it == "lsjson" } -> {
                    val call = listingCalls.incrementAndGet()
                    val target = list.last()
                    val body =
                        when {
                            target.endsWith("folder") -> {
                                """[{"Path":"photo.txt","Name":"photo.txt","Size":10,""" +
                                    """"ModTime":"2026-06-01T00:00:00Z","IsDir":false,""" +
                                    """"MimeType":"text/plain"}]"""
                            }

                            else -> {
                                """[{"Path":"folder","Name":"folder","Size":0,""" +
                                    """"ModTime":"2026-06-01T00:00:00Z","IsDir":true,""" +
                                    """"MimeType":"inode/directory"},""" +
                                    """{"Path":"photo.txt","Name":"photo.txt","Size":10,""" +
                                    """"ModTime":"2026-06-01T00:00:00Z","IsDir":false,""" +
                                    """"MimeType":"text/plain"}]"""
                            }
                        }
                    TestProcess(exitCode = 0, outputText = body, errorText = "listing-$call")
                }

                list.any { it == "mkdir" } -> {
                    if (throwingMkdir) {
                        error("mkdir process failed to start")
                    }
                    val output = mkdirResult(list)
                    val wait = mkdirWait
                    mkdirWait = null
                    val process =
                        TestProcess(
                            exitCode = output.code,
                            outputText = output.text,
                            errorText = output.diagnostic,
                            onWait = { wait?.invoke() },
                        )
                    lastMkdirProcess = process
                    process
                }

                else -> {
                    TestProcess()
                }
            }
        }

    @After
    fun tearDown() {
        rcloneInstallation?.close()
        rcloneInstallation = null
    }

    private fun launchPicker(
        initialPath: String,
        savedState: Bundle? = null,
        tag: String = TAG,
        remoteItem: RemoteItem = remote,
        startAtRoot: Boolean? = null,
    ): Pair<ActivityController<FragmentActivity>, RemoteFolderPickerFragment> {
        val controller =
            if (savedState == null) {
                Robolectric.buildActivity(FragmentActivity::class.java).create()
            } else {
                Robolectric.buildActivity(FragmentActivity::class.java).create(savedState)
            }
        val activity = controller.get()
        activity.title = HOST_TITLE
        if (savedState == null) {
            val fragment = RemoteFolderPickerFragment.newInstance(remoteItem, initialPath, startAtRoot)
            activity.supportFragmentManager
                .beginTransaction()
                .add(android.R.id.content, fragment, tag)
                .commitNow()
            controller.start().resume()
            shadowOf(Looper.getMainLooper()).idle()
            return controller to fragment
        }
        controller.start().resume()
        shadowOf(Looper.getMainLooper()).idle()
        val restored = activity.supportFragmentManager.findFragmentByTag(tag) as RemoteFolderPickerFragment
        return controller to restored
    }

    private fun viewModelOf(fragment: RemoteFolderPickerFragment): RemoteFolderPickerViewModel =
        ViewModelProvider(fragment)[RemoteFolderPickerViewModel::class.java]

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
            if (System.nanoTime() >= deadline) {
                error("Timed out waiting for condition")
            }
            Thread.sleep(5)
        }
        idleMain()
    }

    private fun listingTargets(): List<String> = commands.filter { it.any { arg -> arg == "lsjson" } }.map { it.last() }

    private fun mkdirTargets(): List<String> = commands.filter { it.any { arg -> arg == "mkdir" } }.map { it.last() }

    private fun item(
        list: List<FileItem>,
        name: String,
    ): FileItem = list.single { it.name == name }

    @Test
    fun processDeathRestoresNormalizedInitialPathFromArguments() {
        val (controller, fragment) = launchPicker("/drive//folder/")
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized }
            assertEquals("//drive/folder", vm.state.value.currentPath)
            assertEquals(listOf("drive:folder"), listingTargets())

            val saved = Bundle()
            fragment.onSaveInstanceState(saved)
            val restored = RemoteFolderPickerStateBundle.read(saved)
            assertEquals("//drive/folder", restored?.path)
            assertNotNull(restored?.items)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun rotationRestoresSearchSelectionAndContentWithoutReloadingListing() {
        val (controller, fragment) = launchPicker("/drive")
        var nextController: ActivityController<FragmentActivity>? = null
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized }
            val rootItems = vm.state.value.items
            val photo = item(rootItems, "photo.txt")
            vm.toggleSearch()
            vm.searchDirContent("photo")
            awaitCondition { vm.state.value.items == listOf(photo) }
            vm.onItemLongClicked(photo)
            awaitCondition { vm.state.value.selectedItems == listOf(photo) }
            val callsBeforeRotation = listingCalls.get()

            val state = Bundle()
            controller.saveInstanceState(state)
            controller.pause().stop().destroy()

            nextController =
                Robolectric.buildActivity(FragmentActivity::class.java).create(state)
            nextController.start().resume()
            idleMain()
            val restoredFragment =
                nextController
                    .get()
                    .supportFragmentManager
                    .findFragmentByTag(TAG) as RemoteFolderPickerFragment
            val restoredVm = viewModelOf(restoredFragment)
            val direct = Bundle()
            restoredFragment.onSaveInstanceState(direct)
            assertNotNull(RemoteFolderPickerStateBundle.read(direct))
            awaitCondition {
                restoredVm.state.value.initialized && restoredVm.state.value.searchMode
            }
            val restored = restoredVm.state.value
            assertEquals("//drive", restored.currentPath)
            assertEquals(listOf("photo.txt"), restored.items.map { it.name })
            assertEquals("photo", restored.searchString)
            assertEquals(listOf(photo), restored.selectedItems)
            assertEquals(callsBeforeRotation, listingCalls.get())

            val restoredHostStates = mutableListOf<RemoteFolderPickerHostState>()
            restoredFragment.setHostStateListener { restoredHostStates += it }
            assertEquals(
                listOf(RemoteFolderPickerHostState(searchMode = true, searchQuery = "photo")),
                restoredHostStates,
            )
        } finally {
            nextController?.pause()?.stop()?.destroy()
            if (nextController == null) controller.destroy()
        }
    }

    @Test
    fun directoryClickLoadsNestedListingWhileFileClickDoesNothing() {
        val (controller, fragment) = launchPicker("/drive")
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized }
            val items = vm.state.value.items
            val photo = item(items, "photo.txt")
            val folder = item(items, "folder")

            vm.onItemClicked(photo, items.indexOf(photo))
            assertEquals("//drive", vm.state.value.currentPath)
            assertFalse(vm.state.value.loading)

            vm.onItemClicked(folder, items.indexOf(folder))
            assertEquals("//drive/folder", vm.state.value.currentPath)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            assertEquals("//drive/folder", vm.state.value.currentPath)
            assertEquals(
                listOf("photo.txt"),
                vm.state.value.items
                    .map { it.name },
            )
            assertEquals(listOf("drive:", "drive:folder"), listingTargets())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun confirmDeliversRootAndNestedResultThroughCallerContractAndRestoresTitle() {
        for ((initialPath, expectedResult) in listOf("/drive" to "/drive", "/drive/folder" to "/folder")) {
            val (controller, fragment) = launchPicker(initialPath)
            try {
                val activity = controller.get()
                var delivered: String? = null
                var deliveredRemote: String? = null
                activity.supportFragmentManager.setFragmentResultListener(
                    RemoteFolderPickerFragment.REQUEST_KEY,
                    activity,
                ) { _, bundle ->
                    delivered = bundle.getString(RemoteFolderPickerFragment.RESULT_PATH)
                    deliveredRemote = bundle.getString("remote_folder_picker_remote")
                }
                val vm = viewModelOf(fragment)
                awaitCondition { vm.state.value.initialized }
                assertEquals(PICKER_TITLE, activity.title.toString())

                vm.confirm()
                awaitCondition {
                    delivered != null &&
                        activity.supportFragmentManager.findFragmentByTag(TAG) == null
                }
                assertEquals(expectedResult, delivered)
                assertEquals("drive", deliveredRemote)
                assertEquals(HOST_TITLE, activity.title.toString())
                assertNull(activity.supportFragmentManager.findFragmentByTag(TAG))
            } finally {
                controller.pause().stop().destroy()
            }
        }
    }

    @Test
    fun homeMenuItemRestoresHostTitleAndRemovesPicker() {
        val (controller, fragment) = launchPicker("/drive")
        try {
            val activity = controller.get()
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized }
            assertEquals(PICKER_TITLE, activity.title.toString())

            val handled =
                fragment.onOptionsItemSelected(org.robolectric.fakes.RoboMenuItem(android.R.id.home))
            assertTrue(handled)
            idleMain()
            assertNull(activity.supportFragmentManager.findFragmentByTag(TAG))
            assertEquals(HOST_TITLE, activity.title.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun failedFolderCreationClearsProgressAndReloadsCurrentDirectory() {
        mkdirResult = { ProcessExecutor.Output(1, "", "mkdir failed") }
        val (controller, fragment) = launchPicker("/drive/folder")
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized }
            val callsBefore = listingCalls.get()

            fragment.onPositive(null, "new")
            assertEquals(true, vm.state.value.creatingFolder)
            awaitCondition {
                mkdirTargets().isNotEmpty() &&
                    !vm.state.value.creatingFolder &&
                    !vm.state.value.loading &&
                    listingCalls.get() > callsBefore
            }
            assertEquals(listOf("drive:folder/new"), mkdirTargets())
            assertEquals("//drive/folder", vm.state.value.currentPath)
            assertTrue(vm.state.value.initialized)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun folderCreationProcessExceptionClearsProgressAndReloads() {
        throwingMkdir = true
        val (controller, fragment) = launchPicker("/drive")
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized }
            val callsBefore = listingCalls.get()

            fragment.onPositive(null, "new")
            awaitCondition {
                mkdirTargets().isNotEmpty() ||
                    (!vm.state.value.creatingFolder && listingCalls.get() > callsBefore)
            }
            awaitCondition {
                !vm.state.value.creatingFolder && !vm.state.value.loading && listingCalls.get() > callsBefore
            }
            assertEquals(listOf("drive:new"), mkdirTargets())
            assertEquals("//drive", vm.state.value.currentPath)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun configurationChangeCancelsInFlightFolderCreationAndReloadsOnNewView() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        mkdirWait = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val (controller, fragment) = launchPicker("/drive")
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized }
            val callsBefore = listingCalls.get()

            fragment.onPositive(null, "new")
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val process = checkNotNull(lastMkdirProcess)

            controller.recreate()
            idleMain()
            val restoredFragment =
                controller
                    .get()
                    .supportFragmentManager
                    .findFragmentByTag(TAG) as RemoteFolderPickerFragment
            assertTrue(restoredFragment !== fragment)
            val restoredVm = viewModelOf(restoredFragment)
            awaitCondition {
                process.destroyCount.get() > 0 &&
                    !restoredVm.state.value.creatingFolder &&
                    !restoredVm.state.value.loading &&
                    listingCalls.get() > callsBefore
            }
            assertTrue(process.destroyCount.get() > 0)
            assertEquals(listOf("drive:new"), mkdirTargets())
            assertFalse(restoredVm.state.value.creatingFolder)
            assertEquals("//drive", restoredVm.state.value.currentPath)
        } finally {
            release.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun sftpRootModeFolderCreationUsesAbsoluteRootTarget() {
        val app = org.robolectric.RuntimeEnvironment.getApplication() as RoundSyncApplication
        PreferenceManager
            .getDefaultSharedPreferences(app)
            .edit()
            .putBoolean(app.getString(ca.pkay.rcloneexplorer.R.string.pref_key_go_to_default_set), true)
            .putBoolean(app.getString(ca.pkay.rcloneexplorer.R.string.pref_key_start_at_root), true)
            .commit()
        val (controller, fragment) = launchPicker("/drive", remoteItem = RemoteItem("drive", "sftp"))
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized }
            assertTrue(vm.state.value.startAtRoot)
            val callsBefore = listingCalls.get()

            fragment.onPositive(null, "new")
            awaitCondition {
                mkdirTargets().isNotEmpty() &&
                    !vm.state.value.creatingFolder &&
                    !vm.state.value.loading &&
                    listingCalls.get() > callsBefore
            }
            assertEquals(listOf("drive:/new"), mkdirTargets())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun explicitRootModeListsAndDeliversRootModeForHomeRootAndNestedSelections() {
        val sftp = RemoteItem("drive", "sftp")
        val cases =
            listOf(
                listOf("/", true, "drive:/", "/"),
                listOf("/drive", false, "drive:", "/drive"),
                listOf("/photos", false, "drive:photos", "/photos"),
                listOf("/photos", true, "drive:/photos", "/photos"),
                listOf("//drive/drive", false, "drive:drive", "//drive/drive"),
                listOf("//drive/drive", true, "drive:/drive", "//drive/drive"),
                listOf("/photo ", true, "drive:/photo ", "/photo "),
            )
        for (case in cases) {
            val initialPath = case[0] as String
            val rootMode = case[1] as Boolean
            val expectedListing = case[2] as String
            val expectedResult = case[3] as String
            commands.clear()
            val (controller, fragment) =
                launchPicker(
                    initialPath,
                    remoteItem = sftp,
                    startAtRoot = rootMode,
                )
            try {
                val activity = controller.get()
                var deliveredPath: String? = null
                var deliveredRootMode: Boolean? = null
                activity.supportFragmentManager.setFragmentResultListener(
                    RemoteFolderPickerFragment.REQUEST_KEY,
                    activity,
                ) { _, bundle ->
                    deliveredPath = bundle.getString(RemoteFolderPickerFragment.RESULT_PATH)
                    deliveredRootMode = bundle.getBoolean(RemoteFolderPickerFragment.RESULT_ROOT_MODE)
                }
                val vm = viewModelOf(fragment)
                awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
                assertEquals("$initialPath rootMode=$rootMode", rootMode, vm.state.value.startAtRoot)
                assertEquals("$initialPath rootMode=$rootMode", listOf(expectedListing), listingTargets())

                vm.confirm()
                awaitCondition { deliveredPath != null }
                assertEquals(expectedResult, deliveredPath)
                assertEquals(rootMode, deliveredRootMode)
            } finally {
                controller.pause().stop().destroy()
            }
        }
    }

    @Test
    fun rotationPreservesExplicitSftpRootModeAndDeliversItAfterConfirm() {
        val sftp = RemoteItem("drive", "sftp")
        val (controller, fragment) = launchPicker("/", remoteItem = sftp, startAtRoot = true)
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            assertTrue(vm.state.value.startAtRoot)
            assertEquals(listOf("drive:/"), listingTargets())

            controller.recreate()
            idleMain()
            val restoredActivity = controller.get()
            val restoredFragment =
                restoredActivity.supportFragmentManager.findFragmentByTag(TAG) as RemoteFolderPickerFragment
            assertTrue(restoredFragment !== fragment)
            var deliveredPath: String? = null
            var deliveredRootMode: Boolean? = null
            restoredActivity.supportFragmentManager.setFragmentResultListener(
                RemoteFolderPickerFragment.REQUEST_KEY,
                restoredActivity,
            ) { _, bundle ->
                deliveredPath = bundle.getString(RemoteFolderPickerFragment.RESULT_PATH)
                deliveredRootMode = bundle.getBoolean(RemoteFolderPickerFragment.RESULT_ROOT_MODE)
            }
            val restoredVm = viewModelOf(restoredFragment)
            awaitCondition { restoredVm.state.value.initialized && !restoredVm.state.value.loading }
            assertTrue(restoredVm.state.value.startAtRoot)
            assertEquals("//drive", restoredVm.state.value.currentPath)
            assertEquals(listOf("drive:/"), listingTargets())

            restoredVm.confirm()
            awaitCondition { deliveredPath != null }
            assertEquals("/", deliveredPath)
            assertEquals(true, deliveredRootMode)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun persistedStartAtRootPreferenceDoesNotApplyToNonSftpPicker() {
        val app = org.robolectric.RuntimeEnvironment.getApplication() as RoundSyncApplication
        PreferenceManager
            .getDefaultSharedPreferences(app)
            .edit()
            .putBoolean(app.getString(ca.pkay.rcloneexplorer.R.string.pref_key_go_to_default_set), true)
            .putBoolean(app.getString(ca.pkay.rcloneexplorer.R.string.pref_key_start_at_root), true)
            .commit()
        val (controller, fragment) = launchPicker("/drive")
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized }
            assertFalse(vm.state.value.startAtRoot)
            assertEquals(listOf("drive:"), listingTargets())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun searchHostStateFollowsTypingClearAndBackCollapse() {
        val (controller, fragment) = launchPicker("/drive")
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized }
            val hostStates = mutableListOf<RemoteFolderPickerHostState>()
            fragment.setHostStateListener { hostStates += it }
            assertEquals(listOf(RemoteFolderPickerHostState()), hostStates)

            assertTrue(fragment.handleHostAction(R.id.action_search))
            assertTrue(vm.state.value.searchMode)
            assertEquals(
                RemoteFolderPickerHostState(searchMode = true, searchQuery = ""),
                hostStates.last(),
            )

            fragment.onSearchQueryChanged("photo")
            awaitCondition {
                vm.state.value.items
                    .map { it.name } == listOf("photo.txt")
            }
            assertEquals(
                RemoteFolderPickerHostState(searchMode = true, searchQuery = "photo"),
                hostStates.last(),
            )

            fragment.onSearchClearClicked()
            awaitCondition { vm.state.value.searchString == "" }
            assertTrue("Non-empty query clear should keep search open", vm.state.value.searchMode)
            assertEquals(
                RemoteFolderPickerHostState(searchMode = true, searchQuery = ""),
                hostStates.last(),
            )

            fragment.onSearchClearClicked()
            assertFalse("Empty query clear should collapse search", vm.state.value.searchMode)
            assertNull(vm.state.value.searchString)
            assertEquals(RemoteFolderPickerHostState(), hostStates.last())

            assertTrue(fragment.handleHostAction(R.id.action_search))
            assertTrue(vm.state.value.searchMode)
            assertTrue(fragment.handlePickerBackPressed())
            assertFalse(vm.state.value.searchMode)
            assertNull(vm.state.value.searchString)
            assertEquals(RemoteFolderPickerHostState(), hostStates.last())
            assertFalse(
                "Back without active search should let host close the picker",
                fragment.handlePickerBackPressed(),
            )
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private companion object {
        const val TAG = "picker"
        const val HOST_TITLE = "Task editor"
        const val PICKER_TITLE = "Folder picker"
    }
}
