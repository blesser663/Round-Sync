package ca.pkay.rcloneexplorer.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBanner
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncColors
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncStatusTag
import ca.pkay.rcloneexplorer.designsystem.RoundSyncStatusTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class BlueDesignSystemTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun assertColor(
        resourceId: Int,
        expected: Long,
    ) {
        assertEquals(expected.toInt(), context.getColor(resourceId))
    }

    @Test
    fun paletteResourcesMatchBlueMockupTokens() {
        assertColor(R.color.md_theme_light_primary, 0xFF0545BF)
        assertColor(R.color.md_theme_light_onPrimary, 0xFFFFFFFF)
        assertColor(R.color.md_theme_light_background, 0xFFF7F8FB)
        assertColor(R.color.md_theme_light_surface, 0xFFFFFFFF)
        assertColor(R.color.md_theme_light_onSurface, 0xFF151923)
        assertColor(R.color.md_theme_light_secondary, 0xFF4C5463)
        assertColor(R.color.md_theme_light_outline, 0xFF798291)
        assertColor(R.color.md_theme_light_primaryContainer, 0xFFE6EEFF)
        assertColor(R.color.md_theme_light_error, 0xFFAF1C18)
        assertColor(R.color.md_theme_light_errorContainer, 0xFFFFEBE8)
        assertColor(R.color.md_theme_light_tertiary, 0xFF7B4200)
        assertColor(R.color.md_theme_light_tertiaryContainer, 0xFFFFF1D9)
        assertColor(R.color.md_theme_light_disabled, 0xFFE5E8EF)
        assertColor(R.color.md_theme_light_onDisabled, 0xFF596171)
        assertColor(R.color.md_theme_light_mono, 0xFF252D3B)

        assertColor(R.color.md_theme_dark_primary, 0xFF98BAFF)
        assertColor(R.color.md_theme_dark_onPrimary, 0xFF061940)
        assertColor(R.color.md_theme_dark_background, 0xFF10131A)
        assertColor(R.color.md_theme_dark_surface, 0xFF191D26)
        assertColor(R.color.md_theme_dark_onSurface, 0xFFF4F6FB)
        assertColor(R.color.md_theme_dark_secondary, 0xFFBAC3D4)
        assertColor(R.color.md_theme_dark_outline, 0xFF727F97)
        assertColor(R.color.md_theme_dark_primaryContainer, 0xFF1C335B)
        assertColor(R.color.md_theme_dark_error, 0xFFFF9583)
        assertColor(R.color.md_theme_dark_errorContainer, 0xFF431B18)
        assertColor(R.color.md_theme_dark_tertiary, 0xFFFFCF87)
        assertColor(R.color.md_theme_dark_tertiaryContainer, 0xFF392913)
        assertColor(R.color.md_theme_dark_disabled, 0xFF303540)
        assertColor(R.color.md_theme_dark_onDisabled, 0xFFB1B9C8)
        assertColor(R.color.md_theme_dark_mono, 0xFF202B40)
    }

    @Test
    fun composeThemeUsesBlueTypographyShapesAndExtendedColors() {
        var typography: Typography? = null
        var shapes: Shapes? = null
        var extendedColors: RoundSyncColors? = null
        val activity =
            Robolectric
                .buildActivity(ShellHostActivity::class.java)
                .setup()
                .get()
        activity.showContent {
            RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                typography = MaterialTheme.typography
                shapes = MaterialTheme.shapes
                extendedColors = RoundSyncTokens.colors
            }
        }
        val actualTypography = checkNotNull(typography)
        val actualShapes = checkNotNull(shapes)
        val actualColors = checkNotNull(extendedColors)

        assertEquals(22f, actualTypography.headlineMedium.fontSize.value)
        assertEquals(21f, actualTypography.titleLarge.fontSize.value)
        assertEquals(FontWeight.Bold, actualTypography.titleLarge.fontWeight)
        assertEquals(16f, actualTypography.titleMedium.fontSize.value)
        assertEquals(15f, actualTypography.bodyMedium.fontSize.value)
        assertEquals(15f, actualTypography.labelLarge.fontSize.value)
        assertEquals(FontWeight.Bold, actualTypography.labelLarge.fontWeight)
        assertEquals(13f, actualTypography.labelMedium.fontSize.value)
        assertEquals(8f, (actualShapes.small as RoundedCornerShape).topStart.toPx(Size(100f, 100f), Density(1f)))
        assertEquals(10f, (actualShapes.medium as RoundedCornerShape).topStart.toPx(Size(100f, 100f), Density(1f)))
        assertEquals(12f, (actualShapes.large as RoundedCornerShape).topStart.toPx(Size(100f, 100f), Density(1f)))
        assertEquals(16f, (actualShapes.extraLarge as RoundedCornerShape).topStart.toPx(Size(100f, 100f), Density(1f)))
        assertEquals(Color(0xFF798291).toArgb(), actualColors.border.toArgb())
        assertEquals(Color(0xFF4C5463).toArgb(), actualColors.secondaryText.toArgb())
        assertEquals(Color(0xFFE6EEFF).toArgb(), actualColors.softAccent.toArgb())
        assertEquals(Color(0xFFE5E8EF).toArgb(), actualColors.disabledBackground.toArgb())
    }

    @Test
    fun sharedComponentsExposeExpectedTextAndSemantics() {
        val activity =
            Robolectric
                .buildActivity(ShellHostActivity::class.java)
                .setup()
                .get()
        activity.composeView.setContent {
            RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                Column {
                    RoundSyncStatusTag(text = "Enabled", tone = RoundSyncStatusTone.Ok)
                    RoundSyncBanner(text = "Needs attention", tone = RoundSyncBannerTone.Warning)
                    RoundSyncEmptyState(title = "Nothing here")
                }
            }
        }
        flushComposeTasks(24)

        val nodes = activity.composeView.semanticsNodes(merged = true)
        val texts = nodes.flatMap { it.textValues() }
        assertTrue(texts.contains("Enabled"))
        assertTrue(texts.contains("Needs attention"))
        assertTrue(texts.contains("Nothing here"))
        assertTrue(
            nodes.any {
                it.hasText("Nothing here") && it.config.contains(SemanticsProperties.Heading)
            },
        )
    }

    @Test
    fun loadingStateExposesVisibleAndAccessibleLabel() {
        val activity =
            Robolectric
                .buildActivity(ShellHostActivity::class.java)
                .setup()
                .get()
        activity.composeView.setContent {
            RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                RoundSyncLoadingState(label = "Loading")
            }
        }
        flushComposeTasks(24)

        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(nodes.flatMap { it.textValues() }.contains("Loading"))
        assertTrue(nodes.flatMap { it.contentDescriptions() }.contains("Loading"))
    }
}
