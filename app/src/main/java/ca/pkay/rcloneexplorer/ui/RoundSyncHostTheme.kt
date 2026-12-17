package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper

/**
 * Host-level Compose theme used by activities, fragments, and dialogs.
 *
 * Dark mode follows the in-app theme setting via [ActivityHelper.isDarkTheme] so Compose chrome
 * stays aligned with the AppCompat/XML theme instead of only following the system night mode.
 * Dynamic color is intentionally disabled: the XML theme and values-v31 `md_theme_*` resource
 * overrides define the app's color contract, and platform dynamic schemes would make Compose
 * surfaces diverge from the surrounding XML/AppCompat views.
 */
@Composable
internal fun RoundSyncHostTheme(
    darkTheme: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val resolvedDarkTheme = darkTheme ?: ActivityHelper.isDarkTheme(context)
    RoundSyncTheme(
        darkTheme = resolvedDarkTheme,
        dynamicColor = false,
        content = content,
    )
}
