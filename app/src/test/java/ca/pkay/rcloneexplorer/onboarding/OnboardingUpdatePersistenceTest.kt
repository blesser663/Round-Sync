package ca.pkay.rcloneexplorer.onboarding

import android.content.Context
import android.os.Bundle
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.lifecycle.viewModelScope
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.MainDispatcherRule
import ca.pkay.rcloneexplorer.preferences.SettingsKeys
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.TestPreferencesDataStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class OnboardingUpdatePersistenceTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Suppress("LongParameterList")
    private fun input(
        v1Completed: Boolean = false,
        v2Completed: Boolean = false,
        updatesAlreadyEnabled: Boolean = false,
        storageGranted: Boolean = true,
        notificationsGranted: Boolean = true,
        batteryOptimizationsExempt: Boolean = true,
        notificationsSupported: Boolean = true,
        managedInstallation: Boolean = false,
    ): OnboardingStartupInput =
        OnboardingStartupInput(
            v1Completed = v1Completed,
            v2Completed = v2Completed,
            updatesAlreadyEnabled = updatesAlreadyEnabled,
            storageGranted = storageGranted,
            notificationsGranted = notificationsGranted,
            batteryOptimizationsExempt = batteryOptimizationsExempt,
            notificationsSupported = notificationsSupported,
            managedInstallation = managedInstallation,
        )

    private fun snapshot(viewModel: OnboardingViewModel): OnboardingSavedState {
        val bundle = Bundle()
        viewModel.savedState().writeTo(bundle)
        return checkNotNull(OnboardingSavedState.readFrom(bundle))
    }

    @Test
    fun interruptedOptOutResumesBeforeFinishingAfterProcessDeath() =
        runBlocking {
            val legacy = PreferenceManager.getDefaultSharedPreferences(ApplicationProvider.getApplicationContext())
            legacy.edit().clear().commit()
            val dataStore = TestPreferencesDataStore()
            val store = SettingsStore(dataStore, legacy)
            val startup = input(v1Completed = true, v2Completed = true)
            val original = OnboardingViewModel(store)
            original.initialize(startup)
            original.setAppUpdates(true)
            assertTrue(original.awaitPendingWrite())
            val gate = dataStore.gateNextWrite()
            original.setAppUpdates(false)
            gate.started.await()
            assertEquals(OnboardingAction.Advance, original.onPrimaryAction(storageGranted = true))
            assertEquals(OnboardingAction.Advance, original.onPrimaryAction(storageGranted = true))
            assertEquals(OnboardingAction.Finish, original.onPrimaryAction(storageGranted = true))
            val saved = snapshot(original)
            original.viewModelScope.cancel()
            gate.release.complete(Unit)
            assertTrue(store.get().appUpdates)

            val restored = OnboardingViewModel(store)
            restored.initialize(startup.copy(updatesAlreadyEnabled = true), saved)
            assertTrue(restored.state.value.finishRequested)
            assertTrue(restored.awaitPendingWrite())
            assertFalse(restored.state.value.appUpdatesEnabled)
            assertFalse(store.get().appUpdates)
            assertFalse(legacy.getBoolean(SettingsKeys.APP_UPDATES, true))
        }

    @Test
    fun failedOptOutRestoresRetryAndKeepSavedDoesNotWriteOnRecreation() =
        runBlocking {
            val legacy = PreferenceManager.getDefaultSharedPreferences(ApplicationProvider.getApplicationContext())
            legacy.edit().clear().commit()
            val dataStore = TestPreferencesDataStore()
            val store = SettingsStore(dataStore, legacy)
            val startup = input(v1Completed = true, v2Completed = true)
            val original = OnboardingViewModel(store)
            original.initialize(startup)
            original.setAppUpdates(true)
            assertTrue(original.awaitPendingWrite())
            dataStore.enqueueWrite(false)
            original.setAppUpdates(false)
            assertFalse(original.awaitPendingWrite())

            val enabled = startup.copy(updatesAlreadyEnabled = true)
            val restored = OnboardingViewModel(store)
            restored.initialize(enabled, snapshot(original))
            assertFalse(restored.awaitPendingWrite())
            assertTrue(restored.state.value.appUpdatesEnabled)
            assertEquals(false, restored.state.value.appUpdatesRetryValue)
            restored.keepSavedAppUpdates()
            val kept = OnboardingViewModel(store)
            kept.initialize(enabled, snapshot(restored))
            assertTrue(kept.awaitPendingWrite())
            assertTrue(kept.state.value.appUpdatesEnabled)
            assertEquals(2, dataStore.updateAttempts.get())
        }

    @Test
    fun failedAppUpdatesWriteRevertsDisplayAndBlocksCompletion() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = PreferenceManager.getDefaultSharedPreferences(context)
            legacy.edit().clear().commit()
            val dataStore = TestPreferencesDataStore()
            val store = SettingsStore(dataStore, legacy)
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = true,
                    notificationsSupported = false,
                ),
            )
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingSlideId.UPDATE_CHECK,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            dataStore.failUpdates = true

            viewModel.setAppUpdates(true)
            viewModel.awaitPendingWrite()

            assertFalse(
                "Displayed preference must match the saved value after a failed write",
                viewModel.state.value.appUpdatesEnabled,
            )
            assertFalse(store.get().appUpdates)
            assertFalse(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))

            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingSlideId.SUCCESS,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            assertEquals(
                "Completion must not proceed while the preference is unsaved",
                OnboardingAction.None,
                viewModel.onPrimaryAction(storageGranted = true),
            )
            assertFalse(viewModel.state.value.finishRequested)
        }

    @Test
    fun failedUpgradeResetKeepsSavedOptInVisibleAndBlocksCompletionUntilRecovered() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = PreferenceManager.getDefaultSharedPreferences(context)
            legacy
                .edit()
                .clear()
                .putBoolean(SettingsKeys.APP_UPDATES, true)
                .commit()
            val dataStore =
                TestPreferencesDataStore(
                    preferencesOf(booleanPreferencesKey(SettingsKeys.APP_UPDATES) to true),
                )
            dataStore.enqueueWrite(false)
            val store = SettingsStore(dataStore, legacy)
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = false,
                    updatesAlreadyEnabled = true,
                    notificationsSupported = false,
                ),
            )
            viewModel.awaitPendingWrite()

            assertTrue(
                "Failed upgrade reset must not claim the opt-in was cleared",
                viewModel.state.value.appUpdatesEnabled,
            )
            assertTrue(viewModel.state.value.appUpdatesSaveFailed)
            assertTrue(store.get().appUpdates)
            assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))

            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingSlideId.SUCCESS,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            assertEquals(
                OnboardingAction.None,
                viewModel.onPrimaryAction(storageGranted = true),
            )
            assertFalse(viewModel.state.value.finishRequested)

            dataStore.failUpdates = false
            viewModel.retryAppUpdates()
            viewModel.awaitPendingWrite()

            assertFalse(viewModel.state.value.appUpdatesEnabled)
            assertFalse(viewModel.state.value.appUpdatesSaveFailed)
            assertFalse(store.get().appUpdates)
            assertFalse(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
            assertEquals(OnboardingAction.Finish, viewModel.onPrimaryAction(storageGranted = true))
            assertTrue(viewModel.state.value.finishRequested)
        }

    @Test
    fun failedAppUpdatesWriteCanBeRetriedSuccessfullyAndCompletes() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = PreferenceManager.getDefaultSharedPreferences(context)
            legacy.edit().clear().commit()
            val dataStore = TestPreferencesDataStore()
            val store = SettingsStore(dataStore, legacy)
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = true,
                    notificationsSupported = false,
                ),
            )
            dataStore.failUpdates = true
            viewModel.setAppUpdates(true)
            viewModel.awaitPendingWrite()
            assertFalse(viewModel.state.value.appUpdatesEnabled)
            assertTrue(viewModel.state.value.appUpdatesSaveFailed)

            dataStore.failUpdates = false
            viewModel.retryAppUpdates()
            viewModel.awaitPendingWrite()

            assertTrue(viewModel.state.value.appUpdatesEnabled)
            assertFalse(viewModel.state.value.appUpdatesSaveFailed)
            assertTrue(store.get().appUpdates)
            assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(OnboardingAction.Finish, viewModel.onPrimaryAction(storageGranted = true))
            assertTrue(viewModel.state.value.finishRequested)
        }

    @Test
    fun rapidTogglesRevertToLastSavedValueWhenLatestWriteFails() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = PreferenceManager.getDefaultSharedPreferences(context)
            legacy.edit().clear().commit()
            val dataStore = TestPreferencesDataStore()
            val firstGate = dataStore.gateNextWrite()
            dataStore.enqueueWrite(true)
            dataStore.enqueueWrite(false)
            val store = SettingsStore(dataStore, legacy)
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = true,
                    notificationsSupported = false,
                ),
            )

            viewModel.setAppUpdates(true)
            assertTrue(firstGate.started.isCompleted)
            val secondGate = dataStore.gateNextWrite()
            viewModel.setAppUpdates(false)
            firstGate.release.complete(Unit)
            secondGate.started.await()
            assertFalse(
                "Stale success must not overwrite the newer optimistic toggle",
                viewModel.state.value.appUpdatesEnabled,
            )
            assertFalse(viewModel.state.value.appUpdatesSaveFailed)
            secondGate.release.complete(Unit)
            viewModel.awaitPendingWrite()

            assertTrue(
                "Latest failed off-toggle must display the saved enabled value",
                viewModel.state.value.appUpdatesEnabled,
            )
            assertTrue(viewModel.state.value.appUpdatesSaveFailed)
            assertTrue(store.get().appUpdates)
            assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
            assertEquals(2, dataStore.updateAttempts.get())

            dataStore.enqueueWrite(true)
            viewModel.retryAppUpdates()
            viewModel.awaitPendingWrite()

            assertFalse(viewModel.state.value.appUpdatesEnabled)
            assertFalse(viewModel.state.value.appUpdatesSaveFailed)
            assertFalse(store.get().appUpdates)
            assertFalse(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
            assertEquals(3, dataStore.updateAttempts.get())
        }

    @Test
    fun rapidTogglesIgnoreEarlierFailureWhenLatestWriteSucceeds() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = PreferenceManager.getDefaultSharedPreferences(context)
            legacy.edit().clear().commit()
            val dataStore = TestPreferencesDataStore()
            val firstGate = dataStore.gateNextWrite()
            dataStore.enqueueWrite(false)
            dataStore.enqueueWrite(true)
            val store = SettingsStore(dataStore, legacy)
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = true,
                    notificationsSupported = false,
                ),
            )

            viewModel.setAppUpdates(true)
            assertTrue(firstGate.started.isCompleted)
            val secondGate = dataStore.gateNextWrite()
            viewModel.setAppUpdates(false)
            firstGate.release.complete(Unit)
            secondGate.started.await()
            assertFalse(
                "Stale failure must not clear or revert the newer toggle",
                viewModel.state.value.appUpdatesEnabled || viewModel.state.value.appUpdatesSaveFailed,
            )
            secondGate.release.complete(Unit)
            viewModel.awaitPendingWrite()

            assertFalse(viewModel.state.value.appUpdatesEnabled)
            assertFalse(viewModel.state.value.appUpdatesSaveFailed)
            assertFalse(store.get().appUpdates)
            assertFalse(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
            assertEquals(2, dataStore.updateAttempts.get())
        }

    @Test
    fun failedToggleOffKeepsSavedEnabledDisplayUntilRetry() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = PreferenceManager.getDefaultSharedPreferences(context)
            legacy
                .edit()
                .clear()
                .putBoolean(SettingsKeys.APP_UPDATES, true)
                .commit()
            val dataStore =
                TestPreferencesDataStore(
                    preferencesOf(booleanPreferencesKey(SettingsKeys.APP_UPDATES) to true),
                )
            dataStore.failUpdates = true
            val store = SettingsStore(dataStore, legacy)
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = true,
                    updatesAlreadyEnabled = true,
                    notificationsSupported = false,
                ),
            )

            viewModel.setAppUpdates(false)
            viewModel.awaitPendingWrite()

            assertTrue(viewModel.state.value.appUpdatesEnabled)
            assertTrue(viewModel.state.value.appUpdatesSaveFailed)
            assertTrue(store.get().appUpdates)
            assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))

            dataStore.failUpdates = false
            viewModel.retryAppUpdates()
            viewModel.awaitPendingWrite()

            assertFalse(viewModel.state.value.appUpdatesEnabled)
            assertFalse(viewModel.state.value.appUpdatesSaveFailed)
            assertFalse(store.get().appUpdates)
            assertFalse(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
        }

    @Test
    fun failedUpgradeResetCanKeepSavedOptInAndComplete() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = PreferenceManager.getDefaultSharedPreferences(context)
            legacy
                .edit()
                .clear()
                .putBoolean(SettingsKeys.APP_UPDATES, true)
                .commit()
            val dataStore =
                TestPreferencesDataStore(
                    preferencesOf(booleanPreferencesKey(SettingsKeys.APP_UPDATES) to true),
                )
            dataStore.enqueueWrite(false)
            val store = SettingsStore(dataStore, legacy)
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = false,
                    updatesAlreadyEnabled = true,
                    notificationsSupported = false,
                ),
            )
            viewModel.awaitPendingWrite()

            assertTrue(viewModel.state.value.appUpdatesEnabled)
            assertTrue(viewModel.state.value.appUpdatesSaveFailed)
            assertTrue(store.get().appUpdates)
            assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))

            val attemptsBeforeKeep = dataStore.updateAttempts.get()
            viewModel.keepSavedAppUpdates()

            assertEquals(
                "Keep saved must not start another settings write",
                attemptsBeforeKeep,
                dataStore.updateAttempts.get(),
            )
            assertTrue(
                "Keep saved must retain the confirmed enabled setting after a failed upgrade reset",
                viewModel.state.value.appUpdatesEnabled,
            )
            assertFalse(viewModel.state.value.appUpdatesSaveFailed)
            assertTrue(viewModel.awaitPendingWrite())
            assertTrue(store.get().appUpdates)
            assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingSlideId.SUCCESS,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            assertEquals(OnboardingAction.Finish, viewModel.onPrimaryAction(storageGranted = true))
            assertTrue(viewModel.state.value.finishRequested)
        }

    @Test
    fun persistentWriteFailureCanKeepSavedValueAndComplete() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = PreferenceManager.getDefaultSharedPreferences(context)
            legacy.edit().clear().commit()
            val dataStore = TestPreferencesDataStore()
            dataStore.failUpdates = true
            val store = SettingsStore(dataStore, legacy)
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = true,
                    notificationsSupported = false,
                ),
            )

            viewModel.setAppUpdates(true)
            assertFalse(viewModel.awaitPendingWrite())
            assertFalse(viewModel.state.value.appUpdatesEnabled)
            assertTrue(viewModel.state.value.appUpdatesSaveFailed)
            assertTrue(store.get().appUpdates.not())
            assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false).not())

            viewModel.keepSavedAppUpdates()

            assertFalse(viewModel.state.value.appUpdatesEnabled)
            assertFalse(viewModel.state.value.appUpdatesSaveFailed)
            assertTrue(viewModel.awaitPendingWrite())
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(OnboardingAction.Finish, viewModel.onPrimaryAction(storageGranted = true))
            assertTrue(viewModel.state.value.finishRequested)
            assertFalse(store.get().appUpdates)
            assertFalse(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
        }
}
