package ca.pkay.rcloneexplorer.preferences

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.preference.PreferenceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import java.io.File

private class DataStoreEntry(
    val context: Context,
    val name: String,
    val scope: CoroutineScope,
    val dataStore: DataStore<Preferences>,
    val file: File,
    val previousShutdowns: List<Job>,
)

/**
 * Gates access to a replacement DataStore until cancelled scopes from earlier Datastore
 * instances for the same file have finished their pending work.
 *
 * DataStore's single-process coordinator is scoped to one DataStore instance, so access to the
 * same preferences file must not overlap across instances. Joining asynchronously preserves the
 * old close ordering without blocking the main thread in `Application.attachBaseContext`.
 */
private class SerializedApplicationPreferencesDataStore(
    private val delegate: DataStore<Preferences>,
    private val pendingShutdowns: List<Job>,
) : DataStore<Preferences> {
    override val data: Flow<Preferences> =
        flow {
            awaitPreviousShutdowns()
            emitAll(delegate.data)
        }

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        awaitPreviousShutdowns()
        return delegate.updateData(transform)
    }

    private suspend fun awaitPreviousShutdowns() {
        pendingShutdowns.forEach { it.join() }
    }
}

private val entriesLock = Any()
private val entries = mutableListOf<DataStoreEntry>()
private val pendingShutdowns = mutableListOf<Pair<File, Job>>()

/**
 * Creates at most one preferences DataStore per application context and file name.
 *
 * The framework `preferencesDataStore` delegate keeps one process-wide instance forever, even
 * when the application context changes. That is fine in production but leaks files and scopes
 * between Robolectric tests when each test receives a fresh application context. Scoping the
 * cache to the application instance keeps production behavior unchanged while letting a new
 * context (and its cancelled previous scope) start cleanly.
 */
internal fun settingsDataStore(context: Context): DataStore<Preferences> =
    applicationPreferencesDataStore(context, "settings") { appContext ->
        settingsMigrations(PreferenceManager.getDefaultSharedPreferences(appContext))
    }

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
            stale.forEach(::recordShutdownLocked)
        }

        val file = appContext.preferencesDataStoreFile(name)
        pendingShutdowns.removeAll { (_, job) -> job.isCompleted }
        val previousShutdowns =
            pendingShutdowns
                .filter { (pendingFile, _) -> pendingFile == file }
                .map { (_, job) -> job }
        pendingShutdowns.removeAll { (pendingFile, _) -> pendingFile == file }

        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dataStore =
            PreferenceDataStoreFactory.create(
                migrations = produceMigrations(appContext),
                scope = scope,
                produceFile = { file },
            )
        val exposedDataStore =
            if (previousShutdowns.isEmpty()) {
                dataStore
            } else {
                SerializedApplicationPreferencesDataStore(dataStore, previousShutdowns)
            }
        entries += DataStoreEntry(appContext, name, scope, exposedDataStore, file, previousShutdowns)
        exposedDataStore
    }

/** Cancels DataStore scopes owned by a previous application instance without blocking. */
internal fun resetApplicationPreferencesDataStoresForApplicationStart() {
    synchronized(entriesLock) {
        val stale = entries.toList()
        entries.clear()
        pendingShutdowns.removeAll { (_, job) -> job.isCompleted }
        stale.forEach(::recordShutdownLocked)
    }
}

private fun recordShutdownLocked(entry: DataStoreEntry) {
    entry.scope.cancel()
    val job = entry.scope.coroutineContext[Job] ?: return
    pendingShutdowns += entry.previousShutdowns.map { entry.file to it }
    pendingShutdowns += entry.file to job
}

/**
 * Starts with a fresh settings lock for a new application instance so a cancelled or abandoned
 * write from an earlier Robolectric test cannot block writes in the next test.
 */
internal fun resetSettingsLockForApplicationStart() {
    settingsLock = Mutex()
}
