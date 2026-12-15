package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.appcompat.widget.Toolbar
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccessibilityLayoutTest {
    private val context: Context =
        ContextThemeWrapper(
            ApplicationProvider.getApplicationContext(),
            R.style.AppTheme,
        )

    private fun inflate(layoutRes: Int): View = View.inflate(context, layoutRes, null)

    private fun descendants(root: View): List<View> {
        val views = mutableListOf<View>()

        fun visit(view: View) {
            views += view
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) {
                    visit(view.getChildAt(index))
                }
            }
        }
        visit(root)
        return views
    }

    private fun localizedContext(locale: Locale): Context {
        val configuration =
            Configuration(context.resources.configuration).apply {
                setLocale(locale)
            }
        return context.createConfigurationContext(configuration)
    }

    @Test
    fun explorerTitleHasSpaceBeforeAndAfterSearch() {
        val toolbar = inflate(R.layout.app_bar_main).findViewById<Toolbar>(R.id.toolbar)
        val search = toolbar.findViewById<View>(R.id.search_bar)
        val button = toolbar.findViewById<View>(R.id.searchButton)
        val destination = context.getString(R.string.select_destination)
        toolbar.title = destination
        button.visibility = View.VISIBLE
        val title = descendants(toolbar).filterIsInstance<TextView>().single { it.text == destination }
        val width = (360 * context.resources.displayMetrics.density).toInt()
        val exactWidth = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val freeHeight = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

        toolbar.measure(exactWidth, freeHeight)
        assertTrue(title.measuredWidth > 0)
        button.visibility = View.INVISIBLE
        search.visibility = View.VISIBLE
        toolbar.measure(exactWidth, freeHeight)
        assertTrue(search.measuredWidth > 0)
        search.visibility = View.INVISIBLE
        button.visibility = View.VISIBLE
        toolbar.measure(exactWidth, freeHeight)
        assertTrue(title.measuredWidth > 0)
    }

    @Test
    fun decorativeImagesAreHiddenFromAccessibility() {
        val layouts =
            listOf(
                R.layout.empty_directory_state,
                R.layout.no_search_results,
                R.layout.locked_config,
                R.layout.appintro_fragment_intro_switch,
            )
        layouts.forEach { layoutRes ->
            val images = descendants(inflate(layoutRes)).filterIsInstance<ImageView>()
            assertTrue("Expected images in layout $layoutRes", images.isNotEmpty())
            images.forEach { image ->
                assertEquals(
                    "Decorative image should be hidden in layout $layoutRes",
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                    image.importantForAccessibility,
                )
                assertNull("Decorative image should have no description in layout $layoutRes", image.contentDescription)
            }
        }
    }

    @Test
    fun onboardingSwitchKeepsMinimumTouchHeight() {
        val root = inflate(R.layout.appintro_fragment_intro_switch)
        val switch = root.findViewById<SwitchCompat>(R.id.description)
        val minTouchHeight = (48 * context.resources.displayMetrics.density).toInt()
        assertTrue(
            "Onboarding switch minimum height should be at least 48dp",
            switch.minimumHeight >= minTouchHeight,
        )
        assertTrue(
            "Onboarding switch should remain accessible",
            switch.importantForAccessibility != View.IMPORTANT_FOR_ACCESSIBILITY_NO,
        )

        val density = context.resources.displayMetrics.density
        val width = (360 * density).toInt()
        val height = (640 * density).toInt()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, width, height)
        assertTrue(
            "Onboarding switch laid-out height should be at least 48dp, was ${switch.height}px",
            switch.height >= minTouchHeight,
        )
    }

    @Test
    fun emptyStateTextRemainsTheAccessibleLabel() {
        val expectedLabels =
            mapOf(
                R.layout.empty_directory_state to R.string.empty_folder,
                R.layout.no_search_results to R.string.no_search_results,
                R.layout.locked_config to R.string.configuration_is_password_protected,
            )
        expectedLabels.forEach { (layoutRes, labelRes) ->
            val root = inflate(layoutRes)
            root.visibility = View.VISIBLE
            val label = context.getString(labelRes)
            val textView =
                descendants(root)
                    .filterIsInstance<TextView>()
                    .firstOrNull { it.text.toString() == label }
            assertNotNull("Expected visible label '$label' in layout $layoutRes", textView)
            requireNotNull(textView)
            assertEquals("Label should be visible in layout $layoutRes", View.VISIBLE, textView.visibility)
            assertTrue(
                "Label should be exposed to accessibility in layout $layoutRes",
                textView.importantForAccessibility != View.IMPORTANT_FOR_ACCESSIBILITY_NO,
            )
            assertNull(
                "Label should rely on its text instead of a duplicate description in layout $layoutRes",
                textView.contentDescription,
            )
        }
    }

    @Test
    fun lockedConfigUnlockButtonExposesItsVisibleText() {
        val root = inflate(R.layout.locked_config).apply { visibility = View.VISIBLE }
        val button = root.findViewById<Button>(R.id.locked_config_btn)

        assertEquals(context.getString(R.string.press_to_unlock), button.text.toString())
        assertEquals(View.VISIBLE, button.visibility)
        assertTrue(button.isClickable)
        assertTrue(button.importantForAccessibility != View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        assertNull(button.contentDescription)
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
