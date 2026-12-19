package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.MainShellTopBar
import ca.pkay.rcloneexplorer.shell.ShellChromeUiState
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.ShellTopBarCallbacks
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushCompose
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w720dp-h1024dp")
class AccessibilityLayoutTest {
    private val context: Context =
        ContextThemeWrapper(
            ApplicationProvider.getApplicationContext(),
            R.style.AppTheme,
        )

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun localizedContext(locale: Locale): Context {
        val configuration =
            Configuration(context.resources.configuration).apply {
                setLocale(locale)
            }
        return context.createConfigurationContext(configuration)
    }

    private fun flushAndLayout(
        activity: ShellHostActivity,
        viewportWidthPx: Int? = null,
    ) {
        val view = activity.composeView
        view.flushCompose()
        val width =
            viewportWidthPx
                ?: view.width.takeIf { it > 0 }
                ?: view.measuredWidth.takeIf { it > 0 }
                ?: 1080
        val height = view.height.takeIf { it > 0 } ?: view.measuredHeight.takeIf { it > 0 } ?: 1920
        view.forceLayoutTree()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        view.flushCompose()
    }

    private fun View.forceLayoutTree() {
        forceLayout()
        if (this is android.view.ViewGroup) {
            for (index in 0 until childCount) {
                getChildAt(index).forceLayoutTree()
            }
        }
    }

    @Suppress("LongMethod")
    private fun assertExplorerToolbarLayout(widthDp: Int) {
        val activity = Robolectric.buildActivity(ShellHostActivity::class.java).setup().get()
        val destination = context.getString(R.string.select_destination)
        val state =
            mutableStateOf(
                ShellChromeUiState(
                    title = destination,
                    searchButtonVisible = true,
                ),
            )
        val callbacks =
            ShellTopBarCallbacks(
                onNavigationClick = {},
                onSearchButtonClick = {},
                onSearchQueryChange = {},
                onSearchClearClick = {},
                onBreadcrumbClick = {},
                onActionSelected = {},
            )
        var composeDensity = activity.resources.displayMetrics.density
        activity.showContent {
            composeDensity = LocalDensity.current.density
            RoundSyncTheme(darkTheme = false) {
                MainShellTopBar(
                    state = state.value,
                    callbacks = callbacks,
                )
            }
        }
        val targetWidthPx = (widthDp * composeDensity).toInt()
        flushAndLayout(activity, viewportWidthPx = targetWidthPx)

        val widthPx = targetWidthPx.toFloat()

        fun titleNode(): SemanticsNode =
            checkNotNull(
                activity.composeView
                    .semanticsNodes(merged = true)
                    .firstOrNull { it.hasText(destination) },
            ) { "Visible title missing" }

        val title = titleNode()
        val button =
            checkNotNull(activity.composeView.findTagged(R.id.searchButton)) {
                "Visible search button missing"
            }
        assertTrue("Title should have width when search is closed", title.boundsInRoot.width > 0f)
        assertTrue(
            "Title should fit within top bar",
            title.boundsInRoot.left >= 0f && title.boundsInRoot.right <= widthPx + 0.5f,
        )
        assertTrue(
            "Visible search button should not overlap the title",
            button.boundsInRoot.left >= title.boundsInRoot.right - 0.5f,
        )

        state.value =
            state.value.copy(
                searchVisible = true,
                searchButtonVisible = false,
            )
        flushAndLayout(activity, viewportWidthPx = targetWidthPx)

        val search =
            checkNotNull(activity.composeView.findTagged(R.id.search_bar)) {
                "Visible search row missing"
            }
        assertNotNull("Search field missing", activity.composeView.findTagged(R.id.search_field))
        assertNull("Hidden search button should not be composed", activity.composeView.findTagged(R.id.searchButton))
        assertTrue("Search row should have width while searching", search.boundsInRoot.width > 0f)
        assertTrue(
            "Search row should fit within top bar",
            search.boundsInRoot.left >= 0f && search.boundsInRoot.right <= widthPx + 0.5f,
        )
        assertTrue(
            "Search field should fit within search row",
            checkNotNull(activity.composeView.findTagged(R.id.search_field)).boundsInRoot.right <=
                search.boundsInRoot.right + 0.5f,
        )

        state.value =
            state.value.copy(
                searchVisible = false,
                searchButtonVisible = true,
            )
        flushAndLayout(activity, viewportWidthPx = targetWidthPx)

        assertNull("Hidden search row should not be composed", activity.composeView.findTagged(R.id.search_bar))
        val restoredTitle = titleNode()
        val restoredButton =
            checkNotNull(activity.composeView.findTagged(R.id.searchButton)) {
                "Restored search button missing"
            }
        assertTrue("Title should regain width when search closes", restoredTitle.boundsInRoot.width > 0f)
        assertTrue(
            "Title should fit within top bar after search closes",
            restoredTitle.boundsInRoot.left >= 0f && restoredTitle.boundsInRoot.right <= widthPx + 0.5f,
        )
        assertTrue(
            "Visible search button should not overlap title after search closes",
            restoredButton.boundsInRoot.left >= restoredTitle.boundsInRoot.right - 0.5f,
        )
    }

    @Test
    fun explorerTitleHasSpaceBeforeAndAfterSearch() {
        assertExplorerToolbarLayout(widthDp = 360)
    }

    @Test
    @Config(qualifiers = "sw720dp")
    fun explorerToolbarKeepsTitleSpaceInTabletLayout() {
        assertExplorerToolbarLayout(widthDp = 600)
    }

    @Test
    fun a11yStringsAreLocalizedInSupportedLocales() {
        val a11yStringIds =
            listOf(
                R.string.a11y_log_show_timestamp,
                R.string.a11y_log_show_title,
                R.string.a11y_task_direction,
                R.string.a11y_disabled,
                R.string.a11y_navigate_up,
                R.string.a11y_open_folder,
                R.string.a11y_unit_selector,
                R.string.a11y_unit_selector_with_value,
                R.string.a11y_decrease_value,
                R.string.a11y_increase_value,
            )
        val defaultValues = a11yStringIds.associateWith { context.getString(it) }
        val locales =
            listOf(
                "ca" to Locale.forLanguageTag("ca"),
                "de" to Locale.forLanguageTag("de"),
                "zh-rCN" to Locale.forLanguageTag("zh-CN"),
            )
        locales.forEach { (qualifier, locale) ->
            val localized = localizedContext(locale)
            a11yStringIds.forEach { id ->
                val name = context.resources.getResourceEntryName(id)
                val value = localized.getString(id)
                assertTrue("Translation for $name in $qualifier should not be empty", value.isNotBlank())
                assertNotEquals(
                    "Translation for $name in $qualifier should not fall back to English",
                    defaultValues.getValue(id),
                    value,
                )
            }
        }

        val german = localizedContext(Locale.forLanguageTag("de"))
        assertEquals("Richtung: Sync", german.getString(R.string.a11y_task_direction, "Sync"))
        assertEquals("Einheit auswählen: MB", german.getString(R.string.a11y_unit_selector_with_value, "MB"))
    }

    @Test
    fun destinationAccessibleTextOnlyReplacesTruncatedLabels() {
        assertNull(RemoteDestinationLogic.accessibleText("Download", "Download"))
        assertEquals(
            "/storage/emulated/0/Download",
            RemoteDestinationLogic.accessibleText("/storage/emulated/0/Download", "/storage/…/Download"),
        )
    }
}
