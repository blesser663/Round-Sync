package ca.pkay.rcloneexplorer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.colorResource
import ca.pkay.rcloneexplorer.R

@Composable
fun RoundSyncTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) {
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
            inversePrimary = colorResource(R.color.md_theme_dark_inversePrimary)
        )
    } else {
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
            inversePrimary = colorResource(R.color.md_theme_light_inversePrimary)
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}
