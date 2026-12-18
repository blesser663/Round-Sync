package ca.pkay.rcloneexplorer.onboarding

import android.content.Context
import android.os.Bundle
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.MainDispatcherRule
import ca.pkay.rcloneexplorer.preferences.SettingsKeys
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.setAppUpdates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class OnboardingViewModelTest {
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

    private fun withStore(
        name: String,
        block: suspend (SettingsStore) -> Unit,
    ) = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val legacy = PreferenceManager.getDefaultSharedPreferences(context)
        legacy.edit().clear().commit()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val directory =
            File(context.filesDir, name).apply {
                deleteRecursively()
                mkdirs()
            }
        try {
            val dataStore =
                PreferenceDataStoreFactory.create(
                    scope = scope,
                    produceFile = { File(directory, "settings.preferences_pb") },
                )
            block(SettingsStore(dataStore, legacy))
        } finally {
            scope.cancel()
            directory.deleteRecursively()
        }
    }

    @Test
    fun writesAreSerializedInCallOrderAndAwaitWaitsForTheLastValue() =
        withStore("onboarding-view-model-test") { store ->
            val legacy = PreferenceManager.getDefaultSharedPreferences(ApplicationProvider.getApplicationContext())
            val viewModel = OnboardingViewModel(store)

            viewModel.setAppUpdates(false)
            viewModel.setAppUpdates(true)
            viewModel.setAppUpdates(false)
            viewModel.setAppUpdates(true)
            viewModel.awaitPendingWrite()

            assertTrue(store.get().appUpdates)
            assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
        }

    @Test
    fun falseResetThenTrueOptInEndsEnabled() =
        withStore("onboarding-view-model-reset-test") { store ->
            val viewModel = OnboardingViewModel(store)

            viewModel.setAppUpdates(false)
            viewModel.awaitPendingWrite()
            assertFalse(store.get().appUpdates)
            viewModel.setAppUpdates(true)
            viewModel.awaitPendingWrite()
            assertTrue(store.get().appUpdates)
        }

    @Test
    fun initializeBuildsConditionalSlidesAndStartsAtFirstSlide() =
        withStore("onboarding-view-model-initialize-test") { store ->
            val viewModel = OnboardingViewModel(store)

            viewModel.initialize(
                input(
                    storageGranted = false,
                    notificationsGranted = false,
                    batteryOptimizationsExempt = false,
                ),
            )

            val state = viewModel.state.value
            assertEquals(
                listOf(
                    OnboardingSlideId.WELCOME,
                    OnboardingSlideId.COMMUNITY,
                    OnboardingSlideId.STORAGE,
                    OnboardingSlideId.NOTIFICATIONS,
                    OnboardingSlideId.BATTERY_OPTIMIZATION,
                    OnboardingSlideId.UPDATE_CHECK,
                    OnboardingSlideId.SUCCESS,
                ),
                state.slides.map { it.id },
            )
            assertEquals(0, state.currentIndex)
            assertEquals(OnboardingSlideId.WELCOME, state.currentSlide?.id)
            assertFalse(state.isLastSlide)
        }

    @Test
    fun initializeRunsOnlyOnce() =
        withStore("onboarding-view-model-single-init-test") { store ->
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(input(v1Completed = true, v2Completed = true))
            val firstState = viewModel.state.value

            viewModel.initialize(input(v1Completed = false, v2Completed = false))

            assertEquals(firstState, viewModel.state.value)
        }

    @Test
    fun storageSlideBlocksUntilPermissionGranted() =
        withStore("onboarding-view-model-storage-test") { store ->
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = true,
                    storageGranted = false,
                    updatesAlreadyEnabled = true,
                ),
            )
            assertEquals(
                OnboardingSlideId.PERMISSION_CHANGED,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = false))
            assertEquals(
                OnboardingSlideId.STORAGE,
                viewModel.state.value.currentSlide
                    ?.id,
            )

            assertEquals(OnboardingAction.RequestStorage, viewModel.onPrimaryAction(storageGranted = false))
            assertEquals(
                OnboardingSlideId.STORAGE,
                viewModel.state.value.currentSlide
                    ?.id,
            )

            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingSlideId.SUCCESS,
                viewModel.state.value.currentSlide
                    ?.id,
            )
        }

    @Test
    fun notificationAndBatterySlidesAdvanceAfterRequestHasBeenAttempted() =
        withStore("onboarding-view-model-policy-test") { store ->
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = true,
                    notificationsGranted = false,
                    batteryOptimizationsExempt = false,
                    updatesAlreadyEnabled = true,
                ),
            )
            assertEquals(
                OnboardingSlideId.PERMISSION_CHANGED,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingSlideId.NOTIFICATIONS,
                viewModel.state.value.currentSlide
                    ?.id,
            )

            assertEquals(OnboardingAction.RequestNotifications, viewModel.onPrimaryAction(storageGranted = true))
            assertTrue(viewModel.state.value.notificationsRequested)
            assertEquals(
                OnboardingSlideId.NOTIFICATIONS,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))

            assertEquals(
                OnboardingSlideId.BATTERY_OPTIMIZATION,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            assertEquals(
                OnboardingAction.RequestBatteryOptimization,
                viewModel.onPrimaryAction(storageGranted = true),
            )
            assertTrue(viewModel.state.value.optimizationRequested)
            assertEquals(
                OnboardingSlideId.BATTERY_OPTIMIZATION,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))

            assertEquals(
                OnboardingSlideId.SUCCESS,
                viewModel.state.value.currentSlide
                    ?.id,
            )
        }

    @Test
    fun backNavigationStopsAtFirstSlideAndDuringCompletion() =
        withStore("onboarding-view-model-back-test") { store ->
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(input(updatesAlreadyEnabled = true, notificationsSupported = false))
            assertEquals(
                OnboardingSlideId.WELCOME,
                viewModel.state.value.currentSlide
                    ?.id,
            )

            assertFalse(viewModel.goBack())
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingSlideId.COMMUNITY,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            assertTrue(viewModel.goBack())
            assertEquals(
                OnboardingSlideId.WELCOME,
                viewModel.state.value.currentSlide
                    ?.id,
            )
        }

    @Test
    fun finishIsRequestedOnceOnLastSlideAndBlocksFurtherActions() =
        withStore("onboarding-view-model-finish-test") { store ->
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = true,
                    updatesAlreadyEnabled = true,
                    notificationsSupported = false,
                ),
            )
            assertEquals(
                OnboardingSlideId.PERMISSION_CHANGED,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingSlideId.SUCCESS,
                viewModel.state.value.currentSlide
                    ?.id,
            )

            assertEquals(OnboardingAction.Finish, viewModel.onPrimaryAction(storageGranted = true))
            assertTrue(viewModel.state.value.finishRequested)
            assertEquals(OnboardingAction.None, viewModel.onPrimaryAction(storageGranted = true))
            assertFalse(viewModel.goBack())
        }

    @Test
    fun savedStateRestoresSlideSwitchAndPermissionRequestFlags() =
        withStore("onboarding-view-model-saved-state-test") { store ->
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    storageGranted = false,
                    notificationsGranted = false,
                    batteryOptimizationsExempt = false,
                ),
            )
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingAction.Advance,
                viewModel.onPrimaryAction(storageGranted = true),
            )
            assertEquals(
                OnboardingAction.RequestNotifications,
                viewModel.onPrimaryAction(storageGranted = true),
            )
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingAction.RequestBatteryOptimization,
                viewModel.onPrimaryAction(storageGranted = true),
            )
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingSlideId.UPDATE_CHECK,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            viewModel.setAppUpdates(true)
            viewModel.awaitPendingWrite()
            val bundle = Bundle()
            viewModel.savedState().writeTo(bundle)

            val restored =
                OnboardingViewModel(store).also { restoredViewModel ->
                    restoredViewModel.initialize(
                        input(
                            v1Completed = true,
                            v2Completed = true,
                            updatesAlreadyEnabled = false,
                            notificationsGranted = true,
                            batteryOptimizationsExempt = true,
                        ),
                        OnboardingSavedState.readFrom(bundle),
                    )
                }

            restored.awaitPendingWrite()
            val state = restored.state.value
            assertEquals(OnboardingSlideId.UPDATE_CHECK, state.currentSlide?.id)
            assertTrue(state.appUpdatesEnabled)
            assertTrue(restored.savedState().appUpdatesEnabled)
        }

    @Test
    fun restoredEnabledUpdateOptInIsRePersistedAfterProcessDeath() =
        withStore("onboarding-view-model-restore-persist-test") { store ->
            assertFalse(store.get().appUpdates)
            val legacy = PreferenceManager.getDefaultSharedPreferences(ApplicationProvider.getApplicationContext())
            assertFalse(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
            val saved =
                OnboardingSavedState(
                    currentSlideId = OnboardingSlideId.UPDATE_CHECK,
                    currentIndex = 1,
                    appUpdatesEnabled = true,
                    slideIds =
                        listOf(
                            OnboardingSlideId.UPDATE_CHECK,
                            OnboardingSlideId.SUCCESS,
                        ),
                )

            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = true,
                    updatesAlreadyEnabled = false,
                    notificationsSupported = false,
                ),
                saved,
            )
            viewModel.awaitPendingWrite()

            assertTrue(viewModel.state.value.appUpdatesEnabled)
            assertTrue(store.get().appUpdates)
            assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
        }

    @Test
    fun savedStateFallsBackToClampedIndexWhenSavedSlideIsNoLongerPresent() =
        withStore("onboarding-view-model-missing-slide-test") { store ->
            val saved =
                OnboardingSavedState(
                    currentSlideId = OnboardingSlideId.UPDATE_CHECK,
                    currentIndex = 6,
                    appUpdatesEnabled = true,
                )
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = true,
                    updatesAlreadyEnabled = true,
                    notificationsSupported = false,
                ),
                saved,
            )
            viewModel.awaitPendingWrite()

            assertEquals(
                OnboardingSlideId.SUCCESS,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            assertTrue(viewModel.state.value.appUpdatesEnabled)
        }

    @Test
    fun upgradeResetWritesFalseThroughStoreAndCompatibilityMirrorThenOptInWins() =
        withStore("onboarding-view-model-upgrade-test") { store ->
            store.setAppUpdates(true)
            val legacy = PreferenceManager.getDefaultSharedPreferences(ApplicationProvider.getApplicationContext())
            assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
            assertEquals(
                OnboardingSlideId.PERMISSION_CHANGED,
                run {
                    val viewModel = OnboardingViewModel(store)
                    viewModel.initialize(
                        input(
                            v1Completed = true,
                            v2Completed = false,
                            updatesAlreadyEnabled = true,
                        ),
                    )
                    assertEquals(
                        listOf(
                            OnboardingSlideId.PERMISSION_CHANGED,
                            OnboardingSlideId.UPDATE_CHECK,
                            OnboardingSlideId.SUCCESS,
                        ),
                        viewModel.state.value.slides
                            .map { it.id },
                    )
                    assertFalse(viewModel.state.value.appUpdatesEnabled)
                    viewModel.awaitPendingWrite()
                    assertFalse(store.get().appUpdates)
                    assertFalse(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
                    viewModel.setAppUpdates(true)
                    viewModel.awaitPendingWrite()
                    assertTrue(store.get().appUpdates)
                    assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
                    viewModel.state.value.currentSlide
                        ?.id
                },
            )
        }

    @Test
    fun savedStatePreservesSlideSequenceAndOptInDuringUpgradeRestoration() =
        withStore("onboarding-view-model-upgrade-restore-test") { store ->
            store.setAppUpdates(true)
            val viewModel = OnboardingViewModel(store)
            val input =
                input(
                    v1Completed = true,
                    v2Completed = false,
                    updatesAlreadyEnabled = true,
                    notificationsSupported = false,
                )
            viewModel.initialize(input)
            assertEquals(
                listOf(
                    OnboardingSlideId.PERMISSION_CHANGED,
                    OnboardingSlideId.UPDATE_CHECK,
                    OnboardingSlideId.SUCCESS,
                ),
                viewModel.state.value.slides
                    .map { it.id },
            )
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingSlideId.UPDATE_CHECK,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            viewModel.setAppUpdates(true)
            viewModel.awaitPendingWrite()
            assertTrue(store.get().appUpdates)

            val bundle = Bundle()
            viewModel.savedState().writeTo(bundle)
            val restored =
                OnboardingViewModel(store).also { restoredViewModel ->
                    restoredViewModel.initialize(
                        input.copy(updatesAlreadyEnabled = true),
                        OnboardingSavedState.readFrom(bundle),
                    )
                }
            restored.awaitPendingWrite()

            val state = restored.state.value
            assertEquals(
                listOf(
                    OnboardingSlideId.PERMISSION_CHANGED,
                    OnboardingSlideId.UPDATE_CHECK,
                    OnboardingSlideId.SUCCESS,
                ),
                state.slides.map { it.id },
            )
            assertEquals(OnboardingSlideId.UPDATE_CHECK, state.currentSlide?.id)
            assertTrue(state.appUpdatesEnabled)
            assertTrue(store.get().appUpdates)
        }

    @Test
    fun upgradeRestorationReappliesFalseResetWhenSavedSelectionIsOff() =
        withStore("onboarding-view-model-upgrade-restore-reset-test") { store ->
            store.setAppUpdates(true)
            val saved =
                OnboardingSavedState(
                    currentSlideId = OnboardingSlideId.UPDATE_CHECK,
                    currentIndex = 1,
                    appUpdatesEnabled = false,
                    slideIds =
                        listOf(
                            OnboardingSlideId.PERMISSION_CHANGED,
                            OnboardingSlideId.UPDATE_CHECK,
                            OnboardingSlideId.SUCCESS,
                        ),
                )
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = false,
                    updatesAlreadyEnabled = true,
                ),
                saved,
            )
            viewModel.awaitPendingWrite()

            assertEquals(
                OnboardingSlideId.UPDATE_CHECK,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            assertFalse(viewModel.state.value.appUpdatesEnabled)
            assertFalse(store.get().appUpdates)
        }

    @Test
    fun savedStatePreservesPassedPermissionSlideWhenRestoredInputChanged() =
        withStore("onboarding-view-model-permission-restore-test") { store ->
            val viewModel = OnboardingViewModel(store)
            viewModel.initialize(
                input(
                    storageGranted = false,
                    updatesAlreadyEnabled = true,
                    notificationsSupported = false,
                ),
            )
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(OnboardingAction.Advance, viewModel.onPrimaryAction(storageGranted = true))
            assertEquals(
                OnboardingSlideId.STORAGE,
                viewModel.state.value.currentSlide
                    ?.id,
            )
            val bundle = Bundle()
            viewModel.savedState().writeTo(bundle)

            val restored =
                OnboardingViewModel(store).also { restoredViewModel ->
                    restoredViewModel.initialize(
                        input(
                            storageGranted = true,
                            updatesAlreadyEnabled = true,
                            notificationsSupported = false,
                        ),
                        OnboardingSavedState.readFrom(bundle),
                    )
                }

            assertEquals(
                OnboardingSlideId.STORAGE,
                restored.state.value.currentSlide
                    ?.id,
            )
            assertEquals(
                listOf(
                    OnboardingSlideId.WELCOME,
                    OnboardingSlideId.COMMUNITY,
                    OnboardingSlideId.STORAGE,
                    OnboardingSlideId.SUCCESS,
                ),
                restored.state.value.slides
                    .map { it.id },
            )
        }

    @Test
    fun savedStateBundleRoundTripsAllValues() {
        val original =
            OnboardingSavedState(
                currentSlideId = OnboardingSlideId.BATTERY_OPTIMIZATION,
                currentIndex = 3,
                appUpdatesEnabled = true,
                optimizationRequested = true,
                notificationsRequested = true,
                finishRequested = true,
                slideIds =
                    listOf(
                        OnboardingSlideId.WELCOME,
                        OnboardingSlideId.BATTERY_OPTIMIZATION,
                        OnboardingSlideId.SUCCESS,
                    ),
            )
        val bundle = Bundle()
        original.writeTo(bundle)

        assertEquals(original, OnboardingSavedState.readFrom(bundle))
        assertNull(OnboardingSavedState.readFrom(null))
        assertNull(OnboardingSavedState.readFrom(Bundle()))
    }

    @Test
    fun failedAppUpdatesWriteIsContainedAndAwaitStillCompletes() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = PreferenceManager.getDefaultSharedPreferences(context)
            legacy.edit().clear().commit()
            val failingStore =
                SettingsStore(
                    object : DataStore<Preferences> {
                        override val data: Flow<Preferences> = flowOf(emptyPreferences())

                        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                            throw IOException("settings storage unavailable")
                    },
                    legacy,
                )
            val viewModel = OnboardingViewModel(failingStore)
            viewModel.initialize(
                input(
                    v1Completed = true,
                    v2Completed = true,
                ),
            )

            viewModel.setAppUpdates(true)
            viewModel.awaitPendingWrite()

            assertFalse(viewModel.state.value.appUpdatesEnabled)
            assertTrue(viewModel.state.value.appUpdatesSaveFailed)
            assertFalse(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
        }
}
