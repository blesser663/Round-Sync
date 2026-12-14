package ca.pkay.rcloneexplorer.preferences

import android.content.Context
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppStateStoreTest {
    @Test
    fun migratesOwnedKeysAndKeepsPreferenceScreenKeys() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit()
            .putInt(LAST_OPEN_FRAGMENT_KEY, 42)
            .putStringSet(APP_SHORTCUTS_KEY, setOf("shortcut-1", "shortcut-2"))
            .putBoolean("pref_key_logs", true)
            .commit()

        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val directory = File(context.filesDir, "datastore-migration-test").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(directory, "app_state.preferences_pb") },
                migrations = listOf(
                    SharedPreferencesMigration(
                        produceSharedPreferences = { PreferenceManager.getDefaultSharedPreferences(context) },
                        keysToMigrate = setOf(LAST_OPEN_FRAGMENT_KEY, APP_SHORTCUTS_KEY)
                    )
                )
            )
            val store = AppStateStore(dataStore)

            assertEquals(42, store.getLastOpenFragment(0))
            assertEquals(setOf("shortcut-1", "shortcut-2"), store.getAppShortcutIds())
            assertTrue(prefs.getBoolean("pref_key_logs", false))
            assertFalse(prefs.contains(LAST_OPEN_FRAGMENT_KEY))
            assertFalse(prefs.contains(APP_SHORTCUTS_KEY))

            store.setLastOpenFragment(7)
            store.setAppShortcutIds(setOf("shortcut-3"))
            store.removeAppShortcutIds(setOf("missing"))
            store.removeAppShortcutIds(setOf("shortcut-3"))
            assertEquals(7, store.getLastOpenFragment(0))
            assertEquals(emptySet<String>(), store.getAppShortcutIds())

            store.setLastOpenFragment(9)
            store.clearAppShortcutIds()
            assertEquals(9, store.getLastOpenFragment(0))
            assertEquals(emptySet<String>(), store.getAppShortcutIds())
        } finally {
            scope.cancel()
            directory.deleteRecursively()
        }
    }
}
