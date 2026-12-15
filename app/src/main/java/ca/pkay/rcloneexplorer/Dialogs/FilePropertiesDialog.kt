package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.DialogInterface
import android.os.Bundle
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.ui.FilePropertiesContent
import ca.pkay.rcloneexplorer.ui.FilePropertiesUiState
import ca.pkay.rcloneexplorer.ui.HashKind
import ca.pkay.rcloneexplorer.ui.shouldShowModifiedTime
import ca.pkay.rcloneexplorer.ui.shouldShowSize
import ca.pkay.rcloneexplorer.ui.shouldStoreHash
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FilePropertiesDialog : DialogFragment() {
    private var fileItem: FileItem? = null
    private var remote: RemoteItem? = null
    private lateinit var rclone: Rclone
    private var md5Job: Job? = null
    private var sha1Job: Job? = null
    private var md5String: String? = null
    private var sha1String: String? = null
    private var showHash: Boolean = true
    private var uiState by mutableStateOf<FilePropertiesUiState?>(null)

    @Suppress("DEPRECATION")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        if (savedInstanceState != null) {
            fileItem = savedInstanceState.getParcelable(SAVED_FILEITEM)
            remote = savedInstanceState.getParcelable(SAVED_REMOTE)
            md5String = savedInstanceState.getString(SAVED_MD5)
            sha1String = savedInstanceState.getString(SAVED_SHA1)
            showHash = savedInstanceState.getBoolean(SAVED_SHOW_HASH)
        }

        val item = fileItem
        if (item == null) {
            return composeDialog {}.apply {
                setOnShowListener { this@FilePropertiesDialog.dismissAllowingStateLoss() }
            }
        }

        rclone = requireContext().appContainer.rclone
        val itemRemote = item.remote ?: remote
        uiState =
            FilePropertiesUiState(
                item = item,
                showModifiedTime =
                    shouldShowModifiedTime(
                        isDir = item.isDir,
                        directoryModifiedTimeSupported =
                            itemRemote?.isDirectoryModifiedTimeSupported() ?: true,
                    ),
                showSize = shouldShowSize(item.isDir),
                showHashes = showHash && !item.isDir,
                md5Hash = md5String,
                md5Text = md5String,
                sha1Hash = sha1String,
                sha1Text = sha1String,
            )

        return composeDialog {
            val state = uiState
            if (state != null) {
                FilePropertiesContent(
                    state = state,
                    onHashClick = ::handleHashClick,
                    onDismiss = { dismiss() },
                )
            }
        }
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

    private fun handleHashClick(kind: HashKind) {
        val current = uiState ?: return
        val existing = if (kind == HashKind.MD5) current.md5Hash else current.sha1Hash
        if (!existing.isNullOrEmpty()) {
            val context = requireContext()
            val clipData = ClipData.newPlainText("Copied hash", existing)
            uiState =
                if (kind == HashKind.MD5) {
                    current.copy(md5Selectable = true)
                } else {
                    current.copy(sha1Selectable = true)
                }
            val clipboardManager = context.getSystemService(ClipboardManager::class.java)
            if (clipboardManager != null) {
                clipboardManager.setPrimaryClip(clipData)
                Toasty
                    .info(
                        context,
                        context.getString(R.string.hash_copied_confirmation),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            }
        } else {
            calculateHash(kind)
        }
    }

    private fun calculateHash(kind: HashKind) {
        val item = fileItem ?: return
        val hashRemote = remote ?: item.remote
        if (kind == HashKind.MD5) {
            md5Job?.cancel()
        } else {
            sha1Job?.cancel()
        }
        val job =
            lifecycleScope.launch {
                val calculating = requireContext().getString(R.string.calculating)
                uiState =
                    if (kind == HashKind.MD5) {
                        uiState?.copy(md5Text = calculating)
                    } else {
                        uiState?.copy(sha1Text = calculating)
                    }
                val result =
                    if (hashRemote == null) {
                        null
                    } else {
                        withContext(Dispatchers.IO) {
                            if (kind == HashKind.MD5) {
                                rclone.calculateMD5(hashRemote, item)
                            } else {
                                rclone.calculateSHA1(hashRemote, item)
                            }
                        }
                    }
                val context = requireContext()
                val error = context.getString(R.string.hash_error)
                val unsupported = context.getString(R.string.hash_unsupported)
                val display = result ?: error
                val stored = result?.takeIf { shouldStoreHash(it, error, unsupported) }
                if (kind == HashKind.MD5) {
                    md5String = stored
                } else {
                    sha1String = stored
                }
                val current = uiState
                if (current != null) {
                    uiState =
                        if (kind == HashKind.MD5) {
                            current.copy(md5Hash = stored, md5Text = display)
                        } else {
                            current.copy(sha1Hash = stored, sha1Text = display)
                        }
                }
            }
        if (kind == HashKind.MD5) {
            md5Job = job
        } else {
            sha1Job = job
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        md5Job?.cancel()
        sha1Job?.cancel()
    }

    companion object {
        private const val SAVED_FILEITEM = "ca.pkay.rcexplorer.FilePropertiesDialog.FILE_ITEM"
        private const val SAVED_REMOTE = "ca.pkay.rcexplorer.FilePropertiesDialog.REMOTE"
        private const val SAVED_MD5 = "ca.pkay.rcexplorer.FilePropertiesDialog.MD5"
        private const val SAVED_SHA1 = "ca.pkay.rcexplorer.FilePropertiesDialog.SHA1"
        private const val SAVED_SHOW_HASH = "ca.pkay.rcexplorer.FilePropertiesDialog.SHOW_HASH"
    }
}
