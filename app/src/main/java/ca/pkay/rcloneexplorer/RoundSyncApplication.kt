package ca.pkay.rcloneexplorer

import android.app.Application
import android.content.Context
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import ca.pkay.rcloneexplorer.preferences.AppStateStore
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.seedLegacyDefaults
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.IOException

/** Application entry point that owns the dependency graph. */
class RoundSyncApplication : Application() {
    // Android attaches content providers before calling Application.onCreate().
    internal val container: AppContainer by lazy { AppContainer(this) }
    private val recoveryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        // Content providers attach before onCreate(), so seed legacy defaults first.
        seedLegacyDefaults(PreferenceManager.getDefaultSharedPreferences(this))
    }

    override fun onCreate() {
        super.onCreate()
        val recovered =
            try {
                ConfigurationGeneration.recoverPendingIfPresent(this)
            } catch (e: IOException) {
                FLog.e(TAG, "Unable to recover pending configuration generation", e)
                null
            }
        if (recovered != null) {
            recoveryScope.launch {
                try {
                    container.triggerService.reconcileAfterImport(emptyList())
                } catch (e: RuntimeException) {
                    FLog.e(TAG, "Unable to reconcile trigger work after configuration recovery", e)
                }
            }
        }
        // Construct the settings seam before UI components start collecting settings.
        container.settingsStore
    }

    private companion object {
        const val TAG = "RoundSyncApplication"
    }
}

/**
 * Application-level composition root.
 *
 * Dependencies are created lazily once and shared; entry points receive them from here
 * rather than constructing their own instances.
 */
internal class AppContainer(
    context: Context,
) {
    private val appContext = context.applicationContext

    val dataRepository: DataRepository by lazy { LocalDataRepository(appContext) }
    val appStateStore: AppStateStore by lazy { AppStateStore(appContext) }
    val settingsStore: SettingsStore by lazy { SettingsStore(appContext) }
    val processExecutor: ProcessExecutor by lazy {
        ProcessExecutor(spoolDirectory = appContext.cacheDir)
    }
    val rclone: Rclone by lazy { Rclone(appContext, processExecutor) }
    val remoteRepository: RemoteRepository by lazy { RemoteRepository(rclone) }
    val triggerService: TriggerService by lazy { TriggerService(appContext, dataRepository) }
    val syncManager: SyncManager by lazy { SyncManager(appContext) }
}

internal val Context.appContainer: AppContainer
    get() = (applicationContext as RoundSyncApplication).container
