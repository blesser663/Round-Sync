package ca.pkay.rcloneexplorer.shell

import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ShellWindowInsetsTest {
    private fun insets(): WindowInsetsCompat =
        WindowInsetsCompat
            .Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(1, 12, 3, 4))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(5, 6, 7, 18))
            .build()

    @Test
    fun contentInsetsApplySideAndBottomBarsWithoutDuplicatingTopInset() {
        val view = View(ApplicationProvider.getApplicationContext())
        view.setPadding(1, 1, 1, 1)
        applyShellContentInsets(view)

        ViewCompat.dispatchApplyWindowInsets(view, insets())

        assertEquals(5, view.paddingLeft)
        assertEquals(0, view.paddingTop)
        assertEquals(7, view.paddingRight)
        assertEquals(18, view.paddingBottom)
    }

    @Test
    fun contentInsetsCanReserveRailSpaceAndSkipBottomForBottomNavigation() {
        val view = View(ApplicationProvider.getApplicationContext())
        view.setPadding(1, 1, 1, 1)
        applyShellContentInsets(
            view,
            includeBottom = { false },
            additionalLeft = { 80 },
        )

        ViewCompat.dispatchApplyWindowInsets(view, insets())

        assertEquals(85, view.paddingLeft)
        assertEquals(0, view.paddingTop)
        assertEquals(7, view.paddingRight)
        assertEquals(0, view.paddingBottom)
    }

    @Test
    fun fullScreenInsetsApplyAllSystemBarsToOverlays() {
        val view = View(ApplicationProvider.getApplicationContext())
        view.setPadding(1, 1, 1, 1)
        applyShellFullScreenInsets(view)

        ViewCompat.dispatchApplyWindowInsets(view, insets())

        assertEquals(5, view.paddingLeft)
        assertEquals(12, view.paddingTop)
        assertEquals(7, view.paddingRight)
        assertEquals(18, view.paddingBottom)
    }
}
