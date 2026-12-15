package ca.pkay.rcloneexplorer.onboarding

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.MainDispatcherRule
import ca.pkay.rcloneexplorer.preferences.SettingsKeys
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class OnboardingViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun writesAreSerializedInCallOrderAndAwaitWaitsForTheLastValue() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = PreferenceManager.getDefaultSharedPreferences(context)
            legacy.edit().clear().commit()
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val directory =
                File(context.filesDir, "onboarding-view-model-test").apply {
                    deleteRecursively()
                    mkdirs()
                }
            try {
                val dataStore =
                    PreferenceDataStoreFactory.create(
                        scope = scope,
                        produceFile = { File(directory, "settings.preferences_pb") },
                    )
                val store = SettingsStore(dataStore, legacy)
                val viewModel = OnboardingViewModel(store)

                viewModel.setAppUpdates(false)
                viewModel.setAppUpdates(true)
                viewModel.setAppUpdates(false)
                viewModel.setAppUpdates(true)
                viewModel.awaitPendingWrite()

                assertTrue(store.get().appUpdates)
                assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
            } finally {
                scope.cancel()
                directory.deleteRecursively()
            }
        }

    @Test
    fun falseResetThenTrueOptInEndsEnabled() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = PreferenceManager.getDefaultSharedPreferences(context)
            legacy.edit().clear().commit()
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val directory =
                File(context.filesDir, "onboarding-view-model-reset-test").apply {
                    deleteRecursively()
                    mkdirs()
                }
            try {
                val dataStore =
                    PreferenceDataStoreFactory.create(
                        scope = scope,
                        produceFile = { File(directory, "settings.preferences_pb") },
                    )
                val store = SettingsStore(dataStore, legacy)
                val viewModel = OnboardingViewModel(store)

                viewModel.setAppUpdates(false)
                viewModel.awaitPendingWrite()
                assertFalse(store.get().appUpdates)
                viewModel.setAppUpdates(true)
                viewModel.awaitPendingWrite()
                assertTrue(store.get().appUpdates)
            } finally {
                scope.cancel()
                directory.deleteRecursively()
            }
        }
}
