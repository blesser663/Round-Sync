package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.Activities.libraryCredits
import ca.pkay.rcloneexplorer.Dialogs.pickerUnits
import ca.pkay.rcloneexplorer.Dialogs.sortSelection
import ca.pkay.rcloneexplorer.Fragments.PermissionUiState
import ca.pkay.rcloneexplorer.Fragments.TriggerScreen
import ca.pkay.rcloneexplorer.Fragments.triggerScreen
import ca.pkay.rcloneexplorer.Settings.SettingsFragment
import ca.pkay.rcloneexplorer.ui.SettingsDestination
import ca.pkay.rcloneexplorer.ui.settingsAboutEntries
import ca.pkay.rcloneexplorer.ui.settingsAppEntries
import ca.pkay.rcloneexplorer.ui.settingsConfigurationEntries
import ca.pkay.rcloneexplorer.ui.settingsEntries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenMigrationTest {
    @Test
    fun settingsEntriesPreserveCategoriesBackupActionsAndLabels() {
        assertEquals(
            listOf(
                SettingsDestination.Category(SettingsFragment.GENERAL_SETTINGS),
                SettingsDestination.Category(SettingsFragment.FILE_ACCESS_SETTINGS),
                SettingsDestination.Category(SettingsFragment.LOOK_AND_FEEL_SETTINGS),
                SettingsDestination.Category(SettingsFragment.NOTIFICATION_SETTINGS),
                SettingsDestination.SystemAccess,
                SettingsDestination.Category(SettingsFragment.LOGGING_SETTINGS),
            ),
            settingsAppEntries.map { it.destination },
        )
        assertEquals(
            listOf(
                SettingsDestination.Backup(MainActivity.MAIN_ACTIVITY_START_IMPORT),
                SettingsDestination.Backup(MainActivity.MAIN_ACTIVITY_START_EXPORT),
            ),
            settingsConfigurationEntries.map { it.destination },
        )
        assertEquals(
            listOf(SettingsDestination.About),
            settingsAboutEntries.map { it.destination },
        )
        assertEquals(
            settingsAppEntries + settingsConfigurationEntries + settingsAboutEntries,
            settingsEntries,
        )
        assertEquals(
            listOf(
                R.string.settings_header_general,
                R.string.file_access,
                R.string.look_and_feel,
                R.string.notifications_pref_title,
                R.string.wave10_settings_system_access,
                R.string.logging_settings_header,
                R.string.import_rclone_config,
                R.string.export_rclone_config,
                R.string.title_activity_about,
            ),
            settingsEntries.map { it.titleRes },
        )
        assertEquals(settingsEntries.size, settingsEntries.map { it.titleRes }.distinct().size)
        assertEquals(settingsEntries.size, settingsEntries.map { it.iconRes }.distinct().size)
    }

    @Test
    fun savedSortIdsKeepTheirFieldAndDirection() {
        val fields = listOf(R.id.radio_sort_name, R.id.radio_sort_date, R.id.radio_sort_size)
        fields.forEachIndexed { index, field ->
            assertEquals(field to R.id.radio_sort_descending, sortSelection(index * 2 + 1))
            assertEquals(field to R.id.radio_sort_ascending, sortSelection(index * 2 + 2))
        }
        assertEquals(sortSelection(2), sortSelection(0))
    }

    @Test
    fun unitIdsStayIndependentOfDisplayText() {
        assertEquals(listOf(10, 11), pickerUnits(0).map { it.second })
        assertEquals(listOf(20, 21, 22), pickerUnits(1).map { it.second })
        assertEquals(-1, pickerUnits(-1).single().second)
    }

    @Test
    fun triggersRequireTasksEvenWhenOldTriggersRemain() {
        assertEquals(TriggerScreen.NEEDS_TASK, triggerScreen(false, 2))
        assertEquals(TriggerScreen.NEEDS_TASK, triggerScreen(false, 0))
        assertEquals(TriggerScreen.LIST, triggerScreen(true, 1))
        assertEquals(TriggerScreen.EMPTY, triggerScreen(true, 0))
    }

    @Test
    fun libraryRowsHaveDistinctNamesAndBothLinks() {
        assertEquals(11, libraryCredits.map { it.name }.distinct().size)
        assertTrue(libraryCredits.all { it.url.isNotBlank() && it.licenceUrl.isNotBlank() })
    }

    @Test
    fun permissionsFinishOnlyWhenEveryCardIsGranted() {
        assertEquals(false, PermissionUiState(storageGranted = true, notificationsGranted = true).allGranted)
        assertEquals(false, PermissionUiState(batteryOptimizationsExempt = true).allGranted)
        assertEquals(
            true,
            PermissionUiState(
                storageGranted = true,
                notificationsGranted = true,
                batteryOptimizationsExempt = true,
            ).allGranted,
        )
    }
}
