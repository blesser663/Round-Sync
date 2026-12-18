package ca.pkay.rcloneexplorer.preferences

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

private class DataStoreEntry(
    val context: Context,
    val name: String,
    val scope: CoroutineScope,
    val dataStore: DataStore<Preferences>,
)

private val entriesLock = Any()
private val entries = mutableListOf<DataStoreEntry>()

/**
 * Creates at most one preferences DataStore per application context and file name.
 *
 * The framework `preferencesDataStore` delegate keeps one process-wide instance forever, even
 * when the application context changes. That is fine in production but leaks files and scopes
 * between Robolectric tests when each test receives a fresh application context. Scoping the
 * cache to the application instance keeps production behavior unchanged while letting a new
 * context (and its cancelled previous scope) start cleanly.
 */
internal fun applicationPreferencesDataStore(
    context: Context,
    name: String,
    produceMigrations: (Context) -> List<DataMigration<Preferences>>,
): DataStore<Preferences> =
    synchronized(entriesLock) {
        val appContext = context.applicationContext ?: context
        entries
            .firstOrNull { it.name == name && it.context === appContext }
            ?.let { return it.dataStore }

        val stale = entries.filter { it.context !== appContext }
        if (stale.isNotEmpty()) {
            entries.removeAll(stale.toSet())
            stale.forEach { it.scope.cancel() }
        }

        val file = appContext.preferencesDataStoreFile(name)
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dataStore =
            PreferenceDataStoreFactory.create(
                migrations = produceMigrations(appContext),
                scope = scope,
                produceFile = { file },
            )
        entries += DataStoreEntry(appContext, name, scope, dataStore)
        dataStore
    }

/** Cancels DataStore scopes owned by a previous application instance. */
internal fun resetApplicationPreferencesDataStoresForApplicationStart() {
    val stale =
        synchronized(entriesLock) {
            entries.toList().also { entries.clear() }
        }
    stale.forEach { it.scope.cancel() }
}
