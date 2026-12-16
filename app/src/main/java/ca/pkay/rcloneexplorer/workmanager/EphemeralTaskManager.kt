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
import java.util.concurrent.ConcurrentHashMap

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
    const val STALE_AFTER_MILLIS: Long = 24L * 60L * 60L * 1000L
    private val STAGING_DIR_PATTERN =
        Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val activeFiles = ConcurrentHashMap.newKeySet<String>()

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

    private fun canonical(file: File): File? = runCatching { file.canonicalFile }.getOrNull()

    fun createStagingFile(
        context: Context,
        displayName: String,
    ): File? {
        val root = canonical(root(context) ?: return null) ?: return null
        if (!root.exists() && !root.mkdirs()) return null
        val dir = File(root, UUID.randomUUID().toString())
        if (!dir.mkdirs()) return null
        val file = File(dir, sanitizeDisplayName(displayName))
        val canonical = canonical(file)
        if (canonical == null || canonical.parentFile?.parentFile != root) {
            dir.delete()
            return null
        }
        activeFiles.add(canonical.path)
        return canonical
    }

    fun isOwned(
        context: Context,
        file: File,
    ): Boolean {
        val root = canonical(root(context) ?: return false) ?: return false
        val canonical = canonical(file) ?: return false
        val parent = canonical.parentFile ?: return false
        return parent.parentFile == root && parent.name.isNotEmpty() && canonical.name.isNotEmpty()
    }

    fun markActive(
        context: Context,
        file: File,
    ) {
        if (isOwned(context, file)) {
            canonical(file)?.let { activeFiles.add(it.path) }
        }
    }

    fun markInactive(
        context: Context,
        file: File,
    ) {
        canonical(file)?.let { activeFiles.remove(it.path) }
    }

    fun isActive(
        context: Context,
        file: File,
    ): Boolean = canonical(file)?.let { activeFiles.contains(it.path) } ?: false

    fun deleteOwned(
        context: Context,
        file: File,
    ): Boolean {
        if (!isOwned(context, file)) return false
        val canonical = canonical(file) ?: return false
        val deleted = canonical.delete()
        canonical.parentFile?.delete()
        activeFiles.remove(canonical.path)
        return deleted
    }

    /**
     * Legacy sharing versions staged files directly beneath externalCacheDir.
     * Reclaim such a file only when a restored share or a worker explicitly
     * references that path; never sweep arbitrary external cache entries by
     * name or age because other features also write there.
     */
    fun deleteLegacyStaged(
        context: Context,
        file: File,
    ): Boolean {
        val cacheRoot = canonical(context.externalCacheDir ?: return false) ?: return false
        val canonical = canonical(file) ?: return false
        if (canonical.parentFile != cacheRoot || !canonical.isFile || canonical.name.isEmpty()) {
            return false
        }
        val deleted = canonical.delete()
        activeFiles.remove(canonical.path)
        return deleted
    }

    /**
     * Removes only abandoned entries created by [createStagingFile]: UUID-named
     * staging directories directly under [root], containing only regular files,
     * older than [maxAgeMillis], and not registered as active by an Activity or
     * Worker. Unrelated external cache files and unknown entries are untouched.
     */
    fun cleanupStale(
        context: Context,
        now: Long = System.currentTimeMillis(),
        maxAgeMillis: Long = STALE_AFTER_MILLIS,
    ): Int {
        val root = canonical(root(context) ?: return 0) ?: return 0
        if (!root.isDirectory) return 0
        var deleted = 0
        val directories = root.listFiles() ?: return 0
        for (dir in directories) {
            val dirCanonical = canonical(dir) ?: continue
            if (dirCanonical.parentFile != root || !dirCanonical.isDirectory) continue
            if (!STAGING_DIR_PATTERN.matches(dirCanonical.name)) continue
            val entries = dirCanonical.listFiles() ?: continue
            val files = ArrayList<File>()
            var hasUnknownEntry = false
            for (entry in entries) {
                val entryCanonical = canonical(entry)
                if (
                    entryCanonical == null ||
                    entryCanonical.parentFile != dirCanonical ||
                    !entryCanonical.isFile
                ) {
                    hasUnknownEntry = true
                    continue
                }
                files.add(entryCanonical)
            }
            if (hasUnknownEntry) continue
            if (files.any { activeFiles.contains(it.path) }) continue
            val newest =
                if (files.isEmpty()) {
                    dirCanonical.lastModified()
                } else {
                    files.maxOf { it.lastModified() }
                }
            if (now - newest < maxAgeMillis) continue
            for (file in files) {
                activeFiles.remove(file.path)
                if (file.delete()) deleted++
            }
            if (dirCanonical.delete()) deleted++
        }
        return deleted
    }
}
