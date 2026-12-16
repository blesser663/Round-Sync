package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import android.os.Parcel
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import de.felixnuesse.extract.notifications.implementations.DeleteWorkerNotification
import de.felixnuesse.extract.notifications.implementations.DownloadWorkerNotification
import de.felixnuesse.extract.notifications.implementations.MoveWorkerNotification
import de.felixnuesse.extract.notifications.implementations.UploadWorkerNotification
import java.io.File
import java.util.UUID

class EphemeralTaskManager(
    private var mContext: Context,
) {
    companion object {
        fun queueDownload(
            context: Context,
            remote: RemoteItem,
            downloadItem: FileItem,
            selectedPath: String,
        ): String {
            DownloadWorkerNotification(context).generateChannels()

            val data = Data.Builder()
            data.putString(EphemeralWorker.EPHEMERAL_TYPE, Type.DOWNLOAD.name)
            addRemoteItemToData(EphemeralWorker.REMOTE, remote, data)

            data.putString(EphemeralWorker.DOWNLOAD_TARGETPATH, selectedPath)

            addFileItemToData(EphemeralWorker.DOWNLOAD_SOURCE, downloadItem, data)
            val tag = EphemeralWorkPolicy.newTransferTag()
            EphemeralTaskManager(context).work(data.build(), tag)
            return tag
        }

        fun queueUpload(
            context: Context,
            remote: RemoteItem,
            file: String,
            targetpath: String,
            uploadName: String? = null,
        ): String {
            UploadWorkerNotification(context).generateChannels()

            val tag = EphemeralWorkPolicy.newTransferTag()
            EphemeralTaskManager(context).work(uploadData(remote, file, targetpath, uploadName), tag)
            return tag
        }

        internal fun uploadData(
            remote: RemoteItem,
            file: String,
            targetpath: String,
            uploadName: String? = null,
        ): Data {
            val data = Data.Builder()
            data.putString(EphemeralWorker.EPHEMERAL_TYPE, Type.UPLOAD.name)
            addRemoteItemToData(EphemeralWorker.REMOTE, remote, data)
            data.putString(EphemeralWorker.UPLOAD_TARGETPATH, targetpath)
            data.putString(EphemeralWorker.UPLOAD_FILE, file)
            if (!uploadName.isNullOrEmpty()) {
                data.putString(EphemeralWorker.UPLOAD_NAME, uploadName)
            }
            return data.build()
        }

        fun queueMove(
            context: Context,
            remote: RemoteItem,
            currentPath: String,
            file: FileItem,
            readablePath: String,
        ): String {
            MoveWorkerNotification(context).generateChannels()

            val data = Data.Builder()
            data.putString(EphemeralWorker.EPHEMERAL_TYPE, Type.MOVE.name)
            addRemoteItemToData(EphemeralWorker.REMOTE, remote, data)

            addFileItemToData(EphemeralWorker.MOVE_FILE, file, data)
            data.putString(EphemeralWorker.MOVE_TARGETPATH, currentPath)
            data.putString(EphemeralWorker.MOVE_SOURCEPATH, readablePath)
            val tag = EphemeralWorkPolicy.newTransferTag()
            EphemeralTaskManager(context).work(data.build(), tag)
            return tag
        }

        fun queueDelete(
            context: Context,
            remote: RemoteItem,
            file: FileItem,
            currentPath: String,
        ): String {
            DeleteWorkerNotification(context).generateChannels()

            val data = Data.Builder()
            data.putString(EphemeralWorker.EPHEMERAL_TYPE, Type.DELETE.name)
            addRemoteItemToData(EphemeralWorker.REMOTE, remote, data)

            addFileItemToData(EphemeralWorker.DELETE_FILE, file, data)
            data.putString(EphemeralWorker.DELETE_TARGETPATH, currentPath)
            val tag = EphemeralWorkPolicy.newTransferTag()
            EphemeralTaskManager(context).work(data.build(), tag)
            return tag
        }

        private fun addFileItemToData(
            key: String,
            fileItem: FileItem,
            data: Data.Builder,
        ) {
            val parcel = Parcel.obtain()
            try {
                fileItem.writeToParcel(parcel, 0)
                data.putByteArray(key, parcel.marshall())
            } finally {
                parcel.recycle()
            }
        }

        private fun addRemoteItemToData(
            key: String,
            remote: RemoteItem,
            data: Data.Builder,
        ) {
            val parcel = Parcel.obtain()
            try {
                remote.writeToParcel(parcel, 0)
                data.putByteArray(key, parcel.marshall())
            } finally {
                parcel.recycle()
            }
        }
    }

    private fun work(
        inputData: Data,
        tag: String,
    ) {
        val uploadWorkRequest = OneTimeWorkRequestBuilder<EphemeralWorker>()
        uploadWorkRequest.setInputData(inputData)
        val transferTag = tag.ifBlank { EphemeralWorkPolicy.newTransferTag() }
        EphemeralWorkPolicy.tagsFor(transferTag).forEach(uploadWorkRequest::addTag)
        WorkManager.getInstance(mContext).enqueue(uploadWorkRequest.build())
    }

    fun cancel() {
        WorkManager
            .getInstance(mContext)
            .cancelAllWorkByTag(EphemeralWorkPolicy.workerTag())
    }

    fun cancel(tag: String) {
        if (tag.isBlank()) return
        WorkManager
            .getInstance(mContext)
            .cancelAllWorkByTag(tag)
    }
}

/**
 * Stable WorkManager tags for ephemeral transfers. Each transfer has its own
 * tag for targeted cancellation, and every request also carries the worker
 * class tag so [EphemeralTaskManager.cancel] can cancel all ephemeral transfers.
 */
internal object EphemeralWorkPolicy {
    private const val TRANSFER_TAG_PREFIX = "ephemeral-transfer-"

    fun newTransferTag(): String = "$TRANSFER_TAG_PREFIX${UUID.randomUUID()}"

    fun workerTag(): String = EphemeralWorker::class.java.name

    fun tagsFor(transferTag: String): List<String> = listOf(transferTag, workerTag())
}

/**
 * Per-input staging for files shared into the app. Each input gets its own
 * directory beneath [ROOT_DIR] so two shares with the same display name can
 * never overwrite each other, while the file name still matches the intended
 * destination name expected by rclone's copy command. Workers remove only the
 * individual files they own after reaching a terminal state.
 */
internal object SharedUploadStaging {
    private const val ROOT_DIR = "shared-upload-staging"

    // todo: encrypt external cache
    fun root(context: Context): File? = context.externalCacheDir?.let { File(it, ROOT_DIR) }

    fun sanitizeDisplayName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val sanitized =
            buildString(base.length) {
                for (ch in base) {
                    append(
                        if (ch == '\u0000' || ch == '/' || ch == '\\' || ch.isISOControl()) {
                            '_'
                        } else {
                            ch
                        },
                    )
                }
            }
        return when {
            sanitized.isBlank() -> "unnamed"
            sanitized == "." || sanitized == ".." -> "_$sanitized"
            else -> sanitized
        }
    }

    fun createStagingFile(
        context: Context,
        displayName: String,
    ): File? {
        val root = runCatching { root(context)?.canonicalFile }.getOrNull() ?: return null
        if (!root.exists() && !root.mkdirs()) return null
        val dir = File(root, UUID.randomUUID().toString())
        if (!dir.mkdirs()) return null
        val file = File(dir, sanitizeDisplayName(displayName))
        val canonical = runCatching { file.canonicalFile }.getOrNull()
        if (canonical == null || canonical.parentFile?.parentFile != root) {
            dir.delete()
            return null
        }
        return canonical
    }

    fun isOwned(
        context: Context,
        file: File,
    ): Boolean {
        val root = runCatching { root(context)?.canonicalFile }.getOrNull() ?: return false
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        val parent = canonical.parentFile ?: return false
        return parent.parentFile == root && parent.name.isNotEmpty() && canonical.name.isNotEmpty()
    }

    fun deleteOwned(
        context: Context,
        file: File,
    ): Boolean {
        if (!isOwned(context, file)) return false
        val deleted = file.delete()
        file.parentFile?.delete()
        return deleted
    }
}
