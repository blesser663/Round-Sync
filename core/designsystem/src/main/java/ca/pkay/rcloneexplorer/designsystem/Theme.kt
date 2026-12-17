package ca.pkay.rcloneexplorer.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Extended semantic colors that do not map one-to-one to Material's color roles.
 *
 * Light/dark values mirror the Blue mockup tokens (soft accent, warning, disabled and mono
 * surfaces). They follow the in-app theme override supplied to [RoundSyncTheme] rather than the
 * platform night qualifier so Compose and AppCompat chrome always agree.
 */
@Immutable
data class RoundSyncColors(
    val border: Color,
    val secondaryText: Color,
    val softAccent: Color,
    val onSoftAccent: Color,
    val danger: Color,
    val dangerBackground: Color,
    val onDangerBackground: Color,
    val warning: Color,
    val warningBackground: Color,
    val onWarningBackground: Color,
    val disabledBackground: Color,
    val onDisabled: Color,
    val monoBackground: Color,
)

val LocalRoundSyncColors =
    staticCompositionLocalOf {
        RoundSyncColors(
            border = Color(0xFF798291),
            secondaryText = Color(0xFF4C5463),
            softAccent = Color(0xFFE6EEFF),
            onSoftAccent = Color(0xFF0545BF),
            danger = Color(0xFFAF1C18),
            dangerBackground = Color(0xFFFFEBE8),
            onDangerBackground = Color(0xFF7A1411),
            warning = Color(0xFF7B4200),
            warningBackground = Color(0xFFFFF1D9),
            onWarningBackground = Color(0xFF7B4200),
            disabledBackground = Color(0xFFE5E8EF),
            onDisabled = Color(0xFF596171),
            monoBackground = Color(0xFF252D3B),
        )
    }

object RoundSyncTokens {
    val colors: RoundSyncColors
        @Composable get() = LocalRoundSyncColors.current
}

private val RoundSyncTypography =
    Typography(
        displayLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 34.sp,
                lineHeight = 40.sp,
            ),
        displayMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 30.sp,
                lineHeight = 36.sp,
            ),
        displaySmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 26.sp,
                lineHeight = 32.sp,
            ),
        headlineLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                lineHeight = 30.sp,
            ),
        headlineMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                lineHeight = 28.sp,
            ),
        headlineSmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 21.sp,
                lineHeight = 26.sp,
            ),
        titleLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 21.sp,
                lineHeight = 25.sp,
            ),
        titleMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                lineHeight = 21.sp,
            ),
        titleSmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                lineHeight = 18.sp,
            ),
        bodyLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = 16.sp,
                lineHeight = 23.sp,
            ),
        bodyMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = 15.sp,
                lineHeight = 21.sp,
            ),
        bodySmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 19.sp,
            ),
        labelLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                lineHeight = 19.sp,
            ),
        labelMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                lineHeight = 17.sp,
            ),
        labelSmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            ),
    )

/** Blue mockup geometry: 8dp actions/fields, 10dp cards, 12dp dialogs/FAB. */
private val RoundSyncShapes =
    Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(10.dp),
        large = RoundedCornerShape(12.dp),
        extraLarge = RoundedCornerShape(16.dp),
    )

/**
 * Low-level Material 3 theme. App hosts should use RoundSyncHostTheme so dark mode follows the
 * in-app preference and dynamic color stays disabled to match the XML/AppCompat color contract.
 */
@Composable
fun RoundSyncTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors: ColorScheme =
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }

            darkTheme -> {
                darkColors()
            }

            else -> {
                lightColors()
            }
        }
    val extendedColors = if (darkTheme) darkExtendedColors() else lightExtendedColors()
    CompositionLocalProvider(LocalRoundSyncColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colors,
            typography = RoundSyncTypography,
            shapes = RoundSyncShapes,
            content = content,
        )
    }
}

@Composable
private fun lightExtendedColors() =
    RoundSyncColors(
        border = colorResource(R.color.md_theme_light_outline),
        secondaryText = colorResource(R.color.md_theme_light_secondary),
        softAccent = colorResource(R.color.md_theme_light_primaryContainer),
        onSoftAccent = colorResource(R.color.md_theme_light_onPrimaryContainer),
        danger = colorResource(R.color.md_theme_light_error),
        dangerBackground = colorResource(R.color.md_theme_light_errorContainer),
        onDangerBackground = colorResource(R.color.md_theme_light_onErrorContainer),
        warning = colorResource(R.color.md_theme_light_tertiary),
        warningBackground = colorResource(R.color.md_theme_light_tertiaryContainer),
        onWarningBackground = colorResource(R.color.md_theme_light_onTertiaryContainer),
        disabledBackground = colorResource(R.color.md_theme_light_disabled),
        onDisabled = colorResource(R.color.md_theme_light_onDisabled),
        monoBackground = colorResource(R.color.md_theme_light_mono),
    )

@Composable
private fun darkExtendedColors() =
    RoundSyncColors(
        border = colorResource(R.color.md_theme_dark_outline),
        secondaryText = colorResource(R.color.md_theme_dark_secondary),
        softAccent = colorResource(R.color.md_theme_dark_primaryContainer),
        onSoftAccent = colorResource(R.color.md_theme_dark_onPrimaryContainer),
        danger = colorResource(R.color.md_theme_dark_error),
        dangerBackground = colorResource(R.color.md_theme_dark_errorContainer),
        onDangerBackground = colorResource(R.color.md_theme_dark_onErrorContainer),
        warning = colorResource(R.color.md_theme_dark_tertiary),
        warningBackground = colorResource(R.color.md_theme_dark_tertiaryContainer),
        onWarningBackground = colorResource(R.color.md_theme_dark_onTertiaryContainer),
        disabledBackground = colorResource(R.color.md_theme_dark_disabled),
        onDisabled = colorResource(R.color.md_theme_dark_onDisabled),
        monoBackground = colorResource(R.color.md_theme_dark_mono),
    )

@Composable
private fun darkColors() =
    darkColorScheme(
        primary = colorResource(R.color.md_theme_dark_primary),
        onPrimary = colorResource(R.color.md_theme_dark_onPrimary),
        primaryContainer = colorResource(R.color.md_theme_dark_primaryContainer),
        onPrimaryContainer = colorResource(R.color.md_theme_dark_onPrimaryContainer),
        secondary = colorResource(R.color.md_theme_dark_secondary),
        onSecondary = colorResource(R.color.md_theme_dark_onSecondary),
        secondaryContainer = colorResource(R.color.md_theme_dark_secondaryContainer),
        onSecondaryContainer = colorResource(R.color.md_theme_dark_onSecondaryContainer),
        tertiary = colorResource(R.color.md_theme_dark_tertiary),
        onTertiary = colorResource(R.color.md_theme_dark_onTertiary),
        tertiaryContainer = colorResource(R.color.md_theme_dark_tertiaryContainer),
        onTertiaryContainer = colorResource(R.color.md_theme_dark_onTertiaryContainer),
        error = colorResource(R.color.md_theme_dark_error),
        onError = colorResource(R.color.md_theme_dark_onError),
        errorContainer = colorResource(R.color.md_theme_dark_errorContainer),
        onErrorContainer = colorResource(R.color.md_theme_dark_onErrorContainer),
        background = colorResource(R.color.md_theme_dark_background),
        onBackground = colorResource(R.color.md_theme_dark_onBackground),
        surface = colorResource(R.color.md_theme_dark_surface),
        onSurface = colorResource(R.color.md_theme_dark_onSurface),
        surfaceVariant = colorResource(R.color.md_theme_dark_surfaceVariant),
        onSurfaceVariant = colorResource(R.color.md_theme_dark_onSurfaceVariant),
        outline = colorResource(R.color.md_theme_dark_outline),
        outlineVariant = colorResource(R.color.md_theme_dark_outlineVariant),
        inverseSurface = colorResource(R.color.md_theme_dark_inverseSurface),
        inverseOnSurface = colorResource(R.color.md_theme_dark_inverseOnSurface),
        inversePrimary = colorResource(R.color.md_theme_dark_inversePrimary),
        surfaceDim = colorResource(R.color.md_theme_dark_surfaceDim),
        surfaceBright = colorResource(R.color.md_theme_dark_surfaceBright),
        surfaceContainerLowest = colorResource(R.color.md_theme_dark_surfaceContainerLowest),
        surfaceContainerLow = colorResource(R.color.md_theme_dark_surfaceContainerLow),
        surfaceContainer = colorResource(R.color.md_theme_dark_surfaceContainer),
        surfaceContainerHigh = colorResource(R.color.md_theme_dark_surfaceContainerHigh),
        surfaceContainerHighest = colorResource(R.color.md_theme_dark_surfaceContainerHighest),
        scrim = colorResource(R.color.md_theme_dark_scrim),
    )

@Composable
private fun lightColors() =
    lightColorScheme(
        primary = colorResource(R.color.md_theme_light_primary),
        onPrimary = colorResource(R.color.md_theme_light_onPrimary),
        primaryContainer = colorResource(R.color.md_theme_light_primaryContainer),
        onPrimaryContainer = colorResource(R.color.md_theme_light_onPrimaryContainer),
        secondary = colorResource(R.color.md_theme_light_secondary),
        onSecondary = colorResource(R.color.md_theme_light_onSecondary),
        secondaryContainer = colorResource(R.color.md_theme_light_secondaryContainer),
        onSecondaryContainer = colorResource(R.color.md_theme_light_onSecondaryContainer),
        tertiary = colorResource(R.color.md_theme_light_tertiary),
        onTertiary = colorResource(R.color.md_theme_light_onTertiary),
        tertiaryContainer = colorResource(R.color.md_theme_light_tertiaryContainer),
        onTertiaryContainer = colorResource(R.color.md_theme_light_onTertiaryContainer),
        error = colorResource(R.color.md_theme_light_error),
        onError = colorResource(R.color.md_theme_light_onError),
        errorContainer = colorResource(R.color.md_theme_light_errorContainer),
        onErrorContainer = colorResource(R.color.md_theme_light_onErrorContainer),
        background = colorResource(R.color.md_theme_light_background),
        onBackground = colorResource(R.color.md_theme_light_onBackground),
        surface = colorResource(R.color.md_theme_light_surface),
        onSurface = colorResource(R.color.md_theme_light_onSurface),
        surfaceVariant = colorResource(R.color.md_theme_light_surfaceVariant),
        onSurfaceVariant = colorResource(R.color.md_theme_light_onSurfaceVariant),
        outline = colorResource(R.color.md_theme_light_outline),
        outlineVariant = colorResource(R.color.md_theme_light_outlineVariant),
        inverseSurface = colorResource(R.color.md_theme_light_inverseSurface),
        inverseOnSurface = colorResource(R.color.md_theme_light_inverseOnSurface),
        inversePrimary = colorResource(R.color.md_theme_light_inversePrimary),
        surfaceDim = colorResource(R.color.md_theme_light_surfaceDim),
        surfaceBright = colorResource(R.color.md_theme_light_surfaceBright),
        surfaceContainerLowest = colorResource(R.color.md_theme_light_surfaceContainerLowest),
        surfaceContainerLow = colorResource(R.color.md_theme_light_surfaceContainerLow),
        surfaceContainer = colorResource(R.color.md_theme_light_surfaceContainer),
        surfaceContainerHigh = colorResource(R.color.md_theme_light_surfaceContainerHigh),
        surfaceContainerHighest = colorResource(R.color.md_theme_light_surfaceContainerHighest),
        scrim = colorResource(R.color.md_theme_light_scrim),
    )
