package ca.pkay.rcloneexplorer.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource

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
    val colors =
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
    MaterialTheme(colorScheme = colors, content = content)
}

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
        inverseSurface = colorResource(R.color.md_theme_dark_inverseSurface),
        inverseOnSurface = colorResource(R.color.md_theme_dark_inverseOnSurface),
        inversePrimary = colorResource(R.color.md_theme_dark_inversePrimary),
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
        inverseSurface = colorResource(R.color.md_theme_light_inverseSurface),
        inverseOnSurface = colorResource(R.color.md_theme_light_inverseOnSurface),
        inversePrimary = colorResource(R.color.md_theme_light_inversePrimary),
    )
