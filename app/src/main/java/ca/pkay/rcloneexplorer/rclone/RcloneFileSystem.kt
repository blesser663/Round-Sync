package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.webkit.MimeTypeMap
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.process.ProcessRequest
import ca.pkay.rcloneexplorer.saf.ProcessBackedStream
import ca.pkay.rcloneexplorer.util.FLog
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.SafDAVServer
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.ArrayList

/** Result of a directory listing, including whether managed local storage was unavailable. */
internal data class DirectoryListingOutcome(
    val items: List<FileItem>?,
    val storageUnavailable: Boolean = false,
)

/** Rclone filesystem commands, streaming transfers and directory listings. */
@Suppress("LargeClass")
internal class RcloneFileSystem(
    private val context: Context,
    private val runner: RcloneProcessRunner,
) {
    private val directoryCreator = RcloneDirectoryCreator(context, runner)
    private val directLocalAliasLister = DirectLocalAliasLister { runner.configFile }

    fun getDirectoryContent(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
    ): List<FileItem>? = listDirectory(remote, path, startAtRoot, ProcessRequest())

    internal fun listDirectory(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
        request: ProcessRequest,
    ): List<FileItem>? = listDirectoryOutcome(remote, path, startAtRoot, request).items

    internal fun listDirectoryOutcome(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
        request: ProcessRequest,
    ): DirectoryListingOutcome {
        val remoteAndPath =
            try {
                directoryListingTarget(remote, path, startAtRoot)
            } catch (e: LocalStorageUnavailableException) {
                FLog.e(TAG, "listDirectory: managed local storage unavailable for '${remote.name}'", e)
                return DirectoryListingOutcome(items = null, storageUnavailable = true)
            }
        val directListing =
            try {
                directLocalAliasLister.list(remote, path, startAtRoot, request)
            } catch (e: InterruptedException) {
                FLog.d(TAG, "listDirectory: Aborted refreshing folder")
                DirectListingResult.Cancelled
            }
        return when (directListing) {
            is DirectListingResult.Listed -> {
                DirectoryListingOutcome(directListing.items)
            }

            is DirectListingResult.Cancelled -> {
                DirectoryListingOutcome(null)
            }

            is DirectListingResult.Fallback -> {
                val listing =
                    if (startSafDavServerIfNeeded(remote, path)) {
                        fetchDirectoryListing(remote, remoteAndPath, request)
                    } else {
                        null
                    }
                DirectoryListingOutcome(
                    listing?.let { parseDirectoryEntries(remote, path, startAtRoot, it) },
                )
            }
        }
    }

    private fun localRemotePathPrefix(remote: RemoteItem): String? =
        try {
            RclonePaths.localRemotePathPrefix(remote, context)
        } catch (e: LocalStorageUnavailableException) {
            FLog.e(TAG, "Managed local storage unavailable for remote '${remote.name}'", e)
            null
        }

    /** Starts the SAF DAV emulation server on first SAFW entry; false aborts the listing. */
    private fun startSafDavServerIfNeeded(
        remote: RemoteItem,
        path: String?,
    ): Boolean =
        if (remote.isRemoteType(RemoteItem.SAFW) && path == "//" + remote.name && safDAVServer == null) {
            startSafDavServer()
        } else {
            true
        }

    private fun directoryListingTarget(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
    ): String {
        var remoteAndPath = remote.name + ":"
        if (startAtRoot) {
            remoteAndPath += "/"
        }
        if (RclonePaths.usesManagedLocalStorage(remote)) {
            remoteAndPath += RclonePaths.localRemotePathPrefix(remote, context) + "/"
        }
        if (!path.isNullOrEmpty() && path.compareTo("//" + remote.name) != 0) {
            remoteAndPath +=
                if (remoteAndPath.endsWith("/")) {
                    path.trimStart('/')
                } else {
                    path
                }
        }
        return remoteAndPath
    }

    private fun startSafDavServer(): Boolean =
        try {
            safDAVServer = SafAccessProvider.getServer(context)
            true
        } catch (e: IOException) {
            // TODO: Provide port checking / alt port functionality
            FLog.e(TAG, "Cannot connect to SAF DAV emulation server")
            false
        }

    private fun fetchDirectoryListing(
        remote: RemoteItem,
        remoteAndPath: String,
        request: ProcessRequest,
    ): JSONArray? {
        val command =
            if (remote.isRemoteType(RemoteItem.LOCAL) || remote.isPathAlias) {
                // ignore .android_secure errors
                // ref: https://github.com/rclone/rclone/issues/3179
                runner.createCommandWithOptions("--ignore-errors", "lsjson", remoteAndPath)
            } else {
                runner.createCommandWithOptions("lsjson", remoteAndPath)
            }
        return try {
            val output = runner.capture(command, runner.getRcloneEnv(), request)
            if (!output.accepted(remote.isRemoteType(RemoteItem.LOCAL, RemoteItem.ALIAS))) {
                ca.pkay.rcloneexplorer.util.SyncLog.error(
                    context,
                    "Rclone listing",
                    "Exit ${output.code}: ${output.diagnostic}",
                )
                null
            } else {
                JSONArray(output.text)
            }
        } catch (e: InterruptedException) {
            FLog.d(TAG, "getDirectoryContent: Aborted refreshing folder")
            null
        } catch (e: IOException) {
            FLog.e(TAG, "getDirectoryContent: Could not get folder content", e)
            null
        } catch (e: JSONException) {
            FLog.e(TAG, "getDirectoryContent: Could not get folder content", e)
            null
        }
    }

    private fun parseDirectoryEntries(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
        results: JSONArray,
    ): List<FileItem>? =
        try {
            val fileItemList = ArrayList<FileItem>(results.length())
            for (i in 0 until results.length()) {
                fileItemList.add(parseDirectoryEntry(remote, path, startAtRoot, results.getJSONObject(i)))
            }
            fileItemList
        } catch (e: JSONException) {
            FLog.e(TAG, "getDirectoryContent: Could not decode JSON", e)
            null
        }

    private fun parseDirectoryEntry(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
        jsonObject: JSONObject,
    ): FileItem {
        var filePath = if (path!!.compareTo("//" + remote.name) == 0) "" else "$path/"
        filePath += jsonObject.getString("Path")
        val fileName = jsonObject.getString("Name")
        val fileSize = jsonObject.getLong("Size")
        val fileModTime = jsonObject.getString("ModTime")
        val fileIsDir = jsonObject.getBoolean("IsDir")
        var mimeType = jsonObject.getString("MimeType")
        if (remote.isCrypt) {
            val extension = fileName.substring(fileName.lastIndexOf(".") + 1)
            val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            if (type != null) {
                mimeType = type
            }
        }
        return FileItem(remote, filePath, fileName, fileSize, fileModTime, mimeType, fileIsDir, startAtRoot)
    }

    fun serve(
        config: ServeConfig,
        remote: RemoteItem,
        servePath: String?,
        baseUrl: String?,
        startAtRoot: Boolean = false,
    ): Process? {
        val localRemotePath =
            if (RclonePaths.usesManagedLocalStorage(remote)) {
                val prefix = localRemotePathPrefix(remote) ?: return null
                prefix + "/"
            } else {
                ""
            }
        val path = resolveRootModePath(remote, localRemotePath, servePath, startAtRoot)
        val commandProtocol =
            when (config.protocol) {
                SERVE_PROTOCOL_HTTP -> "http"
                SERVE_PROTOCOL_FTP -> "ftp"
                SERVE_PROTOCOL_DLNA -> "dlna"
                else -> "webdav"
            }
        val address = if (config.allowRemoteAccess) ":${config.port}" else "127.0.0.1:${config.port}"
        val params =
            ArrayList(
                runner.createCommandWithOptions("serve", commandProtocol, "--addr", address, path).asList(),
            )
        if (!config.user.isNullOrEmpty()) {
            params.add("--user")
            params.add(config.user)
        }
        if (!config.password.isNullOrEmpty()) {
            params.add("--pass")
            params.add(config.password)
        }
        if (!baseUrl.isNullOrEmpty()) {
            params.add("--baseurl")
            params.add(baseUrl)
        }
        if (runner.isLoggingEnabled()) {
            val serveLog = File(context.getExternalFilesDir("logs"), "serve.log")
            params.add("--log-file")
            params.add(serveLog.absolutePath)
        }
        return try {
            runner.stream(params.toTypedArray(), runner.getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "serve: error starting rclone", e)
            // todo: guard callers against null result
            null
        }
    }

    @Deprecated("Only kept for legacy purposes. It was used before md5-checksum was introduced.")
    fun sync(
        remoteItem: RemoteItem,
        localPath: String,
        remotePath: String,
        syncDirection: Int,
    ): Process? = sync(remoteItem, localPath, remotePath, syncDirection, SyncOptions())

    fun sync(
        remoteItem: RemoteItem,
        localPath: String,
        remotePath: String,
        syncDirection: Int,
        options: SyncOptions,
    ): Process? {
        val remoteSection =
            resolveSyncSection(remoteItem) {
                SyncCommandPlanner.remoteSection(remoteItem, remotePath, context)
            }
        return launchSync(
            localPath = localPath,
            remoteSection = remoteSection,
            syncDirection = syncDirection,
            options = options,
        )
    }

    fun sync(
        remoteItem: RemoteItem,
        localPath: String,
        syncTarget: SyncRemoteTarget,
        syncDirection: Int,
        options: SyncOptions,
    ): Process? {
        val remoteSection =
            resolveSyncSection(remoteItem) {
                SyncCommandPlanner.remoteSection(remoteItem, syncTarget, context)
            }
        return launchSync(
            localPath = localPath,
            remoteSection = remoteSection,
            syncDirection = syncDirection,
            options = options,
        )
    }

    private fun resolveSyncSection(
        remoteItem: RemoteItem,
        resolve: () -> String?,
    ): String? =
        try {
            resolve()
        } catch (e: LocalStorageUnavailableException) {
            FLog.e(TAG, "sync: managed local storage unavailable for '${remoteItem.name}'", e)
            null
        }

    private fun launchSync(
        localPath: String,
        remoteSection: String?,
        syncDirection: Int,
        options: SyncOptions,
    ): Process? {
        val command =
            remoteSection?.let { section ->
                // --delete-excluded is unsafe with bisync: its internal --files-from sync pass
                // would see destination files outside that queue as excluded and delete them.
                val syncFlags =
                    SyncCommandPlanner.syncOptions(
                        options,
                        options.deleteExcluded && !SyncCommandPlanner.isBisync(syncDirection),
                    )
                buildSyncCommand(syncDirection, localPath, section, syncFlags)
            } ?: return null
        return try {
            runner.stream(command, runner.getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "sync: error starting rclone", e)
            null
        }
    }

    private fun buildSyncCommand(
        syncDirection: Int,
        localPath: String,
        remoteSection: String,
        options: List<String>,
    ): Array<String>? {
        val direction =
            SyncCommandPlanner.directionTokens(syncDirection, localPath, remoteSection) ?: return null
        direction.addAll(options)
        return runner.createCommandWithOptions(direction)
    }

    fun downloadFile(
        remote: RemoteItem,
        downloadItem: FileItem,
        downloadPath: String?,
    ): Process? {
        var remoteFilePath = remote.name + ":"
        if (RclonePaths.usesManagedLocalStorage(remote)) {
            val prefix = localRemotePathPrefix(remote) ?: return null
            remoteFilePath += prefix + "/"
        }
        remoteFilePath += downloadItem.path
        val localFilePath =
            if (downloadItem.isDir) {
                encodePath(downloadPath + "/" + downloadItem.name)
            } else {
                encodePath(downloadPath!!)
            }
        val command =
            runner.createCommandWithOptions(
                "copy",
                remoteFilePath,
                localFilePath,
                "--transfers",
                "1",
                "--stats=1s",
                "--stats-log-level",
                "NOTICE",
                "--use-json-log",
            )
        return try {
            runner.stream(command, runner.getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "downloadFile: error starting rclone", e)
            null
        }
    }

    fun uploadFile(
        remote: RemoteItem,
        uploadPath: String?,
        uploadFile: String?,
        startAtRoot: Boolean = false,
    ): Process? {
        val localRemotePath =
            if (RclonePaths.usesManagedLocalStorage(remote)) {
                val prefix = localRemotePathPrefix(remote) ?: return null
                prefix + "/"
            } else {
                ""
            }
        val uploadFilePath = uploadFile!!
        val file = File(uploadFilePath)
        val targetPath = resolveRootModePath(remote, localRemotePath, uploadPath, startAtRoot)
        val path =
            if (file.isDirectory) {
                val index = uploadFilePath.lastIndexOf('/')
                val dirName = uploadFilePath.substring(index + 1)
                appendRemoteChild(targetPath, dirName)
            } else {
                targetPath
            }
        val command =
            runner.createCommandWithOptions(
                "copy",
                uploadFilePath,
                path,
                "--transfers",
                "1",
                "--stats=1s",
                "--stats-log-level",
                "NOTICE",
                "--use-json-log",
            )
        return try {
            runner.stream(command, runner.getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "uploadFile: error starting rclone", e)
            null
        }
    }

    // Can't pass \u0000 as cmd arg - encode like rclone with U+2400
    // Ref: Appcenter #22305285
    private fun encodePath(localFilePath: String): String {
        if (localFilePath.indexOf('\u0000') < 0) {
            return localFilePath
        }
        val localPathBuilder = StringBuilder(localFilePath.length)
        for (c in localFilePath.toCharArray()) {
            if (c == '\u0000') localPathBuilder.append('\u2400') else localPathBuilder.append(c)
        }
        return localPathBuilder.toString()
    }

    fun deleteItems(
        remote: RemoteItem,
        deleteItem: FileItem,
        startAtRoot: Boolean = false,
    ): Process? {
        val localRemotePath =
            if (RclonePaths.usesManagedLocalStorage(remote)) {
                val prefix = localRemotePathPrefix(remote) ?: return null
                prefix + "/"
            } else {
                ""
            }
        val filePath = resolveRootModePath(remote, localRemotePath, deleteItem.path, startAtRoot)
        val command =
            if (deleteItem.isDir) {
                runner.createCommandWithOptions("purge", filePath)
            } else {
                runner.createCommandWithOptions("deletefile", filePath)
            }
        return try {
            runner.stream(command, runner.getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "deleteItems: error starting rclone", e)
            null
        }
    }

    fun makeDirectory(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean = false,
    ): Boolean = directoryCreator.makeDirectory(remote, path, startAtRoot)

    suspend fun makeDirectoryCancellable(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean = false,
    ): Boolean = directoryCreator.makeDirectoryCancellable(remote, path, startAtRoot)

    fun moveTo(
        remote: RemoteItem,
        moveItem: FileItem,
        newLocation: String?,
        startAtRoot: Boolean = false,
    ): Process? {
        val localRemotePath =
            if (RclonePaths.usesManagedLocalStorage(remote)) {
                val prefix = localRemotePathPrefix(remote) ?: return null
                prefix + "/"
            } else {
                ""
            }
        val oldFilePath = resolveRootModePath(remote, localRemotePath, moveItem.path, startAtRoot)
        val newFilePath =
            appendRemoteChild(
                resolveRootModePath(remote, localRemotePath, newLocation, startAtRoot),
                moveItem.name,
            )
        val command = runner.createCommandWithOptions("moveto", oldFilePath, newFilePath)
        return try {
            runner.stream(command, runner.getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "moveTo: error starting rclone", e)
            null
        }
    }

    fun moveTo(
        remote: RemoteItem,
        oldFile: String?,
        newFile: String?,
        startAtRoot: Boolean = false,
    ): Boolean {
        val localRemotePath =
            if (RclonePaths.usesManagedLocalStorage(remote)) {
                val prefix = localRemotePathPrefix(remote) ?: return false
                prefix + "/"
            } else {
                ""
            }
        val oldFilePath = resolveRootModePath(remote, localRemotePath, oldFile, startAtRoot)
        val newFilePath = resolveRootModePath(remote, localRemotePath, newFile, startAtRoot)
        val command = runner.createCommandWithOptions("moveto", oldFilePath, newFilePath)
        return try {
            val output = runner.capture(command, runner.getRcloneEnv())
            val accepted = output.accepted()
            if (!accepted) runner.logDiagnostic(output)
            accepted
        } catch (e: IOException) {
            FLog.e(TAG, "moveTo: error running rclone", e)
            false
        } catch (e: InterruptedException) {
            FLog.e(TAG, "moveTo: error running rclone", e)
            false
        }
    }

    @Throws(IOException::class)
    fun downloadToPipe(rclonePath: String): InputStream {
        val command = runner.createCommandWithOptions("cat", rclonePath)
        val process = runner.stream(command, runner.getRcloneEnv())
        return ProcessPipeInputStream(process, process.inputStream) { runner.logErrorOutput(it) }
    }

    @Throws(IOException::class)
    fun uploadFromPipe(rclonePath: String): OutputStream {
        val command = runner.createCommandWithOptions("rcat", rclonePath, "--streaming-upload-cutoff", "500K")
        val process = runner.stream(command, runner.getRcloneEnv())
        return ProcessPipeOutputStream(process, process.outputStream) { runner.logErrorOutput(it) }
    }

    private class ProcessPipeInputStream(
        override val process: Process,
        stream: InputStream,
        private val onExit: (Process) -> Unit,
    ) : FilterInputStream(stream),
        ProcessBackedStream {
        override fun onProcessExit() {
            onExit(process)
        }
    }

    private class ProcessPipeOutputStream(
        override val process: Process,
        stream: OutputStream,
        private val onExit: (Process) -> Unit,
    ) : FilterOutputStream(stream),
        ProcessBackedStream {
        override fun onProcessExit() {
            onExit(process)
        }
    }

    fun emptyTrashCan(remote: String?): Boolean {
        val command = runner.createCommandWithOptions("cleanup", "$remote:")
        return try {
            runner.capture(command, runner.getRcloneEnv()).accepted()
        } catch (e: IOException) {
            FLog.e(TAG, "emptyTrashCan: error running rclone", e)
            false
        } catch (e: InterruptedException) {
            FLog.e(TAG, "emptyTrashCan: error running rclone", e)
            false
        }
    }

    fun link(
        remote: RemoteItem,
        filePath: String,
        startAtRoot: Boolean = false,
    ): String? {
        val localRemotePath =
            if (RclonePaths.usesManagedLocalStorage(remote)) {
                val prefix = localRemotePathPrefix(remote) ?: return null
                prefix + "/"
            } else {
                ""
            }
        val linkPath = resolveRootModePath(remote, localRemotePath, filePath, startAtRoot)
        val command = runner.createCommandWithOptions("link", linkPath)
        return try {
            val output = runner.capture(command, runner.getRcloneEnv())
            if (!output.accepted()) {
                runner.logDiagnostic(output)
                null
            } else {
                output.text.lineSequence().firstOrNull()
            }
        } catch (e: IOException) {
            FLog.e(TAG, "link: error running rclone", e)
            null
        } catch (e: InterruptedException) {
            FLog.e(TAG, "link: error running rclone", e)
            null
        }
    }

    fun calculateMD5(
        remote: RemoteItem,
        fileItem: FileItem,
    ): String = calculateHash("md5sum", remote, fileItem)

    fun calculateSHA1(
        remote: RemoteItem,
        fileItem: FileItem,
    ): String = calculateHash("sha1sum", remote, fileItem)

    private fun calculateHash(
        commandName: String,
        remote: RemoteItem,
        fileItem: FileItem,
    ): String {
        val localRemotePath =
            if (RclonePaths.usesManagedLocalStorage(remote)) {
                val prefix =
                    localRemotePathPrefix(remote) ?: return context.getString(R.string.hash_error)
                prefix + "/"
            } else {
                ""
            }
        val remoteAndPath =
            resolveRootModePath(remote, localRemotePath, fileItem.path, fileItem.rootMode)
        val command = runner.createCommandWithOptions(commandName, remoteAndPath)
        return try {
            val output = runner.capture(command, runner.getRcloneEnv())
            val line = if (output.accepted()) output.text.lineSequence().firstOrNull() else null
            if (line == null) {
                context.getString(R.string.hash_error)
            } else {
                val split = line.split("\\s+".toRegex())
                if (split[0].trim().isEmpty()) {
                    context.getString(R.string.hash_unsupported)
                } else {
                    split[0]
                }
            }
        } catch (e: IOException) {
            FLog.e(TAG, "calculateHash: error running rclone", e)
            context.getString(R.string.hash_error)
        } catch (e: InterruptedException) {
            FLog.v(TAG, "calculateHash: calculation stopped")
            context.getString(R.string.hash_error)
        }
    }

    companion object {
        const val SYNC_DIRECTION_LOCAL_TO_REMOTE = 1
        const val SYNC_DIRECTION_REMOTE_TO_LOCAL = 2
        const val SERVE_PROTOCOL_HTTP = 1
        const val SERVE_PROTOCOL_WEBDAV = 2
        const val SERVE_PROTOCOL_FTP = 3
        const val SERVE_PROTOCOL_DLNA = 4
        private const val TAG = "RcloneFileSystem"

        @Volatile
        private var safDAVServer: SafDAVServer? = null
    }
}

/** Configuration for starting an rclone serve process. */
internal data class ServeConfig(
    val protocol: Int,
    val port: Int,
    val allowRemoteAccess: Boolean,
    val user: String?,
    val password: String?,
)
