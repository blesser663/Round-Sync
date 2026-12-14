package ca.pkay.rcloneexplorer.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.preference.PreferenceManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

internal const val LAST_OPEN_FRAGMENT_KEY = "last_open_fragment"
internal const val APP_SHORTCUTS_KEY = "shared_preferences_app_shortcuts"

private val ownedKeys = setOf(LAST_OPEN_FRAGMENT_KEY, APP_SHORTCUTS_KEY)

private val Context.appStateDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "app_state",
    produceMigrations = { context ->
        listOf(
            SharedPreferencesMigration(
                produceSharedPreferences = { PreferenceManager.getDefaultSharedPreferences(context) },
                keysToMigrate = ownedKeys
            )
        )
    }
)

/**
 * DataStore-backed storage for non-XML application state.
 *
 * Legacy values in the default SharedPreferences file are migrated once on first access.
 */
class AppStateStore internal constructor(
    private val dataStore: DataStore<Preferences>
) {
    constructor(context: Context) : this(context.applicationContext.appStateDataStore)

    private val lastOpenFragmentKey = intPreferencesKey(LAST_OPEN_FRAGMENT_KEY)
    private val appShortcutsKey = stringSetPreferencesKey(APP_SHORTCUTS_KEY)

    private val preferences: Flow<Preferences> = dataStore.data.catch { error ->
        if (error is IOException) {
            emit(emptyPreferences())
        } else {
            throw error
        }
    }

    val lastOpenFragment: Flow<Int?> = preferences.map { it[lastOpenFragmentKey] }

    suspend fun getLastOpenFragment(defaultValue: Int): Int =
        preferences.first()[lastOpenFragmentKey] ?: defaultValue

    suspend fun setLastOpenFragment(fragmentId: Int) {
        dataStore.edit { it[lastOpenFragmentKey] = fragmentId }
    }

    suspend fun getAppShortcutIds(): Set<String> =
        preferences.first()[appShortcutsKey] ?: emptySet()

    suspend fun setAppShortcutIds(ids: Set<String>) {
        dataStore.edit { it[appShortcutsKey] = ids.toSet() }
    }

    suspend fun removeAppShortcutIds(ids: Set<String>) {
        if (ids.isEmpty()) return
        dataStore.edit { current ->
            val remaining = current[appShortcutsKey] ?: return@edit
            current[appShortcutsKey] = remaining - ids
        }
    }

    suspend fun clearAppShortcutIds() {
        dataStore.edit { it.remove(appShortcutsKey) }
    }
}
