package ca.pkay.rcloneexplorer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import ca.pkay.rcloneexplorer.util.ActivityHelper

/**
 * Explorer-local Blue palette from the approved mockups. Global design-system colors
 * remain owned separately; the explorer overrides its own Material 3 color scheme
 * locally so light/dark parity holds without changing app-wide resources.
 */
internal data class ExplorerPalette(
    val accent: Color,
    val onAccent: Color,
    val background: Color,
    val surface: Color,
    val text: Color,
    val secondary: Color,
    val border: Color,
    val soft: Color,
    val fileIconTile: Color,
    val danger: Color,
    val dangerContainer: Color,
    val disabled: Color,
    val off: Color,
)

internal fun explorerPalette(darkTheme: Boolean): ExplorerPalette =
    if (darkTheme) {
        ExplorerPalette(
            accent = Color(0xFF98BAFF),
            onAccent = Color(0xFF061940),
            background = Color(0xFF10131A),
            surface = Color(0xFF191D26),
            text = Color(0xFFF4F6FB),
            secondary = Color(0xFFBAC3D4),
            border = Color(0xFF727F97),
            soft = Color(0xFF1C335B),
            fileIconTile = Color(0xFF242B38),
            danger = Color(0xFFFF9583),
            dangerContainer = Color(0xFF431B18),
            disabled = Color(0xFF303540),
            off = Color(0xFF596171),
        )
    } else {
        ExplorerPalette(
            accent = Color(0xFF0545BF),
            onAccent = Color(0xFFFFFFFF),
            background = Color(0xFFF7F8FB),
            surface = Color(0xFFFFFFFF),
            text = Color(0xFF151923),
            secondary = Color(0xFF4C5463),
            border = Color(0xFF798291),
            soft = Color(0xFFE6EEFF),
            fileIconTile = Color(0xFFEEF2F8),
            danger = Color(0xFFAF1C18),
            dangerContainer = Color(0xFFFFEBE8),
            disabled = Color(0xFFE5E8EF),
            off = Color(0xFFB1B9C8),
        )
    }

internal val LocalExplorerPalette = staticCompositionLocalOf { explorerPalette(darkTheme = false) }

@Composable
internal fun rememberExplorerPalette(): ExplorerPalette {
    val context = LocalContext.current
    val darkTheme = ActivityHelper.isDarkTheme(context)
    return remember(darkTheme) { explorerPalette(darkTheme) }
}

@Composable
internal fun ExplorerTheme(content: @Composable () -> Unit) {
    val palette = rememberExplorerPalette()
    val base = MaterialTheme.colorScheme
    val scheme =
        base.copy(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.soft,
            onPrimaryContainer = palette.accent,
            background = palette.background,
            onBackground = palette.text,
            surface = palette.surface,
            onSurface = palette.text,
            surfaceVariant = palette.soft,
            onSurfaceVariant = palette.secondary,
            outline = palette.border,
            error = palette.danger,
            onError = Color.White,
            errorContainer = palette.dangerContainer,
            onErrorContainer = palette.danger,
        )
    CompositionLocalProvider(LocalExplorerPalette provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            typography = MaterialTheme.typography,
            shapes = MaterialTheme.shapes,
            content = content,
        )
    }
}
