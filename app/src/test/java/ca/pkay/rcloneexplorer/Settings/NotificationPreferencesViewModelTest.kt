@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Settings

import ca.pkay.rcloneexplorer.MainDispatcherRule
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationPreferencesViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun managedInstallationCheckRunsOffMainAndControlsUpdateGroupVisibility() =
        runTest(mainDispatcherRule.dispatcher) {
            val snapshot = SettingsSnapshot(appUpdates = true)
            var managedChecks = 0
            val viewModel =
                NotificationPreferencesViewModel(
                    settings = MutableStateFlow(snapshot),
                    writeAppUpdates = {},
                    writeNotificationReports = {},
                    isManagedInstallation = {
                        managedChecks++
                        true
                    },
                    scheduleUpdates = {},
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )

            assertEquals(0, managedChecks)
            assertNull(viewModel.state.value.snapshot)
            assertNull(viewModel.state.value.showUpdateGroup)
            advanceUntilIdle()

            assertEquals(1, managedChecks)
            assertEquals(snapshot, viewModel.state.value.snapshot)
            assertEquals(false, viewModel.state.value.showUpdateGroup)
        }

    @Test
    fun manualInstallationShowsUpdateGroup() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel =
                NotificationPreferencesViewModel(
                    settings = MutableStateFlow(SettingsSnapshot()),
                    writeAppUpdates = {},
                    writeNotificationReports = {},
                    isManagedInstallation = { false },
                    scheduleUpdates = {},
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )

            advanceUntilIdle()

            assertEquals(true, viewModel.state.value.showUpdateGroup)
        }

    @Test
    fun appUpdatesToggleWritesSettingBeforeScheduling() =
        runTest(mainDispatcherRule.dispatcher) {
            val events = mutableListOf<String>()
            val viewModel =
                NotificationPreferencesViewModel(
                    settings = MutableStateFlow(SettingsSnapshot()),
                    writeAppUpdates = { enabled -> events.add("write:$enabled") },
                    writeNotificationReports = {},
                    isManagedInstallation = { false },
                    scheduleUpdates = { events.add("schedule") },
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )
            advanceUntilIdle()

            viewModel.setAppUpdates(true)
            assertEquals(emptyList<String>(), events)
            advanceUntilIdle()

            assertEquals(listOf("write:true", "schedule"), events)
        }

    @Test
    fun notificationReportsToggleWritesSetting() =
        runTest(mainDispatcherRule.dispatcher) {
            val writes = mutableListOf<Boolean>()
            val viewModel =
                NotificationPreferencesViewModel(
                    settings = MutableStateFlow(SettingsSnapshot()),
                    writeAppUpdates = {},
                    writeNotificationReports = { enabled -> writes.add(enabled) },
                    isManagedInstallation = { false },
                    scheduleUpdates = {},
                    ioDispatcher = mainDispatcherRule.dispatcher,
                )
            advanceUntilIdle()

            viewModel.setNotificationReports(false)
            advanceUntilIdle()

            assertEquals(listOf(false), writes)
        }
}
