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
import ca.pkay.rcloneexplorer.ui.settingsEntries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenMigrationTest {
    @Test
    fun settingsEntriesPreserveCategoriesBackupActionsAndLabels() {
        val categoryEntries = settingsEntries.mapNotNull { it.destination as? SettingsDestination.Category }
        val backupEntries = settingsEntries.mapNotNull { it.destination as? SettingsDestination.Backup }
        assertEquals(
            listOf(
                SettingsFragment.GENERAL_SETTINGS,
                SettingsFragment.FILE_ACCESS_SETTINGS,
                SettingsFragment.LOOK_AND_FEEL_SETTINGS,
                SettingsFragment.NOTIFICATION_SETTINGS,
                SettingsFragment.LOGGING_SETTINGS,
            ),
            categoryEntries.map { it.category },
        )
        assertEquals(
            listOf(MainActivity.MAIN_ACTIVITY_START_IMPORT, MainActivity.MAIN_ACTIVITY_START_EXPORT),
            backupEntries.map { it.action },
        )
        assertEquals(settingsEntries.size, settingsEntries.map { it.titleRes }.distinct().size)
        assertEquals(settingsEntries.size, settingsEntries.map { it.summaryRes }.distinct().size)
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
