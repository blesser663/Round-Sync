package ca.pkay.rcloneexplorer.shell

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Activities.SettingsActivity
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigHelper
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import ca.pkay.rcloneexplorer.config.ConfigImportPreferences
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FLog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Hosts configuration import/export dialogs, document pickers and encrypted-config unlock flows.
 * Keeps the activity focused on shell composition and navigation.
 */
@Suppress("LongParameterList", "TooManyFunctions")
class ConfigTransferController(
    private val activity: AppCompatActivity,
    private val rcloneProvider: () -> Rclone,
    private val onSetLockedConfigVisible: (Boolean) -> Unit,
    private val onCancelRemoteRefresh: () -> Unit,
    private val onRenderEmptyPinnedRemotes: () -> Unit,
    private val onRefreshPinnedRemotes: (Boolean) -> Unit,
    private val onStartRemotesFragment: () -> Unit,
) {
    companion object {
        private const val TAG = "MainActivity"
        private const val IMPORT_LOADING_DIALOG_TAG = "config_import_loading"
    }

    private val rclone: Rclone by lazy { rcloneProvider() }
    private val configBackupManager by lazy { ConfigBackupManager(activity, rclone) }
    private var externalConfigSearchJob: Job? = null
    private val configImportViewModel: ConfigImportViewModel by lazy {
        ConfigImportViewModel.factory().let { factory ->
            androidx.lifecycle.ViewModelProvider(activity, factory)[ConfigImportViewModel::class.java]
        }
    }

    private val settingsLauncher =
        activity.registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val themeChanged = result.data?.getBooleanExtra(SettingsActivity.THEME_CHANGED, false) ?: false
                if (themeChanged) {
                    activity.recreate()
                }
            }
        }

    private val importConfigLauncher =
        activity.registerForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) {
                importConfig(uri)
            }
        }

    private val exportConfigLauncher =
        activity.registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip"),
        ) { uri ->
            if (uri != null) {
                activity.lifecycleScope.launch {
                    try {
                        configBackupManager.export(uri)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        showConfigExportError(uri, e)
                    } catch (e: SecurityException) {
                        showConfigExportError(uri, e)
                    } catch (e: IllegalStateException) {
                        showConfigExportError(uri, e)
                    }
                }
            }
        }

    fun observeImportState() {
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                configImportViewModel.state.collect { state ->
                    if (activity.isChangingConfigurations || activity.isFinishing || activity.isDestroyed) {
                        return@collect
                    }
                    when (state) {
                        ConfigImportState.Idle -> {
                            dismissImportLoadingDialog()
                        }

                        ConfigImportState.Running -> {
                            showImportLoadingDialog()
                        }

                        is ConfigImportState.Completed -> {
                            dismissImportLoadingDialog()
                            if (handleImportResult(state.decision)) {
                                configImportViewModel.acknowledgeResult()
                            }
                        }
                    }
                }
            }
        }
    }

    fun launchSettings() {
        val settingsIntent = Intent(activity, SettingsActivity::class.java)
        ActivityHelper.launchSafely(settingsLauncher, activity, settingsIntent)
    }

    fun startConfigExportFlow() {
        val decision =
            ConfigTransferCoordinator.startExport(
                configExists = rclone.isConfigFileCreated(),
                appName = activity.getString(R.string.app_name),
                timestampMillis = System.currentTimeMillis(),
            )
        when (decision) {
            is ExportStartDecision.CreateDocument -> {
                exportConfigFile(decision.fileName)
            }

            ExportStartDecision.NoConfigFound -> {
                Toasty.info(activity, activity.getString(R.string.no_config_found), Toast.LENGTH_SHORT, true).show()
            }
        }
    }

    fun exportConfigFile() {
        val decision =
            ConfigTransferCoordinator.startExport(
                configExists = true,
                appName = activity.getString(R.string.app_name),
                timestampMillis = System.currentTimeMillis(),
            )
        if (decision is ExportStartDecision.CreateDocument) {
            exportConfigFile(decision.fileName)
        }
    }

    private fun exportConfigFile(fileName: String) {
        ActivityHelper.launchSafely(exportConfigLauncher, activity, fileName, true)
    }

    fun startConfigImportFlow() {
        if (rclone.isConfigFileCreated()) {
            handleImportStartDecision(ImportStartDecision.WarnOverwrite)
            return
        }
        startExternalConfigSearch()
    }

    private fun startExternalConfigSearch() {
        if (externalConfigSearchJob?.isActive == true) return
        if (!canRunConfigOperation()) return
        externalConfigSearchJob =
            activity.lifecycleScope.launch {
                try {
                    val externalConfig = searchExternalConfig()
                    if (!canRunConfigOperation()) return@launch
                    handleImportStartDecision(
                        ConfigTransferCoordinator.afterOverwriteConfirmed(externalConfig),
                    )
                } finally {
                    externalConfigSearchJob = null
                }
            }
    }

    private fun canRunConfigOperation(): Boolean =
        ConfigTransferCoordinator.canRunConfigOperation(
            isFinishing = activity.isFinishing,
            isDestroyed = activity.isDestroyed,
            isStateSaved = activity.supportFragmentManager.isStateSaved,
        )

    @Suppress("TooGenericExceptionCaught")
    private suspend fun searchExternalConfig(): Uri? =
        try {
            rclone.searchExternalConfigCancellable()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FLog.e(TAG, "Unable to search for external rclone config", e)
            null
        }

    fun importConfigFile() {
        ActivityHelper.launchSafely(importConfigLauncher, activity, arrayOf("*/*"), true)
    }

    fun askUseExternalConfig(uri: Uri) {
        val builder = AlertDialog.Builder(activity)
        builder.setTitle(R.string.config_use_external_question)
        builder.setMessage(activity.getString(R.string.config_import_external_explain, uri.toString()))
        builder.setPositiveButton(R.string.continue_statement) { dialogInterface, _ ->
            dialogInterface.cancel()
            importConfig(uri)
        }
        builder.setNegativeButton(R.string.cancel) { dialogInterface, _ ->
            dialogInterface.cancel()
            importConfigFile()
        }
        builder.show()
    }

    fun askForConfigPassword() {
        onSetLockedConfigVisible(true)
        InputDialog()
            .setTitle(R.string.config_password_protected)
            .setMessage(R.string.please_enter_password)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.okay_confirmation)
            .setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
            .show(activity.supportFragmentManager, "input dialog")
    }

    fun decryptConfig(input: String) {
        if (
            !ConfigTransferCoordinator.canRunConfigOperation(
                isFinishing = activity.isFinishing,
                isDestroyed = activity.isDestroyed,
                isStateSaved = activity.supportFragmentManager.isStateSaved,
            )
        ) {
            return
        }
        val dialog =
            LoadingDialog()
                .setTitle(R.string.working)
                .setCanCancel(false)
        dialog.show(activity.supportFragmentManager, "loading dialog")
        activity.lifecycleScope.launch {
            val success = rclone.decryptConfig(input)
            Dialogs.dismissSilently(dialog)
            if (!success) {
                Toasty
                    .error(
                        activity,
                        activity.getString(R.string.error_unlocking_config),
                        Toast.LENGTH_LONG,
                        true,
                    ).show()
                askForConfigPassword()
            } else {
                onSetLockedConfigVisible(false)
                AppShortcutsHelper.removeAllAppShortcuts(activity.applicationContext)
                onRefreshPinnedRemotes(true)
            }
        }
    }

    private fun handleImportStartDecision(decision: ImportStartDecision<Uri>) {
        when (decision) {
            ImportStartDecision.WarnOverwrite -> warnUserAboutOverwritingConfiguration()
            is ImportStartDecision.AskUseExternalConfig -> askUseExternalConfig(decision.uri)
            ImportStartDecision.PickImportFile -> importConfigFile()
        }
    }

    private fun warnUserAboutOverwritingConfiguration() {
        val builder = MaterialAlertDialogBuilder(activity, R.style.RoundedCornersDialog)
        builder.setTitle(R.string.replace_config_file_question)
        builder.setMessage(R.string.config_file_lost_statement)
        builder.setPositiveButton(R.string.continue_statement) { dialogInterface, _ ->
            dialogInterface.cancel()
            startExternalConfigSearch()
        }
        builder.setNegativeButton(R.string.cancel) { dialogInterface, _ -> dialogInterface.cancel() }
        builder.show()
    }

    private fun importConfig(uri: Uri?) {
        if (uri == null) return
        if (
            !ConfigTransferCoordinator.canRunConfigOperation(
                isFinishing = activity.isFinishing,
                isDestroyed = activity.isDestroyed,
                isStateSaved = activity.supportFragmentManager.isStateSaved,
            )
        ) {
            FLog.w(TAG, "Invalid state, stopping config import")
            return
        }
        onSetLockedConfigVisible(false)
        val appContext = activity.applicationContext
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(appContext)
        val backupManager = configBackupManager
        val started =
            configImportViewModel.startImport(
                safPreferenceEnabled = {
                    SettingsStore(appContext)
                        .current()
                        .enableSaf
                },
                importConfig = { backupManager.importOnIo(uri) },
                clearPreferences = {
                    ConfigImportPreferences.clear(appContext, sharedPreferences)
                },
                enableSaf = { RemoteConfigHelper.enableSaf(appContext) },
            )
        if (!started) {
            FLog.w(TAG, "Configuration import already in progress")
        }
    }

    private fun showConfigExportError(
        uri: Uri,
        error: Exception,
    ) {
        FLog.e(TAG, "Could not export config file to %s", error, uri)
        if (activity.isChangingConfigurations || activity.isFinishing || activity.isDestroyed) {
            return
        }
        Toasty
            .error(
                activity,
                activity.getString(R.string.error_exporting_config_file),
                Toast.LENGTH_SHORT,
                true,
            ).show()
    }

    private fun showImportLoadingDialog() {
        val canShow =
            !activity.isChangingConfigurations &&
                ConfigTransferCoordinator.canRunConfigOperation(
                    isFinishing = activity.isFinishing,
                    isDestroyed = activity.isDestroyed,
                    isStateSaved = activity.supportFragmentManager.isStateSaved,
                )
        if (!canShow) return
        if (activity.supportFragmentManager.findFragmentByTag(IMPORT_LOADING_DIALOG_TAG) != null) return
        LoadingDialog()
            .setTitle(R.string.copying_rclone_config)
            .setCanCancel(false)
            .show(activity.supportFragmentManager, IMPORT_LOADING_DIALOG_TAG)
    }

    private fun dismissImportLoadingDialog() {
        if (activity.isFinishing || activity.isDestroyed) return
        Dialogs.dismissSilently(
            activity.supportFragmentManager.findFragmentByTag(IMPORT_LOADING_DIALOG_TAG) as? LoadingDialog,
        )
    }

    private suspend fun handleImportResult(decision: ImportResultDecision): Boolean {
        if (activity.isChangingConfigurations || activity.isFinishing || activity.isDestroyed) return false
        return when (decision) {
            is ImportResultDecision.Failure -> {
                Toasty
                    .error(activity, activity.getString(decision.messageRes), Toast.LENGTH_LONG, true)
                    .show()
                true
            }

            is ImportResultDecision.Succeeded -> {
                handleImportSuccess(decision)
            }
        }
    }

    private suspend fun handleImportSuccess(resultDecision: ImportResultDecision.Succeeded): Boolean {
        val locked = withContext(Dispatchers.IO) { rclone.isConfigEncrypted() }
        val postImportPlan = ConfigTransferCoordinator.afterImportConfigEncryptionChecked(locked)
        // Shortcut removal awaits DataStore cleanup, so it cannot run inside the non-suspending
        // withResumed block. It is idempotent and runs before any non-idempotent UI settlement.
        if (postImportPlan.removeAllShortcuts) {
            AppShortcutsHelper.removeAllAppShortcuts(activity.applicationContext)
        }
        return activity.lifecycle.withResumed {
            if (activity.isChangingConfigurations || activity.isFinishing || activity.isDestroyed) {
                return@withResumed false
            }
            if (resultDecision.preferencesCleanupFailed) {
                FLog.e(TAG, "Configuration imported, but legacy preferences could not be cleared")
                Toasty
                    .error(
                        activity,
                        activity.getString(R.string.import_configuration_cleanup_failed),
                        Toast.LENGTH_LONG,
                        true,
                    ).show()
            }
            if (resultDecision.safPreferenceReadFailed) {
                Toasty
                    .error(
                        activity,
                        activity.getString(R.string.import_saf_preference_unreadable),
                        Toast.LENGTH_LONG,
                        true,
                    ).show()
            }
            if (resultDecision.safEnableFailed) {
                Toasty
                    .error(
                        activity,
                        activity.getString(R.string.import_saf_enable_failed),
                        Toast.LENGTH_LONG,
                        true,
                    ).show()
            }
            if (postImportPlan.requireConfigPassword) {
                if (postImportPlan.cancelRemoteRefresh) {
                    onCancelRemoteRefresh()
                }
                if (postImportPlan.renderEmptyPinnedRemotes) {
                    onRenderEmptyPinnedRemotes()
                }
                askForConfigPassword()
            } else {
                if (postImportPlan.refreshPinnedRemotesWithShortcuts) {
                    onRefreshPinnedRemotes(true)
                }
                if (postImportPlan.showRemotes) {
                    onStartRemotesFragment()
                }
            }
            true
        }
    }
}
