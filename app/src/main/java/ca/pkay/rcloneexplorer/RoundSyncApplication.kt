package ca.pkay.rcloneexplorer

import android.app.Application
import android.content.Context
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import ca.pkay.rcloneexplorer.preferences.AppStateStore
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.resetApplicationPreferencesDataStoresForApplicationStart
import ca.pkay.rcloneexplorer.preferences.resetSettingsLockForApplicationStart
import ca.pkay.rcloneexplorer.preferences.seedLegacyDefaults
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.IOException

/** Application entry point that owns the dependency graph. */
class RoundSyncApplication : Application() {
    // Android attaches content providers before calling Application.onCreate().
    internal val container: AppContainer by lazy { AppContainer(this) }
    internal val recoveryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        resetApplicationPreferencesDataStoresForApplicationStart()
        resetSettingsLockForApplicationStart()
        ConfigFileCoordinator.resetLocksForApplicationStart()
        // Content providers attach before onCreate(), so seed legacy defaults first.
        seedLegacyDefaults(PreferenceManager.getDefaultSharedPreferences(this))
    }

    override fun onCreate() {
        super.onCreate()
        launchStartupConfigurationRecovery(this, { container.triggerService }, recoveryScope)
        // Construct the settings seam before UI components start collecting settings.
        container.settingsStore
    }

    override fun onTerminate() {
        recoveryScope.cancel()
        super.onTerminate()
    }
}

/**
 * Performs the durable startup-marker checks off the main thread. The marker reads and any
 * crash-recovery write run on [scope]'s dispatcher, so a corrupt/durable reconciliation marker
 * does not add disk or preference I/O to Application.onCreate().
 */
internal fun launchStartupConfigurationRecovery(
    context: Context,
    triggerService: () -> TriggerService,
    scope: CoroutineScope,
): Job =
    scope.launch {
        val failure =
            runCatching {
                scheduleStartupConfigurationRecovery(context, triggerService, this)?.join()
            }.exceptionOrNull()
        when {
            failure == null -> Unit
            failure is CancellationException -> throw failure
            failure is Error -> throw failure
            else -> FLog.e("RoundSyncApplication", "Unable to launch startup configuration recovery", failure)
        }
    }

/**
 * Recovers a crash-interrupted import and schedules durable trigger
 * reconciliation when either recovery advanced the generation or an earlier
 * reconciliation failed. The reconciliation-pending marker is only cleared
 * inside reconciliation after it succeeds, so process death before the
 * coroutine runs or a swallowed failure is retried on a later startup/worker.
 */
@Suppress("TooGenericExceptionCaught")
internal fun scheduleStartupConfigurationRecovery(
    context: Context,
    triggerService: () -> TriggerService,
    scope: CoroutineScope,
): Job? {
    val recovered =
        try {
            ConfigurationGeneration.recoverPendingIfPresent(context)
        } catch (e: IOException) {
            FLog.e("RoundSyncApplication", "Unable to recover pending configuration generation", e)
            null
        } catch (e: RuntimeException) {
            FLog.e("RoundSyncApplication", "Unable to read configuration recovery marker", e)
            null
        }
    val pending =
        try {
            ConfigurationGeneration.isReconciliationPending(context)
        } catch (e: RuntimeException) {
            FLog.e("RoundSyncApplication", "Unable to read pending configuration reconciliation", e)
            false
        }
    if (recovered == null && !pending) {
        return null
    }
    return scope.launch {
        try {
            triggerService().reconcileAfterImport(emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FLog.e(
                "RoundSyncApplication",
                "Unable to reconcile trigger work after configuration recovery",
                e,
            )
        }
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
