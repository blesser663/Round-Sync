package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.InteractiveRunner
import ca.pkay.rcloneexplorer.InteractiveRunner.ErrorHandler
import ca.pkay.rcloneexplorer.InteractiveRunner.Step
import ca.pkay.rcloneexplorer.InteractiveRunner.StringAction
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.OauthHelper
import ca.pkay.rcloneexplorer.RemoteConfig.OauthHelper.InitOauthStep
import ca.pkay.rcloneexplorer.RemoteConfig.OauthHelper.OauthFinishStep
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.ui.RemotePropertiesContent
import ca.pkay.rcloneexplorer.ui.RemotePropertiesUiState
import ca.pkay.rcloneexplorer.ui.StorageMetricsKind
import ca.pkay.rcloneexplorer.ui.storageMetricsKind
import ca.pkay.rcloneexplorer.util.FLog
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "RemotePropertiesDialog"

class RemotePropertiesDialog : DialogFragment() {
    private var remote: RemoteItem? = null
    private var storageUsed = 0L
    private var storageTotal = 0L
    private var storageFree = 0L
    private var storageTrashed = 0L
    private lateinit var rclone: Rclone
    private var aboutJob: Job? = null
    private var reconnectJob: Job? = null
    private var uiState by mutableStateOf<RemotePropertiesUiState?>(null)

    @Suppress("DEPRECATION")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        arguments?.getParcelable<RemoteItem>(ARG_REMOTE)?.let { remote = it }
        if (savedInstanceState != null) {
            savedInstanceState.getParcelable<RemoteItem>(SAVED_REMOTE)?.let { remote = it }
            storageUsed = savedInstanceState.getLong(SAVED_STORAGE_BYTES_USED)
            storageTotal = savedInstanceState.getLong(SAVED_STORAGE_BYTES_TOTAL)
            storageFree = savedInstanceState.getLong(SAVED_STORAGE_BYTES_FREE)
            storageTrashed = savedInstanceState.getLong(SAVED_STORAGE_BYTES_TRASHED)
        }

        val activeRemote = remote
        if (activeRemote == null) {
            return composeDialog {}.apply {
                setOnShowListener { this@RemotePropertiesDialog.dismissAllowingStateLoss() }
            }
        }

        rclone = requireContext().appContainer.rclone
        uiState =
            RemotePropertiesUiState(
                remoteName = activeRemote.displayName,
                showAuthorization = activeRemote.isOAuth(),
            )
        if (activeRemote.type == RemoteItem.LOCAL) {
            updateStorageUsage()
        }

        return composeDialog {
            val state = uiState
            if (state != null) {
                RemotePropertiesContent(
                    state = state,
                    onReloadStorage = { updateStorageUsage() },
                    onReconnect = { reconnectRemote() },
                    onDismiss = { dismiss() },
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(SAVED_REMOTE, remote)
        outState.putLong(SAVED_STORAGE_BYTES_TOTAL, storageTotal)
        outState.putLong(SAVED_STORAGE_BYTES_USED, storageUsed)
        outState.putLong(SAVED_STORAGE_BYTES_FREE, storageFree)
        outState.putLong(SAVED_STORAGE_BYTES_TRASHED, storageTrashed)
    }

    fun setRemote(remote: RemoteItem): RemotePropertiesDialog {
        this.remote = remote
        return this
    }

    private fun updateStorageUsage() {
        val activeRemote = remote ?: return
        uiState = uiState?.copy(storageText = getString(R.string.calculating))
        aboutJob?.cancel()
        aboutJob =
            lifecycleScope.launch {
                val result =
                    withContext(Dispatchers.IO) {
                        rclone.aboutRemote(activeRemote)
                    }
                if (!isAdded) return@launch
                if (result.hasFailed()) {
                    uiState = uiState?.copy(storageText = getString(R.string.remote_properties_about_failed))
                } else {
                    storageUsed = result.used
                    storageTotal = result.total
                    storageFree = result.free
                    storageTrashed = result.trashed
                    showStorageMetrics()
                }
            }
    }

    private fun showStorageMetrics() {
        if (!isAdded) return
        val context = requireContext()
        val used = Formatter.formatFileSize(context, storageUsed)
        val total = Formatter.formatFileSize(context, storageTotal)
        val free = Formatter.formatFileSize(context, storageFree)
        val text =
            when (storageMetricsKind(storageUsed, storageTotal, storageFree)) {
                StorageMetricsKind.FAILED -> {
                    context.getString(R.string.remote_properties_about_failed)
                }

                StorageMetricsKind.USED_ONLY -> {
                    context.getString(R.string.remote_properties_storage_used, used)
                }

                StorageMetricsKind.FULL_STATS -> {
                    context.getString(R.string.remote_properties_storage_stats, used, total, free)
                }
            }
        uiState = uiState?.copy(storageText = text)
    }

    private fun reconnectRemote() {
        val activeRemote = remote ?: return
        val ctx = requireContext()
        val appContext = ctx.applicationContext
        // Recipe construction and UI messages stay outside the config transaction; only the
        // interactive reconnect process lifetime is serialized by reconnectRemote.
        val start = reconnectRecipe(activeRemote, ctx)
        val noAppFoundMessage = appContext.getString(R.string.no_app_found_for_this_link)
        reconnectJob?.cancel()
        reconnectJob =
            lifecycleScope.launch {
                val failure = AtomicReference<Exception?>(null)
                withContext(Dispatchers.IO) {
                    rclone.reconnectRemote(activeRemote) { process ->
                        val errorHandler =
                            ErrorHandler { e ->
                                failure.compareAndSet(null, e)
                                process.destroy()
                            }

                        val runnerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                        val interactiveRunner = InteractiveRunner(runnerScope, start, errorHandler, process)
                        OauthHelper.registerRunner(interactiveRunner)
                        try {
                            interactiveRunner.runSteps()
                            runInterruptible { process.waitFor() }
                        } catch (e: CancellationException) {
                            interactiveRunner.forceStop()
                            throw e
                        } finally {
                            runnerScope.cancel()
                        }
                    }
                }
                failure.get()?.let { e ->
                    FLog.e(
                        TAG,
                        "onError: The recipe for %s is probably bad",
                        e,
                        activeRemote.typeReadable,
                    )
                    // Appcenter #965158510
                    if (e is ActivityNotFoundException) {
                        Toasty.error(appContext, noAppFoundMessage, Toast.LENGTH_LONG).show()
                    }
                }
            }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        aboutJob?.cancel()
        reconnectJob?.cancel()
    }

    private fun reconnectRecipe(
        remote: RemoteItem,
        ctx: Context,
    ): Step {
        // Since this is invoked on already existing remotes, we need
        // to confirm renewing the token.
        val start = Step("y/n> ", StringAction("y"))
        val postOauth =
            start
                .addFollowing("y/n> ", "y")
                .addFollowing(InitOauthStep(ctx))
                .addFollowing(OauthFinishStep())

        if (RemoteItem.ONEDRIVE == remote.type) {
            // OneDrive needs active drive selection
            postOauth
                .addFollowing("OneDrive Personal or Business", "onedrive")
                .addFollowing("Chose drive to use:> ", "0")
                .addFollowing("y/n> ", "y")
        }
        return start
    }

    companion object {
        private const val ARG_REMOTE = "remote"
        private const val ARG_IS_DARK_THEME = "dark_theme"
        private const val SAVED_REMOTE = "ca.pkay.rcexplorer.RemotePropertiesDialog.REMOTE"
        private const val SAVED_STORAGE_BYTES_USED = "ca.pkay.rcexplorer.RemotePropertiesDialog.STORAGE_BYTES_USED"
        private const val SAVED_STORAGE_BYTES_TOTAL = "ca.pkay.rcexplorer.RemotePropertiesDialog.STORAGE_BYTES_TOTAL"
        private const val SAVED_STORAGE_BYTES_FREE = "ca.pkay.rcexplorer.RemotePropertiesDialog.STORAGE_BYTES_FREE"
        private const val SAVED_STORAGE_BYTES_TRASHED =
            "ca.pkay.rcexplorer.RemotePropertiesDialog.STORAGE_BYTES_TRASHED"

        @JvmStatic
        fun newInstance(
            remoteItem: RemoteItem,
            isDarkTheme: Boolean,
        ): RemotePropertiesDialog {
            val dialog = RemotePropertiesDialog()
            val args = Bundle()
            args.putParcelable(ARG_REMOTE, remoteItem)
            args.putBoolean(ARG_IS_DARK_THEME, isDarkTheme)
            dialog.arguments = args
            return dialog
        }
    }
}
