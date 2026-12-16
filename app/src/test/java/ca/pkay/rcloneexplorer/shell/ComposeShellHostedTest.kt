package ca.pkay.rcloneexplorer.shell

import android.os.Bundle
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.appcompat.view.menu.MenuBuilder
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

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
        shadowOf(Looper.getMainLooper()).idle()
    }
}

private fun ComposeView.composeOwnerView(): View {
    fun find(view: View): View? {
        if (view.javaClass.methods.any { it.name == "getSemanticsOwner" }) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                find(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
    return checkNotNull(find(this)) { "Compose semantics owner view not found" }
}

internal fun ComposeView.semanticsNodes(merged: Boolean = false): List<SemanticsNode> {
    val ownerView = composeOwnerView()
    val owner = ownerView.javaClass.getMethod("getSemanticsOwner").invoke(ownerView) as SemanticsOwner
    val root = if (merged) owner.rootSemanticsNode else owner.unmergedRootSemanticsNode

    fun flatten(node: SemanticsNode): List<SemanticsNode> =
        listOf(node) + node.children.flatMap(::flatten)
    return flatten(root)
}

internal fun ComposeView.flushCompose() {
    shadowOf(Looper.getMainLooper()).idle()
}

internal fun ComposeView.resourceTag(id: Int): String {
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

internal fun ComposeView.findTagged(id: Int, merged: Boolean = true): SemanticsNode? {
    val tag = resourceTag(id)
    return semanticsNodes(merged).firstOrNull { it.testTag() == tag }
}

private fun SemanticsNode.click(): Boolean =
    config[SemanticsActions.OnClick].action?.invoke() == true

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ComposeShellHostedTest {
    private fun launchHost(): ShellHostActivity =
        Robolectric.buildActivity(ShellHostActivity::class.java).setup().get()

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
        assertTrue("Visible title missing", nodes.any { it.hasText("drive") })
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

        assertNotNull("breadcrumb_view tag missing", activity.composeView.findTagged(R.id.breadcrumb_view, merged = false))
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

        val row = activity.composeView.findTagged(R.id.breadcrumb_view, merged = false)
        assertNotNull("breadcrumb_view tag missing", row)
        val active =
            activity.composeView
                .semanticsNodes(merged = true)
                .last {
                    it.config.contains(SemanticsProperties.Role) &&
                        it.config[SemanticsProperties.Role] == Role.Button &&
                        it.textValues().any { text -> text.startsWith("folder-") }
                }
        assertTrue("Active crumb should have text", active.textValues().contains("folder-15"))
        assertTrue(
            "Active crumb should be scrolled into view, bounds=${active.boundsInRoot} row=${row!!.boundsInRoot}",
            active.boundsInRoot.width > 0f &&
                active.boundsInRoot.left >= row.boundsInRoot.left - 1f &&
                active.boundsInRoot.right <= row.boundsInRoot.right + 1f,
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

    @Test
    fun drawerExposesVisibleDestinationsFooterActionsAndPinnedRemotes() {
        val activity = launchHost()
        var selectedDestination: Int? = null
        var selectedFooter: Int? = null
        val state = mutableStateOf(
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
            activity.composeView.semanticsNodes(merged = true).any { it.hasText(activity.getString(R.string.app_name)) },
        )
    }

    @Test
    fun drawerItemsMatchVisibleLegacyMenuItems() {
        val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.AppTheme)
        val menu = MenuBuilder(context)
        android.view.MenuInflater(context).inflate(R.menu.activity_main_drawer, menu)

        fun visibleLeafItemIds(items: List<android.view.MenuItem>): Set<Int> =
            items.flatMap { item ->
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

        assertTrue("Hidden options must not be visible", legacyIds().none { it == R.id.nav_import || it == R.id.nav_export })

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
                sidebarTags.filter { it in setOf("nav_remotes", "nav_tasks", "nav_trigger", "nav_logs", "nav_permissions") }.toSet()
            val expected =
                legacyIds().map { id ->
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
}
