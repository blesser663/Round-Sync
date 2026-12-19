package ca.pkay.rcloneexplorer.shell

import android.os.Bundle
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.appcompat.view.menu.MenuBuilder
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.TimeUnit

class ShellHostActivity : ComponentActivity() {
    lateinit var composeView: ComposeView
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        composeView = ComposeView(this)
        setContentView(composeView)
    }

    fun showContent(content: @Composable () -> Unit) {
        composeView.setContent { content() }
        composeView.flushCompose()
    }
}

internal fun AbstractComposeView.composeOwnerView(): View {
    fun find(view: View): View? =
        if (view.javaClass.methods.any { it.name == "getSemanticsOwner" }) {
            view
        } else if (view is ViewGroup) {
            (0 until view.childCount).asSequence().mapNotNull { find(view.getChildAt(it)) }.firstOrNull()
        } else {
            null
        }
    return checkNotNull(find(this)) { "Compose semantics owner view not found" }
}

internal fun AbstractComposeView.semanticsNodes(merged: Boolean = false): List<SemanticsNode> {
    val ownerView = composeOwnerView()
    val owner = ownerView.javaClass.getMethod("getSemanticsOwner").invoke(ownerView) as SemanticsOwner
    val root = if (merged) owner.rootSemanticsNode else owner.unmergedRootSemanticsNode

    fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
    return flatten(root)
}

/** Bounded frame pump that advances Compose frames without spinning on infinite animations. */
internal fun flushComposeTasks(tasks: Int = 16) {
    val looper = shadowOf(Looper.getMainLooper())
    repeat(tasks) {
        Snapshot.sendApplyNotifications()
        looper.runOneTask()
        ShadowSystemClock.advanceBy(Duration.ofMillis(16))
    }
}

internal fun AbstractComposeView.flushCompose() {
    flushComposeTasks()
}

internal fun AbstractComposeView.resourceTag(id: Int): String {
    val context = this.context
    return "${context.packageName}:id/${context.resources.getResourceEntryName(id)}"
}

internal fun SemanticsNode.testTag(): String? =
    if (config.contains(SemanticsProperties.TestTag)) config[SemanticsProperties.TestTag] else null

internal fun SemanticsNode.hasText(text: String): Boolean =
    config.contains(SemanticsProperties.Text) &&
        config[SemanticsProperties.Text].any { it.text == text }

internal fun SemanticsNode.textValues(): List<String> =
    if (config.contains(SemanticsProperties.Text)) {
        config[SemanticsProperties.Text].map { it.text }
    } else {
        emptyList()
    }

internal fun SemanticsNode.contentDescriptions(): List<String> =
    if (config.contains(SemanticsProperties.ContentDescription)) {
        config[SemanticsProperties.ContentDescription]
    } else {
        emptyList()
    }

internal fun AbstractComposeView.findTagged(
    id: Int,
    merged: Boolean = true,
): SemanticsNode? {
    val tag = resourceTag(id)
    return semanticsNodes(merged).firstOrNull { it.testTag() == tag }
}

internal fun SemanticsNode.click(): Boolean = config[SemanticsActions.OnClick].action?.invoke() == true

private fun View.forceLayoutRecursive() {
    forceLayout()
    if (this is ViewGroup) {
        for (index in 0 until childCount) {
            getChildAt(index).forceLayoutRecursive()
        }
    }
}

/** Robolectric does not run ViewRoot traversals, so force the Compose owner to place after scroll changes. */
private fun AbstractComposeView.relayoutForTest() {
    val width = measuredWidth
    val height = measuredHeight
    if (width > 0 && height > 0) {
        forceLayoutRecursive()
        measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        layout(left, top, right, bottom)
    }
}

@Suppress("LargeClass")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ComposeShellHostedTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchHost(): ShellHostActivity = Robolectric.buildActivity(ShellHostActivity::class.java).setup().get()

    @Suppress("LongParameterList")
    private fun topBarCallbacks(
        onNavigationClick: () -> Unit = {},
        onSearchButtonClick: () -> Unit = {},
        onSearchQueryChange: (String) -> Unit = {},
        onSearchClearClick: () -> Unit = {},
        onBreadcrumbClick: (String) -> Unit = {},
        onActionSelected: (Int) -> Unit = {},
    ): ShellTopBarCallbacks =
        ShellTopBarCallbacks(
            onNavigationClick = onNavigationClick,
            onSearchButtonClick = onSearchButtonClick,
            onSearchQueryChange = onSearchQueryChange,
            onSearchClearClick = onSearchClearClick,
            onBreadcrumbClick = onBreadcrumbClick,
            onActionSelected = onActionSelected,
        )

    private fun showTopBar(
        activity: ShellHostActivity,
        state: ShellChromeUiState,
        callbacks: ShellTopBarCallbacks,
    ) {
        activity.showContent {
            RoundSyncTheme(darkTheme = false) {
                MainShellTopBar(state = state, callbacks = callbacks)
            }
        }
    }

    @Test
    fun topBarExposesTitleNavigationAndSearchButtonWithStableTags() {
        val activity = launchHost()
        var navigationClicks = 0
        var searchClicks = 0
        val state =
            ShellChromeUiState(
                title = "drive",
                navigationIcon = ExplorerNavigationIcon.MENU,
                searchButtonVisible = true,
            )
        showTopBar(
            activity,
            state,
            topBarCallbacks(
                onNavigationClick = { navigationClicks++ },
                onSearchButtonClick = { searchClicks++ },
            ),
        )

        assertNotNull("toolbar resource tag missing", activity.composeView.findTagged(R.id.toolbar))
        val nodes = activity.composeView.semanticsNodes(merged = true)
        val titleNode = nodes.firstOrNull { it.hasText("drive") }
        assertNotNull("Visible title missing", titleNode)
        assertTrue(
            "Visible top bar title should expose heading semantics",
            titleNode!!.config.contains(SemanticsProperties.Heading),
        )
        val searchButton = activity.composeView.findTagged(R.id.searchButton)
        assertNotNull("searchButton resource tag missing", searchButton)
        searchButton!!.click()
        assertEquals(1, searchClicks)

        val navLabel = activity.getString(R.string.navigation_menu_content_description)
        val navNode = nodes.firstOrNull { it.contentDescriptions().contains(navLabel) }
        assertNotNull("Navigation icon description missing", navNode)
        navNode!!.click()
        assertEquals(1, navigationClicks)
    }

    @Test
    fun searchModeExposesFieldClearButtonAndDispatchesComposeActions() {
        val activity = launchHost()
        var cleared = 0
        var changedQuery: String? = null
        val state = mutableStateOf(ShellChromeUiState(title = "drive"))
        activity.showContent {
            RoundSyncTheme(darkTheme = false) {
                MainShellTopBar(
                    state = state.value,
                    callbacks =
                        topBarCallbacks(
                            onSearchQueryChange = { changedQuery = it },
                            onSearchClearClick = { cleared++ },
                        ),
                )
            }
        }
        state.value =
            state.value.copy(
                searchVisible = true,
                searchButtonVisible = false,
                searchQuery = "report",
            )
        activity.composeView.flushCompose()

        assertNotNull("search_bar tag missing", activity.composeView.findTagged(R.id.search_bar))
        val field = activity.composeView.findTagged(R.id.search_field)
        assertNotNull("search_field tag missing", field)
        assertEquals("report", field!!.config[SemanticsProperties.EditableText].text)
        val setText = field.config[SemanticsActions.SetText]
        setText.action?.invoke(AnnotatedString("reports"))
        assertEquals("reports", changedQuery)

        val clear = activity.composeView.findTagged(R.id.search_clear)
        assertNotNull("search_clear tag missing", clear)
        clear!!.click()
        assertEquals(1, cleared)
        assertNull("Hidden searchButton should not be composed", activity.composeView.findTagged(R.id.searchButton))
    }

    private class RecordingKeyboardController : SoftwareKeyboardController {
        var shows = 0
        var hides = 0

        override fun show() {
            shows++
        }

        override fun hide() {
            hides++
        }
    }

    private fun awaitComposeState(
        activity: ShellHostActivity,
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            activity.composeView.flushCompose()
            activity.composeView.relayoutForTest()
            if (System.nanoTime() >= deadline) {
                assertTrue("Timed out waiting for Compose state", condition())
            }
            Thread.sleep(5)
        }
        activity.composeView.flushCompose()
    }

    private fun SemanticsNode.isFocused(): Boolean =
        config.contains(SemanticsProperties.Focused) && config[SemanticsProperties.Focused]

    @Test
    @Suppress("LongMethod")
    fun searchFocusAndKeyboardRequestsFollowVisibleComposeState() {
        val activity = launchHost()
        val keyboard = RecordingKeyboardController()
        val state = mutableStateOf(ShellChromeUiState(title = "drive"))
        activity.showContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                RoundSyncTheme(darkTheme = false) {
                    MainShellTopBar(
                        state = state.value,
                        callbacks = topBarCallbacks(),
                    )
                }
            }
        }

        state.value =
            state.value.copy(
                searchVisible = true,
                searchButtonVisible = false,
                searchQuery = "report",
                searchFocusRequest = 1,
            )
        awaitComposeState(activity) {
            activity.composeView.findTagged(R.id.search_field)?.isFocused() == true &&
                keyboard.shows == 1
        }
        val focusedField = checkNotNull(activity.composeView.findTagged(R.id.search_field))
        assertTrue("Opening search must focus the visible field", focusedField.isFocused())
        assertEquals("Opening search must show the keyboard once", 1, keyboard.shows)
        assertEquals("Opening search must not hide the keyboard", 0, keyboard.hides)

        state.value = state.value.copy(hideKeyboardRequest = 1)
        awaitComposeState(activity) {
            activity.composeView.findTagged(R.id.search_field)?.isFocused() == false &&
                keyboard.hides == 1
        }
        val unfocusedField = checkNotNull(activity.composeView.findTagged(R.id.search_field))
        assertFalse("Hiding search keyboard must clear field focus", unfocusedField.isFocused())
        assertEquals("Hiding search keyboard must hide once", 1, keyboard.hides)
        assertEquals("Hiding search keyboard must not reshow", 1, keyboard.shows)
        assertNotNull(
            "Search field should remain visible after keyboard hide",
            activity.composeView.findTagged(R.id.search_bar),
        )

        state.value = state.value.copy(searchFocusRequest = 2)
        awaitComposeState(activity) {
            activity.composeView.findTagged(R.id.search_field)?.isFocused() == true &&
                keyboard.shows == 2
        }
        assertTrue(
            "Re-requesting focus must focus the search field again",
            checkNotNull(activity.composeView.findTagged(R.id.search_field)).isFocused(),
        )
        assertEquals("Re-requesting focus must show the keyboard again", 2, keyboard.shows)

        state.value =
            state.value.copy(
                searchVisible = false,
                searchButtonVisible = true,
                hideKeyboardRequest = 2,
            )
        awaitComposeState(activity) {
            activity.composeView.findTagged(R.id.search_field) == null &&
                activity.composeView.findTagged(R.id.searchButton) != null &&
                keyboard.hides == 2
        }
        assertNull("Closing search must remove the field", activity.composeView.findTagged(R.id.search_field))
        assertEquals("Closing search must request keyboard hide", 2, keyboard.hides)
    }

    @Test
    fun searchFieldExposesImeSearchActionAndDismissesKeyboard() {
        val activity = launchHost()
        val keyboard = RecordingKeyboardController()
        val state = mutableStateOf(ShellChromeUiState(title = "drive"))
        activity.showContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                RoundSyncTheme(darkTheme = false) {
                    MainShellTopBar(
                        state = state.value,
                        callbacks = topBarCallbacks(),
                    )
                }
            }
        }
        state.value =
            state.value.copy(
                searchVisible = true,
                searchButtonVisible = false,
                searchQuery = "report",
                searchFocusRequest = 1,
            )
        awaitComposeState(activity) {
            activity.composeView.findTagged(R.id.search_field)?.isFocused() == true &&
                keyboard.shows == 1
        }

        val field = checkNotNull(activity.composeView.findTagged(R.id.search_field))
        assertEquals(ImeAction.Search, field.config[SemanticsProperties.ImeAction])
        val imeAction = field.config[SemanticsActions.OnImeAction].action
        assertNotNull("IME search action should be available", imeAction)
        assertTrue("IME search action should be handled", imeAction!!.invoke())
        awaitComposeState(activity) {
            activity.composeView.findTagged(R.id.search_field)?.isFocused() == false &&
                keyboard.hides == 1
        }

        assertFalse(
            "IME search should clear focus from the search field",
            checkNotNull(activity.composeView.findTagged(R.id.search_field)).isFocused(),
        )
        assertEquals("IME search should hide the keyboard once", 1, keyboard.hides)
        assertNotNull(
            "IME search should keep the search field visible",
            activity.composeView.findTagged(R.id.search_bar),
        )
    }

    @Test
    fun breadcrumbRowExposesButtonsHidesSeparatorsAndSupportsClicks() {
        val activity = launchHost()
        var clickedPath: String? = null
        val crumbs =
            listOf(
                ShellBreadcrumb("drive", "//drive"),
                ShellBreadcrumb("folder", "//drive/folder"),
                ShellBreadcrumb("nested", "//drive/folder/nested"),
            )
        showTopBar(
            activity,
            ShellChromeUiState(title = "drive", breadcrumbs = crumbs),
            topBarCallbacks(onBreadcrumbClick = { clickedPath = it }),
        )

        assertNotNull(
            "breadcrumb_view tag missing",
            activity.composeView.findTagged(R.id.breadcrumb_view, merged = false),
        )
        val unmerged = activity.composeView.semanticsNodes(merged = false)
        assertTrue(
            "Decorative separators must be hidden from semantics",
            unmerged.none { it.textValues().contains("›") },
        )

        val density = activity.resources.displayMetrics.density
        val minTargetPx = 48f * density
        val crumbButtons =
            activity.composeView
                .semanticsNodes(merged = true)
                .filter {
                    it.config.contains(SemanticsProperties.Role) &&
                        it.config[SemanticsProperties.Role] == Role.Button &&
                        it.textValues().any { text -> text in setOf("drive", "folder", "nested") }
                }
        assertEquals("Expected one accessible button per crumb", crumbs.size, crumbButtons.size)
        crumbButtons.forEach { button ->
            assertTrue(
                "Crumb touch target width ${button.boundsInRoot.width}px below 48dp",
                button.boundsInRoot.width >= minTargetPx - 0.5f,
            )
            assertTrue(
                "Crumb touch target height ${button.boundsInRoot.height}px below 48dp",
                button.boundsInRoot.height >= minTargetPx - 0.5f,
            )
        }
        crumbButtons.last().click()
        assertEquals("//drive/folder/nested", clickedPath)
    }

    private fun awaitScrolledActiveCrumb(activity: ShellHostActivity): Pair<SemanticsNode?, SemanticsNode?> {
        var row = activity.composeView.findTagged(R.id.breadcrumb_view, merged = false)
        var active: SemanticsNode? = null
        repeat(40) { attempt ->
            if (attempt > 0) {
                activity.composeView.flushCompose()
                activity.composeView.relayoutForTest()
            }
            row = activity.composeView.findTagged(R.id.breadcrumb_view, merged = false)
            active =
                activity.composeView
                    .semanticsNodes(merged = true)
                    .lastOrNull {
                        it.config.contains(SemanticsProperties.Role) &&
                            it.config[SemanticsProperties.Role] == Role.Button &&
                            it.textValues().any { text -> text.startsWith("folder-") }
                    }
            if (isCrumbVisible(active, row)) return active to row
        }
        return active to row
    }

    private fun isCrumbVisible(
        active: SemanticsNode?,
        row: SemanticsNode?,
    ): Boolean =
        active != null &&
            row != null &&
            active.boundsInRoot.width > 0f &&
            active.boundsInRoot.left >= row.boundsInRoot.left - 1f &&
            active.boundsInRoot.right <= row.boundsInRoot.right + 1f

    @Test
    fun breadcrumbRowConstrainsLongTitlesAndScrollsToActiveCrumb() {
        val activity = launchHost()
        var clickedPath: String? = null
        val crumbs =
            (0 until 16).map { index ->
                ShellBreadcrumb("folder-$index", "//drive/folder-$index")
            }
        showTopBar(
            activity,
            ShellChromeUiState(title = "drive", breadcrumbs = crumbs),
            topBarCallbacks(onBreadcrumbClick = { clickedPath = it }),
        )
        activity.composeView.flushCompose()

        val (active, row) = awaitScrolledActiveCrumb(activity)
        assertNotNull("breadcrumb_view tag missing", row)
        assertNotNull("Active crumb node missing", active)
        assertTrue("Active crumb should have text", active!!.textValues().contains("folder-15"))
        assertTrue(
            "Active crumb should be scrolled into view, bounds=${active.boundsInRoot} row=${row!!.boundsInRoot}",
            isCrumbVisible(active, row),
        )
        active.click()
        assertEquals("//drive/folder-15", clickedPath)

        val longActivity = launchHost()
        val longTitle = "long-folder-name-".repeat(10)
        showTopBar(
            longActivity,
            ShellChromeUiState(
                title = "drive",
                breadcrumbs = listOf(ShellBreadcrumb(longTitle, "//drive/$longTitle")),
            ),
            topBarCallbacks(),
        )
        val density = longActivity.resources.displayMetrics.density
        val longButton =
            longActivity.composeView
                .semanticsNodes(merged = true)
                .first {
                    it.config.contains(SemanticsProperties.Role) &&
                        it.config[SemanticsProperties.Role] == Role.Button &&
                        it.textValues().any { text -> text == longTitle }
                }
        assertTrue(
            "Long crumb width ${longButton.boundsInRoot.width / density}dp exceeds 200dp text + padding",
            longButton.boundsInRoot.width <= (200f + 24f) * density + 1f,
        )
        assertTrue("Long crumb min height missing", longButton.boundsInRoot.height >= 48f * density - 0.5f)
    }

    private fun assertDrawerVisibleOptionsAndPinnedRemote(activity: ShellHostActivity) {
        val expectedTags =
            listOf(
                R.id.nav_remotes,
                R.id.nav_tasks,
                R.id.nav_trigger,
                R.id.nav_logs,
                R.id.nav_permissions,
                R.id.navSettings,
                R.id.navAbout,
            )
        expectedTags.forEach { id ->
            assertNotNull(
                "Drawer tag ${activity.composeView.resourceTag(id)} missing",
                activity.composeView.findTagged(id),
            )
        }
        assertNull("Hidden import option should not be composed", activity.composeView.findTagged(R.id.nav_import))
        assertNull("Hidden export option should not be composed", activity.composeView.findTagged(R.id.nav_export))
        assertTrue(
            "Pinned remote label missing",
            activity.composeView.semanticsNodes(merged = true).any { it.hasText("drive") },
        )
    }

    @Test
    fun drawerExposesVisibleDestinationsFooterActionsAndPinnedRemotes() {
        val activity = launchHost()
        var selectedDestination: Int? = null
        var selectedFooter: Int? = null
        val state =
            mutableStateOf(
                ShellDrawerUiState(
                    selectedItemId = R.id.nav_tasks,
                    permissionsVisible = true,
                    pinnedRemotes =
                        listOf(
                            ShellDrawerRemoteItem(2, "drive", R.drawable.ic_twotone_cloud_24),
                        ),
                ),
            )
        activity.showContent {
            RoundSyncTheme(darkTheme = false) {
                MainShellDrawer(
                    state = state.value,
                    onDestinationSelected = { selectedDestination = it },
                    onFooterSelected = { selectedFooter = it },
                )
            }
        }

        assertDrawerVisibleOptionsAndPinnedRemote(activity)

        val selected = activity.composeView.findTagged(R.id.nav_tasks)!!
        assertTrue("Selected destination should be exposed", selected.config[SemanticsProperties.Selected])
        val unselected = activity.composeView.findTagged(R.id.nav_remotes)!!
        assertFalse("Unselected destination should not be selected", unselected.config[SemanticsProperties.Selected])
        unselected.click()
        assertEquals(R.id.nav_remotes, selectedDestination)
        unselected.click()
        assertEquals(R.id.nav_remotes, selectedDestination)

        val pinned =
            activity.composeView
                .semanticsNodes(merged = true)
                .first { it.hasText("drive") && it.config.contains(SemanticsActions.OnClick) }
        pinned.click()
        assertEquals(2, selectedDestination)

        activity.composeView.findTagged(R.id.navSettings)!!.click()
        assertEquals(R.id.navSettings, selectedFooter)
        activity.composeView.findTagged(R.id.navAbout)!!.click()
        assertEquals(R.id.navAbout, selectedFooter)
        assertTrue(
            "Drawer header title missing",
            activity.composeView
                .semanticsNodes(
                    merged = true,
                ).any { it.hasText(activity.getString(R.string.app_name)) },
        )
    }

    @Test
    fun drawerItemsMatchVisibleLegacyMenuItems() {
        val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.AppTheme)
        val menu = MenuBuilder(context)
        android.view.MenuInflater(context).inflate(R.menu.activity_main_drawer, menu)

        fun visibleLeafItemIds(items: List<android.view.MenuItem>): Set<Int> =
            items
                .flatMap { item ->
                    if (!item.isVisible) {
                        emptyList()
                    } else if (item.hasSubMenu()) {
                        val submenu = item.subMenu ?: return@flatMap emptyList()
                        val children = (0 until submenu.size()).map { submenu.getItem(it) }
                        visibleLeafItemIds(children)
                    } else {
                        listOf(item.itemId)
                    }
                }.toSet()

        fun legacyIds(): Set<Int> = visibleLeafItemIds((0 until menu.size()).map { menu.getItem(it) })

        assertTrue(
            "Hidden options must not be visible",
            legacyIds().none {
                it == R.id.nav_import ||
                    it == R.id.nav_export
            },
        )

        fun assertParity(permissionsVisible: Boolean) {
            menu.findItem(R.id.nav_permissions).isVisible = permissionsVisible
            val activity = launchHost()
            activity.showContent {
                RoundSyncTheme(darkTheme = false) {
                    MainShellDrawer(
                        state =
                            ShellDrawerUiState(
                                selectedItemId = R.id.nav_remotes,
                                permissionsVisible = permissionsVisible,
                            ),
                        onDestinationSelected = {},
                        onFooterSelected = {},
                    )
                }
            }
            val packagePrefix = "${activity.packageName}:id/"
            val sidebarTags =
                activity.composeView
                    .semanticsNodes(merged = false)
                    .mapNotNull { it.testTag() }
                    .filter { it.startsWith(packagePrefix) }
                    .map { it.removePrefix(packagePrefix) }
                    .filter { it.startsWith("nav_") || it == "navSettings" || it == "navAbout" }
                    .toSet()
            val composeDestinations =
                sidebarTags
                    .filter {
                        it in
                            setOf("nav_remotes", "nav_tasks", "nav_trigger", "nav_logs", "nav_permissions")
                    }.toSet()
            val expected =
                legacyIds()
                    .map { id ->
                        activity.resources.getResourceEntryName(id)
                    }.toSet()
            assertEquals(expected, composeDestinations)
            assertEquals(setOf("navSettings", "navAbout"), sidebarTags - composeDestinations)
            assertTrue(
                "Hidden Options/import/export items should not be composed",
                sidebarTags.none { it in setOf("nav_import", "nav_export", "nav_settings", "nav_about") },
            )
        }

        assertParity(permissionsVisible = false)
        assertParity(permissionsVisible = true)
    }

    @Test
    @Config(qualifiers = "w240dp-h640dp")
    fun drawerFitsNarrowWindows() {
        val activity = launchHost()
        activity.showContent {
            RoundSyncTheme(darkTheme = false) {
                MainShellDrawer(
                    state = ShellDrawerUiState(selectedItemId = R.id.nav_remotes),
                    onDestinationSelected = {},
                    onFooterSelected = {},
                )
            }
        }
        val density = activity.resources.displayMetrics.density
        val item = activity.composeView.findTagged(R.id.nav_remotes)!!
        assertTrue(
            "Drawer should fit narrow 240dp window, was ${item.boundsInRoot.width / density}dp",
            item.boundsInRoot.width <= 240f * density + 1f,
        )
        assertTrue("Drawer items should still have layout width", item.boundsInRoot.width > 0f)
    }

    @Test
    @Config(qualifiers = "w600dp-h640dp")
    fun drawerWidthIsCappedAt320dp() {
        val activity = launchHost()
        activity.showContent {
            RoundSyncTheme(darkTheme = false) {
                Box(modifier = Modifier.width(600.dp)) {
                    MainShellDrawer(
                        state = ShellDrawerUiState(selectedItemId = R.id.nav_remotes),
                        onDestinationSelected = {},
                        onFooterSelected = {},
                    )
                }
            }
        }
        val density = activity.resources.displayMetrics.density
        val item = activity.composeView.findTagged(R.id.nav_remotes)!!
        assertTrue(
            "Drawer should be capped at 320dp, item was ${item.boundsInRoot.width / density}dp",
            item.boundsInRoot.width <= 320f * density + 1f,
        )
    }

    @Test
    @Suppress("LongMethod")
    fun bottomBarExposesFourDestinationsSelectionAndCallbacks() {
        val activity = launchHost()
        var selectedDestination: Int? = null
        var settingsClicks = 0
        val state = mutableStateOf(ShellDrawerUiState(selectedItemId = R.id.nav_tasks))
        activity.showContent {
            RoundSyncTheme(darkTheme = false) {
                MainShellBottomBar(
                    state = state.value,
                    onDestinationSelected = { selectedDestination = it },
                    onSettingsSelected = { settingsClicks++ },
                )
            }
        }

        val expectedIds =
            listOf(
                R.id.shell_nav_remotes,
                R.id.shell_nav_tasks,
                R.id.shell_nav_activity,
                R.id.shell_nav_settings,
            )
        expectedIds.forEach { id ->
            assertNotNull(
                "Bottom navigation tag ${activity.composeView.resourceTag(id)} missing",
                activity.composeView.findTagged(id),
            )
        }
        val nodes = activity.composeView.semanticsNodes(merged = true)
        listOf("Remotes", "Tasks", "Activity", "Settings").forEach { label ->
            assertTrue(
                "Bottom navigation label $label missing",
                nodes.any { it.hasText(label) },
            )
        }
        assertTrue(
            "Selected bottom destination should be exposed",
            activity.composeView.findTagged(R.id.shell_nav_tasks)!!.config[SemanticsProperties.Selected],
        )
        assertFalse(
            "Unselected bottom destination should not be selected",
            activity.composeView.findTagged(R.id.shell_nav_remotes)!!.config[SemanticsProperties.Selected],
        )

        activity.composeView.findTagged(R.id.shell_nav_remotes)!!.click()
        assertEquals(R.id.nav_remotes, selectedDestination)
        activity.composeView.findTagged(R.id.shell_nav_activity)!!.click()
        assertEquals(R.id.nav_logs, selectedDestination)
        activity.composeView.findTagged(R.id.shell_nav_settings)!!.click()
        assertEquals(1, settingsClicks)

        state.value = ShellDrawerUiState(selectedItemId = R.id.nav_trigger)
        activity.composeView.flushCompose()
        assertTrue(
            "Secondary destination should not highlight a bottom destination",
            expectedIds.none { id ->
                activity.composeView
                    .findTagged(id)
                    ?.config
                    ?.get(SemanticsProperties.Selected) == true
            },
        )
    }

    @Test
    fun navigationRailExposesDestinationsSelectionAndCallbacks() {
        val activity = launchHost()
        var selectedDestination: Int? = null
        var settingsClicks = 0
        activity.showContent {
            RoundSyncTheme(darkTheme = false) {
                MainShellNavigationRail(
                    state = ShellDrawerUiState(selectedItemId = R.id.nav_logs),
                    onDestinationSelected = { selectedDestination = it },
                    onSettingsSelected = { settingsClicks++ },
                )
            }
        }

        listOf(
            R.id.shell_nav_remotes,
            R.id.shell_nav_tasks,
            R.id.shell_nav_activity,
            R.id.shell_nav_settings,
        ).forEach { id ->
            assertNotNull(
                "Navigation rail tag ${activity.composeView.resourceTag(id)} missing",
                activity.composeView.findTagged(id),
            )
        }
        assertTrue(
            "Selected rail destination should be exposed",
            activity.composeView.findTagged(R.id.shell_nav_activity)!!.config[SemanticsProperties.Selected],
        )
        assertFalse(
            "Unselected rail destination should not be selected",
            activity.composeView.findTagged(R.id.shell_nav_tasks)!!.config[SemanticsProperties.Selected],
        )

        activity.composeView.findTagged(R.id.shell_nav_tasks)!!.click()
        assertEquals(R.id.nav_tasks, selectedDestination)
        activity.composeView.findTagged(R.id.shell_nav_settings)!!.click()
        assertEquals(1, settingsClicks)
    }

    @Test
    fun forcedLightThemeOverridesNightConfigurationForShellSurfaces() {
        val activity = launchHost()
        var shellBackground = 0
        activity.showContent {
            RoundSyncTheme(darkTheme = false) {
                shellBackground = MaterialTheme.colorScheme.background.toArgb()
                MainShellTopBar(
                    state = ShellChromeUiState(title = "Remotes"),
                    callbacks = topBarCallbacks(),
                )
            }
        }

        assertEquals(activity.getColor(R.color.md_theme_light_background), shellBackground)
        assertNotNull(activity.composeView.findTagged(R.id.toolbar))
    }

    @Test
    @Config(qualifiers = "night")
    fun forcedThemesOverrideSystemNightModeForShellSurfaces() {
        val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.AppTheme)
        val expectedLight = context.getColor(R.color.md_theme_light_background)
        val expectedDark = context.getColor(R.color.md_theme_dark_background)

        val lightActivity = launchHost()
        var lightBackground = 0
        lightActivity.showContent {
            RoundSyncTheme(darkTheme = false) {
                lightBackground = MaterialTheme.colorScheme.background.toArgb()
                MainShellTopBar(
                    state = ShellChromeUiState(title = "Remotes"),
                    callbacks = topBarCallbacks(),
                )
            }
        }
        assertEquals(expectedLight, lightBackground)

        val darkActivity = launchHost()
        var darkBackground = 0
        darkActivity.showContent {
            RoundSyncTheme(darkTheme = true) {
                darkBackground = MaterialTheme.colorScheme.background.toArgb()
                MainShellTopBar(
                    state = ShellChromeUiState(title = "Remotes"),
                    callbacks = topBarCallbacks(),
                )
            }
        }
        assertEquals(expectedDark, darkBackground)
        assertNotEquals(expectedLight, darkBackground)
    }

    @Test
    fun topBarPrimaryAndOverflowActionsExposeResourceTagsAndDispatch() {
        val activity = launchHost()
        var selectedAction: Int? = null
        val actions =
            listOf(
                ShellActionItem(
                    itemId = R.id.action_sort,
                    title = activity.getString(R.string.sort),
                    iconRes = R.drawable.ic_sort,
                    primary = true,
                ),
                ShellActionItem(
                    itemId = R.id.action_select_all,
                    title = activity.getString(R.string.select_all),
                    iconRes = R.drawable.ic_select_all,
                    primary = false,
                ),
            )
        showTopBar(
            activity,
            ShellChromeUiState(title = "drive", actions = actions),
            topBarCallbacks(onActionSelected = { selectedAction = it }),
        )

        val primary = activity.composeView.findTagged(R.id.action_sort)
        assertNotNull("Primary action resource tag missing", primary)
        primary!!.click()
        assertEquals(R.id.action_sort, selectedAction)

        val overflowLabel = activity.getString(R.string.nav_header_options_header)
        val overflow =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.contentDescriptions().contains(overflowLabel) }
        assertNotNull("Overflow action button missing", overflow)

        val menuActivity = launchHost()
        menuActivity.showContent {
            RoundSyncTheme(darkTheme = false) {
                ShellOverflowActionItem(
                    action = actions.last(),
                    onClick = { selectedAction = R.id.action_select_all },
                )
            }
        }
        val overflowAction = menuActivity.composeView.findTagged(R.id.action_select_all)
        assertNotNull("Overflow action resource tag missing", overflowAction)
        overflowAction!!.click()
        assertEquals(R.id.action_select_all, selectedAction)
    }

    @Test
    @Config(sdk = [31])
    fun shellThemeDisabledDynamicColorMatchesMdThemeResourcesOnApi31() {
        val lightActivity = launchHost()
        var lightPrimary = 0
        var lightBackground = 0
        lightActivity.showContent {
            RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                lightPrimary = MaterialTheme.colorScheme.primary.toArgb()
                lightBackground = MaterialTheme.colorScheme.background.toArgb()
            }
        }
        assertEquals(lightActivity.getColor(R.color.md_theme_light_primary), lightPrimary)
        assertEquals(lightActivity.getColor(R.color.md_theme_light_background), lightBackground)

        val darkActivity = launchHost()
        var darkPrimary = 0
        var darkBackground = 0
        darkActivity.showContent {
            RoundSyncTheme(darkTheme = true, dynamicColor = false) {
                darkPrimary = MaterialTheme.colorScheme.primary.toArgb()
                darkBackground = MaterialTheme.colorScheme.background.toArgb()
            }
        }
        assertEquals(darkActivity.getColor(R.color.md_theme_dark_primary), darkPrimary)
        assertEquals(darkActivity.getColor(R.color.md_theme_dark_background), darkBackground)
        assertNotEquals(lightBackground, darkBackground)
    }
}
