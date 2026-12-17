package ca.pkay.rcloneexplorer.ui

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.setTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.util.ActivityHelper
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.pow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class RoundSyncHostThemeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    @After
    fun tearDown() {
        runBlocking {
            SettingsStore(context).setTheme(ActivityHelper.FOLLOW_SYSTEM.toString())
        }
    }

    private fun captureScheme(darkOverride: Boolean? = null): ColorScheme {
        var captured: ColorScheme? = null
        val activity =
            Robolectric
                .buildActivity(ShellHostActivity::class.java)
                .setup()
                .get()
        activity.showContent {
            RoundSyncHostTheme(darkTheme = darkOverride) {
                captured = MaterialTheme.colorScheme
            }
        }
        return checkNotNull(captured)
    }

    private fun relativeLuminance(color: androidx.compose.ui.graphics.Color): Float {
        val argb = color.toArgb()

        fun channel(shift: Int): Float {
            val value = ((argb ushr shift) and 0xFF) / 255f
            return if (value <= 0.03928f) value / 12.92f else ((value + 0.055f) / 1.055f).pow(2.4f)
        }
        return 0.2126f * channel(16) + 0.7152f * channel(8) + 0.0722f * channel(0)
    }

    private fun contrastRatio(
        foreground: androidx.compose.ui.graphics.Color,
        background: androidx.compose.ui.graphics.Color,
    ): Float {
        val first = relativeLuminance(foreground)
        val second = relativeLuminance(background)
        return (maxOf(first, second) + 0.05f) / (minOf(first, second) + 0.05f)
    }

    private fun assertAccessiblePairs(
        label: String,
        scheme: ColorScheme,
    ) {
        val pairs =
            listOf(
                "primary/onPrimary" to (scheme.primary to scheme.onPrimary),
                "primaryContainer/onPrimaryContainer" to
                    (scheme.primaryContainer to scheme.onPrimaryContainer),
                "secondary/onSecondary" to (scheme.secondary to scheme.onSecondary),
                "secondaryContainer/onSecondaryContainer" to
                    (scheme.secondaryContainer to scheme.onSecondaryContainer),
                "tertiary/onTertiary" to (scheme.tertiary to scheme.onTertiary),
                "tertiaryContainer/onTertiaryContainer" to
                    (scheme.tertiaryContainer to scheme.onTertiaryContainer),
                "error/onError" to (scheme.error to scheme.onError),
                "errorContainer/onErrorContainer" to
                    (scheme.errorContainer to scheme.onErrorContainer),
                "background/onBackground" to (scheme.background to scheme.onBackground),
                "surface/onSurface" to (scheme.surface to scheme.onSurface),
                "surfaceVariant/onSurfaceVariant" to
                    (scheme.surfaceVariant to scheme.onSurfaceVariant),
                "inverseSurface/inverseOnSurface" to
                    (scheme.inverseSurface to scheme.inverseOnSurface),
            )
        pairs.forEach { (rolePair, colors) ->
            val ratio = contrastRatio(colors.first, colors.second)
            assertTrue(
                "$label $rolePair contrast ${"%.2f".format(ratio)} is below 4.5",
                ratio >= 4.5f,
            )
        }
    }

    @Test
    fun hostThemeFollowsInAppDarkSettingAndKeepsCoreRolesAccessible() =
        runBlocking {
            SettingsStore(context).setTheme(ActivityHelper.DARK.toString())

            val darkScheme = captureScheme()
            val lightScheme = captureScheme(darkOverride = false)

            assertEquals(
                context.getColor(R.color.md_theme_dark_background),
                darkScheme.background.toArgb(),
            )
            assertEquals(
                context.getColor(R.color.md_theme_light_background),
                lightScheme.background.toArgb(),
            )
            assertNotEquals(darkScheme.background.toArgb(), lightScheme.background.toArgb())
            assertAccessiblePairs("dark", darkScheme)
            assertAccessiblePairs("light", lightScheme)
        }

    @Test
    @Config(sdk = [31])
    fun hostThemeDisablesPlatformDynamicColorAndMatchesMdThemeResourcesOnApi31() {
        val lightScheme = captureScheme(darkOverride = false)
        val darkScheme = captureScheme(darkOverride = true)

        assertEquals(
            context.getColor(R.color.md_theme_light_primary),
            lightScheme.primary.toArgb(),
        )
        assertEquals(
            context.getColor(R.color.md_theme_light_background),
            lightScheme.background.toArgb(),
        )
        assertEquals(
            context.getColor(R.color.md_theme_dark_primary),
            darkScheme.primary.toArgb(),
        )
        assertEquals(
            context.getColor(R.color.md_theme_dark_background),
            darkScheme.background.toArgb(),
        )
    }
}
