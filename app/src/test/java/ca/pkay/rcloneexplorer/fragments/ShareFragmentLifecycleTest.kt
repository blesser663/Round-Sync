package ca.pkay.rcloneexplorer.fragments

import android.os.Bundle
import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import ca.pkay.rcloneexplorer.Fragments.ShareFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.ui.ShareDestinationEvent
import ca.pkay.rcloneexplorer.ui.ShareDestinationViewModel
import de.felixnuesse.ui.BreadcrumbView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

class ShareHostActivity :
    FragmentActivity(),
    ShareFragment.OnShareDestinationSelected {
    val selections = mutableListOf<Pair<RemoteItem, String?>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
        val crumbs =
            BreadcrumbView(this).apply {
                id = R.id.breadcrumb_view
            }
        val container =
            FrameLayout(this).apply {
                id = R.id.flFragment
            }
        root.addView(crumbs)
        root.addView(
            container,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        setContentView(root)
    }

    override fun onShareDestinationSelected(
        remote: RemoteItem,
        path: String?,
    ) {
        selections += remote to path
    }
}

@RunWith(RobolectricTestRunner::class)
class ShareFragmentLifecycleTest {
    private val remote = RemoteItem("drive", "drive")
    private val commands: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
    private var listingCalls = AtomicInteger()
    private var listingWait: (() -> Unit)? = null
    private var listingCode = 0
    private var mkdirWait: (() -> Unit)? = null
    private var mkdirCode = 0
    private var throwingMkdir = false

    @Before
    fun setUp() {
        commands.clear()
        listingCalls = AtomicInteger()
        listingWait = null
        listingCode = 0
        mkdirWait = null
        mkdirCode = 0
        throwingMkdir = false
        @Suppress("UNCHECKED_CAST")
        val app = org.robolectric.RuntimeEnvironment.getApplication() as RoundSyncApplication
        val executor =
            ProcessExecutor { args, _ ->
                val list = args.toList()
                commands += list
                when {
                    list.any { it == "lsjson" } -> {
                        val call = listingCalls.incrementAndGet()
                        val target = list.last()
                        val body =
                            if (target.endsWith("folder")) {
                                """[{"Path":"inside.txt","Name":"inside.txt","Size":5,""" +
                                    """"ModTime":"2026-06-01T00:00:00Z","IsDir":false,""" +
                                    """"MimeType":"text/plain"}]"""
                            } else {
                                """[{"Path":"folder","Name":"folder","Size":0,""" +
                                    """"ModTime":"2026-06-01T00:00:00Z","IsDir":true,""" +
                                    """"MimeType":"inode/directory"},""" +
                                    """{"Path":"photo.txt","Name":"photo.txt","Size":10,""" +
                                    """"ModTime":"2026-06-01T00:00:00Z","IsDir":false,""" +
                                    """"MimeType":"text/plain"}]"""
                            }
                        val wait = listingWait?.takeIf { call == 1 }
                        TestProcess(
                            exitCode = listingCode,
                            outputText = body,
                            errorText = if (listingCode == 0) "" else "listing failed",
                            onWait = { wait?.invoke() },
                        )
                    }

                    list.any { it == "mkdir" } -> {
                        if (throwingMkdir) {
                            error("mkdir process failed to start")
                        }
                        val wait = mkdirWait
                        mkdirWait = null
                        TestProcess(exitCode = mkdirCode, onWait = { wait?.invoke() })
                    }

                    else -> {
                        TestProcess()
                    }
                }
            }
        installTestRclone(app, Rclone(app, executor))
    }

    private fun launchShare(
        savedState: Bundle? = null,
        tag: String = TAG,
    ): Pair<ActivityController<ShareHostActivity>, ShareFragment> {
        val controller =
            if (savedState == null) {
                Robolectric.buildActivity(ShareHostActivity::class.java).create()
            } else {
                Robolectric.buildActivity(ShareHostActivity::class.java).create(savedState)
            }
        val activity = controller.get()
        activity.title = HOST_TITLE
        if (savedState == null) {
            val fragment = ShareFragment.newInstance(remote)
            activity.supportFragmentManager
                .beginTransaction()
                .add(R.id.flFragment, fragment, tag)
                .commitNow()
            controller.start().resume()
            idleMain()
            return controller to fragment
        }
        controller.start().resume()
        idleMain()
        val restored = activity.supportFragmentManager.findFragmentByTag(tag) as ShareFragment
        return controller to restored
    }

    private fun viewModelOf(fragment: ShareFragment): ShareDestinationViewModel =
        ViewModelProvider(fragment)[ShareDestinationViewModel::class.java]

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

    private fun mkdirTargets(): List<String> = commands.filter { it.any { arg -> arg == "mkdir" } }.map { it.last() }

    @Test
    fun rotationDuringInFlightLoadReplaysListingAndCompletes() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        listingWait = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val (controller, fragment) = launchShare()
        var nextController: ActivityController<ShareHostActivity>? = null
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val vm = viewModelOf(fragment)
            assertTrue(vm.state.value.loading)
            assertFalse(vm.state.value.initialized)

            controller.recreate()
            idleMain()
            val restoredFragment =
                controller.get().supportFragmentManager.findFragmentByTag(TAG) as ShareFragment
            assertTrue(restoredFragment !== fragment)
            val restoredVm = viewModelOf(restoredFragment)
            awaitCondition {
                restoredVm.state.value.initialized && !restoredVm.state.value.loading
            }
            assertEquals("//drive", restoredVm.state.value.currentPath)
            assertEquals(
                setOf("folder", "photo.txt"),
                restoredVm.state.value.items
                    .map { it.name }
                    .toSet(),
            )
            assertTrue(listingCalls.get() >= 2)
            assertEquals(listOf("drive:", "drive:"), listingTargets().take(2))
        } finally {
            release.countDown()
            nextController?.pause()?.stop()?.destroy()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun rotationAfterLoadedDirectoryRestoresContentAndToolbarWithoutReloading() {
        val (controller, fragment) = launchShare()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val callsBeforeRotation = listingCalls.get()
            assertEquals(
                activity.getString(R.string.select_destination),
                activity.title.toString(),
            )

            controller.recreate()
            idleMain()
            val restoredActivity = controller.get()
            val restoredFragment =
                restoredActivity.supportFragmentManager.findFragmentByTag(TAG) as ShareFragment
            val restoredVm = viewModelOf(restoredFragment)
            awaitCondition { restoredVm.state.value.initialized }
            assertFalse(restoredVm.state.value.loading)
            assertEquals(
                setOf("folder", "photo.txt"),
                restoredVm.state.value.items
                    .map { it.name }
                    .toSet(),
            )
            assertEquals(callsBeforeRotation, listingCalls.get())
            assertEquals(
                restoredActivity.getString(R.string.select_destination),
                restoredActivity.title.toString(),
            )
        } finally {
            controller.pause().stop().destroy()
        }
        assertEquals(HOST_TITLE, controller.get().title.toString())
    }

    @Test
    fun folderNavigationBackBreadcrumbAndConfirmDeliverDestinationResult() {
        val (controller, fragment) = launchShare()
        try {
            val activity = controller.get()
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val folder =
                vm.state.value.items
                    .single { it.name == "folder" }

            vm.onEvent(ShareDestinationEvent.DirectoryClicked(folder.path))
            awaitCondition {
                vm.state.value.currentPath == "folder" &&
                    vm.state.value.initialized &&
                    !vm.state.value.loading
            }
            assertEquals(
                listOf("inside.txt"),
                vm.state.value.items
                    .map { it.name },
            )
            assertEquals(listOf("//drive"), vm.state.value.pathStack)
            assertEquals(
                listOf("drive", "folder"),
                vm.state.value.breadcrumbs
                    .map { it.title },
            )
            assertEquals(
                listOf("//drive", "folder"),
                vm.state.value.breadcrumbs
                    .map { it.path },
            )

            assertTrue(fragment.onBackButtonPressed())
            awaitCondition {
                vm.state.value.currentPath == "//drive" && !vm.state.value.loading
            }
            assertEquals(emptyList<String>(), vm.state.value.pathStack)
            assertEquals(
                listOf("drive"),
                vm.state.value.breadcrumbs
                    .map { it.title },
            )

            vm.onEvent(ShareDestinationEvent.DirectoryClicked(folder.path))
            awaitCondition {
                vm.state.value.currentPath == "folder" && !vm.state.value.loading
            }
            vm.onEvent(ShareDestinationEvent.Confirm)
            idleMain()
            assertEquals(1, activity.selections.size)
            assertEquals(remote, activity.selections.single().first)
            assertEquals("folder", activity.selections.single().second)

            vm.onEvent(ShareDestinationEvent.Cancel)
            idleMain()
            assertTrue(activity.isFinishing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun failedFolderCreationClearsProgressAndReloadsDirectory() {
        mkdirCode = 1
        val (controller, fragment) = launchShare()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val callsBefore = listingCalls.get()

            fragment.onPositive(null, "new")

            assertTrue(vm.state.value.loading)
            awaitCondition {
                mkdirTargets().isNotEmpty() &&
                    !vm.state.value.loading &&
                    vm.state.value.initialized &&
                    listingCalls.get() > callsBefore
            }
            assertEquals(listOf("drive:new"), mkdirTargets())
            assertEquals("//drive", vm.state.value.currentPath)
            assertEquals(
                setOf("folder", "photo.txt"),
                vm.state.value.items
                    .map { it.name }
                    .toSet(),
            )
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun folderCreationProcessExceptionClearsProgressAndReloadsDirectory() {
        throwingMkdir = true
        val (controller, fragment) = launchShare()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val callsBefore = listingCalls.get()

            fragment.onPositive(null, "new")
            awaitCondition {
                mkdirTargets().isNotEmpty() &&
                    !vm.state.value.loading &&
                    vm.state.value.initialized &&
                    listingCalls.get() > callsBefore
            }
            assertEquals(listOf("drive:new"), mkdirTargets())
            assertEquals("//drive", vm.state.value.currentPath)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun rotationDuringInFlightFolderCreationReplaysAndFinishesCreation() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        mkdirWait = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val (controller, fragment) = launchShare()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val callsBefore = listingCalls.get()

            fragment.onPositive(null, "new")
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertTrue(vm.state.value.loading)

            controller.recreate()
            idleMain()
            val restoredFragment =
                controller.get().supportFragmentManager.findFragmentByTag(TAG) as ShareFragment
            assertTrue(restoredFragment !== fragment)
            val restoredVm = viewModelOf(restoredFragment)
            awaitCondition {
                mkdirTargets().size >= 2 &&
                    !restoredVm.state.value.loading &&
                    restoredVm.state.value.initialized &&
                    listingCalls.get() > callsBefore
            }
            assertEquals(listOf("drive:new", "drive:new"), mkdirTargets().take(2))
            assertEquals("//drive", restoredVm.state.value.currentPath)
            assertEquals(
                setOf("folder", "photo.txt"),
                restoredVm.state.value.items
                    .map { it.name }
                    .toSet(),
            )
        } finally {
            release.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun failedDirectoryListingFinishesLoadingWithEmptyContent() {
        listingCode = 1
        val (controller, fragment) = launchShare()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            assertEquals("//drive", vm.state.value.currentPath)
            assertTrue(
                vm.state.value.items
                    .isEmpty(),
            )
            assertNotNull(controller.get().supportFragmentManager.findFragmentByTag(TAG))
            assertNotNull(controller.get().findViewById<BreadcrumbView>(R.id.breadcrumb_view))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private companion object {
        const val TAG = "share"
        const val HOST_TITLE = "Sharing"
    }
}
