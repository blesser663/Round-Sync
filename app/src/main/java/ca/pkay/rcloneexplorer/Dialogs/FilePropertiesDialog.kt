package ca.pkay.rcloneexplorer.Dialogs

import ca.pkay.rcloneexplorer.appContainer
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FilePropertiesDialog : DialogFragment() {

    private val SAVED_FILEITEM = "ca.pkay.rcexplorer.FilePropertiesDialog.FILE_ITEM"
    private val SAVED_REMOTE = "ca.pkay.rcexplorer.FilePropertiesDialog.REMOTE"
    private val SAVED_MD5 = "ca.pkay.rcexplorer.FilePropertiesDialog.MD5"
    private val SAVED_SHA1 = "ca.pkay.rcexplorer.FilePropertiesDialog.SHA1"
    private val SAVED_SHOW_HASH = "ca.pkay.rcexplorer.FilePropertiesDialog.SHOW_HASH"

    private var fileItem: FileItem? = null
    private var remote: RemoteItem? = null
    private lateinit var view: View
    private lateinit var rclone: Rclone
    private var md5Job: Job? = null
    private var sha1Job: Job? = null
    private var md5String: String? = null
    private var sha1String: String? = null
    private var showHash: Boolean = true

    @Suppress("DEPRECATION")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        if (savedInstanceState != null) {
            fileItem = savedInstanceState.getParcelable(SAVED_FILEITEM)
            remote = savedInstanceState.getParcelable(SAVED_REMOTE)
            md5String = savedInstanceState.getString(SAVED_MD5)
            sha1String = savedInstanceState.getString(SAVED_SHA1)
            showHash = savedInstanceState.getBoolean(SAVED_SHOW_HASH)
        }

        val item = fileItem!!
        rclone = requireContext().appContainer.rclone
        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.RoundedCornersDialog)
        view = requireActivity().layoutInflater.inflate(R.layout.dialog_file_properties, null)

        view.findViewById<TextView>(R.id.filename).text = item.name

        val itemRemote = item.remote!!
        if (!itemRemote.isDirectoryModifiedTimeSupported() && item.isDir) {
            view.findViewById<View>(R.id.file_modtime_label).visibility = View.GONE
            view.findViewById<View>(R.id.file_modtime).visibility = View.GONE
        } else {
            view.findViewById<View>(R.id.file_modtime_label).visibility = View.VISIBLE
            view.findViewById<View>(R.id.file_modtime).visibility = View.VISIBLE
            view.findViewById<TextView>(R.id.file_modtime).text = item.formattedModTime
        }

        if (item.isDir) {
            view.findViewById<View>(R.id.file_size).visibility = View.GONE
            view.findViewById<View>(R.id.file_size_label).visibility = View.GONE
        } else {
            view.findViewById<View>(R.id.file_size).visibility = View.VISIBLE
            view.findViewById<View>(R.id.file_size_label).visibility = View.VISIBLE
            view.findViewById<TextView>(R.id.file_size).text = item.humanReadableSize
        }

        val md5Container = view.findViewById<View>(R.id.file_md5_container)
        val sha1Container = view.findViewById<View>(R.id.file_sha1_container)
        val hashSeparator = view.findViewById<View>(R.id.hash_separator)
        if (showHash && !item.isDir) {
            md5Container.visibility = View.VISIBLE
            sha1Container.visibility = View.VISIBLE
            hashSeparator.visibility = View.VISIBLE

            md5Container.setOnClickListener { calculateMD5() }
            sha1Container.setOnClickListener { calculateSHA1() }

            md5String?.let { view.findViewById<TextView>(R.id.file_md5).text = it }
            sha1String?.let { view.findViewById<TextView>(R.id.file_sha1).text = it }
        } else {
            md5Container.visibility = View.GONE
            sha1Container.visibility = View.GONE
            hashSeparator.visibility = View.GONE
        }

        builder.setView(view)
            .setPositiveButton(R.string.ok, null)
        return builder.create()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(SAVED_FILEITEM, fileItem)
        outState.putParcelable(SAVED_REMOTE, remote)
        outState.putBoolean(SAVED_SHOW_HASH, showHash)
        md5String?.let { outState.putString(SAVED_MD5, it) }
        sha1String?.let { outState.putString(SAVED_SHA1, it) }

        md5Job?.cancel()
        sha1Job?.cancel()
    }

    fun setFile(fileItem: FileItem): FilePropertiesDialog {
        this.fileItem = fileItem
        return this
    }

    fun setRemote(remote: RemoteItem): FilePropertiesDialog {
        this.remote = remote
        return this
    }

    fun withHashCalculations(showHash: Boolean): FilePropertiesDialog {
        this.showHash = showHash
        return this
    }

    private fun calculateMD5() {
        val existingMd5 = md5String
        // md5 already calculated
        if (!existingMd5.isNullOrEmpty()) {
            val clipboardManager =
                requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
            val clipData = ClipData.newPlainText("Copied hash", existingMd5)
            view.findViewById<TextView>(R.id.file_md5).setTextIsSelectable(true)
            if (clipboardManager == null) {
                return
            }
            clipboardManager.setPrimaryClip(clipData)
            Toasty.info(
                requireContext(),
                getString(R.string.hash_copied_confirmation),
                Toast.LENGTH_SHORT,
                true
            ).show()
        } else { // calculate md5
            md5Job?.cancel()
            md5Job = lifecycleScope.launch {
                view.findViewById<TextView>(R.id.file_md5).setText(R.string.calculating)
                val md5 = withContext(Dispatchers.IO) {
                    rclone.calculateMD5(remote!!, fileItem!!)
                }
                view.findViewById<TextView>(R.id.file_md5).text = md5
                if (md5 != getString(R.string.hash_error) && md5 != getString(R.string.hash_unsupported)) {
                    md5String = md5
                } else {
                    md5String = null
                }
            }
        }
    }

    private fun calculateSHA1() {
        val existingSha1 = sha1String
        // sha1 already calculated
        if (!existingSha1.isNullOrEmpty()) {
            val clipboardManager =
                requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
            val clipData = ClipData.newPlainText("Copied hash", existingSha1)
            view.findViewById<TextView>(R.id.file_sha1).setTextIsSelectable(true)
            if (clipboardManager == null) {
                return
            }
            clipboardManager.setPrimaryClip(clipData)
            Toasty.info(
                requireContext(),
                getString(R.string.hash_copied_confirmation),
                Toast.LENGTH_SHORT,
                true
            ).show()
        } else { // calculate sha1
            sha1Job?.cancel()
            sha1Job = lifecycleScope.launch {
                view.findViewById<TextView>(R.id.file_sha1).setText(R.string.calculating)
                val sha1 = withContext(Dispatchers.IO) {
                    rclone.calculateSHA1(remote!!, fileItem!!)
                }
                view.findViewById<TextView>(R.id.file_sha1).text = sha1
                if (sha1 != getString(R.string.hash_error) && sha1 != getString(R.string.hash_unsupported)) {
                    sha1String = sha1
                } else {
                    sha1String = null
                }
            }
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        md5Job?.cancel()
        sha1Job?.cancel()
    }
}
