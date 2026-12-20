package ca.pkay.rcloneexplorer.shell

import android.Manifest
import android.app.Application
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.accessibility.AccessibilityNodeProvider
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.AppContainer
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Fragments.FileExplorerFragment
import ca.pkay.rcloneexplorer.Fragments.LogFragment
import ca.pkay.rcloneexplorer.Fragments.RemotesFragment
import ca.pkay.rcloneexplorer.Fragments.TasksFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteRepository
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.dialogs.clickableWithText
import ca.pkay.rcloneexplorer.dialogs.idleMainAndCompose
import ca.pkay.rcloneexplorer.dialogs.setEditableText
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.latestToastText
import ca.pkay.rcloneexplorer.process.ProcessExecutor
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
import java.io.File
import java.util.concurrent.TimeUnit
import ca.pkay.rcloneexplorer.dialogs.semanticsNodes as dialogSemanticsNodes

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@Suppress("LargeClass")
class MainActivityShellRestorationTest {
    private val application: RoundSyncApplication
        get() = ApplicationProvider.getApplicationContext()
    private val context: Context get() = application
    private val preferences
        get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val configFile: File get() = File(context.filesDir, "rclone.conf")
    private val controllers = mutableListOf<ActivityController<MainActivity>>()
    private var remoteRepositoryRestore: (() -> Unit)? = null
    private var rcloneInstallation: TestRcloneInstallation? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        configFile.delete()
        ShadowDialog.reset()
        preferences
            .edit()
            .clear()
            .putBoolean("intro_v1_12_0_completed", true)
            .putBoolean("intro_v2_5_2_completed", true)
            .putBoolean(context.getString(R.string.pref_key_refresh_local_aliases), false)
            .putBoolean(context.getString(R.string.pref_key_app_updates), false)
            .putInt(context.getString(R.string.pref_key_version_code), BuildConfig.VERSION_CODE / 10)
            .putString(context.getString(R.string.pref_key_version_name), BuildConfig.VERSION_NAME)
            .commit()
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        injectRemoteRepository(emptyList())
        try {
            WorkManager.initialize(
                context,
                Configuration.Builder().setExecutor { it.run() }.build(),
            )
        } catch (e: IllegalStateException) {
            Log.d("MainActivityShellRestorationTest", "WorkManager already initialized", e)
        }
    }

    @After
    fun tearDown() {
        controllers.toList().forEach { controller ->
            runCatching { controller.pause().stop().destroy() }
        }
        controllers.clear()
        remoteRepositoryRestore?.invoke()
        remoteRepositoryRestore = null
        rcloneInstallation?.close()
        rcloneInstallation = null
        configFile.delete()
        ShadowDialog.reset()
    }

    private fun injectRemoteRepository(remotes: List<RemoteItem>) {
        val container = application.container
        val field = AppContainer::class.java.getDeclaredField("remoteRepository\$delegate")
        field.isAccessible = true
        if (remoteRepositoryRestore == null) {
            val originalDelegate = field.get(container)
            remoteRepositoryRestore = { field.set(container, originalDelegate) }
        }
        field.set(container, lazyOf(RemoteRepository { remotes }))
    }

    private fun installTestRclone() {
        val rclone = Rclone(context, ProcessExecutor { _, _ -> TestProcess(exitCode = 0) })
        rcloneInstallation = installTestRclone(application, rclone)
    }

    private fun launch(
        action: String? = null,
        savedState: Bundle? = null,
        shortcutRemoteName: String? = null,
    ): ActivityController<MainActivity> {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                if (action != null) this.action = action
                if (shortcutRemoteName != null) {
                    putExtra(AppShortcutsHelper.APP_SHORTCUT_REMOTE_NAME, shortcutRemoteName)
                }
            }
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent)
        controllers += controller
        return if (savedState == null) controller.setup() else controller.setup(savedState)
    }

    private fun destroy(controller: ActivityController<MainActivity>) {
        if (controllers.remove(controller)) {
            controller.pause().stop().destroy()
        }
    }

    private fun waitFor(
        description: String,
        timeoutMillis: Long = 5_000,
        diagnostics: () -> String = { "" },
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            flushComposeTasks(4)
            if (condition()) return
            if (System.nanoTime() >= deadline) break
            Thread.sleep(5)
        }
        assertTrue("$description [${diagnostics()}]", condition())
    }

    private fun deliverNewIntent(
        activity: MainActivity,
        action: String,
    ) {
        val method = MainActivity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java)
        method.isAccessible = true
        method.invoke(activity, Intent(context, MainActivity::class.java).setAction(action))
    }

    private fun settleMain(tasks: Int = 24) {
        flushComposeTasks(tasks)
    }

    /**
     * Robolectric does not run ViewRoot draw traversals, so DrawerLayout's
     * computeScroll-driven settling animation must be pumped explicitly.
     */
    private fun settleDrawerLayout(
        drawer: DrawerLayout,
        frames: Int = 40,
    ) {
        repeat(frames) {
            drawer.computeScroll()
            flushComposeTasks(1)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun clickDrawerItem(
        activity: MainActivity,
        id: Int,
    ) {
        val drawer = activity.findViewById<ComposeView>(R.id.shell_drawer)
        waitFor("drawer item $id did not render") { drawer.findTagged(id) != null }
        assertTrue(drawer.findTagged(id)!!.click())
    }

    private fun clickPinnedRemote(
        activity: MainActivity,
        name: String,
    ) {
        val drawer = activity.findViewById<ComposeView>(R.id.shell_drawer)

        fun remoteNode() =
            drawer.semanticsNodes(merged = true).firstOrNull {
                it.hasText(name) && it.config.contains(SemanticsProperties.Selected)
            }

        waitFor("pin $name did not render") { remoteNode() != null }
        assertTrue(remoteNode()!!.click())
    }

    private fun selectedDrawerText(activity: MainActivity): String? {
        val drawer = activity.findViewById<ComposeView>(R.id.shell_drawer)
        return drawer
            .semanticsNodes(merged = true)
            .firstOrNull {
                it.config.contains(SemanticsProperties.Selected) &&
                    it.config[SemanticsProperties.Selected] &&
                    it.textValues().isNotEmpty()
            }?.textValues()
            ?.firstOrNull()
    }

    private fun RemoteItem.pinned(): RemoteItem = apply { setDrawerPinned(true) }

    private fun writeEncryptedConfig() {
        configFile.writeText(
            "# Encrypted rclone configuration File\n\nRCLONE_ENCRYPT_V0:\n" +
                Base64.encodeToString(
                    ByteArray(64) { index -> (index + 1).toByte() },
                    Base64.NO_WRAP,
                ),
        )
    }

    private fun installDecryptingTestRclone() {
        val rclone =
            Rclone(
                context,
                ProcessExecutor { _, env ->
                    val password =
                        env
                            .firstOrNull { it.startsWith("RCLONE_CONFIG_PASS=") }
                            ?.substringAfter('=')
                    if (password == "secret") {
                        TestProcess(
                            exitCode = 0,
                            outputText = "[decrypted]\ntype = local\n",
                        )
                    } else {
                        TestProcess(
                            exitCode = 1,
                            errorText = "unable to decrypt configuration: incorrect password",
                        )
                    }
                },
            )
        rcloneInstallation = installTestRclone(application, rclone)
    }

    private fun assertLockedAccessibility(
        activity: MainActivity,
        drawer: DrawerLayout,
    ) {
        val shellRoot = drawer.getChildAt(0)
        val shellChrome = activity.findViewById<View>(R.id.shell_content)
        val legacyChrome = activity.findViewById<View>(R.id.legacy_shell_compat)
        val shellDrawer = activity.findViewById<View>(R.id.shell_drawer)

        assertEquals(
            "Covered shell chrome must be hidden while the locked overlay is visible",
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
            shellChrome.importantForAccessibility,
        )
        assertHiddenFromAccessibility(shellChrome, "Locked shell chrome")
        assertEquals(
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
            legacyChrome.importantForAccessibility,
        )
        assertHiddenFromAccessibility(legacyChrome, "Locked legacy chrome")
        assertEquals(
            "Closed drawer must stay hidden while the locked overlay is visible",
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
            shellDrawer.importantForAccessibility,
        )
        assertHiddenFromAccessibility(shellDrawer, "Locked drawer")
        assertEquals(
            "The shared shell root must stay accessible so the overlay is not hidden",
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO,
            shellRoot.importantForAccessibility,
        )
        assertNull(
            "The shared shell root must not replace its accessibility provider while locked",
            shellRoot.accessibilityNodeProvider,
        )
    }

    private fun pendingPasswordDialog(activity: MainActivity): Pair<InputDialog, Dialog>? {
        val fragment =
            activity.supportFragmentManager.findFragmentByTag("input dialog") as? InputDialog
        val dialog = fragment?.dialog
        return if (fragment != null && dialog != null) fragment to dialog else null
    }

    private fun assertHiddenFromAccessibility(
        host: View,
        description: String,
    ) {
        val provider = host.accessibilityNodeProvider
        assertNotNull("$description must expose a hidden accessibility provider", provider)
        val hostNode = provider!!.createAccessibilityNodeInfo(AccessibilityNodeProvider.HOST_VIEW_ID)
        assertNotNull("$description must expose a host node", hostNode)
        assertEquals("$description must not expose descendants", 0, hostNode!!.childCount)
        assertFalse("$description must not be visible to accessibility", hostNode.isVisibleToUser)
        assertFalse("$description must not be clickable", hostNode.isClickable)
        assertNull("$description must not expose text", hostNode.text)
        assertNull("$description must not expose a content description", hostNode.contentDescription)
        assertNull(
            "$description must not expose virtual children",
            provider.createAccessibilityNodeInfo(0),
        )
    }

    @Test
    fun topLevelDestinationSelectionSurvivesProcessRecreation() {
        val firstController = launch()
        val firstActivity = firstController.get()
        waitFor("startup content did not settle") {
            selectedDrawerText(firstActivity) == firstActivity.getString(R.string.remotes)
        }

        clickDrawerItem(firstActivity, R.id.nav_logs)
        waitFor(
            "log destination did not appear",
            diagnostics = {
                val fragment = firstActivity.supportFragmentManager.findFragmentById(R.id.flFragment)
                "fragment=${fragment?.javaClass?.simpleName} drawer=${selectedDrawerText(firstActivity)} " +
                    "checked=${firstActivity.currentDrawerSelectionId()} title=${firstActivity.title}"
            },
        ) {
            firstActivity.supportFragmentManager.findFragmentById(R.id.flFragment) is LogFragment &&
                firstActivity.getString(R.string.logFragment) == selectedDrawerText(firstActivity)
        }
        assertEquals(R.id.nav_logs, firstActivity.currentDrawerSelectionId())
        assertEquals(
            firstActivity.getString(R.string.logFragment),
            selectedDrawerText(firstActivity),
        )

        val savedState = Bundle()
        firstController.saveInstanceState(savedState)
        destroy(firstController)
        assertEquals("LOGS", savedState.getString("shell_destination"))
        assertEquals(R.id.nav_logs, savedState.getInt("shell_drawer_selection", -1))

        val restoredController = launch(savedState = savedState)
        val restoredActivity = restoredController.get()
        waitFor("restored log destination did not settle") {
            restoredActivity.supportFragmentManager.findFragmentById(R.id.flFragment) is LogFragment &&
                restoredActivity.currentDrawerSelectionId() == R.id.nav_logs
        }
        assertEquals(
            R.id.nav_logs,
            restoredActivity.currentDrawerSelectionId(),
        )
        waitFor("Compose drawer did not show restored log selection") {
            selectedDrawerText(restoredActivity) == restoredActivity.getString(R.string.logFragment)
        }
    }

    @Test
    fun pinnedRemoteSelectionRestoresByIdentityWhenMenuIdsAreReassigned() {
        injectRemoteRepository(listOf(RemoteItem("beta", "drive").pinned()))
        val firstController = launch()
        val firstActivity = firstController.get()
        clickPinnedRemote(firstActivity, "beta")
        waitFor(
            "pinned remote did not become selected",
            diagnostics = {
                "checked=${firstActivity.currentDrawerSelectionId()} drawer=${selectedDrawerText(firstActivity)}"
            },
        ) {
            firstActivity.currentDrawerSelectionId() == 2 &&
                selectedDrawerText(firstActivity) == "beta"
        }

        val savedState = Bundle()
        firstController.saveInstanceState(savedState)
        destroy(firstController)
        assertEquals("EXPLORER", savedState.getString("shell_destination"))
        assertEquals(2, savedState.getInt("shell_drawer_selection", -1))
        assertEquals("beta", savedState.getString("shell_drawer_selection_remote"))

        injectRemoteRepository(
            listOf(
                RemoteItem("alpha", "drive").pinned(),
                RemoteItem("beta", "drive").pinned(),
            ),
        )
        val restoredController = launch(savedState = savedState)
        val restoredActivity = restoredController.get()
        waitFor("reassigned pinned remote selection did not settle") {
            restoredActivity.currentPinnedRemoteIds() == listOf(2, 3) &&
                restoredActivity.currentDrawerSelectionId() == 3 &&
                selectedDrawerText(restoredActivity) == "beta"
        }
        assertEquals(3, restoredActivity.currentDrawerSelectionId())
        assertEquals("beta", selectedDrawerText(restoredActivity))
        assertFalse(
            "alpha must not be marked selected",
            restoredActivity
                .findViewById<ComposeView>(R.id.shell_drawer)
                .semanticsNodes(merged = true)
                .any {
                    it.hasText("alpha") &&
                        it.config.contains(SemanticsProperties.Selected) &&
                        it.config[SemanticsProperties.Selected]
                },
        )
        assertNotNull(restoredActivity.supportFragmentManager.findFragmentById(R.id.flFragment))
    }

    @Test
    fun shortcutLaunchOpensMatchingRemoteExplorer() {
        injectRemoteRepository(listOf(RemoteItem("beta", "drive").pinned()))
        val controller = launch(shortcutRemoteName = "beta")
        val activity = controller.get()

        waitFor("shortcut launch did not open the matching remote explorer") {
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is FileExplorerFragment
        }
        assertFalse(activity.isFinishing)
        assertFalse(
            activity.findViewById<DrawerLayout>(R.id.drawer_layout).isDrawerOpen(GravityCompat.START),
        )
    }

    @Test
    fun missingShortcutRemoteShowsErrorAndFinishesActivity() {
        injectRemoteRepository(listOf(RemoteItem("other", "drive")))
        val controller = launch(shortcutRemoteName = "deleted")
        val activity = controller.get()

        waitFor("missing shortcut did not finish the activity") { activity.isFinishing }
        settleMain()
        assertEquals(activity.getString(R.string.remote_not_found), latestToastText())
        assertFalse(
            "Missing shortcut must not open an explorer",
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is FileExplorerFragment,
        )
    }

    @Test
    fun pinnedRemoteDrawerUsesRenamedRemotePreference() {
        preferences
            .edit()
            .putStringSet(context.getString(R.string.pref_key_renamed_remotes), setOf("beta"))
            .putString(context.getString(R.string.pref_key_renamed_remote_prefix, "beta"), "Beta Alias")
            .commit()
        injectRemoteRepository(listOf(RemoteItem("beta", "drive").pinned()))
        val controller = launch()
        val activity = controller.get()
        val drawer = activity.findViewById<ComposeView>(R.id.shell_drawer)

        waitFor("renamed pinned remote did not render in the drawer") {
            drawer.semanticsNodes(merged = true).any { it.hasText("Beta Alias") }
        }
    }

    @Test
    fun explorerBackAndLeavingExplorerKeepSearchChromeContract() {
        injectRemoteRepository(listOf(RemoteItem("beta", "drive").pinned()))
        val controller = launch()
        val activity = controller.get()
        clickPinnedRemote(activity, "beta")
        waitFor("explorer did not select pinned remote") {
            activity.currentDrawerSelectionId() == 2 &&
                selectedDrawerText(activity) == "beta" &&
                !activity.findViewById<DrawerLayout>(R.id.drawer_layout).isDrawerOpen(GravityCompat.START)
        }
        val topBar = activity.findViewById<ComposeView>(R.id.shell_top_bar)
        waitFor("explorer search button did not appear") {
            topBar.findTagged(R.id.searchButton) != null
        }
        topBar.findTagged(R.id.searchButton)!!.click()
        waitFor("search bar did not open") {
            topBar.findTagged(R.id.search_field) != null
        }

        activity.onBackPressedDispatcher.onBackPressed()
        waitFor("back did not exit explorer search") {
            topBar.findTagged(R.id.search_field) == null
        }
        waitFor("search button disappeared after consumed explorer back") {
            topBar.findTagged(R.id.searchButton) != null
        }

        topBar.findTagged(R.id.searchButton)!!.click()
        waitFor("search bar did not reopen") {
            topBar.findTagged(R.id.search_field) != null
        }
        clickDrawerItem(activity, R.id.nav_remotes)
        waitFor("remotes destination did not settle after leaving explorer") {
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is RemotesFragment &&
                activity.currentDrawerSelectionId() == R.id.nav_remotes &&
                selectedDrawerText(activity) == activity.getString(R.string.remotes) &&
                topBar.findTagged(R.id.search_field) == null &&
                topBar.findTagged(R.id.searchButton) == null
        }
    }

    @Test
    fun coldStartAppliesInitialContentAndPersistsVersionAfterResume() {
        preferences
            .edit()
            .putInt(context.getString(R.string.pref_key_version_code), 0)
            .putString(context.getString(R.string.pref_key_version_name), "0.0")
            .commit()

        val controller = launch()
        val activity = controller.get()

        waitFor("cold start did not persist upgraded version after resume") {
            preferences.getInt(context.getString(R.string.pref_key_version_code), -1) ==
                BuildConfig.VERSION_CODE / 10 &&
                preferences.getString(context.getString(R.string.pref_key_version_name), "") ==
                BuildConfig.VERSION_NAME
        }
        waitFor("cold start shell content did not settle") {
            selectedDrawerText(activity) == activity.getString(R.string.remotes)
        }
    }

    @Test
    fun startLogLaunchActionRunsOnceAndSurvivesResumeWithoutReplay() {
        val controller = launch(MainActivity.MAIN_ACTIVITY_START_LOG)
        val activity = controller.get()
        waitFor("startup log destination did not settle") {
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is LogFragment &&
                activity.currentDrawerSelectionId() == R.id.nav_logs &&
                selectedDrawerText(activity) == activity.getString(R.string.logFragment)
        }
        clickDrawerItem(activity, R.id.nav_remotes)
        waitFor("remotes destination did not settle before resume") {
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is RemotesFragment &&
                activity.currentDrawerSelectionId() == R.id.nav_remotes &&
                selectedDrawerText(activity) == activity.getString(R.string.remotes)
        }

        controller.pause().resume()
        settleMain()

        assertTrue(
            "Resume replayed START_LOG",
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is RemotesFragment,
        )
        assertEquals(R.id.nav_remotes, activity.currentDrawerSelectionId())
        assertEquals(activity.getString(R.string.remotes), selectedDrawerText(activity))
    }

    @Test
    fun onNewIntentStartLogDispatchesOnceAndDoesNotReplayOnResume() {
        val controller = launch()
        val activity = controller.get()
        waitFor("startup remotes did not settle") {
            selectedDrawerText(activity) == activity.getString(R.string.remotes)
        }

        deliverNewIntent(activity, MainActivity.MAIN_ACTIVITY_START_LOG)
        waitFor("onNewIntent log destination did not settle") {
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is LogFragment &&
                activity.currentDrawerSelectionId() == R.id.nav_logs &&
                selectedDrawerText(activity) == activity.getString(R.string.logFragment)
        }
        clickDrawerItem(activity, R.id.nav_remotes)
        waitFor("remotes destination did not settle after log") {
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is RemotesFragment &&
                selectedDrawerText(activity) == activity.getString(R.string.remotes)
        }
        controller.pause().resume()
        settleMain()

        assertTrue(
            "Resume replayed onNewIntent START_LOG",
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is RemotesFragment,
        )
        assertEquals(R.id.nav_remotes, activity.currentDrawerSelectionId())
    }

    @Test
    fun savedStateRestorationDoesNotReplayStartLogAction() {
        val firstController = launch(MainActivity.MAIN_ACTIVITY_START_LOG)
        val firstActivity = firstController.get()
        waitFor("startup log destination did not settle") {
            firstActivity.supportFragmentManager.findFragmentById(R.id.flFragment) is LogFragment &&
                selectedDrawerText(firstActivity) == firstActivity.getString(R.string.logFragment)
        }
        clickDrawerItem(firstActivity, R.id.nav_remotes)
        waitFor("remotes destination did not settle before save") {
            firstActivity.supportFragmentManager.findFragmentById(R.id.flFragment) is RemotesFragment &&
                selectedDrawerText(firstActivity) == firstActivity.getString(R.string.remotes)
        }
        val savedState = Bundle()
        firstController.saveInstanceState(savedState)
        destroy(firstController)
        assertEquals("REMOTES", savedState.getString("shell_destination"))

        val restoredController = launch(MainActivity.MAIN_ACTIVITY_START_LOG, savedState)
        val restoredActivity = restoredController.get()
        waitFor("restored remotes destination did not settle") {
            restoredActivity.supportFragmentManager.findFragmentById(R.id.flFragment) is RemotesFragment &&
                restoredActivity.currentDrawerSelectionId() == R.id.nav_remotes &&
                selectedDrawerText(restoredActivity) == restoredActivity.getString(R.string.remotes)
        }
        settleMain()
        assertTrue(
            "Saved-state restoration replayed START_LOG",
            restoredActivity.supportFragmentManager.findFragmentById(R.id.flFragment) is RemotesFragment,
        )
        assertEquals(
            R.id.nav_remotes,
            restoredActivity.currentDrawerSelectionId(),
        )
        assertEquals(
            restoredActivity.getString(R.string.remotes),
            selectedDrawerText(restoredActivity),
        )
    }

    @Test
    fun onNewIntentStartExportRunsOnceAndDoesNotReplayOnResume() {
        configFile.writeText("[drive]\ntype = local\n")
        installTestRclone()
        val controller = launch()
        val activity = controller.get()
        waitFor("startup remotes did not settle") {
            selectedDrawerText(activity) == activity.getString(R.string.remotes)
        }

        deliverNewIntent(activity, MainActivity.MAIN_ACTIVITY_START_EXPORT)
        val started = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("START_EXPORT did not launch create-document picker", started)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, started.intent.action)
        assertNull("START_EXPORT dispatched duplicate picker", shadowOf(activity).nextStartedActivityForResult)

        controller.pause().resume()
        settleMain()
        assertNull("Resume replayed START_EXPORT", shadowOf(activity).nextStartedActivityForResult)
    }

    @Test
    fun onNewIntentStartImportRunsOnceAndDoesNotReplayOnResume() {
        installTestRclone()
        val controller = launch()
        val activity = controller.get()
        waitFor("startup remotes did not settle") {
            selectedDrawerText(activity) == activity.getString(R.string.remotes)
        }

        deliverNewIntent(activity, MainActivity.MAIN_ACTIVITY_START_IMPORT)
        waitFor("START_IMPORT did not launch import picker") {
            shadowOf(activity).peekNextStartedActivityForResult() != null
        }
        val started = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("START_IMPORT did not launch import picker", started)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, started.intent.action)
        assertNull("START_IMPORT dispatched duplicate picker", shadowOf(activity).nextStartedActivityForResult)

        controller.pause().resume()
        settleMain()
        assertNull("Resume replayed START_IMPORT", shadowOf(activity).nextStartedActivityForResult)
    }

    @Test
    fun savedStateRestorationDoesNotReplayStartExportAction() {
        configFile.writeText("[drive]\ntype = local\n")
        installTestRclone()
        val firstController = launch(MainActivity.MAIN_ACTIVITY_START_EXPORT)
        val firstActivity = firstController.get()
        waitFor("startup export picker did not launch") {
            shadowOf(firstActivity).peekNextStartedActivityForResult() != null
        }
        val started = shadowOf(firstActivity).nextStartedActivityForResult
        assertNotNull(started)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, started.intent.action)
        val savedState = Bundle()
        firstController.saveInstanceState(savedState)
        destroy(firstController)

        val restoredController = launch(MainActivity.MAIN_ACTIVITY_START_EXPORT, savedState)
        val restoredActivity = restoredController.get()
        waitFor("restored remotes destination did not settle") {
            restoredActivity.currentDrawerSelectionId() == R.id.nav_remotes &&
                selectedDrawerText(restoredActivity) == restoredActivity.getString(R.string.remotes)
        }
        settleMain()
        assertNull(
            "Saved-state restoration replayed START_EXPORT",
            shadowOf(restoredActivity).peekNextStartedActivityForResult(),
        )
    }

    @Test
    fun composeDrawerSelectionAndNavigationIconDriveRealActivity() {
        val controller = launch()
        val activity = controller.get()
        waitFor("startup remotes did not settle") {
            selectedDrawerText(activity) == activity.getString(R.string.remotes)
        }
        val drawer = activity.findViewById<ComposeView>(R.id.shell_drawer)
        val topBar = activity.findViewById<ComposeView>(R.id.shell_top_bar)
        waitFor("tasks destination was not exposed") {
            drawer.findTagged(R.id.nav_tasks) != null
        }
        drawer.findTagged(R.id.nav_tasks)!!.click()
        waitFor("compose drawer selection did not navigate") {
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is TasksFragment &&
                activity.currentDrawerSelectionId() == R.id.nav_tasks &&
                selectedDrawerText(activity) == activity.getString(R.string.tasks) &&
                !activity.findViewById<DrawerLayout>(R.id.drawer_layout).isDrawerOpen(GravityCompat.START)
        }

        val navigationLabel = activity.getString(R.string.navigation_menu_content_description)
        waitFor("navigation button was not exposed") {
            topBar.semanticsNodes(merged = true).any {
                it.contentDescriptions().contains(navigationLabel)
            }
        }
        val navigationNode =
            topBar
                .semanticsNodes(merged = true)
                .first { it.contentDescriptions().contains(navigationLabel) }
        assertTrue(
            "navigation node has no click action",
            navigationNode.config.contains(SemanticsActions.OnClick),
        )
        val clickHandled = navigationNode.click()
        settleMain()
        settleDrawerLayout(activity.findViewById(R.id.drawer_layout))
        waitFor(
            "navigation button did not open the drawer",
            diagnostics = {
                val drawerLayout = activity.findViewById<DrawerLayout>(R.id.drawer_layout)
                val fragment =
                    activity.supportFragmentManager
                        .findFragmentById(R.id.flFragment)
                        ?.javaClass
                        ?.simpleName
                "clickHandled=$clickHandled fragment=$fragment " +
                    "drawerOpen=${drawerLayout.isDrawerOpen(GravityCompat.START)} " +
                    "drawerVisible=${drawerLayout.isDrawerVisible(GravityCompat.START)}"
            },
        ) {
            activity.findViewById<DrawerLayout>(R.id.drawer_layout).isDrawerOpen(GravityCompat.START)
        }
    }

    @Test
    fun openDrawerHidesShellContentFromAccessibilityUntilClosed() {
        val controller = launch()
        val activity = controller.get()
        waitFor("startup remotes did not settle") {
            selectedDrawerText(activity) == activity.getString(R.string.remotes)
        }
        val drawerLayout = activity.findViewById<DrawerLayout>(R.id.drawer_layout)
        val shellContent = drawerLayout.getChildAt(0)
        val shellDrawer = activity.findViewById<View>(R.id.shell_drawer)
        val bottomNav = activity.findViewById<View>(R.id.shell_bottom_nav)
        assertTrue(
            "Bottom navigation must live inside the shell content hidden while the drawer is open",
            shellContent === bottomNav.parent ||
                generateSequence(bottomNav.parent as? View) { it.parent as? View }.any { it === shellContent },
        )
        settleDrawerLayout(drawerLayout)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, shellContent.importantForAccessibility)
        assertEquals(
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
            shellDrawer.importantForAccessibility,
        )
        assertNull(shellContent.accessibilityNodeProvider)
        assertHiddenFromAccessibility(shellDrawer, "Closed drawer")

        activity.openNavigationDrawer()
        settleDrawerLayout(drawerLayout)
        waitFor("drawer did not open") {
            drawerLayout.isDrawerOpen(GravityCompat.START)
        }
        assertEquals(
            "Underlying shell (including bottom navigation) must be hidden from accessibility",
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
            shellContent.importantForAccessibility,
        )
        assertEquals(
            "Open drawer must be exposed to accessibility",
            View.IMPORTANT_FOR_ACCESSIBILITY_YES,
            shellDrawer.importantForAccessibility,
        )
        assertHiddenFromAccessibility(shellContent, "Underlying shell")
        assertNull(shellDrawer.accessibilityNodeProvider)

        drawerLayout.closeDrawer(GravityCompat.START)
        settleDrawerLayout(drawerLayout)
        waitFor("drawer did not close") {
            !drawerLayout.isDrawerOpen(GravityCompat.START)
        }
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, shellContent.importantForAccessibility)
        assertEquals(
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
            shellDrawer.importantForAccessibility,
        )
        assertNull(shellContent.accessibilityNodeProvider)
        assertHiddenFromAccessibility(shellDrawer, "Closed drawer")
    }

    @Test
    fun restoredOpenDrawerHidesShellContentFromAccessibility() {
        val firstController = launch()
        val firstActivity = firstController.get()
        waitFor("startup remotes did not settle") {
            selectedDrawerText(firstActivity) == firstActivity.getString(R.string.remotes)
        }
        val firstDrawer = firstActivity.findViewById<DrawerLayout>(R.id.drawer_layout)
        firstActivity.openNavigationDrawer()
        settleDrawerLayout(firstDrawer)
        waitFor("drawer did not open before save") {
            firstDrawer.isDrawerOpen(GravityCompat.START)
        }
        val savedState = Bundle()
        firstController.saveInstanceState(savedState)
        destroy(firstController)

        val restoredController = launch(savedState = savedState)
        val restoredActivity = restoredController.get()
        val restoredDrawer = restoredActivity.findViewById<DrawerLayout>(R.id.drawer_layout)
        settleDrawerLayout(restoredDrawer)
        waitFor("restored drawer did not reopen") {
            restoredDrawer.isDrawerOpen(GravityCompat.START)
        }
        val restoredShellContent = restoredDrawer.getChildAt(0)
        val restoredShellDrawer = restoredActivity.findViewById<View>(R.id.shell_drawer)
        waitFor("restored open drawer did not hide shell accessibility") {
            restoredShellContent.accessibilityNodeProvider != null
        }
        assertEquals(
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
            restoredShellContent.importantForAccessibility,
        )
        assertEquals(
            View.IMPORTANT_FOR_ACCESSIBILITY_YES,
            restoredShellDrawer.importantForAccessibility,
        )
        assertHiddenFromAccessibility(restoredShellContent, "Restored open drawer shell")
        assertNull(restoredShellDrawer.accessibilityNodeProvider)
    }

    @Test
    fun bottomNavigationTracksDestinationsAndHidesInExplorer() {
        injectRemoteRepository(listOf(RemoteItem("beta", "drive").pinned()))
        val controller = launch()
        val activity = controller.get()
        waitFor("bottom navigation did not appear for remotes") {
            activity.findViewById<View>(R.id.shell_bottom_nav).visibility == View.VISIBLE &&
                activity.findViewById<View>(R.id.shell_nav_rail).visibility != View.VISIBLE &&
                activity
                    .findViewById<ComposeView>(R.id.shell_bottom_nav)
                    .findTagged(R.id.shell_nav_remotes)
                    ?.config
                    ?.get(SemanticsProperties.Selected) == true
        }
        val bottomNav = activity.findViewById<ComposeView>(R.id.shell_bottom_nav)
        bottomNav.findTagged(R.id.shell_nav_tasks)!!.click()
        waitFor("bottom navigation task tab did not navigate") {
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is TasksFragment &&
                bottomNav
                    .findTagged(R.id.shell_nav_tasks)
                    ?.config
                    ?.get(SemanticsProperties.Selected) == true
        }

        clickPinnedRemote(activity, "beta")
        waitFor("bottom navigation did not hide in explorer") {
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) != null &&
                activity.findViewById<View>(R.id.shell_bottom_nav).visibility != View.VISIBLE
        }
        assertEquals(View.GONE, activity.findViewById<View>(R.id.shell_bottom_nav).visibility)

        clickDrawerItem(activity, R.id.nav_remotes)
        waitFor("bottom navigation did not return after leaving explorer") {
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is RemotesFragment &&
                activity.findViewById<View>(R.id.shell_bottom_nav).visibility == View.VISIBLE
        }
    }

    @Test
    @Suppress("LongMethod")
    fun encryptedConfigStartupShowsLockedOverlayAndCancelKeepsItLocked() {
        writeEncryptedConfig()
        val controller = launch()
        val activity = controller.get()
        val overlay = activity.findViewById<ComposeView>(R.id.locked_config)
        val drawer = activity.findViewById<DrawerLayout>(R.id.drawer_layout)

        waitFor("encrypted config startup did not show the locked overlay") {
            overlay.visibility == View.VISIBLE &&
                overlay.findTagged(R.id.locked_config) != null
        }
        waitFor("encrypted config startup did not prompt for the password") {
            pendingPasswordDialog(activity) != null
        }
        assertEquals(
            DrawerLayout.LOCK_MODE_LOCKED_CLOSED,
            drawer.getDrawerLockMode(GravityCompat.START),
        )
        assertLockedAccessibility(activity, drawer)

        val (_, dialog) = requireNotNull(pendingPasswordDialog(activity))
        idleMainAndCompose()
        val cancel =
            dialog
                .dialogSemanticsNodes(merged = true)
                .clickableWithText(activity.getString(R.string.cancel))
        assertTrue("Password cancel action missing", cancel.click())
        idleMainAndCompose()
        waitFor("Canceling the password dialog did not dismiss it") {
            activity.supportFragmentManager.findFragmentByTag("input dialog") == null
        }
        assertEquals(
            "Canceling the password prompt must leave the locked overlay visible",
            View.VISIBLE,
            overlay.visibility,
        )
        assertEquals(
            DrawerLayout.LOCK_MODE_LOCKED_CLOSED,
            drawer.getDrawerLockMode(GravityCompat.START),
        )
        assertLockedAccessibility(activity, drawer)

        activity.openNavigationDrawer()
        settleDrawerLayout(drawer)
        assertFalse(
            "The locked drawer must not open while the overlay is visible",
            drawer.isDrawerOpen(GravityCompat.START),
        )

        val savedState = Bundle()
        controller.saveInstanceState(savedState)
        destroy(controller)
        val restoredController = launch(savedState = savedState)
        val restoredActivity = restoredController.get()
        val restoredOverlay = restoredActivity.findViewById<ComposeView>(R.id.locked_config)
        val restoredDrawer = restoredActivity.findViewById<DrawerLayout>(R.id.drawer_layout)
        waitFor("Recreation did not restore the locked overlay") {
            restoredOverlay.visibility == View.VISIBLE &&
                restoredOverlay.findTagged(R.id.locked_config) != null
        }
        assertEquals(
            DrawerLayout.LOCK_MODE_LOCKED_CLOSED,
            restoredDrawer.getDrawerLockMode(GravityCompat.START),
        )
        assertLockedAccessibility(restoredActivity, restoredDrawer)
    }

    @Test
    @Suppress("LongMethod")
    fun wrongConfigPasswordReshowsPromptAndSuccessUnlocksOverlay() {
        writeEncryptedConfig()
        installDecryptingTestRclone()
        val controller = launch()
        val activity = controller.get()
        val overlay = activity.findViewById<ComposeView>(R.id.locked_config)
        val drawer = activity.findViewById<DrawerLayout>(R.id.drawer_layout)

        waitFor("Encrypted startup did not show the locked overlay") {
            overlay.visibility == View.VISIBLE &&
                overlay.findTagged(R.id.locked_config) != null
        }
        waitFor("Encrypted startup did not prompt for the password") {
            pendingPasswordDialog(activity) != null
        }
        val (firstFragment, firstDialog) = requireNotNull(pendingPasswordDialog(activity))
        idleMainAndCompose()
        firstDialog.setEditableText("wrong")
        val firstConfirm =
            firstDialog
                .dialogSemanticsNodes(merged = true)
                .clickableWithText(activity.getString(R.string.okay_confirmation))
        assertTrue("Password confirm action missing", firstConfirm.click())
        idleMainAndCompose()

        waitFor("Wrong password did not re-show the password prompt") {
            val pending = pendingPasswordDialog(activity)
            pending != null &&
                pending.first !== firstFragment &&
                pending.second.isShowing
        }
        assertEquals(
            "Wrong password must keep the locked overlay visible",
            View.VISIBLE,
            overlay.visibility,
        )
        assertEquals(
            DrawerLayout.LOCK_MODE_LOCKED_CLOSED,
            drawer.getDrawerLockMode(GravityCompat.START),
        )
        assertLockedAccessibility(activity, drawer)

        val (_, retryDialog) = requireNotNull(pendingPasswordDialog(activity))
        idleMainAndCompose()
        retryDialog.setEditableText("secret")
        val retryConfirm =
            retryDialog
                .dialogSemanticsNodes(merged = true)
                .clickableWithText(activity.getString(R.string.okay_confirmation))
        assertTrue("Retry confirm action missing", retryConfirm.click())
        idleMainAndCompose()

        waitFor("Correct password did not hide the locked overlay") {
            overlay.visibility != View.VISIBLE
        }
        waitFor("Unlocking did not restore the drawer lock mode") {
            drawer.getDrawerLockMode(GravityCompat.START) == DrawerLayout.LOCK_MODE_UNLOCKED
        }
        val shellChrome = activity.findViewById<View>(R.id.shell_content)
        val shellDrawer = activity.findViewById<View>(R.id.shell_drawer)
        waitFor("Unlocking did not restore shell accessibility") {
            shellChrome.importantForAccessibility == View.IMPORTANT_FOR_ACCESSIBILITY_AUTO &&
                shellChrome.accessibilityNodeProvider == null
        }
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, shellChrome.importantForAccessibility)
        assertNull(shellChrome.accessibilityNodeProvider)
        assertEquals(
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
            shellDrawer.importantForAccessibility,
        )
        assertHiddenFromAccessibility(shellDrawer, "Closed drawer after unlock")
    }

    @Test
    fun lockedConfigOverlayClosesOpenDrawerBlocksReopenAndRestoresDrawerMode() {
        val controller = launch()
        val activity = controller.get()
        val drawer = activity.findViewById<DrawerLayout>(R.id.drawer_layout)
        waitFor("startup remotes did not settle") {
            selectedDrawerText(activity) == activity.getString(R.string.remotes)
        }
        activity.openNavigationDrawer()
        settleDrawerLayout(drawer)
        waitFor("drawer did not open before locking") {
            drawer.isDrawerOpen(GravityCompat.START)
        }

        activity.setLockedConfigVisible(true)
        waitFor("Locked overlay did not close the open drawer") {
            !drawer.isDrawerOpen(GravityCompat.START)
        }
        assertEquals(
            DrawerLayout.LOCK_MODE_LOCKED_CLOSED,
            drawer.getDrawerLockMode(GravityCompat.START),
        )
        assertLockedAccessibility(activity, drawer)

        activity.openNavigationDrawer()
        settleDrawerLayout(drawer)
        assertFalse(
            "Drawer must stay closed while the locked overlay is visible",
            drawer.isDrawerOpen(GravityCompat.START),
        )

        clickDrawerItem(activity, R.id.nav_tasks)
        settleMain()
        assertTrue(
            "Locked shell navigation must not change the visible destination",
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is RemotesFragment,
        )
        assertEquals(activity.getString(R.string.remotes), selectedDrawerText(activity))
        assertTrue(activity.onOptionsItemSelected(RoboMenuItem(android.R.id.home)))
        settleDrawerLayout(drawer)
        assertFalse(
            "Locked home navigation must not open the drawer",
            drawer.isDrawerOpen(GravityCompat.START),
        )

        activity.setLockedConfigVisible(false)
        assertEquals(
            DrawerLayout.LOCK_MODE_UNLOCKED,
            drawer.getDrawerLockMode(GravityCompat.START),
        )
        activity.openNavigationDrawer()
        settleDrawerLayout(drawer)
        waitFor("Drawer did not reopen after the locked overlay was hidden") {
            drawer.isDrawerOpen(GravityCompat.START)
        }
    }

    @Test
    fun lockedConfigOverlayTogglesVisibilityAndUnlockActionRequestsPassword() {
        val controller = launch()
        val activity = controller.get()
        val overlay = activity.findViewById<ComposeView>(R.id.locked_config)
        assertNotNull("Locked config overlay missing", overlay)
        assertEquals(View.GONE, overlay.visibility)

        activity.setLockedConfigVisible(true)
        waitFor("locked config overlay did not become visible") {
            overlay.visibility == View.VISIBLE &&
                overlay.findTagged(R.id.locked_config) != null
        }
        val message = activity.getString(R.string.configuration_is_password_protected)
        val action = activity.getString(R.string.press_to_unlock)
        val nodes = overlay.semanticsNodes(merged = true)
        val messageNode = nodes.firstOrNull { it.hasText(message) }
        assertNotNull("Locked config message missing", messageNode)
        assertTrue(
            "Locked config message should expose heading semantics",
            messageNode!!.config.contains(SemanticsProperties.Heading),
        )
        val unlockNode = nodes.firstOrNull { it.hasText(action) }
        assertNotNull("Unlock action missing", unlockNode)
        assertTrue(unlockNode!!.click())
        waitFor("unlock action did not request the config password") {
            activity.supportFragmentManager.findFragmentByTag("input dialog") != null
        }
        assertEquals(
            "Overlay should stay visible while the password dialog is shown",
            View.VISIBLE,
            overlay.visibility,
        )

        activity.setLockedConfigVisible(false)
        assertEquals(View.GONE, overlay.visibility)
    }

    @Test
    @Config(qualifiers = "sw600dp")
    fun tabletLayoutShowsNavigationRailInsteadOfBottomBar() {
        val controller = launch()
        val activity = controller.get()
        waitFor("navigation rail did not appear on tablet") {
            activity.findViewById<View>(R.id.shell_nav_rail).visibility == View.VISIBLE &&
                activity.findViewById<View>(R.id.shell_bottom_nav).visibility != View.VISIBLE &&
                activity
                    .findViewById<ComposeView>(R.id.shell_nav_rail)
                    .findTagged(R.id.shell_nav_remotes)
                    ?.config
                    ?.get(SemanticsProperties.Selected) == true
        }
        val rail = activity.findViewById<ComposeView>(R.id.shell_nav_rail)
        rail.findTagged(R.id.shell_nav_tasks)!!.click()
        waitFor("tablet rail task tab did not navigate") {
            activity.supportFragmentManager.findFragmentById(R.id.flFragment) is TasksFragment &&
                rail
                    .findTagged(R.id.shell_nav_tasks)
                    ?.config
                    ?.get(SemanticsProperties.Selected) == true
        }
        assertEquals(View.GONE, activity.findViewById<View>(R.id.shell_bottom_nav).visibility)
    }

    @Test
    fun composeSearchClearKeepsSearchOpenForQueryAndExitsForEmptyQuery() {
        injectRemoteRepository(listOf(RemoteItem("beta", "drive").pinned()))
        val controller = launch()
        val activity = controller.get()
        clickPinnedRemote(activity, "beta")
        waitFor("explorer did not select pinned remote") {
            activity.currentDrawerSelectionId() == 2 &&
                selectedDrawerText(activity) == "beta"
        }
        val topBar = activity.findViewById<ComposeView>(R.id.shell_top_bar)
        waitFor("explorer search button did not appear") {
            topBar.findTagged(R.id.searchButton) != null
        }
        topBar.findTagged(R.id.searchButton)!!.click()
        waitFor("search bar did not open") {
            topBar.findTagged(R.id.search_field) != null
        }
        val field = topBar.findTagged(R.id.search_field)!!
        field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("report"))
        waitFor("query was not reflected in shell search") {
            val current = topBar.findTagged(R.id.search_field) ?: return@waitFor false
            current.config[SemanticsProperties.EditableText].text == "report"
        }

        topBar.findTagged(R.id.search_clear)!!.click()
        waitFor("clearing a non-empty query closed search") {
            val current = topBar.findTagged(R.id.search_field) ?: return@waitFor false
            current.config[SemanticsProperties.EditableText].text.isEmpty()
        }
        assertNotNull(
            "search bar should remain open after clearing a query",
            topBar.findTagged(R.id.search_field),
        )

        topBar.findTagged(R.id.search_clear)!!.click()
        waitFor("clearing an empty query did not exit search") {
            topBar.findTagged(R.id.search_field) == null &&
                topBar.findTagged(R.id.searchButton) != null
        }
    }
}
