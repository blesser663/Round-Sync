package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import android.content.Intent
import android.os.Parcel
import androidx.work.Data
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import java.io.File

/**
 * Builds the concrete rclone launch action for one ephemeral transfer request
 * and owns upload-staging cleanup. Parcel decoding and validation keep the
 * original user-facing failure behavior.
 */
internal class EphemeralTransferPlanner(
    private val context: Context,
    private val inputData: Data,
    private val log: (String) -> Unit,
) {
    fun remote(): RemoteItem? = remoteItemFromParcel(inputData, EphemeralWorker.REMOTE)

    fun currentFile(): FileItem =
        when (Type.valueOf(inputData.getString(EphemeralWorker.EPHEMERAL_TYPE) ?: Type.DOWNLOAD.name)) {
            Type.DOWNLOAD -> {
                fileItemFromParcel(inputData, EphemeralWorker.DOWNLOAD_SOURCE)
            }

            Type.UPLOAD -> {
                val pathAndName = inputData.getString(EphemeralWorker.UPLOAD_FILE) ?: ""
                uploadFileItem(
                    stagedPath = pathAndName,
                    configuredName = inputData.getString(EphemeralWorker.UPLOAD_NAME),
                )
            }

            Type.MOVE -> {
                fileItemFromParcel(inputData, EphemeralWorker.MOVE_FILE)
            }

            Type.DELETE -> {
                fileItemFromParcel(inputData, EphemeralWorker.DELETE_FILE)
            }
        }

    fun buildLaunch(
        type: Type,
        remote: RemoteItem,
        file: FileItem,
        rclone: Rclone,
    ): () -> Process? {
        fun required(key: String) = requireNotNull(inputData.getString(key))
        return when (type) {
            Type.DOWNLOAD -> {
                val targetPath =
                    required(EphemeralWorker.DOWNLOAD_TARGETPATH).also { path ->
                        require(path.isNotEmpty())
                    }
                val download: () -> Process? = {
                    rclone.downloadFile(remote, file, targetPath)
                }
                download
            }

            Type.UPLOAD -> {
                buildUploadLaunch(remote, rclone)
            }

            Type.MOVE -> {
                val targetPath = required(EphemeralWorker.MOVE_TARGETPATH)
                val startAtRoot =
                    inputData.getBoolean(EphemeralWorker.MOVE_TARGET_START_AT_ROOT, false)
                val move: () -> Process? = {
                    rclone.moveTo(remote, file, targetPath, startAtRoot)
                }
                move
            }

            Type.DELETE -> {
                val startAtRoot =
                    inputData.getBoolean(EphemeralWorker.DELETE_TARGET_START_AT_ROOT, false)
                val delete: () -> Process? = {
                    rclone.deleteItems(remote, file, startAtRoot)
                }
                delete
            }
        }
    }

    private fun buildUploadLaunch(
        remote: RemoteItem,
        rclone: Rclone,
    ): () -> Process? {
        val stagedPath =
            requireNotNull(inputData.getString(EphemeralWorker.UPLOAD_FILE)).also { path ->
                require(path.isNotEmpty())
            }
        val stagedFile = File(stagedPath)
        if (inputData.getBoolean(EphemeralWorker.UPLOAD_SHARED_STAGING, false)) {
            SharedUploadStaging.markActive(context, stagedFile)
        }
        require(stagedFile.isFile) { "Staged upload file is missing" }
        require(stagedFile.name == uploadNameFor(stagedPath)) {
            "Staged upload file does not match its destination name"
        }
        val targetPath = requireNotNull(inputData.getString(EphemeralWorker.UPLOAD_TARGETPATH))
        val startAtRoot =
            inputData.getBoolean(EphemeralWorker.UPLOAD_TARGET_START_AT_ROOT, false)
        val upload: () -> Process? = {
            rclone.uploadFile(remote, targetPath, stagedPath, startAtRoot)
        }
        return upload
    }

    fun cleanupUploadStaging() {
        if (!inputData.getBoolean(EphemeralWorker.UPLOAD_SHARED_STAGING, false)) return
        val stagedPath =
            inputData.getString(EphemeralWorker.UPLOAD_FILE)?.takeIf { it.isNotEmpty() } ?: return
        val stagedFile = File(stagedPath)
        if (!SharedUploadStaging.deleteOwned(context, stagedFile)) {
            SharedUploadStaging.deleteLegacyStaged(context, stagedFile)
        }
        SharedUploadStaging.markInactive(context, stagedFile)
    }

    private fun uploadNameFor(stagedPath: String): String =
        inputData.getString(EphemeralWorker.UPLOAD_NAME)?.takeIf { it.isNotEmpty() }
            ?: File(stagedPath).name

    private fun fileItemFromParcel(
        data: Data,
        key: String,
    ): FileItem {
        val bytes = data.getByteArray(key)
        if (bytes == null) {
            log("No valid target was passed!")
            throw NullPointerException("The passed FileItem was null. We cannot continue!")
        }
        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            FileItem.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    private fun remoteItemFromParcel(
        data: Data,
        key: String,
    ): RemoteItem? {
        val bytes = data.getByteArray(key)
        if (bytes == null) {
            log("No valid target was passed!")
            return null
        }
        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            RemoteItem.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }
}

internal fun uploadFileItem(
    stagedPath: String,
    configuredName: String?,
): FileItem {
    val separator = stagedPath.lastIndexOf("/")
    val name =
        configuredName?.takeIf { it.isNotEmpty() }
            ?: stagedPath.substring(separator + 1)
    val path = if (separator >= 0) stagedPath.substring(0, separator + 1) else ""
    return FileItem(
        RemoteItem("", ""),
        path,
        name,
        0L,
        "modTime",
        "mimeType",
        false,
        false,
    )
}

/**
 * Operation-scoped ownership key for ephemeral transfers: type, remote,
 * source file (when applicable), and destination/target. Uploads use the
 * destination path and name rather than the staged source path so competing
 * uploads to the same destination collide even if staged separately.
 *
 * Limitations: this is not a global filesystem lock. Different ephemeral
 * operation types (for example upload versus delete/move) and sync tasks use
 * different keys even when their remote paths overlap. Missing input fields
 * collapse to empty key components, and ownership is process-local.
 */
internal fun ephemeralOwnershipKey(
    type: Type,
    inputData: Data,
): String {
    val remote = remoteItemFromData(inputData, EphemeralWorker.REMOTE)?.name.orEmpty()
    val file =
        when (type) {
            Type.DOWNLOAD -> fileItemFromData(inputData, EphemeralWorker.DOWNLOAD_SOURCE)
            Type.UPLOAD -> null
            Type.MOVE -> fileItemFromData(inputData, EphemeralWorker.MOVE_FILE)
            Type.DELETE -> fileItemFromData(inputData, EphemeralWorker.DELETE_FILE)
        }
    val fileKey = file?.let { "${it.path}|${it.name}" }.orEmpty()
    val target =
        when (type) {
            Type.DOWNLOAD -> {
                inputData.nonEmpty(EphemeralWorker.DOWNLOAD_TARGETPATH).orEmpty()
            }

            Type.UPLOAD -> {
                val stagedPath = inputData.nonEmpty(EphemeralWorker.UPLOAD_FILE).orEmpty()
                val name =
                    inputData.nonEmpty(EphemeralWorker.UPLOAD_NAME)
                        ?: stagedPath.substringAfterLast('/')
                inputData.nonEmpty(EphemeralWorker.UPLOAD_TARGETPATH).orEmpty() + "|" + name
            }

            Type.MOVE -> {
                inputData.nonEmpty(EphemeralWorker.MOVE_TARGETPATH).orEmpty()
            }

            Type.DELETE -> {
                inputData.nonEmpty(EphemeralWorker.DELETE_TARGETPATH).orEmpty()
            }
        }
    return "ephemeral:${type.name}:$remote:$fileKey:$target"
}

internal fun contentChangedIntent(
    type: Type,
    inputData: Data,
    context: Context,
): Intent? {
    val remote = remoteItemFromData(inputData, EphemeralWorker.REMOTE)
    if (remote == null || type == Type.DOWNLOAD) return null
    val pathKey = context.getString(R.string.background_service_broadcast_data_path)
    val path2Key = context.getString(R.string.background_service_broadcast_data_path2)
    val path =
        when (type) {
            Type.UPLOAD -> {
                inputData.nonEmpty(EphemeralWorker.UPLOAD_TARGETPATH)
            }

            Type.DELETE -> {
                inputData.nonEmpty(EphemeralWorker.DELETE_TARGETPATH)
                    ?: legacyParentPath(inputData, EphemeralWorker.DELETE_FILE, remote.name)
            }

            Type.MOVE -> {
                inputData.nonEmpty(EphemeralWorker.MOVE_TARGETPATH)
            }

            Type.DOWNLOAD -> {
                null
            }
        }
    val sourcePath =
        if (type == Type.MOVE) {
            inputData.nonEmpty(EphemeralWorker.MOVE_SOURCEPATH)
                ?: legacyParentPath(inputData, EphemeralWorker.MOVE_FILE, remote.name)
        } else {
            null
        }
    return Intent().apply {
        action = context.getString(R.string.background_service_broadcast)
        putExtra(
            context.getString(R.string.background_service_broadcast_data_remote),
            remote.name,
        )
        when (type) {
            Type.UPLOAD, Type.DELETE -> {
                putExtra(pathKey, path)
            }

            Type.MOVE -> {
                putExtra(pathKey, path)
                putExtra(path2Key, sourcePath)
            }

            Type.DOWNLOAD -> {
                Unit
            }
        }
    }
}

private fun Data.nonEmpty(key: String): String? = getString(key)?.takeIf { it.isNotEmpty() }

private fun legacyParentPath(
    inputData: Data,
    key: String,
    remoteName: String,
): String? {
    val fileItem = fileItemFromData(inputData, key) ?: return null
    return parentPath(fileItem, remoteName)
}

private fun parentPath(
    fileItem: FileItem,
    remoteName: String,
): String? {
    val path = fileItem.path
    if (path.isBlank()) return null
    val parent =
        if (path.startsWith("//")) {
            val separator = path.lastIndexOf('/')
            if (separator > 1) path.substring(0, separator) else "//$remoteName"
        } else {
            // Root entries omit the remote prefix ("image.jpg", or "/image.jpg" with
            // startAtRoot), so their parent is the remote root rather than null.
            val relative = path.trimStart('/')
            val separator = relative.lastIndexOf('/')
            val parentRelative = if (separator <= 0) "" else relative.substring(0, separator)
            if (parentRelative.isEmpty()) "//$remoteName" else "//$remoteName/$parentRelative"
        }
    return parent
}

private fun fileItemFromData(
    inputData: Data,
    key: String,
): FileItem? {
    val bytes = inputData.getByteArray(key) ?: return null
    val parcel = Parcel.obtain()
    return try {
        parcel.unmarshall(bytes, 0, bytes.size)
        parcel.setDataPosition(0)
        FileItem.CREATOR.createFromParcel(parcel)
    } finally {
        parcel.recycle()
    }
}

private fun remoteItemFromData(
    inputData: Data,
    key: String,
): RemoteItem? {
    val bytes = inputData.getByteArray(key) ?: return null
    val parcel = Parcel.obtain()
    return try {
        parcel.unmarshall(bytes, 0, bytes.size)
        parcel.setDataPosition(0)
        RemoteItem.CREATOR.createFromParcel(parcel)
    } finally {
        parcel.recycle()
    }
}
