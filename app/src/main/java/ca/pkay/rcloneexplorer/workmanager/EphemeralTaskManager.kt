package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import android.os.Parcel
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import de.felixnuesse.extract.notifications.implementations.DeleteWorkerNotification
import de.felixnuesse.extract.notifications.implementations.DownloadWorkerNotification
import de.felixnuesse.extract.notifications.implementations.MoveWorkerNotification
import de.felixnuesse.extract.notifications.implementations.UploadWorkerNotification
import java.io.File
import java.io.IOException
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

        @Suppress("LongParameterList")
        fun queueUpload(
            context: Context,
            remote: RemoteItem,
            file: String,
            targetpath: String,
            uploadName: String? = null,
            sharedStaging: Boolean = false,
            startAtRoot: Boolean = false,
        ): String {
            UploadWorkerNotification(context).generateChannels()

            val tag = EphemeralWorkPolicy.newTransferTag()
            EphemeralTaskManager(context).work(
                uploadData(remote, file, targetpath, uploadName, sharedStaging, startAtRoot),
                tag,
            )
            return tag
        }

        @Suppress("LongParameterList")
        internal fun uploadData(
            remote: RemoteItem,
            file: String,
            targetpath: String,
            uploadName: String? = null,
            sharedStaging: Boolean = false,
            startAtRoot: Boolean = false,
        ): Data {
            val data = Data.Builder()
            data.putString(EphemeralWorker.EPHEMERAL_TYPE, Type.UPLOAD.name)
            addRemoteItemToData(EphemeralWorker.REMOTE, remote, data)
            data.putString(EphemeralWorker.UPLOAD_TARGETPATH, targetpath)
            data.putString(EphemeralWorker.UPLOAD_FILE, file)
            if (!uploadName.isNullOrEmpty()) {
                data.putString(EphemeralWorker.UPLOAD_NAME, uploadName)
            }
            if (sharedStaging) {
                data.putBoolean(EphemeralWorker.UPLOAD_SHARED_STAGING, true)
            }
            if (startAtRoot) {
                data.putBoolean(EphemeralWorker.UPLOAD_TARGET_START_AT_ROOT, true)
            }
            return data.build()
        }

        @Suppress("LongParameterList")
        fun queueMove(
            context: Context,
            remote: RemoteItem,
            currentPath: String,
            file: FileItem,
            readablePath: String,
            startAtRoot: Boolean = false,
        ): String {
            MoveWorkerNotification(context).generateChannels()

            val data = Data.Builder()
            data.putString(EphemeralWorker.EPHEMERAL_TYPE, Type.MOVE.name)
            addRemoteItemToData(EphemeralWorker.REMOTE, remote, data)

            addFileItemToData(EphemeralWorker.MOVE_FILE, file, data)
            data.putString(EphemeralWorker.MOVE_TARGETPATH, currentPath)
            data.putString(EphemeralWorker.MOVE_SOURCEPATH, readablePath)
            if (startAtRoot) {
                data.putBoolean(EphemeralWorker.MOVE_TARGET_START_AT_ROOT, true)
            }
            val tag = EphemeralWorkPolicy.newTransferTag()
            EphemeralTaskManager(context).work(data.build(), tag)
            return tag
        }

        fun queueDelete(
            context: Context,
            remote: RemoteItem,
            file: FileItem,
            currentPath: String,
            startAtRoot: Boolean = false,
        ): String {
            DeleteWorkerNotification(context).generateChannels()

            val data = Data.Builder()
            data.putString(EphemeralWorker.EPHEMERAL_TYPE, Type.DELETE.name)
            addRemoteItemToData(EphemeralWorker.REMOTE, remote, data)

            addFileItemToData(EphemeralWorker.DELETE_FILE, file, data)
            data.putString(EphemeralWorker.DELETE_TARGETPATH, currentPath)
            if (startAtRoot) {
                data.putBoolean(EphemeralWorker.DELETE_TARGET_START_AT_ROOT, true)
            }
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
        // Share the same enqueue gate as config import finalization: an upload
        // queued before the import commits is cancelled with old-generation work,
        // while one queued after the commit carries the new generation.
        SyncWorkEnqueueGate.withLock {
            val requestData =
                Data
                    .Builder()
                    .putAll(inputData)
                    .putLong(
                        EphemeralWorker.CONFIG_GENERATION,
                        ConfigurationGeneration.current(mContext),
                    ).build()
            val uploadWorkRequest = OneTimeWorkRequestBuilder<EphemeralWorker>()
            uploadWorkRequest.setInputData(requestData)
            val transferTag = tag.ifBlank { EphemeralWorkPolicy.newTransferTag() }
            EphemeralWorkPolicy.tagsFor(transferTag).forEach(uploadWorkRequest::addTag)
            WorkManager.getInstance(mContext).enqueue(uploadWorkRequest.build())
        }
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
@Suppress("TooManyFunctions")
internal object SharedUploadStaging {
    private const val ROOT_DIR = "shared-upload-staging"
    private const val ACTIVE_METADATA_FILE = ".shared-upload-staging-active"
    private const val ACTIVE_METADATA_TMP = ".shared-upload-staging-active.tmp"
    const val STALE_AFTER_MILLIS: Long = 24L * 60L * 60L * 1000L
    private val STAGING_DIR_PATTERN =
        Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val stagingLock = Any()

    // todo: encrypt external cache
    fun root(context: Context): File? = context.externalCacheDir?.let { File(it, ROOT_DIR) }

    fun sanitizeDisplayName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val sanitized =
            buildString(base.length) {
                for (ch in base) {
                    append(if (isUnsafeDisplayNameCharacter(ch)) '_' else ch)
                }
            }
        return when {
            sanitized.isBlank() -> "unnamed"
            sanitized == "." || sanitized == ".." -> "_$sanitized"
            else -> sanitized
        }
    }

    private fun isUnsafeDisplayNameCharacter(ch: Char): Boolean =
        ch == '\u0000' || ch == '/' || ch == '\\' || ch.isISOControl()

    private fun canonical(file: File): File? = runCatching { file.canonicalFile }.getOrNull()

    private fun metadataFile(context: Context): File? {
        val cacheRoot = context.externalCacheDir ?: return null
        return canonical(cacheRoot)?.let { File(it, ACTIVE_METADATA_FILE) }
    }

    private fun readActiveEntries(context: Context): MutableMap<String, Long> {
        val metadata = metadataFile(context)
        if (metadata == null || !metadata.isFile) return mutableMapOf()
        val entries = HashMap<String, Long>()
        return try {
            metadata.forEachLine { line ->
                val separator = line.indexOf('\t')
                if (separator > 0) {
                    val lastActivity = line.substring(0, separator).toLongOrNull()
                    val path = line.substring(separator + 1)
                    if (lastActivity != null && path.isNotEmpty()) {
                        entries[path] = lastActivity
                    }
                }
            }
            entries
        } catch (_: IOException) {
            mutableMapOf()
        }
    }

    private fun writeActiveEntries(
        context: Context,
        entries: Map<String, Long>,
    ) {
        val metadata = metadataFile(context) ?: return
        val tmp = File(requireNotNull(metadata.parentFile), ACTIVE_METADATA_TMP)
        if (entries.isEmpty()) {
            metadata.delete()
            tmp.delete()
            return
        }
        val content =
            buildString {
                entries.entries
                    .sortedBy { it.key }
                    .forEach { (path, lastActivity) ->
                        append(lastActivity).append('\t').append(path).append('\n')
                    }
            }
        try {
            tmp.writeText(content)
            if (!tmp.renameTo(metadata)) {
                metadata.writeText(content)
                tmp.delete()
            }
        } catch (_: IOException) {
            tmp.delete()
        }
    }

    private fun recordActive(
        context: Context,
        path: String,
    ) {
        val entries = readActiveEntries(context)
        entries[path] = System.currentTimeMillis()
        writeActiveEntries(context, entries)
    }

    private fun removeActive(
        context: Context,
        path: String,
    ) {
        val entries = readActiveEntries(context)
        if (entries.remove(path) != null) {
            writeActiveEntries(context, entries)
        }
    }

    fun createStagingFile(
        context: Context,
        displayName: String,
    ): File? =
        synchronized(stagingLock) {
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
            recordActive(context, canonical.path)
            canonical
        }

    fun isOwned(
        context: Context,
        file: File,
    ): Boolean {
        val stagingRoot = root(context)?.let(::canonical)
        val canonicalFile = canonical(file)
        val parent = canonicalFile?.parentFile
        return stagingRoot != null &&
            canonicalFile != null &&
            parent != null &&
            parent.parentFile == stagingRoot &&
            parent.name.isNotEmpty() &&
            canonicalFile.name.isNotEmpty()
    }

    fun markActive(
        context: Context,
        file: File,
    ) {
        synchronized(stagingLock) {
            if (isOwned(context, file)) {
                val canonical = canonical(file)
                if (canonical != null && canonical.isFile) {
                    recordActive(context, canonical.path)
                }
            }
        }
    }

    fun markInactive(
        context: Context,
        file: File,
    ) {
        synchronized(stagingLock) {
            val canonical = canonical(file) ?: return
            removeActive(context, canonical.path)
        }
    }

    fun isActive(
        context: Context,
        file: File,
    ): Boolean =
        synchronized(stagingLock) {
            val canonical = canonical(file) ?: return false
            val lastActivity = readActiveEntries(context)[canonical.path] ?: return false
            System.currentTimeMillis() - lastActivity < STALE_AFTER_MILLIS
        }

    fun deleteOwned(
        context: Context,
        file: File,
    ): Boolean =
        synchronized(stagingLock) {
            if (!isOwned(context, file)) return false
            val canonical = canonical(file) ?: return false
            val deleted = canonical.delete()
            canonical.parentFile?.delete()
            removeActive(context, canonical.path)
            deleted
        }

    /**
     * Legacy sharing versions staged files directly beneath externalCacheDir.
     * Reclaim such a file only when a restored share or a worker explicitly
     * references that path and carries the shared-staging marker; never sweep
     * arbitrary external cache entries by name or age because other features
     * also write there.
     */
    fun deleteLegacyStaged(
        context: Context,
        file: File,
    ): Boolean =
        synchronized(stagingLock) {
            val cacheRoot = canonical(context.externalCacheDir ?: return false) ?: return false
            val canonical = canonical(file) ?: return false
            if (canonical.parentFile != cacheRoot || !canonical.isFile || canonical.name.isEmpty()) {
                return false
            }
            val deleted = canonical.delete()
            removeActive(context, canonical.path)
            deleted
        }

    /**
     * Removes only abandoned entries created by [createStagingFile]: UUID-named
     * staging directories directly under [root], containing only regular files,
     * older than [maxAgeMillis], and not referenced by an unexpired active owner
     * record. Active records are persisted in external cache metadata so a
     * restored saved-state share keeps its staged file across process restarts;
     * cleanup and activation share one lock so activation cannot race deletion.
     * Unrelated external cache files and unknown entries are untouched.
     */
    fun cleanupStale(
        context: Context,
        now: Long = System.currentTimeMillis(),
        maxAgeMillis: Long = STALE_AFTER_MILLIS,
        // Test-only hook to pause cleanup before it acquires the staging lock.
        beforeScan: (() -> Unit)? = null,
    ): Int {
        beforeScan?.invoke()
        return synchronized(stagingLock) {
            cleanupStaleLocked(context, now, maxAgeMillis)
        }
    }

    private data class StaleCleanupWindow(
        val now: Long,
        val maxAgeMillis: Long,
    )

    private fun cleanupStaleLocked(
        context: Context,
        now: Long,
        maxAgeMillis: Long,
    ): Int {
        val root = root(context)?.let(::canonical)?.takeIf { it.isDirectory } ?: return 0
        val window = StaleCleanupWindow(now, maxAgeMillis)
        val activeEntries = readActiveEntries(context)
        val expired = activeEntries.filterValues { window.now - it >= window.maxAgeMillis }.keys.toList()
        val metadataChanged = expired.isNotEmpty()
        expired.forEach { activeEntries.remove(it) }
        val directories = root.listFiles()
        return if (directories == null) {
            0
        } else {
            val deleted =
                directories.sumOf { dir ->
                    cleanupStagingDir(dir, root, activeEntries, window)
                }
            if (metadataChanged) {
                writeActiveEntries(context, activeEntries)
            }
            deleted
        }
    }

    private fun cleanupStagingDir(
        dir: File,
        root: File,
        activeEntries: Map<String, Long>,
        window: StaleCleanupWindow,
    ): Int {
        val dirCanonical = canonical(dir)
        val files = dirCanonical?.let(::collectOwnedStagingFiles)
        return if (
            dirCanonical != null &&
            files != null &&
            isCleanupCandidate(dirCanonical, root, files, activeEntries, window)
        ) {
            deleteStagingDirectory(dirCanonical, files)
        } else {
            0
        }
    }

    private fun collectOwnedStagingFiles(dir: File): List<File>? {
        val entries = dir.listFiles() ?: return null
        val files = entries.map(::canonical)
        return if (files.any { it == null || it.parentFile != dir || !it.isFile }) {
            null
        } else {
            files.filterNotNull()
        }
    }

    private fun isCleanupCandidate(
        dir: File,
        root: File,
        files: List<File>,
        activeEntries: Map<String, Long>,
        window: StaleCleanupWindow,
    ): Boolean {
        val matchesLayout =
            dir.parentFile == root &&
                dir.isDirectory &&
                STAGING_DIR_PATTERN.matches(dir.name)
        val hasActiveFile = files.any { activeEntries.containsKey(it.path) }
        val newest =
            if (files.isEmpty()) {
                dir.lastModified()
            } else {
                files.maxOf { it.lastModified() }
            }
        return matchesLayout && !hasActiveFile && window.now - newest >= window.maxAgeMillis
    }

    private fun deleteStagingDirectory(
        dir: File,
        files: List<File>,
    ): Int {
        var deleted = 0
        for (file in files) {
            if (file.delete()) deleted++
        }
        if (dir.delete()) deleted++
        return deleted
    }
}
