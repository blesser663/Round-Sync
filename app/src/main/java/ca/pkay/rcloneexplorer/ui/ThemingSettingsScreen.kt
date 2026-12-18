package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Settings.optionIndex
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot

@Composable
internal fun ThemingSettingsScreen(
    snapshot: SettingsSnapshot,
    themeLabels: List<String>,
    themeIds: List<String>,
    onThemeChange: (String) -> Unit,
    onWrapFilenamesChange: (Boolean) -> Unit,
) {
    SettingsPage {
        SettingsSection(title = stringResource(R.string.look_and_feel)) {
            SettingsDropdownRow(
                label = stringResource(R.string.theme_title),
                options = themeLabels,
                selectedIndex = optionIndex(themeIds, snapshot.theme),
                onSelect = { index ->
                    themeIds.getOrNull(index)?.let(onThemeChange)
                },
            )
            SettingsDivider()
            SettingsToggleRow(
                title = stringResource(R.string.wrap_filenames),
                summary = stringResource(R.string.wrap_filenames_summary),
                checked = snapshot.wrapFilenames,
                onCheckedChange = onWrapFilenamesChange,
            )
        }
    }
}
