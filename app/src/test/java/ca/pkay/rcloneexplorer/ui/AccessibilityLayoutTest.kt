package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.appcompat.widget.SwitchCompat
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
    }

    @Test
    fun emptyStateTextRemainsTheAccessibleLabel() {
        val root = inflate(R.layout.empty_directory_state)
        val text =
            descendants(root)
                .filterIsInstance<android.widget.TextView>()
                .map { it.text.toString() }
        assertTrue(text.contains(context.getString(R.string.empty_folder)))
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
