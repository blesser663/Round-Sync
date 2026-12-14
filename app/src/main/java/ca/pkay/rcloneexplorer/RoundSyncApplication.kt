package ca.pkay.rcloneexplorer

import android.app.Application
import android.content.Context
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.preferences.AppStateStore
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.workmanager.SyncManager

/** Application entry point that owns the dependency graph. */
class RoundSyncApplication : Application() {
    internal lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/**
 * Application-level composition root.
 *
 * Dependencies are created lazily once and shared; entry points receive them from here
 * rather than constructing their own instances.
 */
internal class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val dataRepository: DataRepository by lazy { LocalDataRepository(appContext) }
    val appStateStore: AppStateStore by lazy { AppStateStore(appContext) }
    val processExecutor: ProcessExecutor by lazy { ProcessExecutor() }
    val rclone: Rclone by lazy { Rclone(appContext, processExecutor) }
    val remoteRepository: RemoteRepository by lazy { RemoteRepository(rclone) }
    val triggerService: TriggerService by lazy { TriggerService(appContext, dataRepository) }
    val syncManager: SyncManager by lazy { SyncManager(appContext) }
}

internal val Context.appContainer: AppContainer
    get() = (applicationContext as RoundSyncApplication).container
