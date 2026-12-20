@file:Suppress("LargeClass", "LongMethod", "SwallowedException")

package ca.pkay.rcloneexplorer.fragments

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.ViewModelProvider
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.FilePicker
import ca.pkay.rcloneexplorer.Fragments.FileExplorerFragment
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.shell.ExplorerNavigationIcon
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.resourceTag
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.testTag
import ca.pkay.rcloneexplorer.shell.textValues
import ca.pkay.rcloneexplorer.ui.EXPLORER_FILE_MENU_PANEL_TAG
import ca.pkay.rcloneexplorer.ui.ExplorerEvent
import ca.pkay.rcloneexplorer.ui.ExplorerSavedState
import ca.pkay.rcloneexplorer.ui.ExplorerViewModel
import ca.pkay.rcloneexplorer.ui.explorerFileMenuOptions
import ca.pkay.rcloneexplorer.workmanager.EphemeralWorker
import ca.pkay.rcloneexplorer.workmanager.SyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
import org.robolectric.fakes.RoboMenuItem
import org.robolectric.shadows.ShadowDialog
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class FileExplorerFragmentLifecycleTest {
    private val remote = RemoteItem("drive", "drive")
    private val commands: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
    private val createdDirs: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private var listingCalls = AtomicInteger()
    private var extraListingCount = 0
    private var listingWait: ((call: Int, target: String) -> Unit)? = null
    private var mkdirWait: (() -> Unit)? = null
    private var mkdirCode = 0
    private var lastListingProcess: TestProcess? = null
    private var rcloneInstallation: TestRcloneInstallation? = null
    private var linkWait: (() -> Unit)? = null
    private var linkOutput = "https://example.test/public-link"
    private var linkCode = 0
    private var cleanupWait: (() -> Unit)? = null
    private var cleanupCode = 0
    private var listingOverride: ((String) -> String?)? = null

    private val application: RoundSyncApplication
        get() = org.robolectric.RuntimeEnvironment.getApplication() as RoundSyncApplication

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        commands.clear()
        createdDirs.clear()
        listingCalls = AtomicInteger()
        extraListingCount = 0
        listingWait = null
        mkdirWait = null
        mkdirCode = 0
        lastListingProcess = null
        linkWait = null
        linkOutput = "https://example.test/public-link"
        linkCode = 0
        cleanupWait = null
        cleanupCode = 0
        listingOverride = null
        ShadowDialog.reset()
        initializeWorkManager()
        PreferenceManager
            .getDefaultSharedPreferences(application)
            .edit()
            .clear()
            .commit()
        rcloneInstallation = installTestRclone(application, Rclone(application, createProcessExecutor()))
    }

    @After
    fun tearDown() {
        rcloneInstallation?.close()
        rcloneInstallation = null
    }

    private fun createProcessExecutor(): ProcessExecutor =
        ProcessExecutor { args, _ ->
            val list = args.toList()
            commands += list
            when {
                list.any { it == "lsjson" } -> {
                    val call = listingCalls.incrementAndGet()
                    val target = list.last()
                    val wait = listingWait
                    val body = listingOverride?.invoke(target) ?: listingBody(target)
                    val process =
                        TestProcess(
                            exitCode = 0,
                            outputText = body,
                            errorText = "listing-$call",
                            onWait = { wait?.invoke(call, target) },
                        )
                    lastListingProcess = process
                    process
                }

                list.any { it == "mkdir" } -> {
                    val wait = mkdirWait
                    mkdirWait = null
                    TestProcess(
                        exitCode = mkdirCode,
                        onWait = {
                            createdDirs += list.last()
                            wait?.invoke()
                        },
                    )
                }

                list.any { it == "link" } -> {
                    val wait = linkWait
                    linkWait = null
                    TestProcess(
                        exitCode = linkCode,
                        outputText = if (linkCode == 0) linkOutput else "",
                        errorText = if (linkCode == 0) "" else "link failed",
                        onWait = { wait?.invoke() },
                    )
                }

                list.any { it == "cleanup" } -> {
                    val wait = cleanupWait
                    cleanupWait = null
                    TestProcess(
                        exitCode = cleanupCode,
                        onWait = { wait?.invoke() },
                    )
                }

                else -> {
                    TestProcess()
                }
            }
        }

    private class InertWorker(
        context: Context,
        params: WorkerParameters,
    ) : Worker(context, params) {
        override fun doWork(): Result = Result.success()
    }

    private fun initializeWorkManager() {
        try {
            WorkManager.initialize(
                application,
                Configuration
                    .Builder()
                    .setExecutor { it.run() }
                    .setWorkerFactory(
                        object : WorkerFactory() {
                            override fun createWorker(
                                appContext: Context,
                                workerClassName: String,
                                workerParameters: WorkerParameters,
                            ): ListenableWorker = InertWorker(appContext, workerParameters)
                        },
                    ).build(),
            )
        } catch (e: IllegalStateException) {
            // WorkManager is a process singleton and may already be initialized in this sandbox.
        }
    }

    private fun workInfosByTag(tag: String): List<androidx.work.WorkInfo> =
        WorkManager
            .getInstance(application)
            .getWorkInfosByTag(tag)
            .get(5, TimeUnit.SECONDS)

    private fun ephemeralWorkCount(): Int = workInfosByTag(EphemeralWorker::class.java.name).size

    private fun syncWorkCount(): Int = workInfosByTag(SyncWorker::class.java.name).size

    private fun workIds(tag: String): Set<java.util.UUID> = workInfosByTag(tag).map { it.id }.toSet()

    private fun newWorkInput(
        tag: String,
        before: Set<java.util.UUID>,
    ): Data {
        val info = workInfosByTag(tag).single { it.id !in before }
        return workSpecInput(info)
    }

    private fun workSpecInput(info: androidx.work.WorkInfo): Data =
        runBlocking(Dispatchers.IO) {
            val workManager = WorkManager.getInstance(application)
            val database = workManager.javaClass.getMethod("getWorkDatabase").invoke(workManager)
            val dao = database.javaClass.getMethod("workSpecDao").invoke(database)
            val spec =
                dao.javaClass
                    .getMethod("getWorkSpec", String::class.java)
                    .invoke(dao, info.id.toString())
            spec.javaClass.getField("input").get(spec) as Data
        }

    private fun largeName(index: Int): String = "large_%04d_%s.txt".format(index, "x".repeat(80))

    private fun listingBody(target: String): String {
        if (target.endsWith("folder")) {
            return """[{"Path":"inside.txt","Name":"inside.txt","Size":5,""" +
                """"ModTime":"2026-06-01T00:00:00Z","IsDir":false,""" +
                """"MimeType":"text/plain"}]"""
        }
        val entries =
            mutableListOf(
                """{"Path":"folder","Name":"folder","Size":0,""" +
                    """"ModTime":"2026-06-01T00:00:00Z","IsDir":true,""" +
                    """"MimeType":"inode/directory"}""",
                """{"Path":"photo.txt","Name":"photo.txt","Size":10,""" +
                    """"ModTime":"2026-06-01T00:00:00Z","IsDir":false,""" +
                    """"MimeType":"text/plain"}""",
            )
        if (createdDirs.contains("drive:new")) {
            entries.add(
                """{"Path":"new","Name":"new","Size":0,""" +
                    """"ModTime":"2026-06-01T00:00:00Z","IsDir":true,""" +
                    """"MimeType":"inode/directory"}""",
            )
        }
        for (index in 0 until extraListingCount) {
            val name = largeName(index)
            entries.add(
                """{"Path":"$name","Name":"$name","Size":1,""" +
                    """"ModTime":"2026-06-01T00:00:00Z","IsDir":false,""" +
                    """"MimeType":"text/plain"}""",
            )
        }
        return entries.joinToString(prefix = "[", postfix = "]", separator = ",")
    }

    private fun launchExplorer(
        launchRemote: RemoteItem = remote,
        savedState: Bundle? = null,
        visible: Boolean = true,
    ): Pair<ActivityController<FileExplorerHostActivity>, FileExplorerFragment> {
        val controller =
            if (savedState == null) {
                Robolectric.buildActivity(FileExplorerHostActivity::class.java).create()
            } else {
                Robolectric.buildActivity(FileExplorerHostActivity::class.java).create(savedState)
            }
        val activity = controller.get()
        if (savedState == null) {
            activity.title = HOST_TITLE
            val fragment = FileExplorerFragment.newInstance(launchRemote)
            activity.supportFragmentManager
                .beginTransaction()
                .add(R.id.flFragment, fragment, TAG)
                .commitNow()
            if (visible) controller.start().resume().visible() else controller.start().resume()
            idleMain()
            return controller to fragment
        }
        if (visible) controller.start().resume().visible() else controller.start().resume()
        idleMain()
        val restored = activity.supportFragmentManager.findFragmentByTag(TAG) as FileExplorerFragment
        return controller to restored
    }

    private fun viewModelOf(fragment: FileExplorerFragment): ExplorerViewModel =
        ViewModelProvider(fragment)[ExplorerViewModel::class.java]

    private fun composeViewOf(activity: FileExplorerHostActivity): androidx.compose.ui.platform.ComposeView =
        activity.findViewById(R.id.file_explorer_compose)

    private fun topBarComposeViewOf(activity: FileExplorerHostActivity): androidx.compose.ui.platform.ComposeView =
        activity.findViewById(R.id.shell_top_bar)

    private fun composeRowNames(activity: FileExplorerHostActivity): List<String> {
        val composeView = composeViewOf(activity)
        val fileTag = composeView.resourceTag(R.id.file_name)
        return composeView
            .semanticsNodes(merged = true)
            .filter {
                it.testTag() == fileTag &&
                    it.boundsInRoot.width > 0f &&
                    it.boundsInRoot.height > 0f
            }.mapNotNull { it.textValues().firstOrNull() }
    }

    private fun hasComposeTag(
        activity: FileExplorerHostActivity,
        id: Int,
    ): Boolean {
        val composeView = composeViewOf(activity)
        val tag = composeView.resourceTag(id)
        return composeView
            .semanticsNodes(merged = true)
            .any {
                it.testTag() == tag &&
                    it.boundsInRoot.width > 0f &&
                    it.boundsInRoot.height > 0f
            }
    }

    private fun hasTopBarTag(
        activity: FileExplorerHostActivity,
        id: Int,
    ): Boolean {
        val composeView = topBarComposeViewOf(activity)
        val tag = composeView.resourceTag(id)
        return composeView
            .semanticsNodes(merged = true)
            .any {
                it.testTag() == tag &&
                    it.boundsInRoot.width > 0f &&
                    it.boundsInRoot.height > 0f
            }
    }

    private fun topBarComposeNode(
        activity: FileExplorerHostActivity,
        id: Int,
    ): SemanticsNode {
        val composeView = topBarComposeViewOf(activity)
        val tag = composeView.resourceTag(id)
        return checkNotNull(
            composeView
                .semanticsNodes(merged = true)
                .firstOrNull {
                    it.testTag() == tag &&
                        it.boundsInRoot.width > 0f &&
                        it.boundsInRoot.height > 0f
                },
        ) { "Compose top bar node $tag not visible" }
    }

    private fun clickTopBarTag(
        activity: FileExplorerHostActivity,
        id: Int,
    ) {
        topBarComposeNode(activity, id).click()
        pumpCompose(activity)
    }

    private fun topBarSearchQuery(activity: FileExplorerHostActivity): String =
        topBarComposeNode(activity, R.id.search_field).config[SemanticsProperties.EditableText].text

    private fun setTopBarSearchQuery(
        activity: FileExplorerHostActivity,
        query: String,
    ) {
        val field = topBarComposeNode(activity, R.id.search_field)
        field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(query))
        pumpCompose(activity)
    }

    private fun topBarBreadcrumbTitles(activity: FileExplorerHostActivity): List<String> =
        topBarComposeViewOf(activity)
            .semanticsNodes(merged = true)
            .filter {
                it.boundsInRoot.width > 0f &&
                    it.boundsInRoot.height > 0f &&
                    it.config.contains(SemanticsProperties.Role) &&
                    it.config[SemanticsProperties.Role] == Role.Button &&
                    it.textValues().isNotEmpty()
            }.map { it.textValues().joinToString(" ") }

    private fun clickTopBarBreadcrumb(
        activity: FileExplorerHostActivity,
        title: String,
    ) {
        val node =
            topBarComposeViewOf(activity)
                .semanticsNodes(merged = true)
                .firstOrNull {
                    it.boundsInRoot.width > 0f &&
                        it.boundsInRoot.height > 0f &&
                        it.config.contains(SemanticsProperties.Role) &&
                        it.config[SemanticsProperties.Role] == Role.Button &&
                        it.textValues().contains(title)
                }
        checkNotNull(node) { "Compose top bar breadcrumb $title not visible" }.click()
        pumpCompose(activity)
    }

    private fun pumpCompose(activity: FileExplorerHostActivity) {
        flushComposeTasks()
        relayoutHost(activity)
        flushComposeTasks()
        drainMainBounded()
    }

    private fun relayoutHost(activity: FileExplorerHostActivity) {
        val content = activity.findViewById<View>(android.R.id.content)
        val width = content.width.takeIf { it > 0 } ?: 1080
        val height = content.height.takeIf { it > 0 } ?: 1920
        forceLayoutRecursive(content)
        content.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        content.layout(content.left, content.top, content.left + width, content.top + height)
        relayoutComposeRoot(composeViewOf(activity), fallbackHeight = height)
        relayoutComposeRoot(topBarComposeViewOf(activity), fallbackHeight = height)
    }

    private fun relayoutComposeRoot(
        composeView: androidx.compose.ui.platform.ComposeView,
        fallbackHeight: Int,
    ) {
        forceLayoutRecursive(composeView)
        val width =
            composeView.width.takeIf { it > 0 }
                ?: composeView.measuredWidth.takeIf { it > 0 }
                ?: 1080
        val height =
            composeView.height.takeIf { it > 0 }
                ?: composeView.measuredHeight.takeIf { it > 0 }
                ?: fallbackHeight
        composeView.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        composeView.layout(0, 0, width, height)
    }

    private fun forceLayoutRecursive(view: View) {
        view.forceLayout()
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) {
                forceLayoutRecursive(view.getChildAt(index))
            }
        }
    }

    private fun idleMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    /**
     * Drains a bounded number of main-looper/Compose frame tasks. Visible Compose loading
     * indicators continuously schedule frame callbacks, so unbounded idling can spin forever.
     */
    private fun drainMainBounded(tasks: Int = 32) {
        repeat((tasks + 7) / 8) {
            flushComposeTasks(8)
        }
    }

    private fun awaitConditionBounded(
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            drainMainBounded(8)
            if (System.nanoTime() >= deadline) {
                error("Timed out waiting for condition")
            }
            Thread.sleep(5)
        }
        drainMainBounded(8)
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

    private fun awaitComposeCondition(
        activity: FileExplorerHostActivity,
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            pumpCompose(activity)
            if (condition()) break
            if (System.nanoTime() >= deadline) {
                error("Timed out waiting for compose condition")
            }
            Thread.sleep(5)
        }
        pumpCompose(activity)
    }

    private fun snapshotCommands(): List<List<String>> = synchronized(commands) { commands.toList() }

    private fun listingTargets(): List<String> =
        snapshotCommands().filter { it.any { arg -> arg == "lsjson" } }.map { it.last() }

    private fun mkdirTargets(): List<String> =
        snapshotCommands().filter { it.any { arg -> arg == "mkdir" } }.map { it.last() }

    private fun movetoCommands(): List<List<String>> = snapshotCommands().filter { it.any { arg -> arg == "moveto" } }

    private fun item(
        list: List<FileItem>,
        name: String,
    ): FileItem = list.single { it.name == name }

    private fun awaitTopBarBreadcrumbs(
        activity: FileExplorerHostActivity,
        expected: List<String>,
    ) {
        awaitComposeCondition(activity) { topBarBreadcrumbTitles(activity) == expected }
        assertEquals(expected, topBarBreadcrumbTitles(activity))
    }

    private fun composeNode(
        activity: FileExplorerHostActivity,
        id: Int,
    ): SemanticsNode {
        val composeView = composeViewOf(activity)
        val tag = composeView.resourceTag(id)
        return checkNotNull(
            composeView
                .semanticsNodes(merged = true)
                .firstOrNull {
                    it.testTag() == tag &&
                        it.boundsInRoot.width > 0f &&
                        it.boundsInRoot.height > 0f
                },
        ) { "Compose node $tag not visible" }
    }

    private fun clickComposeTag(
        activity: FileExplorerHostActivity,
        id: Int,
    ) {
        composeNode(activity, id).click()
        pumpCompose(activity)
    }

    private fun composeMenuTreeIds(activity: FileExplorerHostActivity): Set<Int> {
        val composeView = composeViewOf(activity)
        val tags =
            composeView
                .semanticsNodes(merged = true)
                .mapNotNull { it.testTag() }
                .toSet()
        return fileMenuActionIds().filter { composeView.resourceTag(it) in tags }.toSet()
    }

    private fun fileMenuPanelNode(activity: FileExplorerHostActivity): SemanticsNode? =
        composeViewOf(activity)
            .semanticsNodes(merged = false)
            .firstOrNull { it.testTag() == EXPLORER_FILE_MENU_PANEL_TAG }

    private fun findScrollableDescendant(node: SemanticsNode): SemanticsNode? {
        val pending = ArrayDeque<SemanticsNode>()
        pending.add(node)
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (current.config.contains(SemanticsActions.ScrollBy) &&
                current.config.contains(SemanticsProperties.VerticalScrollAxisRange)
            ) {
                return current
            }
            pending.addAll(current.children)
        }
        return null
    }

    private fun fileMenuScrollNode(activity: FileExplorerHostActivity): SemanticsNode? =
        fileMenuPanelNode(activity)?.let(::findScrollableDescendant)

    private fun awaitFileMenuScrollNode(activity: FileExplorerHostActivity): SemanticsNode {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (true) {
            pumpCompose(activity)
            fileMenuScrollNode(activity)?.let { return it }
            if (System.nanoTime() >= deadline) {
                error("Timed out waiting for file menu scroll container")
            }
            Thread.sleep(5)
        }
    }

    private fun isActionVisibleInMenu(
        action: SemanticsNode,
        scrollNode: SemanticsNode,
    ): Boolean {
        val bounds = action.boundsInRoot
        val viewport = scrollNode.boundsInRoot
        return bounds.width > 0f &&
            bounds.height > 0f &&
            bounds.top >= viewport.top - 0.5f &&
            bounds.bottom <= viewport.bottom + 0.5f
    }

    private fun scrollFileMenuToTop(scrollNode: SemanticsNode): Boolean {
        val range = scrollNode.config[SemanticsProperties.VerticalScrollAxisRange]
        val current = range.value()
        if (current <= 0f) {
            return false
        }
        return scrollNode.config[SemanticsActions.ScrollBy].action?.invoke(0f, -current) == true
    }

    private fun scrollFileMenuByStep(scrollNode: SemanticsNode): Boolean {
        val range = scrollNode.config[SemanticsProperties.VerticalScrollAxisRange]
        val current = range.value()
        val max = range.maxValue()
        if (current >= max) {
            return false
        }
        val step = minOf(maxOf(scrollNode.boundsInRoot.height * 0.6f, 1f), max - current)
        return scrollNode.config[SemanticsActions.ScrollBy].action?.invoke(0f, step) == true
    }

    private fun revealFileMenuAction(
        activity: FileExplorerHostActivity,
        id: Int,
    ): SemanticsNode {
        val composeView = composeViewOf(activity)
        val tag = composeView.resourceTag(id)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        var resetToTop = true
        while (System.nanoTime() < deadline) {
            pumpCompose(activity)
            val scrollNode = fileMenuScrollNode(activity)
            val actionNode =
                composeView
                    .semanticsNodes(merged = true)
                    .firstOrNull { it.testTag() == tag }
            if (scrollNode != null && actionNode != null && isActionVisibleInMenu(actionNode, scrollNode)) {
                return actionNode
            }
            val moved =
                when {
                    scrollNode == null -> {
                        false
                    }

                    resetToTop -> {
                        resetToTop = false
                        scrollFileMenuToTop(scrollNode)
                    }

                    else -> {
                        scrollFileMenuByStep(scrollNode)
                    }
                }
            if (moved) {
                continue
            }
            Thread.sleep(5)
        }
        val actionNode =
            composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.testTag() == tag }
        error(
            "Timed out revealing file menu action $tag " +
                "(bounds=${actionNode?.boundsInRoot}, panel=${fileMenuPanelNode(activity)?.boundsInRoot})",
        )
    }

    private fun clickFileMenuAction(
        activity: FileExplorerHostActivity,
        id: Int,
    ) {
        val action = revealFileMenuAction(activity, id)
        assertTrue("File menu action ${composeViewOf(activity).resourceTag(id)} should be clickable", action.click())
        pumpCompose(activity)
    }

    private fun fileMenuActionIds(): List<Int> =
        listOf(
            R.id.action_file_properties,
            R.id.action_open_as,
            R.id.action_download,
            R.id.action_move,
            R.id.action_rename,
            R.id.action_delete,
            R.id.action_link,
            R.id.action_serve,
            R.id.action_sync,
        )

    @Test
    fun newInstanceAndInitialLoadRenderTitleBreadcrumbsAndItems() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val argsRemote = fragment.arguments?.getParcelable<RemoteItem>("remote_param")
            assertNotNull(argsRemote)
            assertEquals("drive", argsRemote?.name)
            assertEquals("drive", argsRemote?.typeReadable)

            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val state = vm.state.value
            assertEquals("//drive", state.currentPath)
            assertEquals(setOf("folder", "photo.txt"), state.items.map { it.name }.toSet())
            assertEquals(listOf("drive:"), listingTargets())
            awaitComposeCondition(activity) {
                composeRowNames(activity).toSet() == setOf("folder", "photo.txt")
            }
            assertEquals("drive", activity.title.toString())
            awaitTopBarBreadcrumbs(activity, listOf("drive"))
            awaitComposeCondition(activity) { hasTopBarTag(activity, R.id.searchButton) }
            assertTrue(hasTopBarTag(activity, R.id.searchButton))
            assertFalse(hasTopBarTag(activity, R.id.search_field))
            assertFalse(hasComposeTag(activity, R.id.empty_folder_view))
            assertFalse(hasComposeTag(activity, R.id.no_search_results_view))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun directoryNavigationBackAndBreadcrumbsRenderThroughState() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val folder = item(vm.state.value.items, "folder")

            fragment.onItemClicked(
                folder,
                vm.state.value.items
                    .indexOf(folder),
            )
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
            awaitTopBarBreadcrumbs(activity, listOf("drive", "folder"))
            assertEquals(listOf("//drive"), vm.state.value.pathStack)
            assertEquals(listOf("drive:", "drive:folder"), listingTargets())

            assertTrue(fragment.onBackButtonPressed())
            awaitCondition {
                vm.state.value.currentPath == "//drive" && !vm.state.value.loading
            }
            assertEquals(
                setOf("folder", "photo.txt"),
                vm.state.value.items
                    .map { it.name }
                    .toSet(),
            )
            awaitTopBarBreadcrumbs(activity, listOf("drive"))
            assertEquals(listOf("drive:", "drive:folder"), listingTargets())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun visibleBreadcrumbClickNavigatesToAncestorAndUpdatesComposeCrumbs() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val folder = item(vm.state.value.items, "folder")
            fragment.onItemClicked(
                folder,
                vm.state.value.items
                    .indexOf(folder),
            )
            awaitCondition {
                vm.state.value.currentPath == "folder" &&
                    vm.state.value.initialized &&
                    !vm.state.value.loading
            }
            awaitTopBarBreadcrumbs(activity, listOf("drive", "folder"))

            clickTopBarBreadcrumb(activity, "drive")

            awaitCondition {
                vm.state.value.currentPath == "//drive" &&
                    vm.state.value.initialized &&
                    !vm.state.value.loading
            }
            assertTrue(
                vm.state.value.pathStack
                    .isEmpty(),
            )
            awaitTopBarBreadcrumbs(activity, listOf("drive"))
            awaitComposeCondition(activity) {
                composeRowNames(activity).toSet() == setOf("folder", "photo.txt")
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun staleFolderListingIsCancelledAndDiscardedAfterBack() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val folder = item(vm.state.value.items, "folder")
            listingWait = { call, target ->
                if (call == 2 && target.endsWith("folder")) {
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
            }
            fragment.onItemClicked(
                folder,
                vm.state.value.items
                    .indexOf(folder),
            )
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val folderProcess = checkNotNull(lastListingProcess)
            assertEquals("folder", vm.state.value.currentPath)
            assertTrue(vm.state.value.loading)

            assertTrue(fragment.onBackButtonPressed())
            awaitCondition {
                vm.state.value.currentPath == "//drive" &&
                    vm.state.value.initialized &&
                    !vm.state.value.loading
            }
            awaitCondition { folderProcess.destroyCount.get() > 0 }

            release.countDown()
            idleMain()
            Thread.sleep(50)
            idleMain()
            assertEquals("//drive", vm.state.value.currentPath)
            assertEquals(
                setOf("folder", "photo.txt"),
                vm.state.value.items
                    .map { it.name }
                    .toSet(),
            )
            assertEquals(2, listingCalls.get())
        } finally {
            release.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun searchChromeFiltersShowsNoResultsAndBackClearsQuery() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            awaitComposeCondition(activity) { hasTopBarTag(activity, R.id.searchButton) }
            clickTopBarTag(activity, R.id.searchButton)
            awaitCondition { vm.state.value.searchMode }
            awaitComposeCondition(activity) {
                hasTopBarTag(activity, R.id.search_bar) &&
                    hasTopBarTag(activity, R.id.search_field) &&
                    !hasTopBarTag(activity, R.id.searchButton)
            }
            assertTrue(hasTopBarTag(activity, R.id.search_bar))
            assertTrue(hasTopBarTag(activity, R.id.search_field))
            assertFalse(hasTopBarTag(activity, R.id.searchButton))
            assertEquals("", topBarSearchQuery(activity))

            setTopBarSearchQuery(activity, "photo")
            awaitCondition {
                vm.state.value.searchString == "photo" &&
                    vm.state.value.items
                        .map { it.name } == listOf("photo.txt")
            }
            awaitComposeCondition(activity) {
                composeRowNames(activity) == listOf("photo.txt")
            }
            assertEquals("photo", topBarSearchQuery(activity))
            assertFalse(hasComposeTag(activity, R.id.no_search_results_view))

            setTopBarSearchQuery(activity, "zzz")
            awaitCondition {
                vm.state.value.searchString == "zzz" &&
                    vm.state.value.items
                        .isEmpty()
            }
            awaitComposeCondition(activity) {
                hasComposeTag(activity, R.id.no_search_results_view)
            }
            assertEquals("zzz", topBarSearchQuery(activity))
            assertFalse(hasComposeTag(activity, R.id.empty_folder_view))

            clickTopBarTag(activity, R.id.search_clear)
            awaitCondition {
                vm.state.value.searchString == "" &&
                    vm.state.value.searchMode &&
                    vm.state.value.items
                        .map { it.name }
                        .toSet() == setOf("folder", "photo.txt")
            }
            awaitComposeCondition(activity) {
                topBarSearchQuery(activity) == "" &&
                    hasTopBarTag(activity, R.id.search_bar)
            }
            assertEquals("", topBarSearchQuery(activity))
            assertTrue(hasTopBarTag(activity, R.id.search_bar))

            assertTrue(fragment.onBackButtonPressed())
            awaitCondition { !vm.state.value.searchMode }
            awaitComposeCondition(activity) {
                !hasTopBarTag(activity, R.id.search_bar) &&
                    !hasTopBarTag(activity, R.id.search_field) &&
                    hasTopBarTag(activity, R.id.searchButton)
            }
            assertFalse(hasTopBarTag(activity, R.id.search_bar))
            assertTrue(hasTopBarTag(activity, R.id.searchButton))
            // Reopening search starts from an empty query after back cleared it.
            clickTopBarTag(activity, R.id.searchButton)
            awaitCondition { vm.state.value.searchMode }
            awaitComposeCondition(activity) { hasTopBarTag(activity, R.id.search_field) }
            assertEquals("", topBarSearchQuery(activity))
            assertTrue(fragment.onBackButtonPressed())
            awaitCondition { !vm.state.value.searchMode }
            awaitComposeCondition(activity) {
                composeRowNames(activity).toSet() == setOf("folder", "photo.txt") &&
                    !hasComposeTag(activity, R.id.no_search_results_view) &&
                    !hasTopBarTag(activity, R.id.search_bar)
            }
            assertFalse(hasComposeTag(activity, R.id.no_search_results_view))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun rotationWithOpenSearchRestoresVisibleSearchAndQuery() {
        val (controller, fragment) = launchExplorer()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val activity = controller.get()
            awaitComposeCondition(activity) { hasTopBarTag(activity, R.id.searchButton) }
            clickTopBarTag(activity, R.id.searchButton)
            awaitCondition { vm.state.value.searchMode }
            awaitComposeCondition(activity) { hasTopBarTag(activity, R.id.search_field) }
            setTopBarSearchQuery(activity, "photo")
            awaitCondition {
                vm.state.value.searchString == "photo" &&
                    vm.state.value.items
                        .map { it.name } == listOf("photo.txt")
            }
            val callsBefore = listingCalls.get()

            controller.recreate()
            idleMain()
            val restoredActivity = controller.get()
            val restoredFragment =
                restoredActivity.supportFragmentManager.findFragmentByTag(TAG) as FileExplorerFragment
            val restoredVm = viewModelOf(restoredFragment)
            awaitCondition {
                restoredVm.state.value.initialized &&
                    restoredVm.state.value.searchMode &&
                    restoredVm.state.value.searchString == "photo" &&
                    restoredVm.state.value.items
                        .map { it.name } == listOf("photo.txt")
            }
            assertEquals(callsBefore, listingCalls.get())
            awaitComposeCondition(restoredActivity) {
                hasTopBarTag(restoredActivity, R.id.search_bar) &&
                    hasTopBarTag(restoredActivity, R.id.search_field) &&
                    !hasTopBarTag(restoredActivity, R.id.searchButton) &&
                    topBarSearchQuery(restoredActivity) == "photo"
            }
            assertTrue(hasTopBarTag(restoredActivity, R.id.search_bar))
            assertEquals("photo", topBarSearchQuery(restoredActivity))
            awaitTopBarBreadcrumbs(restoredActivity, listOf("drive"))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun selectionBarRenameEnabledMoveCancelAndBackgroundClear() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val folder = item(vm.state.value.items, "folder")
            val photo = item(vm.state.value.items, "photo.txt")

            fragment.onItemLongClicked(photo)
            awaitCondition { vm.state.value.selectedItems == listOf(photo) }
            idleMain()
            assertEquals("1 ${activity.getString(R.string.selected)}", activity.title.toString())
            assertEquals(ExplorerNavigationIcon.CANCEL, activity.lastNavigationIcon)
            awaitComposeCondition(activity) { hasComposeTag(activity, R.id.bottom_bar) }
            assertTrue(hasComposeTag(activity, R.id.file_rename))
            val rename = composeNode(activity, R.id.file_rename)
            assertFalse(rename.config.contains(SemanticsProperties.Disabled))
            assertFalse(hasComposeTag(activity, R.id.fab_fragment_file_explorer_list))

            fragment.onItemLongClicked(folder)
            awaitCondition { vm.state.value.selectedItems.size == 2 }
            idleMain()
            assertEquals("2 ${activity.getString(R.string.selected)}", activity.title.toString())
            awaitComposeCondition(activity) {
                composeNode(activity, R.id.file_rename).config.contains(SemanticsProperties.Disabled)
            }
            assertTrue(composeNode(activity, R.id.file_rename).config.contains(SemanticsProperties.Disabled))

            clickComposeTag(activity, R.id.background)
            awaitCondition {
                vm.state.value.selectedItems
                    .isEmpty()
            }
            idleMain()
            awaitComposeCondition(activity) { !hasComposeTag(activity, R.id.bottom_bar) }
            assertEquals("drive", activity.title.toString())
            assertEquals(ExplorerNavigationIcon.MENU, activity.lastNavigationIcon)

            fragment.onItemLongClicked(photo)
            awaitCondition { vm.state.value.selectedItems == listOf(photo) }
            awaitComposeCondition(activity) { hasComposeTag(activity, R.id.file_move) }
            clickComposeTag(activity, R.id.file_move)
            awaitCondition { vm.state.value.moveMode }
            idleMain()
            assertEquals(activity.getString(R.string.select_destination), activity.title.toString())
            awaitComposeCondition(activity) {
                hasComposeTag(activity, R.id.move_bar) &&
                    !hasComposeTag(activity, R.id.bottom_bar) &&
                    !hasComposeTag(activity, R.id.fab_fragment_file_explorer_list)
            }
            assertFalse(hasComposeTag(activity, R.id.fab_fragment_file_explorer_list))

            clickComposeTag(activity, R.id.cancel_move)
            awaitCondition { !vm.state.value.moveMode }
            idleMain()
            awaitComposeCondition(activity) {
                !hasComposeTag(activity, R.id.move_bar) &&
                    hasComposeTag(activity, R.id.fab_fragment_file_explorer_list)
            }
            assertEquals("drive", activity.title.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun deleteAndRenameSelectionCallbacksReachDialogAndMutationEffects() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val photo = item(vm.state.value.items, "photo.txt")

            fragment.onItemLongClicked(photo)
            awaitCondition { vm.state.value.selectedItems == listOf(photo) }
            awaitComposeCondition(activity) { hasComposeTag(activity, R.id.file_delete) }
            clickComposeTag(activity, R.id.file_delete)
            awaitCondition { ShadowDialog.getLatestDialog() != null }
            assertTrue(ShadowDialog.getLatestDialog() is AlertDialog)
            (ShadowDialog.getLatestDialog() as AlertDialog).dismiss()
            idleMain()

            clickComposeTag(activity, R.id.file_rename)
            awaitCondition { vm.state.value.renameItem == photo }
            awaitCondition {
                fragment.childFragmentManager.findFragmentByTag("input dialog") is InputDialog
            }
            val callsBefore = listingCalls.get()
            fragment.onPositive("rename file", "renamed.txt")
            awaitCondition {
                movetoCommands().isNotEmpty() &&
                    !vm.state.value.loading &&
                    listingCalls.get() > callsBefore
            }
            val moveto = movetoCommands().single()
            assertTrue(moveto.contains("drive:photo.txt"))
            assertTrue(moveto.contains("drive:renamed.txt"))
            (fragment.childFragmentManager.findFragmentByTag("input dialog") as? DialogFragment)
                ?.dismissAllowingStateLoss()
            idleMain()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun sortSelectionReordersAdapterAndPersistsPreference() {
        // Sorting keeps directories first (legacy comparator), so include a second
        // file whose size ordering differs from its name ordering.
        extraListingCount = 1
        val (controller, fragment) = launchExplorer()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val activity = controller.get()
            val expectedBefore = listOf("folder", largeName(0), "photo.txt")
            val expectedAfter = listOf("folder", "photo.txt", largeName(0))
            assertEquals(
                expectedBefore,
                vm.state.value.items
                    .map { it.name },
            )
            fragment.onPositiveButtonClick(R.id.radio_sort_size, R.id.radio_sort_descending)
            awaitCondition {
                vm.state.value.sortOrder == SortOrder.SIZE_DESCENDING &&
                    !vm.state.value.loading &&
                    vm.state.value.items
                        .map { it.name } == expectedAfter
            }
            assertEquals(
                expectedAfter,
                vm.state.value.items
                    .map { it.name },
            )
            awaitComposeCondition(activity) {
                composeRowNames(activity) == expectedAfter
            }
            val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
            assertEquals(SortOrder.SIZE_DESCENDING, prefs.getInt("ca.pkay.rcexplorer.sort_order", -1))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun rotationAfterLoadRestoresChromeAndContentWithoutReloading() {
        val (controller, fragment) = launchExplorer()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val callsBefore = listingCalls.get()

            controller.recreate()
            idleMain()
            val restoredActivity = controller.get()
            val restoredFragment =
                restoredActivity.supportFragmentManager.findFragmentByTag(TAG) as FileExplorerFragment
            assertTrue(restoredFragment !== fragment)
            val restoredVm = viewModelOf(restoredFragment)
            awaitCondition { restoredVm.state.value.initialized }
            assertEquals(
                setOf("folder", "photo.txt"),
                restoredVm.state.value.items
                    .map { it.name }
                    .toSet(),
            )
            assertEquals(callsBefore, listingCalls.get())
            awaitComposeCondition(restoredActivity) {
                composeRowNames(restoredActivity).toSet() == setOf("folder", "photo.txt")
            }
            assertEquals("drive", restoredActivity.title.toString())
            awaitTopBarBreadcrumbs(restoredActivity, listOf("drive"))
            awaitComposeCondition(restoredActivity) { hasTopBarTag(restoredActivity, R.id.searchButton) }
            assertTrue(hasTopBarTag(restoredActivity, R.id.searchButton))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun rotationDuringInFlightLoadingReplaysListingAndCompletes() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        listingWait = { call, _ ->
            if (call == 1) {
                entered.countDown()
                release.await(15, TimeUnit.SECONDS)
            }
        }
        val controller = Robolectric.buildActivity(FileExplorerHostActivity::class.java).create()
        val activity = controller.get()
        activity.title = HOST_TITLE
        val fragment = FileExplorerFragment.newInstance(remote)
        activity.supportFragmentManager
            .beginTransaction()
            .add(R.id.flFragment, fragment, TAG)
            .commitNow()
        controller.start().resume()
        // Make the window visible without controller.visible(): its unbounded main-looper drain
        // spins forever while the Compose loading indicator keeps scheduling frame callbacks.
        activity.window.decorView.visibility = View.VISIBLE
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val vm = viewModelOf(fragment)
            assertTrue(vm.state.value.loading)
            assertFalse(vm.state.value.initialized)

            controller.recreate()
            drainMainBounded()
            val restoredFragment =
                controller.get().supportFragmentManager.findFragmentByTag(TAG) as FileExplorerFragment
            assertTrue(restoredFragment !== fragment)
            val restoredVm = viewModelOf(restoredFragment)
            assertTrue(restoredVm === vm)
            awaitConditionBounded { listingCalls.get() >= 2 }
            release.countDown()
            awaitConditionBounded {
                restoredVm.state.value.initialized && !restoredVm.state.value.loading
            }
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
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun processDeathRestoresSearchSelectionAndTrimmedContentReloads() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        var nextController: ActivityController<FileExplorerHostActivity>? = null
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            awaitComposeCondition(activity) { hasTopBarTag(activity, R.id.searchButton) }
            clickTopBarTag(activity, R.id.searchButton)
            awaitCondition { vm.state.value.searchMode }
            awaitComposeCondition(activity) { hasTopBarTag(activity, R.id.search_field) }
            setTopBarSearchQuery(activity, "photo")
            awaitCondition {
                vm.state.value.searchString == "photo" &&
                    vm.state.value.items
                        .map { it.name } == listOf("photo.txt")
            }
            val photo = item(vm.state.value.items, "photo.txt")
            fragment.onItemLongClicked(photo)
            awaitCondition { vm.state.value.selectedItems == listOf(photo) }
            val callsBefore = listingCalls.get()

            val directState = Bundle()
            fragment.onSaveInstanceState(directState)
            val saved = ExplorerSavedState.read(directState)
            assertNotNull(saved)
            assertEquals("//drive", saved?.path)
            assertEquals(true, saved?.searchMode)
            assertEquals("photo", saved?.searchString)
            assertEquals(listOf(photo), saved?.selectedItems)

            val savedState = Bundle()
            controller.saveInstanceState(savedState)
            controller.pause().stop().destroy()

            val (restoredController, restoredFragment) = launchExplorer(savedState = savedState)
            nextController = restoredController
            val restoredVm = viewModelOf(restoredFragment)
            awaitCondition {
                restoredVm.state.value.initialized &&
                    restoredVm.state.value.searchMode &&
                    restoredVm.state.value.searchString == "photo" &&
                    restoredVm.state.value.items
                        .map { it.name } == listOf("photo.txt")
            }
            assertEquals(listOf(photo), restoredVm.state.value.selectedItems)
            assertEquals(callsBefore, listingCalls.get())
            val restoredActivity = restoredController.get()
            awaitComposeCondition(restoredActivity) {
                hasTopBarTag(restoredActivity, R.id.search_bar) &&
                    hasTopBarTag(restoredActivity, R.id.search_field) &&
                    !hasTopBarTag(restoredActivity, R.id.searchButton) &&
                    topBarSearchQuery(restoredActivity) == "photo"
            }
            assertEquals("1 ${restoredActivity.getString(R.string.selected)}", restoredActivity.title.toString())
            assertTrue(hasTopBarTag(restoredActivity, R.id.search_bar))
            assertEquals("photo", topBarSearchQuery(restoredActivity))
            awaitTopBarBreadcrumbs(restoredActivity, listOf("drive"))
        } finally {
            nextController?.pause()?.stop()?.destroy()
            if (nextController == null) {
                controller.pause().stop().destroy()
            }
        }
    }

    @Test
    fun processDeathWithTrimmedSavedContentReloadsSavedPath() {
        extraListingCount = 1500
        val (controller, fragment) = launchExplorer()
        var nextController: ActivityController<FileExplorerHostActivity>? = null
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            assertEquals(1502, vm.state.value.items.size)
            val callsBefore = listingCalls.get()
            val directState = Bundle()
            fragment.onSaveInstanceState(directState)
            val trimmed = ExplorerSavedState.read(directState)
            assertNotNull(trimmed)
            assertEquals("//drive", trimmed?.path)
            assertNull(trimmed?.items)

            val savedState = Bundle()
            controller.saveInstanceState(savedState)
            controller.pause().stop().destroy()

            val (restoredController, restoredFragment) = launchExplorer(savedState = savedState)
            nextController = restoredController
            val restoredVm = viewModelOf(restoredFragment)
            awaitCondition {
                restoredVm.state.value.initialized && !restoredVm.state.value.loading
            }
            assertEquals("//drive", restoredVm.state.value.currentPath)
            assertEquals(1502, restoredVm.state.value.items.size)
            assertEquals(callsBefore + 1, listingCalls.get())
        } finally {
            nextController?.pause()?.stop()?.destroy()
            if (nextController == null) {
                controller.pause().stop().destroy()
            }
        }
    }

    @Test
    fun rotationDuringFolderCreationOwnsMutationInViewModelAndRefreshesOnce() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        mkdirWait = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val (controller, fragment) = launchExplorer()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val callsBefore = listingCalls.get()

            fragment.onPositive("new dir", "new")
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertEquals(listOf("drive:new"), mkdirTargets())
            assertTrue(vm.state.value.loading)

            controller.recreate()
            idleMain()
            val restoredFragment =
                controller.get().supportFragmentManager.findFragmentByTag(TAG) as FileExplorerFragment
            assertTrue(restoredFragment !== fragment)
            val restoredVm = viewModelOf(restoredFragment)
            Thread.sleep(25)
            idleMain()
            assertEquals(listOf("drive:new"), mkdirTargets())

            release.countDown()
            awaitCondition {
                restoredVm.state.value.initialized &&
                    !restoredVm.state.value.loading &&
                    listingCalls.get() > callsBefore
            }
            assertEquals(listOf("drive:new"), mkdirTargets())
            assertEquals(callsBefore + 1, listingCalls.get())
            assertTrue(
                restoredVm.state.value.items
                    .any { it.name == "new" && it.isDir },
            )
        } finally {
            release.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun broadcastRefreshesMatchingRemoteAndDestroyReleasesChromeAndReceiver() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val callsBefore = listingCalls.get()
            val broadcastAction = activity.getString(R.string.background_service_broadcast)
            val remoteExtra = activity.getString(R.string.background_service_broadcast_data_remote)
            val pathExtra = activity.getString(R.string.background_service_broadcast_data_path)
            val manager = LocalBroadcastManager.getInstance(activity)

            manager.sendBroadcastSync(
                Intent(broadcastAction)
                    .putExtra(remoteExtra, "other")
                    .putExtra(pathExtra, "//drive"),
            )
            idleMain()
            assertEquals(callsBefore, listingCalls.get())

            manager.sendBroadcastSync(
                Intent(broadcastAction)
                    .putExtra(remoteExtra, remote.name)
                    .putExtra(pathExtra, "//drive"),
            )
            awaitCondition {
                listingCalls.get() == callsBefore + 1 &&
                    vm.state.value.initialized &&
                    !vm.state.value.loading
            }

            controller.pause().stop().destroy()
            assertEquals(HOST_TITLE, activity.title.toString())
            assertEquals(ExplorerNavigationIcon.MENU, activity.lastNavigationIcon)
            assertFalse(activity.chromeState.breadcrumbsVisible)
            assertTrue(activity.chromeState.breadcrumbs.isEmpty())
            assertFalse(activity.chromeState.searchVisible)

            manager.sendBroadcastSync(
                Intent(broadcastAction)
                    .putExtra(remoteExtra, remote.name)
                    .putExtra(pathExtra, "//drive"),
            )
            idleMain()
            assertEquals(callsBefore + 1, listingCalls.get())
            activity.dispatchShellSearchButtonClick()
            idleMain()
            assertFalse(activity.chromeState.searchVisible)
        } finally {
            if (!activity.isDestroyed) {
                controller.pause().stop().destroy()
            }
        }
    }

    @Test
    fun moveConfirmQueuesWorkAndCancelRestoresCachedStartDirectory() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val photo = item(vm.state.value.items, "photo.txt")
            val folder = item(vm.state.value.items, "folder")

            fragment.onItemLongClicked(photo)
            awaitCondition { vm.state.value.selectedItems == listOf(photo) }
            awaitComposeCondition(activity) { hasComposeTag(activity, R.id.file_move) }
            clickComposeTag(activity, R.id.file_move)
            awaitCondition { vm.state.value.moveMode }
            fragment.onItemClicked(
                folder,
                vm.state.value.items
                    .indexOf(folder),
            )
            awaitCondition {
                vm.state.value.currentPath == "folder" &&
                    vm.state.value.initialized &&
                    !vm.state.value.loading
            }
            assertTrue(vm.state.value.moveMode)
            val callsBeforeCancel = listingCalls.get()

            clickComposeTag(activity, R.id.cancel_move)
            awaitCondition {
                !vm.state.value.moveMode &&
                    vm.state.value.currentPath == "//drive" &&
                    !vm.state.value.loading
            }
            assertEquals(callsBeforeCancel, listingCalls.get())
            assertEquals(
                setOf("folder", "photo.txt"),
                vm.state.value.items
                    .map { it.name }
                    .toSet(),
            )
            awaitTopBarBreadcrumbs(activity, listOf("drive"))
            idleMain()
            awaitComposeCondition(activity) {
                !hasComposeTag(activity, R.id.move_bar) &&
                    hasComposeTag(activity, R.id.fab_fragment_file_explorer_list)
            }

            fragment.onItemLongClicked(photo)
            awaitCondition { vm.state.value.selectedItems == listOf(photo) }
            awaitComposeCondition(activity) { hasComposeTag(activity, R.id.file_move) }
            clickComposeTag(activity, R.id.file_move)
            awaitCondition { vm.state.value.moveMode }
            fragment.onItemClicked(
                folder,
                vm.state.value.items
                    .indexOf(folder),
            )
            awaitCondition {
                vm.state.value.currentPath == "folder" &&
                    vm.state.value.initialized &&
                    !vm.state.value.loading
            }
            val worksBefore = ephemeralWorkCount()
            val workIdsBefore = workIds(EphemeralWorker::class.java.name)
            awaitComposeCondition(activity) { hasComposeTag(activity, R.id.select_move) }
            clickComposeTag(activity, R.id.select_move)
            awaitCondition {
                !vm.state.value.moveMode &&
                    vm.state.value.selectedItems
                        .isEmpty() &&
                    ephemeralWorkCount() == worksBefore + 1
            }
            val input = newWorkInput(EphemeralWorker::class.java.name, workIdsBefore)
            assertEquals("MOVE", input.getString(EphemeralWorker.EPHEMERAL_TYPE))
            assertEquals("folder", input.getString(EphemeralWorker.MOVE_TARGETPATH))
            assertEquals("//drive", input.getString(EphemeralWorker.MOVE_SOURCEPATH))
            idleMain()
            assertEquals("drive", activity.title.toString())
            assertEquals(ExplorerNavigationIcon.MENU, activity.lastNavigationIcon)
            awaitComposeCondition(activity) { !hasComposeTag(activity, R.id.move_bar) }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun deleteConfirmationQueuesDeletionAndClearsSelection() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val photo = item(vm.state.value.items, "photo.txt")
            fragment.onItemLongClicked(photo)
            awaitCondition { vm.state.value.selectedItems == listOf(photo) }
            awaitComposeCondition(activity) { hasComposeTag(activity, R.id.file_delete) }
            clickComposeTag(activity, R.id.file_delete)
            awaitCondition { ShadowDialog.getLatestDialog() is AlertDialog }
            val worksBefore = ephemeralWorkCount()
            val workIdsBefore = workIds(EphemeralWorker::class.java.name)
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            awaitCondition {
                vm.state.value.selectedItems
                    .isEmpty() &&
                    ephemeralWorkCount() == worksBefore + 1
            }
            val input = newWorkInput(EphemeralWorker::class.java.name, workIdsBefore)
            assertEquals("DELETE", input.getString(EphemeralWorker.EPHEMERAL_TYPE))
            assertEquals("//drive", input.getString(EphemeralWorker.DELETE_TARGETPATH))
            idleMain()
            assertEquals("drive", activity.title.toString())
            awaitComposeCondition(activity) { !hasComposeTag(activity, R.id.bottom_bar) }
            assertFalse(hasComposeTag(activity, R.id.bottom_bar))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun fileMenuCapabilitiesAndDialogsMatchRemoteAndItemType() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val photo = item(vm.state.value.items, "photo.txt")
            val folder = item(vm.state.value.items, "folder")
            val anchor = fragment.requireView()

            fragment.onFileOptionsClicked(anchor, photo)
            idleMain()
            awaitFileMenuScrollNode(activity)
            val fileMenuIds = composeMenuTreeIds(activity)
            assertTrue(R.id.action_open_as in fileMenuIds)
            assertFalse(R.id.action_sync in fileMenuIds)
            assertTrue(R.id.action_link in fileMenuIds)
            assertTrue(R.id.action_download in fileMenuIds)
            val linkAction = revealFileMenuAction(activity, R.id.action_link)
            assertTrue(
                "Link action should be clickable after revealing it",
                linkAction.config.contains(SemanticsActions.OnClick),
            )
            clickFileMenuAction(activity, R.id.action_open_as)
            awaitCondition {
                fragment.childFragmentManager.findFragmentByTag("open as") != null
            }
            (fragment.childFragmentManager.findFragmentByTag("open as") as? DialogFragment)
                ?.dismissAllowingStateLoss()

            fragment.onFileOptionsClicked(anchor, photo)
            idleMain()
            clickFileMenuAction(activity, R.id.action_file_properties)
            awaitCondition {
                fragment.childFragmentManager.findFragmentByTag("file properties") != null
            }
            (fragment.childFragmentManager.findFragmentByTag("file properties") as? DialogFragment)
                ?.dismissAllowingStateLoss()

            fragment.onFileOptionsClicked(anchor, folder)
            idleMain()
            awaitFileMenuScrollNode(activity)
            val folderMenuIds = composeMenuTreeIds(activity)
            assertFalse(R.id.action_open_as in folderMenuIds)
            assertTrue(R.id.action_sync in folderMenuIds)
            clickFileMenuAction(activity, R.id.action_serve)
            awaitCondition { ShadowDialog.getLatestDialog() is AlertDialog }
            assertTrue(ShadowDialog.getLatestDialog() is AlertDialog)
            ShadowDialog.getLatestDialog().dismiss()
            idleMain()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun backDismissesOpenFileMenuWithoutMutatingExplorerState() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val photo = item(vm.state.value.items, "photo.txt")
            val stateBefore = vm.state.value

            fragment.onFileOptionsClicked(fragment.requireView(), photo)
            idleMain()
            awaitFileMenuScrollNode(activity)
            assertNotNull(fileMenuPanelNode(activity))

            assertTrue(fragment.onBackButtonPressed())
            awaitComposeCondition(activity) { fileMenuPanelNode(activity) == null }
            assertNull(fileMenuPanelNode(activity))
            assertEquals(stateBefore, vm.state.value)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h360dp")
    fun shortPhoneViewportFileMenuScrollsAndAllActionsRemainReachable() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val folder = item(vm.state.value.items, "folder")
            fragment.onFileOptionsClicked(fragment.requireView(), folder)
            idleMain()
            awaitComposeCondition(activity) { hasTopBarTag(activity, R.id.toolbar) }

            val scrollNode = awaitFileMenuScrollNode(activity)
            assertTrue(
                "Top bar should stay visible above the short explorer body",
                hasTopBarTag(activity, R.id.toolbar),
            )
            val range = scrollNode.config[SemanticsProperties.VerticalScrollAxisRange]
            assertTrue("Folder file menu should overflow a short phone viewport", range.maxValue() > 0f)

            val optionIds = explorerFileMenuOptions(folder, remote).map { it.id }
            assertTrue("Folder menu should expose sync", R.id.action_sync in optionIds)
            optionIds.forEach { id ->
                val action = revealFileMenuAction(activity, id)
                assertTrue(
                    "Action ${activity.resources.getResourceEntryName(id)} should be clickable after scrolling",
                    action.config.contains(SemanticsActions.OnClick),
                )
            }
            val scrolledRange =
                checkNotNull(fileMenuScrollNode(activity))
                    .config[SemanticsProperties.VerticalScrollAxisRange]
            assertTrue("Menu should scroll to reveal lower actions", scrolledRange.value() > 0f)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun linkGenerationShowsLoadingThenDialogAndCopiesLink() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val photo = item(vm.state.value.items, "photo.txt")
            linkWait = {
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            fragment.onFileOptionsClicked(fragment.requireView(), photo)
            idleMain()
            clickFileMenuAction(activity, R.id.action_link)
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            flushComposeTasks()
            assertTrue(
                fragment.childFragmentManager.findFragmentByTag("loading dialog") is DialogFragment,
            )
            val linkCommand = snapshotCommands().single { it.contains("link") }
            assertTrue(linkCommand.contains("drive:photo.txt"))

            release.countDown()
            awaitCondition {
                fragment.childFragmentManager.findFragmentByTag("link dialog") is DialogFragment
            }
            assertNull(fragment.childFragmentManager.findFragmentByTag("loading dialog"))
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            assertEquals(
                "https://example.test/public-link",
                clipboard.primaryClip
                    ?.getItemAt(0)
                    ?.text
                    .toString(),
            )
            (fragment.childFragmentManager.findFragmentByTag("link dialog") as? DialogFragment)
                ?.dismissAllowingStateLoss()
            idleMain()
        } finally {
            release.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun rotationDuringLinkGenerationShowsResultAndDismissesRestoredLoadingDialog() {
        val (controller, fragment) = launchExplorer()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val photo = item(vm.state.value.items, "photo.txt")
            linkWait = {
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            fragment.onFileOptionsClicked(fragment.requireView(), photo)
            idleMain()
            clickFileMenuAction(controller.get(), R.id.action_link)
            assertTrue(entered.await(5, TimeUnit.SECONDS))

            controller.recreate()
            idleMain()
            val restoredActivity = controller.get()
            val restoredFragment =
                restoredActivity.supportFragmentManager.findFragmentByTag(TAG) as FileExplorerFragment
            assertTrue(restoredFragment !== fragment)
            release.countDown()
            awaitCondition {
                restoredFragment.childFragmentManager.findFragmentByTag("link dialog") is DialogFragment
            }
            assertNull(
                restoredFragment.childFragmentManager.findFragmentByTag("loading dialog"),
            )
            assertEquals(1, commands.count { it.contains("link") })
            val clipboard =
                restoredActivity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            assertEquals(
                "https://example.test/public-link",
                clipboard.primaryClip
                    ?.getItemAt(0)
                    ?.text
                    .toString(),
            )
            (restoredFragment.childFragmentManager.findFragmentByTag("link dialog") as? DialogFragment)
                ?.dismissAllowingStateLoss()
            idleMain()
        } finally {
            release.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun downloadUploadAndSyncActivityResultsQueueExpectedWork() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val photo = item(vm.state.value.items, "photo.txt")

            fragment.onItemLongClicked(photo)
            awaitCondition { vm.state.value.selectedItems == listOf(photo) }
            awaitComposeCondition(activity) { hasComposeTag(activity, R.id.file_download) }
            clickComposeTag(activity, R.id.file_download)
            idleMain()
            val downloadPicker = checkNotNull(shadowOf(activity).nextStartedActivityForResult)
            assertEquals(FilePicker::class.java.name, downloadPicker.intent.component?.className)
            assertTrue(
                downloadPicker.intent.getBooleanExtra(
                    FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE,
                    false,
                ),
            )
            shadowOf(activity).receiveResult(downloadPicker.intent, Activity.RESULT_CANCELED, null)
            idleMain()
            assertEquals(listOf(photo), vm.state.value.selectedItems)
            assertTrue(
                vm.state.value.downloadList
                    .isEmpty(),
            )

            clickComposeTag(activity, R.id.file_download)
            idleMain()
            val downloadPickerOk = checkNotNull(shadowOf(activity).nextStartedActivityForResult)
            val ephemeralBeforeDownload = ephemeralWorkCount()
            val downloadIdsBefore = workIds(EphemeralWorker::class.java.name)
            shadowOf(activity).receiveResult(
                downloadPickerOk.intent,
                Activity.RESULT_OK,
                Intent().putExtra(FilePicker.FILE_PICKER_RESULT, "/tmp/downloads"),
            )
            awaitCondition {
                vm.state.value.selectedItems
                    .isEmpty() &&
                    ephemeralWorkCount() == ephemeralBeforeDownload + 1
            }
            val downloadInput = newWorkInput(EphemeralWorker::class.java.name, downloadIdsBefore)
            assertEquals("DOWNLOAD", downloadInput.getString(EphemeralWorker.EPHEMERAL_TYPE))
            assertEquals("/tmp/downloads", downloadInput.getString(EphemeralWorker.DOWNLOAD_TARGETPATH))

            val ephemeralBeforeUpload = ephemeralWorkCount()
            val uploadIdsBefore = workIds(EphemeralWorker::class.java.name)
            vm.onEvent(ExplorerEvent.UploadRequested)
            idleMain()
            val uploadPicker = checkNotNull(shadowOf(activity).nextStartedActivityForResult)
            assertEquals(FilePicker::class.java.name, uploadPicker.intent.component?.className)
            assertFalse(
                uploadPicker.intent.getBooleanExtra(
                    FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE,
                    false,
                ),
            )
            val uploadFile = java.io.File(application.cacheDir, "upload.txt")
            uploadFile.writeText("upload")
            shadowOf(activity).receiveResult(
                uploadPicker.intent,
                Activity.RESULT_OK,
                Intent().putExtra(
                    FilePicker.FILE_PICKER_RESULT,
                    arrayListOf(uploadFile),
                ),
            )
            awaitCondition { ephemeralWorkCount() == ephemeralBeforeUpload + 1 }
            val uploadInput = newWorkInput(EphemeralWorker::class.java.name, uploadIdsBefore)
            assertEquals("UPLOAD", uploadInput.getString(EphemeralWorker.EPHEMERAL_TYPE))
            assertEquals(uploadFile.path, uploadInput.getString(EphemeralWorker.UPLOAD_FILE))
            assertEquals("//drive", uploadInput.getString(EphemeralWorker.UPLOAD_TARGETPATH))

            vm.onEvent(ExplorerEvent.SyncRequested("//drive"))
            awaitCondition { ShadowDialog.getLatestDialog() is AlertDialog }
            val syncDialog = ShadowDialog.getLatestDialog() as AlertDialog
            syncDialog.listView.performItemClick(null, 0, 0)
            idleMain()
            val syncPicker = checkNotNull(shadowOf(activity).nextStartedActivityForResult)
            assertEquals(FilePicker::class.java.name, syncPicker.intent.component?.className)
            assertTrue(
                syncPicker.intent.getBooleanExtra(
                    FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE,
                    false,
                ),
            )
            val syncBefore = syncWorkCount()
            val syncIdsBefore = workIds(SyncWorker::class.java.name)
            shadowOf(activity).receiveResult(
                syncPicker.intent,
                Activity.RESULT_OK,
                Intent().putExtra(FilePicker.FILE_PICKER_RESULT, "/tmp/sync"),
            )
            awaitCondition { syncWorkCount() == syncBefore + 1 }
            val syncInput = newWorkInput(SyncWorker::class.java.name, syncIdsBefore)
            val taskJson = org.json.JSONObject(checkNotNull(syncInput.getString(SyncWorker.TASK_EPHEMERAL)))
            assertEquals("drive", taskJson.getString("remoteId"))
            assertEquals("//drive", taskJson.getString("remotePath"))
            assertEquals("/tmp/sync", taskJson.getString("localPath"))
            assertEquals(1, taskJson.getInt("direction"))
            assertEquals(1, vm.state.value.syncDirection)
            assertEquals("//drive", vm.state.value.syncRemotePath)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun goToHomeResetsToRootClearsSearchAndPersistsNonDefaultChoice() {
        val sftpRemote = RemoteItem("remote", "sftp")
        val (controller, fragment) = launchExplorer(launchRemote = sftpRemote)
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            idleMain()
            fragment.onHomeClicked(isSetAsDefault = true)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            assertEquals("//remote", vm.state.value.currentPath)
            assertEquals(listOf("remote:"), listingTargets())
            assertFalse(vm.state.value.startAtRoot)
            val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
            assertTrue(prefs.getBoolean(activity.getString(R.string.pref_key_go_to_default_set), false))
            assertFalse(prefs.getBoolean(activity.getString(R.string.pref_key_start_at_root), true))

            vm.onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
            awaitCondition { vm.state.value.searchMode }
            vm.onEvent(ExplorerEvent.SearchQueryChanged("missing"))
            awaitCondition { vm.state.value.searchString == "missing" }
            val callsBefore = listingCalls.get()
            fragment.onHomeClicked(isSetAsDefault = false)
            awaitCondition {
                vm.state.value.initialized &&
                    !vm.state.value.loading &&
                    !vm.state.value.searchMode
            }
            assertEquals("//remote", vm.state.value.currentPath)
            assertEquals(callsBefore + 1, listingCalls.get())
            idleMain()
            awaitComposeCondition(activity) {
                !hasTopBarTag(activity, R.id.search_bar) &&
                    !hasTopBarTag(activity, R.id.search_field) &&
                    hasTopBarTag(activity, R.id.searchButton)
            }
            assertFalse(hasTopBarTag(activity, R.id.search_bar))
            assertFalse(prefs.getBoolean(activity.getString(R.string.pref_key_go_to_default_set), true))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun emptyTrashConfirmationRunsOnceAcrossRotation() {
        val (controller, fragment) = launchExplorer()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            cleanupWait = {
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            fragment.onOptionsItemSelected(RoboMenuItem(R.id.action_empty_trash))
            awaitCondition { ShadowDialog.getLatestDialog() is AlertDialog }
            (ShadowDialog.getLatestDialog() as AlertDialog)
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .performClick()
            awaitCondition { entered.count == 0L }
            assertEquals(1, commands.count { it.contains("cleanup") })
            assertTrue(snapshotCommands().single { it.contains("cleanup") }.contains("drive:"))

            controller.recreate()
            idleMain()
            val restoredFragment =
                controller.get().supportFragmentManager.findFragmentByTag(TAG) as FileExplorerFragment
            assertTrue(restoredFragment !== fragment)
            val restoredVm = viewModelOf(restoredFragment)
            Thread.sleep(25)
            idleMain()
            assertEquals(1, commands.count { it.contains("cleanup") })

            release.countDown()
            awaitCondition {
                commands.count { it.contains("cleanup") } == 1 &&
                    restoredVm.state.value.initialized
            }
            Thread.sleep(25)
            idleMain()
            assertEquals(1, commands.count { it.contains("cleanup") })
        } finally {
            release.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun broadcastSecondPathRefreshesCurrentDirectory() {
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val callsBefore = listingCalls.get()
            val manager = LocalBroadcastManager.getInstance(activity)
            val action = activity.getString(R.string.background_service_broadcast)
            val remoteExtra = activity.getString(R.string.background_service_broadcast_data_remote)
            val path2Extra = activity.getString(R.string.background_service_broadcast_data_path2)
            manager.sendBroadcastSync(
                Intent(action)
                    .putExtra(remoteExtra, remote.name)
                    .putExtra(path2Extra, "//drive"),
            )
            awaitCondition {
                listingCalls.get() == callsBefore + 1 &&
                    !vm.state.value.loading
            }
            assertEquals(1, listingCalls.get() - callsBefore)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun freshSftpDefersListingUntilGoToRootChoiceAndPersistsPreference() {
        val sftpRemote = RemoteItem("remote", "sftp")
        val (controller, fragment) = launchExplorer(launchRemote = sftpRemote)
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            idleMain()
            assertEquals(0, listingCalls.get())
            assertNotNull(fragment.childFragmentManager.findFragmentByTag("go to dialog"))
            assertEquals("sftp", activity.title.toString())

            fragment.onRootClicked(isSetAsDefault = true)
            awaitCondition {
                vm.state.value.initialized && !vm.state.value.loading
            }
            assertEquals(1, listingCalls.get())
            assertEquals(listOf("remote:/"), listingTargets())
            assertTrue(vm.state.value.startAtRoot)
            val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
            assertTrue(prefs.getBoolean(activity.getString(R.string.pref_key_go_to_default_set), false))
            assertTrue(prefs.getBoolean(activity.getString(R.string.pref_key_start_at_root), false))
            (fragment.childFragmentManager.findFragmentByTag("go to dialog") as? DialogFragment)
                ?.dismissAllowingStateLoss()
            idleMain()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun setGoToRootPreference() {
        PreferenceManager
            .getDefaultSharedPreferences(application)
            .edit()
            .putBoolean(application.getString(R.string.pref_key_go_to_default_set), true)
            .putBoolean(application.getString(R.string.pref_key_start_at_root), true)
            .commit()
    }

    private fun queueSyncFromPickerAndReadTask(activity: FileExplorerHostActivity): org.json.JSONObject {
        awaitCondition { ShadowDialog.getLatestDialog() is AlertDialog }
        val syncDialog = ShadowDialog.getLatestDialog() as AlertDialog
        syncDialog.listView.performItemClick(null, 0, 0)
        idleMain()
        val syncPicker = checkNotNull(shadowOf(activity).nextStartedActivityForResult)
        assertEquals(FilePicker::class.java.name, syncPicker.intent.component?.className)
        val syncBefore = syncWorkCount()
        val syncIdsBefore = workIds(SyncWorker::class.java.name)
        shadowOf(activity).receiveResult(
            syncPicker.intent,
            Activity.RESULT_OK,
            Intent().putExtra(FilePicker.FILE_PICKER_RESULT, "/tmp/sync"),
        )
        awaitCondition { syncWorkCount() == syncBefore + 1 }
        val syncInput = newWorkInput(SyncWorker::class.java.name, syncIdsBefore)
        return org.json.JSONObject(checkNotNull(syncInput.getString(SyncWorker.TASK_EPHEMERAL)))
    }

    @Test
    fun persistedStartAtRootPreferenceDoesNotApplyToNonSftpExplorer() {
        setGoToRootPreference()
        val (controller, fragment) = launchExplorer()
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            assertFalse(vm.state.value.startAtRoot)
            assertEquals(listOf("drive:"), listingTargets())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun sftpRootModeListsRootAndChildrenWithAbsoluteTargets() {
        setGoToRootPreference()
        listingOverride = { target ->
            if (target == "drive:/") {
                """[{"Path":"folder","Name":"folder","Size":0,""" +
                    """"ModTime":"2026-06-01T00:00:00Z","IsDir":true,""" +
                    """"MimeType":"inode/directory"},""" +
                    """{"Path":"drive","Name":"drive","Size":0,""" +
                    """"ModTime":"2026-06-01T00:00:00Z","IsDir":true,""" +
                    """"MimeType":"inode/directory"}]"""
            } else {
                null
            }
        }
        val (controller, fragment) = launchExplorer(launchRemote = RemoteItem("drive", "sftp"))
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            assertEquals(listOf("drive:/"), listingTargets())
            val sameNamed = item(vm.state.value.items, "drive")
            assertEquals("/drive", sameNamed.path)
            val folder = item(vm.state.value.items, "folder")
            assertEquals("/folder", folder.path)

            fragment.onItemClicked(
                sameNamed,
                vm.state.value.items
                    .indexOf(sameNamed),
            )
            awaitCondition {
                vm.state.value.currentPath == "/drive" &&
                    vm.state.value.initialized &&
                    !vm.state.value.loading
            }
            assertEquals(listOf("drive:/", "drive:/drive"), listingTargets())

            assertTrue(fragment.onBackButtonPressed())
            awaitCondition {
                vm.state.value.currentPath == "//drive" &&
                    vm.state.value.initialized &&
                    !vm.state.value.loading
            }
            fragment.onItemClicked(
                folder,
                vm.state.value.items
                    .indexOf(folder),
            )
            awaitCondition {
                vm.state.value.currentPath == "/folder" &&
                    vm.state.value.initialized &&
                    !vm.state.value.loading
            }
            assertEquals(listOf("drive:/", "drive:/drive", "drive:/folder"), listingTargets())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun sftpRootModeToolbarSyncQueuesVersionedAbsoluteRootTarget() {
        setGoToRootPreference()
        val (controller, fragment) = launchExplorer(launchRemote = RemoteItem("drive", "sftp"))
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            fragment.onOptionsItemSelected(RoboMenuItem(R.id.action_sync))
            val taskJson = queueSyncFromPickerAndReadTask(activity)
            assertEquals("drive", taskJson.getString("remoteId"))
            assertEquals("/tmp/sync", taskJson.getString("localPath"))
            val target = taskJson.getJSONObject("syncTarget")
            assertEquals(1, target.getInt("version"))
            assertEquals("drive", target.getString("remoteName"))
            assertTrue(target.getBoolean("rootMode"))
            assertEquals(0, target.getJSONArray("relativeSegments").length())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun sftpRootModeFolderMenuSyncQueuesAbsoluteChildTarget() {
        setGoToRootPreference()
        val (controller, fragment) = launchExplorer(launchRemote = RemoteItem("drive", "sftp"))
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val folder = item(vm.state.value.items, "folder")
            assertEquals("/folder", folder.path)
            fragment.onFileOptionsClicked(fragment.requireView(), folder)
            idleMain()
            clickFileMenuAction(activity, R.id.action_sync)
            val taskJson = queueSyncFromPickerAndReadTask(activity)
            val target = taskJson.getJSONObject("syncTarget")
            assertEquals(1, target.getInt("version"))
            assertEquals("drive", target.getString("remoteName"))
            assertTrue(target.getBoolean("rootMode"))
            val segments = target.getJSONArray("relativeSegments")
            assertEquals(1, segments.length())
            assertEquals("folder", segments.getString(0))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun sftpRootModeSameNamedChildQueuesChildTargetFromSelectedItemAndFolderMenus() {
        setGoToRootPreference()
        listingOverride = { target ->
            when (target) {
                "drive:/" -> {
                    """[{"Path":"drive","Name":"drive","Size":0,""" +
                        """"ModTime":"2026-06-01T00:00:00Z","IsDir":true,""" +
                        """"MimeType":"inode/directory"}]"""
                }

                "drive:/drive" -> {
                    "[]"
                }

                else -> {
                    null
                }
            }
        }
        val (controller, fragment) = launchExplorer(launchRemote = RemoteItem("drive", "sftp"))
        val activity = controller.get()
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            val sameNamed = item(vm.state.value.items, "drive")
            assertEquals("/drive", sameNamed.path)

            fragment.onFileOptionsClicked(fragment.requireView(), sameNamed)
            idleMain()
            clickFileMenuAction(activity, R.id.action_sync)
            val selectedItemTask = queueSyncFromPickerAndReadTask(activity)
            assertEquals("/drive", selectedItemTask.getString("remotePath"))
            val selectedTarget = selectedItemTask.getJSONObject("syncTarget")
            assertEquals(1, selectedTarget.getInt("version"))
            assertEquals("drive", selectedTarget.getString("remoteName"))
            assertTrue(selectedTarget.getBoolean("rootMode"))
            val selectedSegments = selectedTarget.getJSONArray("relativeSegments")
            assertEquals(1, selectedSegments.length())
            assertEquals("drive", selectedSegments.getString(0))

            fragment.onItemClicked(
                sameNamed,
                vm.state.value.items
                    .indexOf(sameNamed),
            )
            awaitCondition {
                vm.state.value.currentPath == "/drive" &&
                    vm.state.value.initialized &&
                    !vm.state.value.loading
            }
            fragment.onOptionsItemSelected(RoboMenuItem(R.id.action_sync))
            val folderMenuTask = queueSyncFromPickerAndReadTask(activity)
            assertEquals("/drive", folderMenuTask.getString("remotePath"))
            val folderTarget = folderMenuTask.getJSONObject("syncTarget")
            assertEquals(1, folderTarget.getInt("version"))
            assertEquals("drive", folderTarget.getString("remoteName"))
            assertTrue(folderTarget.getBoolean("rootMode"))
            val folderSegments = folderTarget.getJSONArray("relativeSegments")
            assertEquals(1, folderSegments.length())
            assertEquals("drive", folderSegments.getString(0))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun sftpRootModeSyncTargetSurvivesProcessDeathRestore() {
        setGoToRootPreference()
        val (controller, fragment) = launchExplorer(launchRemote = RemoteItem("drive", "sftp"))
        val activity = controller.get()
        var nextController: ActivityController<FileExplorerHostActivity>? = null
        try {
            val vm = viewModelOf(fragment)
            awaitCondition { vm.state.value.initialized && !vm.state.value.loading }
            vm.onEvent(ExplorerEvent.SyncRequested("/folder"))
            vm.onEvent(ExplorerEvent.SyncDirectionSelected(1))
            val savedState = Bundle()
            controller.saveInstanceState(savedState)
            controller.pause().stop().destroy()

            val (restoredController, restoredFragment) = launchExplorer(savedState = savedState)
            nextController = restoredController
            val restoredVm = viewModelOf(restoredFragment)
            idleMain()
            assertEquals("/folder", restoredVm.state.value.syncRemotePath)
            assertEquals(1, restoredVm.state.value.syncDirection)
            assertNotNull(restoredVm.state.value.syncTarget)
            val syncBefore = syncWorkCount()
            val syncIdsBefore = workIds(SyncWorker::class.java.name)
            restoredVm.onEvent(ExplorerEvent.SyncDestinationSelected("/tmp/sync"))
            awaitCondition { syncWorkCount() == syncBefore + 1 }
            val restoredActivity = restoredController.get()
            val syncInput = newWorkInput(SyncWorker::class.java.name, syncIdsBefore)
            val taskJson = org.json.JSONObject(checkNotNull(syncInput.getString(SyncWorker.TASK_EPHEMERAL)))
            val target = taskJson.getJSONObject("syncTarget")
            assertEquals("drive", target.getString("remoteName"))
            assertTrue(target.getBoolean("rootMode"))
            assertEquals("folder", target.getJSONArray("relativeSegments").getString(0))
            assertNotNull(restoredActivity)
        } finally {
            nextController?.pause()?.stop()?.destroy()
            if (nextController == null) {
                controller.pause().stop().destroy()
            }
        }
    }

    private companion object {
        const val TAG = "explorer"
        const val HOST_TITLE = "Remotes"
    }
}
