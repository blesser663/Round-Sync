package ca.pkay.rcloneexplorer.Dialogs

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.os.AsyncTask
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import es.dmoral.toasty.Toasty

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
    private lateinit var asyncTasks: Array<AsyncTask<*, *, *>?>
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
        rclone = Rclone(requireContext())
        asyncTasks = arrayOfNulls(2)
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

        for (asyncTask in asyncTasks) {
            asyncTask?.cancel(true)
        }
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
            asyncTasks[0]?.cancel(true)
            asyncTasks[0] = CalculateMD5().execute()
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
            asyncTasks[1]?.cancel(true)
            asyncTasks[1] = CalculateSHA1().execute()
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        for (asyncTask in asyncTasks) {
            asyncTask?.cancel(true)
        }
    }

    @SuppressLint("StaticFieldLeak")
    private inner class CalculateMD5 : AsyncTask<Void?, Void?, String>() {

        override fun onPreExecute() {
            super.onPreExecute()
            view.findViewById<TextView>(R.id.file_md5).setText(R.string.calculating)
        }

        override fun doInBackground(vararg voids: Void?): String {
            return rclone.calculateMD5(remote!!, fileItem!!)
        }

        override fun onPostExecute(md5: String) {
            super.onPostExecute(md5)
            view.findViewById<TextView>(R.id.file_md5).text = md5

            if (md5 != getString(R.string.hash_error) && md5 != getString(R.string.hash_unsupported)) {
                md5String = md5
            } else {
                md5String = null
            }
        }
    }

    @SuppressLint("StaticFieldLeak")
    private inner class CalculateSHA1 : AsyncTask<Void?, Void?, String>() {

        override fun onPreExecute() {
            super.onPreExecute()
            view.findViewById<TextView>(R.id.file_sha1).setText(R.string.calculating)
        }

        override fun doInBackground(vararg voids: Void?): String {
            return rclone.calculateSHA1(remote!!, fileItem!!)
        }

        override fun onPostExecute(sha1: String) {
            super.onPostExecute(sha1)
            view.findViewById<TextView>(R.id.file_sha1).text = sha1

            if (sha1 != getString(R.string.hash_error) && sha1 != getString(R.string.hash_unsupported)) {
                sha1String = sha1
            } else {
                sha1String = null
            }
        }
    }
}
