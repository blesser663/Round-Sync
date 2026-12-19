package ca.pkay.rcloneexplorer.sharing

import android.os.Bundle
import ca.pkay.rcloneexplorer.Activities.SharingUploadState
import ca.pkay.rcloneexplorer.Activities.SharingUploadStateStore
import ca.pkay.rcloneexplorer.Items.RemoteItem
import java.io.File

internal class SharingSession {
    private val files = ArrayList<String>()
    private val names = ArrayList<String>()

    @Volatile
    var isDataReady: Boolean = false

    var pendingUploadRemote: RemoteItem? = null
        private set

    var pendingUploadPath: String? = null
        private set

    var pendingUploadRootMode: Boolean = false
        private set

    val uploadList: List<String>
        get() = files

    fun restore(savedInstanceState: Bundle?) {
        val restored = SharingUploadStateStore.restore(savedInstanceState)
        files.clear()
        files.addAll(restored.uploadList)
        val restoredNames = savedInstanceState?.getStringArrayList(SharingStateKeys.UPLOAD_NAMES)
        names.clear()
        names.addAll(
            files.indices.map { index ->
                restoredNames
                    ?.getOrNull(index)
                    ?.takeIf { it.isNotEmpty() }
                    ?: File(files[index]).name
            },
        )
        isDataReady = restored.isDataReady
        pendingUploadRemote = restored.pendingRemote
        pendingUploadPath = restored.pendingTargetPath
        pendingUploadRootMode = restored.pendingTargetRootMode
    }

    fun saveInstanceState(outState: Bundle) {
        SharingUploadStateStore.save(outState, snapshot())
        outState.putStringArrayList(SharingStateKeys.UPLOAD_NAMES, ArrayList(names))
    }

    fun snapshot(): SharingUploadState =
        SharingUploadState(
            uploadList = files.toList(),
            isDataReady = isDataReady,
            pendingRemote = pendingUploadRemote,
            pendingTargetPath = pendingUploadPath,
            pendingTargetRootMode = pendingUploadRootMode,
        )

    fun prepareForCopy() {
        files.clear()
        names.clear()
        isDataReady = false
    }

    fun acceptCopiedFiles(copied: List<StagedShareFile>) {
        for (file in copied) {
            files.add(file.path)
            names.add(file.name)
        }
        isDataReady = true
    }

    fun clearUploads() {
        files.clear()
        names.clear()
    }

    fun setPendingUpload(
        remote: RemoteItem,
        targetPath: String,
        startAtRoot: Boolean,
    ) {
        pendingUploadRemote = remote
        pendingUploadPath = targetPath
        pendingUploadRootMode = startAtRoot
    }

    fun clearPendingUpload() {
        pendingUploadRemote = null
        pendingUploadPath = null
        pendingUploadRootMode = false
    }

    fun buildUploadQueue(): List<Pair<String, String>> =
        files.indices.map { index ->
            val uploadFile = files[index]
            val uploadName = names.getOrNull(index) ?: File(uploadFile).name
            uploadFile to uploadName
        }
}
