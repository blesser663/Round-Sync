package ca.pkay.rcloneexplorer.Dialogs

import ca.pkay.rcloneexplorer.appContainer
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import android.widget.TextView
import android.widget.Toast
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
import ca.pkay.rcloneexplorer.util.FLog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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

private const val TAG = "RemotePropertiesDialog"

class RemotePropertiesDialog : DialogFragment() {

    private val SAVED_REMOTE = "ca.pkay.rcexplorer.RemotePropertiesDialog.REMOTE"
    private val SAVED_STORAGE_BYTES_USED = "ca.pkay.rcexplorer.RemotePropertiesDialog.STORAGE_BYTES_USED"
    private val SAVED_STORAGE_BYTES_TOTAL = "ca.pkay.rcexplorer.RemotePropertiesDialog.STORAGE_BYTES_TOTAL"
    private val SAVED_STORAGE_BYTES_FREE = "ca.pkay.rcexplorer.RemotePropertiesDialog.STORAGE_BYTES_FREE"
    private val SAVED_STORAGE_BYTES_TRASHED = "ca.pkay.rcexplorer.RemotePropertiesDialog.STORAGE_BYTES_TRASHED"

    private lateinit var remote: RemoteItem
    private var storageUsed = 0L
    private var storageTotal = 0L
    private var storageFree = 0L
    private var storageTrashed = 0L

    private lateinit var rclone: Rclone
    private var remoteStorageStats: TextView? = null
    private var aboutJob: Job? = null
    private var reconnectJob: Job? = null

    @Suppress("DEPRECATION")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        arguments?.let {
            remote = it.getParcelable<RemoteItem>(ARG_REMOTE)!!
        }

        if (savedInstanceState != null) {
            remote = savedInstanceState.getParcelable<RemoteItem>(SAVED_REMOTE)!!
            storageUsed = savedInstanceState.getLong(SAVED_STORAGE_BYTES_USED)
            storageTotal = savedInstanceState.getLong(SAVED_STORAGE_BYTES_TOTAL)
            storageFree = savedInstanceState.getLong(SAVED_STORAGE_BYTES_FREE)
            storageTrashed = savedInstanceState.getLong(SAVED_STORAGE_BYTES_TRASHED)
        }

        rclone = requireContext().appContainer.rclone

        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.RoundedCornersDialog)
        val view = requireActivity().layoutInflater.inflate(R.layout.dialog_remote_properties, null)

        view.findViewById<TextView>(R.id.remote_name).text = remote.displayName

        val storageContainer = view.findViewById<View>(R.id.remote_storage_container)
        remoteStorageStats = view.findViewById(R.id.remote_storage_stats)
        if (RemoteItem.LOCAL == remote.type) {
            updateStorageUsage()
        }
        storageContainer.setOnClickListener { updateStorageUsage() }

        val authorizeContainer = view.findViewById<View>(R.id.remote_authorization_container)
        if (remote.isOAuth()) {
            authorizeContainer.setOnClickListener {
                reconnectRemote()
            }
        } else {
            authorizeContainer.visibility = View.GONE
        }

        builder.setView(view).setPositiveButton(R.string.ok, null)
        return builder.create()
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
        remoteStorageStats!!.setText(R.string.calculating)
        aboutJob?.cancel()
        aboutJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                rclone.aboutRemote(remote)
            }
            if (!isAdded) {
                return@launch
            }
            if (result.hasFailed()) {
                remoteStorageStats?.setText(R.string.remote_properties_about_failed)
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
        val used = Formatter.formatFileSize(requireContext(), storageUsed)
        val total = Formatter.formatFileSize(requireContext(), storageTotal)
        val free = Formatter.formatFileSize(requireContext(), storageFree)

        val stats = remoteStorageStats
        if (stats != null && isAdded()) {
            if (storageUsed < 0) {
                stats.setText(R.string.remote_properties_about_failed)
            } else if (storageTotal < 0 || storageFree < 0) {
                stats.setText(getString(R.string.remote_properties_storage_used, used))
            } else {
                stats.setText(getString(R.string.remote_properties_storage_stats, used, total, free))
            }
        }
    }

    private fun reconnectRemote() {
        val ctx = requireContext()
        val appContext = ctx.applicationContext
        reconnectJob?.cancel()
        reconnectJob = lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val process = rclone.reconnectRemote(remote) ?: return@withContext
                // Since this is invoked on already existing remotes, we need
                // to confirm renewing the token.
                //
                // Already have a token - refresh?
                // y) Yes
                // n) No
                // y/n> Use auto config?
                //  * Say Y if not sure
                //  * Say N if you are working on a remote or headless machine
                // y) Yes
                // n) No
                // y/n>

                // recipe definition
                val start = Step("y/n> ", StringAction("y"))
                val postOauth = start.addFollowing("y/n> ", "y")
                    .addFollowing(InitOauthStep(ctx))
                    .addFollowing(OauthFinishStep())

                if (RemoteItem.ONEDRIVE == remote.type) {
                    // OneDrive needs active drive selection
                    postOauth.addFollowing("OneDrive Personal or Business", "onedrive")
                        .addFollowing("Chose drive to use:> ", "0")
                        .addFollowing("y/n> ", "y")
                }

                val errorHandler = ErrorHandler { e ->
                    FLog.e(TAG, "onError: The recipe for %s is probably bad", e, remote.typeReadable)
                    process.destroy()
                    // Appcenter #965158510
                    if (e is ActivityNotFoundException) {
                        Toasty.error(
                            appContext,
                            appContext.getString(R.string.no_app_found_for_this_link),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                val runnerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                val interactiveRunner = InteractiveRunner(runnerScope, start, errorHandler, process)
                OauthHelper.registerRunner(interactiveRunner)
                interactiveRunner.runSteps()

                try {
                    runInterruptible { process.waitFor() }
                } catch (e: CancellationException) {
                    interactiveRunner.forceStop()
                    throw e
                } finally {
                    runnerScope.cancel()
                }
            }
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        aboutJob?.cancel()
        reconnectJob?.cancel()
    }

    companion object {
        private const val ARG_REMOTE = "remote"
        private const val ARG_IS_DARK_THEME = "dark_theme"

        @JvmStatic
        fun newInstance(remoteItem: RemoteItem, isDarkTheme: Boolean): RemotePropertiesDialog {
            val dialog = RemotePropertiesDialog()
            val args = Bundle()
            args.putParcelable(ARG_REMOTE, remoteItem)
            args.putBoolean(ARG_IS_DARK_THEME, isDarkTheme)
            dialog.arguments = args
            return dialog
        }
    }
}
