package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.webkit.MimeTypeMap
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.process.ProcessRequest
import ca.pkay.rcloneexplorer.saf.ProcessBackedStream
import ca.pkay.rcloneexplorer.util.FLog
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.SafDAVServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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

/** Optional flags for a sync/copy invocation. */
internal data class SyncOptions(
    val useMD5Sum: Boolean = false,
    val filters: List<FilterEntry> = emptyList(),
    val deleteExcluded: Boolean = false,
)

/** Rclone filesystem commands, streaming transfers and directory listings. */
@Suppress("LargeClass")
internal class RcloneFileSystem(
    private val context: Context,
    private val runner: RcloneProcessRunner,
) {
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
    ): List<FileItem>? {
        val remoteAndPath = directoryListingTarget(remote, path, startAtRoot)
        val listing =
            if (startSafDavServerIfNeeded(remote, path)) {
                fetchDirectoryListing(remote, remoteAndPath, request)
            } else {
                null
            }
        return listing?.let { parseDirectoryEntries(remote, path, startAtRoot, it) }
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
        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isCrypt && !remote.isAlias && !remote.isCache)) {
            remoteAndPath += RclonePaths.localRemotePathPrefix(remote, context) + "/"
        }
        if (path!!.compareTo("//" + remote.name) != 0) {
            remoteAndPath += path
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
            val fileItemList = ArrayList<FileItem>()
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
    ): Process? {
        val remoteName = remote.name
        val localRemotePath =
            if (remote.isRemoteType(RemoteItem.LOCAL)) {
                RclonePaths.localRemotePathPrefix(remote, context) + "/"
            } else {
                ""
            }
        val path =
            if (servePath!!.compareTo("//" + remoteName) == 0) {
                remoteName + ":" + localRemotePath
            } else {
                remoteName + ":" + localRemotePath + servePath
            }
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
        val remoteSection = syncRemoteSection(remoteItem, remotePath)
        val command =
            remoteSection?.let { section ->
                // --delete-excluded is unsafe with bisync: its internal --files-from sync pass
                // would see destination files outside that queue as excluded and delete them.
                val isBisync =
                    syncDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL ||
                        syncDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL
                val syncFlags = syncOptions(options, options.deleteExcluded && !isBisync)
                buildSyncCommand(syncDirection, localPath, section, syncFlags)
            } ?: return null
        return try {
            runner.stream(command, runner.getRcloneEnv())
        } catch (e: IOException) {
            FLog.e(TAG, "sync: error starting rclone", e)
            null
        }
    }

    private fun syncRemoteSection(
        remoteItem: RemoteItem,
        remotePath: String,
    ): String? {
        val remoteName = remoteItem.name
        val remoteRoot = remoteName + ":" + localRemoteSectionPath(remoteItem, context)
        if (hasTraversalSegment(remotePath)) {
            FLog.e(TAG, "sync: rejected remote path with traversal segment '$remotePath'")
            return null
        }
        // The folder picker preserves its legacy `/remote` root result while the
        // explorer uses canonical `//remote` paths. Treat trailing slashes as
        // equivalent so `/remote/` also resolves to the remote root.
        val normalizedPath = remotePath.trimEnd('/')
        return when {
            remotePath.startsWith("//") -> canonicalRemoteSection(remoteName, remoteRoot, remotePath)
            normalizedPath == "/$remoteName" -> remoteRoot
            else -> remoteRoot + normalizedPath
        }
    }

    private fun syncOptions(
        options: SyncOptions,
        deleteExcluded: Boolean,
    ): List<String> {
        val flags =
            mutableListOf("--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log")
        if (options.useMD5Sum) {
            flags.add("--checksum")
        }
        if (deleteExcluded) {
            flags.add("--delete-excluded")
        }
        for (filter in options.filters) {
            flags.add("--filter")
            flags.add((if (filter.filterType == FilterEntry.FILTER_INCLUDE) "+ " else "- ") + filter.filter)
        }
        return flags
    }

    private fun buildSyncCommand(
        syncDirection: Int,
        localPath: String,
        remoteSection: String,
        options: List<String>,
    ): Array<String>? {
        val direction =
            when (syncDirection) {
                SyncDirectionObject.SYNC_LOCAL_TO_REMOTE -> mutableListOf("sync", localPath, remoteSection)

                SyncDirectionObject.SYNC_REMOTE_TO_LOCAL -> mutableListOf("sync", remoteSection, localPath)

                SyncDirectionObject.COPY_LOCAL_TO_REMOTE -> mutableListOf("copy", localPath, remoteSection)

                SyncDirectionObject.COPY_REMOTE_TO_LOCAL -> mutableListOf("copy", remoteSection, localPath)

                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                -> mutableListOf("bisync", remoteSection, localPath)

                else -> return null
            }
        if (syncDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL) {
            direction.add("--resync")
        }
        direction.addAll(options)
        return runner.createCommandWithOptions(direction)
    }

    fun downloadFile(
        remote: RemoteItem,
        downloadItem: FileItem,
        downloadPath: String?,
    ): Process? {
        var remoteFilePath = remote.name + ":"
        if (remote.isRemoteType(RemoteItem.LOCAL) && !remote.isAlias && !remote.isCrypt && !remote.isCache) {
            remoteFilePath += RclonePaths.localRemotePathPrefix(remote, context) + "/"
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
    ): Process? {
        val remoteName = remote.name
        val localRemotePath =
            if (
                remote.isRemoteType(RemoteItem.LOCAL) && !remote.isAlias && !remote.isCrypt && !remote.isCache
            ) {
                RclonePaths.localRemotePathPrefix(remote, context) + "/"
            } else {
                ""
            }
        val uploadFilePath = uploadFile!!
        val file = File(uploadFilePath)
        val path =
            if (file.isDirectory) {
                val index = uploadFilePath.lastIndexOf('/')
                val dirName = uploadFilePath.substring(index + 1)
                if (uploadPath!!.compareTo("//" + remoteName) == 0) {
                    remoteName + ":" + localRemotePath + dirName
                } else {
                    remoteName + ":" + localRemotePath + uploadPath + "/" + dirName
                }
            } else {
                if (uploadPath!!.compareTo("//" + remoteName) == 0) {
                    remoteName + ":" + localRemotePath
                } else {
                    remoteName + ":" + localRemotePath + uploadPath
                }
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
    ): Process? {
        val localRemotePath =
            if (
                remote.isRemoteType(RemoteItem.LOCAL) && !remote.isAlias && !remote.isCrypt && !remote.isCache
            ) {
                RclonePaths.localRemotePathPrefix(remote, context) + "/"
            } else {
                ""
            }
        val filePath = remote.name + ":" + localRemotePath + deleteItem.path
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
    ): Boolean {
        val localRemotePath =
            if (
                remote.isRemoteType(RemoteItem.LOCAL) && !remote.isAlias && !remote.isCrypt && !remote.isCache
            ) {
                RclonePaths.localRemotePathPrefix(remote, context) + "/"
            } else {
                ""
            }
        val newDir = remote.name + ":" + localRemotePath + path
        val command = runner.createCommandWithOptions("mkdir", newDir)
        return try {
            val output = runner.capture(command, runner.getRcloneEnv())
            if (!output.accepted()) {
                runner.logDiagnostic(output)
                return false
            }
            true
        } catch (e: IOException) {
            FLog.e(TAG, "makeDirectory: error running rclone", e)
            false
        } catch (e: InterruptedException) {
            FLog.e(TAG, "makeDirectory: error running rclone", e)
            false
        }
    }

    suspend fun makeDirectoryCancellable(
        remote: RemoteItem,
        path: String?,
    ): Boolean {
        val localRemotePath =
            if (
                remote.isRemoteType(RemoteItem.LOCAL) && !remote.isAlias && !remote.isCrypt && !remote.isCache
            ) {
                RclonePaths.localRemotePathPrefix(remote, context) + "/"
            } else {
                ""
            }
        val newDir = remote.name + ":" + localRemotePath + path
        val command = runner.createCommandWithOptions("mkdir", newDir)
        return try {
            val output =
                withContext(Dispatchers.IO) {
                    runner.captureCancellable(command, runner.getRcloneEnv())
                }
            currentCoroutineContext().ensureActive()
            if (!output.accepted()) {
                runner.logDiagnostic(output)
                false
            } else {
                true
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            FLog.e(TAG, "makeDirectoryCancellable: error running rclone", e)
            false
        } catch (e: InterruptedException) {
            currentCoroutineContext().ensureActive()
            FLog.e(TAG, "makeDirectoryCancellable: error running rclone", e)
            false
        }
    }

    fun moveTo(
        remote: RemoteItem,
        moveItem: FileItem,
        newLocation: String?,
    ): Process? {
        val remoteName = remote.name
        val localRemotePath =
            if (
                remote.isRemoteType(RemoteItem.LOCAL) && !remote.isAlias && !remote.isCrypt && !remote.isCache
            ) {
                RclonePaths.localRemotePathPrefix(remote, context) + "/"
            } else {
                ""
            }
        val oldFilePath = remoteName + ":" + localRemotePath + moveItem.path
        val newFilePath =
            if (newLocation!!.compareTo("//" + remoteName) == 0) {
                remoteName + ":" + localRemotePath + moveItem.name
            } else {
                remoteName + ":" + localRemotePath + newLocation + "/" + moveItem.name
            }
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
    ): Boolean {
        val remoteName = remote.name
        val localRemotePath =
            if (
                remote.isRemoteType(RemoteItem.LOCAL) && !remote.isAlias && !remote.isCrypt && !remote.isCache
            ) {
                RclonePaths.localRemotePathPrefix(remote, context) + "/"
            } else {
                ""
            }
        val oldFilePath = remoteName + ":" + localRemotePath + oldFile
        val newFilePath = remoteName + ":" + localRemotePath + newFile
        val command = runner.createCommandWithOptions("moveto", oldFilePath, newFilePath)
        return try {
            val output = runner.capture(command, runner.getRcloneEnv())
            if (!output.accepted()) {
                runner.logDiagnostic(output)
                return false
            }
            true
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
    ): String? {
        var linkPath = remote.name + ":"
        linkPath +=
            if (remote.isRemoteType(RemoteItem.LOCAL)) {
                RclonePaths.localRemotePathPrefix(remote, context) + "/"
            } else {
                ""
            }
        if (filePath != "//" + remote.name) {
            linkPath += filePath
        }
        val command = runner.createCommandWithOptions("link", linkPath)
        return try {
            val output = runner.capture(command, runner.getRcloneEnv())
            if (!output.accepted()) {
                runner.logDiagnostic(output)
                return null
            }
            output.text.lineSequence().firstOrNull()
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
            if (
                remote.isRemoteType(RemoteItem.LOCAL) && !remote.isAlias && !remote.isCrypt && !remote.isCache
            ) {
                RclonePaths.localRemotePathPrefix(remote, context) + "/"
            } else {
                ""
            }
        val remoteAndPath = remote.name + ":" + localRemotePath + fileItem.name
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

private const val FILE_SYSTEM_TAG = "RcloneFileSystem"

private fun hasTraversalSegment(path: String): Boolean = path.split('/').any { it == "." || it == ".." }

private fun canonicalRemoteSection(
    remoteName: String,
    remoteRoot: String,
    remotePath: String,
): String? {
    val canonical = remotePath.trimEnd('/')
    val prefix = "//$remoteName/"
    val relative =
        when {
            canonical == "//$remoteName" -> {
                ""
            }

            canonical.startsWith(prefix) -> {
                canonical
                    .removePrefix(prefix)
                    .split('/')
                    .filter { it.isNotEmpty() }
                    .joinToString("/")
            }

            else -> {
                FLog.e(FILE_SYSTEM_TAG, "sync: invalid remote path '$remotePath' for remote '$remoteName'")
                return null
            }
        }
    return if (relative.isEmpty()) remoteRoot else "$remoteRoot/$relative"
}

private fun localRemoteSectionPath(
    remoteItem: RemoteItem,
    context: Context,
): String =
    when {
        remoteItem.isRemoteType(RemoteItem.LOCAL) && remoteItem.isPathAlias -> "/"
        usesManagedLocalPrefix(remoteItem) -> RclonePaths.localRemotePathPrefix(remoteItem, context) + "/"
        else -> ""
    }

private fun usesManagedLocalPrefix(remoteItem: RemoteItem): Boolean =
    remoteItem.isRemoteType(RemoteItem.LOCAL) &&
        !remoteItem.isCrypt &&
        !remoteItem.isAlias &&
        !remoteItem.isCache &&
        !remoteItem.isPathAlias

/** Configuration for starting an rclone serve process. */
internal data class ServeConfig(
    val protocol: Int,
    val port: Int,
    val allowRemoteAccess: Boolean,
    val user: String?,
    val password: String?,
)
