package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.os.Build
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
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
import java.util.Locale

/** Optional flags for a sync/copy invocation. */
internal data class SyncOptions(
    val useMD5Sum: Boolean = false,
    val filters: List<FilterEntry> = emptyList(),
    val deleteExcluded: Boolean = false,
)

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
                listLocalPathAliasDirectly(remote, path, startAtRoot, request)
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

    /**
     * Lists a plain local path alias without spawning rclone when every entry can be represented
     * with the same metadata as rclone's local backend. Any unusual alias target, path shape,
     * entry type, extension or unreadable entry falls back to rclone.
     */
    @Suppress("ReturnCount")
    private fun listLocalPathAliasDirectly(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
        request: ProcessRequest,
    ): DirectListingResult {
        if (!remote.isPathAlias || remote.isCrypt || remote.isCache) return DirectListingResult.Fallback
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return DirectListingResult.Fallback
        val listingPath = path ?: return DirectListingResult.Fallback
        val aliasRoot = resolveLocalPathAliasTarget(remote.name) ?: return DirectListingResult.Fallback
        val relativePath =
            directListingRelativePath(remote.name, listingPath, startAtRoot)
                ?: return DirectListingResult.Fallback
        val directory = if (relativePath.isEmpty()) aliasRoot else File(aliasRoot, relativePath)
        request.checkActive()
        if (!DirectLocalListing.isPlainDirectory(directory)) return DirectListingResult.Fallback
        val children =
            listDirectChildren(directory, remote.name) ?: return DirectListingResult.Fallback
        val entries = ArrayList<FileItem>(children.size)
        val filePathPrefix = if (listingPath == "//${remote.name}") "" else "$listingPath/"
        for (child in children) {
            request.checkActive()
            val entry = DirectLocalListing.readEntry(child) ?: return DirectListingResult.Fallback
            entries.add(
                FileItem(
                    remote,
                    filePathPrefix + entry.name,
                    entry.name,
                    entry.size,
                    entry.modTime,
                    entry.mimeType,
                    entry.isDirectory,
                    startAtRoot,
                ),
            )
        }
        entries.sortBy { it.name }
        return DirectListingResult.Listed(entries)
    }

    private fun listDirectChildren(
        directory: File,
        remoteName: String,
    ): Array<File>? =
        try {
            directory.listFiles()
        } catch (e: SecurityException) {
            FLog.d(TAG, "Direct local listing unavailable for '$remoteName'", e)
            null
        }

    private fun resolveLocalPathAliasTarget(remoteName: String): File? =
        readAliasConfigText()
            ?.let { parseSimpleAliasRemote(it, remoteName) }
            ?.let { validateAliasRemotePath(it) }

    private fun readAliasConfigText(): String? {
        val configFile = File(runner.configFile)
        return try {
            if (!configFile.isFile || configFile.length() !in 1..MAX_DIRECT_ALIAS_CONFIG_BYTES) {
                null
            } else {
                configFile.readText()
            }
        } catch (e: IOException) {
            FLog.d(TAG, "Direct local listing: unable to read rclone config", e)
            null
        } catch (e: SecurityException) {
            FLog.d(TAG, "Direct local listing: unable to access rclone config", e)
            null
        }
    }

    private fun parseSimpleAliasRemote(
        configText: String,
        remoteName: String,
    ): String? {
        val state = AliasParseState()
        configText.lineSequence().forEach { rawLine ->
            parseAliasConfigLine(rawLine.trim(), remoteName, state)
        }
        return if (!state.malformed && state.foundSection && state.type == "alias") state.remote else null
    }

    private fun parseAliasConfigLine(
        line: String,
        remoteName: String,
        state: AliasParseState,
    ) {
        when {
            line.isEmpty() || line.startsWith("#") || line.startsWith(";") -> Unit
            isSectionHeader(line) -> applySectionHeader(line, remoteName, state)
            state.inTarget -> applyTargetLine(line, state)
        }
    }

    private fun isSectionHeader(line: String): Boolean = line.startsWith("[") && line.endsWith("]")

    private fun applySectionHeader(
        line: String,
        remoteName: String,
        state: AliasParseState,
    ) {
        val section = line.substring(1, line.length - 1)
        if (section != remoteName) {
            state.inTarget = false
        } else {
            if (state.foundSection) state.malformed = true
            state.foundSection = true
            state.inTarget = true
        }
    }

    private fun applyTargetLine(
        line: String,
        state: AliasParseState,
    ) {
        val separator = line.indexOf('=')
        if (separator <= 0) {
            state.malformed = true
            return
        }
        val key = line.substring(0, separator).trim()
        val value = line.substring(separator + 1).trim()
        when (key) {
            "type" -> {
                if (state.type == null) {
                    state.type = value
                } else {
                    state.malformed = true
                }
            }

            "remote" -> {
                if (state.remote == null) {
                    state.remote = value
                } else {
                    state.malformed = true
                }
            }
        }
    }

    private fun validateAliasRemotePath(remotePath: String): File? {
        if (!isSimpleAbsolutePath(remotePath) || remotePath.contains('\u0000')) return null
        val normalizedPath = if (remotePath.length > 1) remotePath.trimEnd('/') else remotePath
        return if (normalizedPath.isEmpty()) null else File(normalizedPath)
    }

    private fun isSimpleAbsolutePath(remotePath: String): Boolean =
        remotePath.startsWith("/") && !remotePath.startsWith("//") && !remotePath.contains(':')

    private fun directListingRelativePath(
        remoteName: String,
        path: String,
        startAtRoot: Boolean,
    ): String? {
        val relative =
            when {
                path.isEmpty() || path == "//$remoteName" -> ""
                startAtRoot -> path.trimStart('/')
                else -> path
            }
        return when {
            relative.isEmpty() -> ""
            isSafeRelativePath(relative) -> relative
            else -> null
        }
    }

    private fun isSafeRelativePath(relative: String): Boolean =
        !relative.startsWith("/") &&
            !relative.endsWith("/") &&
            relative.split('/').all(::isSafeRelativeSegment)

    private fun isSafeRelativeSegment(segment: String): Boolean =
        when {
            segment.isEmpty() -> false
            segment == "." || segment == ".." -> false
            segment.contains('\u0000') -> false
            else -> true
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
        val remoteSection = resolveSyncSection(remoteItem) { syncRemoteSection(remoteItem, remotePath) }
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
        val remoteSection = resolveSyncSection(remoteItem) { syncRemoteSection(remoteItem, syncTarget) }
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
        syncTarget: SyncRemoteTarget,
    ): String? {
        if (!syncTarget.isValid() || syncTarget.remoteName != remoteItem.name) {
            FLog.e(TAG, "sync: rejected invalid structured sync target '$syncTarget'")
            return null
        }
        val localSection = localRemoteSectionPath(remoteItem, context)
        val homeRoot = remoteItem.name + ":" + localSection
        val root =
            if (syncTarget.rootMode) {
                if (homeRoot.endsWith("/")) homeRoot else "$homeRoot/"
            } else {
                homeRoot
            }
        return root + syncTarget.relativeSegments.joinToString("/")
    }

    private fun syncRemoteSection(
        remoteItem: RemoteItem,
        remotePath: String,
    ): String? {
        val remoteName = remoteItem.name
        val remoteRoot = remoteName + ":" + localRemoteSectionPath(remoteItem, context)
        val rejection = syncPathRejectionReason(remoteItem, remotePath)
        if (rejection != null) {
            FLog.e(TAG, rejection)
            return null
        }
        // The folder picker preserves its legacy `/remote` root result while the
        // explorer uses canonical `//remote` paths. Treat trailing slashes as
        // equivalent so `/remote/` also resolves to the remote root.
        val normalizedPath = remotePath.trimEnd('/')
        return when {
            remotePath.startsWith("//") -> canonicalRemoteSection(remoteName, remoteRoot, remotePath)
            normalizedPath == "/$remoteName" -> remoteRoot
            remotePath == "/" -> if (remoteRoot.endsWith("/")) remoteRoot else "$remoteRoot/"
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
                -> mutableListOf("bisync", remoteSection, localPath, "--max-lock=2m")

                else -> return null
            }
        if (syncDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL) {
            direction.add("--resync")
        } else if (syncDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL) {
            // Recover after an interrupted incremental run once the lock expires.
            // Keep default conflict handling (preserve both versions); do not
            // add --resilient or --conflict-resolve.
            direction.add("--recover")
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
        private const val MAX_DIRECT_ALIAS_CONFIG_BYTES = 1024L * 1024L

        @Volatile
        private var safDAVServer: SafDAVServer? = null
    }
}

private sealed interface DirectListingResult {
    class Listed(
        val items: List<FileItem>,
    ) : DirectListingResult

    data object Fallback : DirectListingResult

    data object Cancelled : DirectListingResult
}

private class AliasParseState {
    var foundSection = false
    var inTarget = false
    var malformed = false
    var type: String? = null
    var remote: String? = null
}

private data class DirectListingEntry(
    val name: String,
    val size: Long,
    val modTime: String,
    val mimeType: String,
    val isDirectory: Boolean,
)

/** API 26+ filesystem attribute access kept out of [RcloneFileSystem]'s older-API verification. */
@RequiresApi(Build.VERSION_CODES.O)
private object DirectLocalListing {
    fun isPlainDirectory(directory: File): Boolean {
        val attributes = readAttributes(directory) ?: return false
        return !attributes.isSymbolicLink && attributes.isDirectory
    }

    fun readEntry(child: File): DirectListingEntry? =
        readAttributes(child)
            ?.takeIf(::isListable)
            ?.let { attributes ->
                entryMimeType(attributes, child.name)?.let { mimeType ->
                    DirectListingEntry(
                        name = child.name,
                        size = attributes.size(),
                        modTime = attributes.lastModifiedTime().toInstant().toString(),
                        mimeType = mimeType,
                        isDirectory = attributes.isDirectory,
                    )
                }
            }

    fun mimeType(name: String): String? {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return OCTET_STREAM_MIME_TYPE
        val extension = name.substring(dot + 1).lowercase(Locale.US)
        return directLocalMimeTypes[extension]
    }

    private fun isListable(attributes: java.nio.file.attribute.BasicFileAttributes): Boolean =
        !attributes.isSymbolicLink && (attributes.isDirectory || attributes.isRegularFile)

    private fun entryMimeType(
        attributes: java.nio.file.attribute.BasicFileAttributes,
        name: String,
    ): String? = if (attributes.isDirectory) DIRECTORY_MIME_TYPE else mimeType(name)

    private fun readAttributes(file: File): java.nio.file.attribute.BasicFileAttributes? =
        try {
            java.nio.file.Files.readAttributes(
                file.toPath(),
                java.nio.file.attribute.BasicFileAttributes::class.java,
                java.nio.file.LinkOption.NOFOLLOW_LINKS,
            )
        } catch (e: IOException) {
            FLog.d(FILE_SYSTEM_TAG, "Direct local listing skipped: unable to read attributes", e)
            null
        } catch (e: SecurityException) {
            FLog.d(FILE_SYSTEM_TAG, "Direct local listing skipped: unable to access attributes", e)
            null
        } catch (e: UnsupportedOperationException) {
            FLog.d(FILE_SYSTEM_TAG, "Direct local listing skipped: attributes unsupported", e)
            null
        }
}

// Matches the extension metadata rclone's local backend reports, including the charset suffix
// and octet-stream results. Unknown extensions fall back to rclone so metadata cannot drift.
private val directLocalMimeTypes: Map<String, String> =
    mapOf(
        "3gp" to "application/octet-stream",
        "7z" to "application/octet-stream",
        "aac" to "application/octet-stream",
        "avi" to "video/x-msvideo",
        "avif" to "image/avif",
        "bmp" to "image/bmp",
        "bz2" to "application/octet-stream",
        "css" to "text/css; charset=utf-8",
        "csv" to "text/csv; charset=utf-8",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "epub" to "application/epub+zip",
        "flac" to "audio/flac",
        "gif" to "image/gif",
        "gz" to "application/octet-stream",
        "heic" to "application/octet-stream",
        "heif" to "application/octet-stream",
        "htm" to "text/html; charset=utf-8",
        "html" to "text/html; charset=utf-8",
        "ico" to "application/octet-stream",
        "jpeg" to "image/jpeg",
        "jpg" to "image/jpeg",
        "js" to "text/javascript; charset=utf-8",
        "json" to "application/json",
        "m4a" to "audio/mpeg",
        "m4v" to "application/octet-stream",
        "md" to "text/markdown; charset=utf-8",
        "mid" to "application/octet-stream",
        "midi" to "application/octet-stream",
        "mjs" to "text/javascript; charset=utf-8",
        "mkv" to "video/x-matroska",
        "mov" to "video/quicktime",
        "mp3" to "audio/mpeg",
        "mp4" to "video/mp4",
        "mpeg" to "video/mpeg",
        "mpg" to "video/mpeg",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "odt" to "application/vnd.oasis.opendocument.text",
        "oga" to "audio/ogg",
        "ogg" to "audio/ogg",
        "opus" to "audio/ogg",
        "pdf" to "application/pdf",
        "png" to "image/png",
        "ppt" to "application/octet-stream",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "rar" to "application/octet-stream",
        "rtf" to "application/rtf",
        "svg" to "image/svg+xml",
        "tar" to "application/octet-stream",
        "tif" to "image/tiff",
        "tiff" to "image/tiff",
        "ts" to "video/MP2T",
        "txt" to "text/plain; charset=utf-8",
        "wasm" to "application/wasm",
        "wav" to "audio/x-wav",
        "webm" to "video/webm",
        "webp" to "image/webp",
        "wma" to "application/octet-stream",
        "wmv" to "application/octet-stream",
        "xhtml" to "application/octet-stream",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "xml" to "text/xml; charset=utf-8",
        "xz" to "application/octet-stream",
        "yaml" to "application/octet-stream",
        "yml" to "application/octet-stream",
        "zip" to "application/zip",
    )

private const val DIRECTORY_MIME_TYPE = "inode/directory"
private const val OCTET_STREAM_MIME_TYPE = "application/octet-stream"
private const val FILE_SYSTEM_TAG = "RcloneFileSystem"

/**
 * Resolves an explorer/picker path into an rclone remote operand using the
 * explicitly recorded root mode. The canonical `//remote` sentinel and leading
 * slashes are path markers only; they must never override the selected root
 * mode (in particular SFTP home mode must stay home-relative).
 */
internal fun resolveRootModePath(
    remote: RemoteItem,
    localRemotePath: String,
    path: String?,
    startAtRoot: Boolean,
): String {
    val raw = path.orEmpty()
    val homeRoot = remote.name + ":" + localRemotePath
    val absoluteRoot = if (homeRoot.endsWith("/")) homeRoot else "$homeRoot/"
    val root = if (startAtRoot) absoluteRoot else homeRoot
    return when {
        raw.isEmpty() || raw == "/" || raw == "//${remote.name}" -> {
            root
        }

        raw.startsWith("//${remote.name}/") -> {
            val relative = raw.removePrefix("//${remote.name}/")
            appendRemoteChild(root, relative)
        }

        raw.startsWith("/") -> {
            appendRemoteChild(root, raw.trimStart('/'))
        }

        else -> {
            appendRemoteChild(root, raw)
        }
    }
}

private fun appendRemoteChild(
    base: String,
    child: String,
): String =
    when {
        child.isEmpty() -> base
        base.endsWith("/") || base.endsWith(":") -> base + child
        else -> "$base/$child"
    }

private fun hasTraversalSegment(path: String): Boolean = path.split('/').any { it == "." || it == ".." }

private fun syncPathRejectionReason(
    remoteItem: RemoteItem,
    remotePath: String,
): String? =
    when {
        hasTraversalSegment(remotePath) -> {
            "sync: rejected remote path with traversal segment '$remotePath'"
        }

        remoteItem.isRemoteType(RemoteItem.SFTP) &&
            SyncRemoteTarget.legacySftpPathRequiresReselection(remotePath) -> {
            "sync: legacy SFTP remote path '$remotePath' is ambiguous without a root mode"
        }

        else -> {
            null
        }
    }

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
        RclonePaths.usesManagedLocalStorage(remoteItem) -> RclonePaths.localRemotePathPrefix(remoteItem, context) + "/"
        else -> ""
    }

/** Configuration for starting an rclone serve process. */
internal data class ServeConfig(
    val protocol: Int,
    val port: Int,
    val allowRemoteAccess: Boolean,
    val user: String?,
    val password: String?,
)
