package ca.pkay.rcloneexplorer

import android.content.Context
import android.net.Uri
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.process.ProcessRequest
import ca.pkay.rcloneexplorer.rclone.AboutResult
import ca.pkay.rcloneexplorer.rclone.Provider
import ca.pkay.rcloneexplorer.rclone.ProviderLoadResult
import ca.pkay.rcloneexplorer.rclone.RcloneConfiguration
import ca.pkay.rcloneexplorer.rclone.RcloneFileSystem
import ca.pkay.rcloneexplorer.rclone.RclonePaths
import ca.pkay.rcloneexplorer.rclone.RcloneProcessRunner
import ca.pkay.rcloneexplorer.rclone.RcloneRemote
import ca.pkay.rcloneexplorer.rclone.RemoteCatalogResult
import ca.pkay.rcloneexplorer.rclone.RemoteLookupResult
import ca.pkay.rcloneexplorer.rclone.ServeConfig
import ca.pkay.rcloneexplorer.rclone.SyncOptions
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.json.JSONException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.ArrayList
import java.util.HashMap

/**
 * Compatibility facade over focused rclone collaborators.
 *
 * New code should depend on the collaborator interfaces/classes through [AppContainer]
 * rather than constructing this facade ad hoc.
 */
class Rclone private constructor(
    private val context: Context,
    private val components: Components,
) {
    internal class Components(
        val runner: RcloneProcessRunner,
        val configuration: RcloneConfiguration,
        val remote: RcloneRemote,
        val fileSystem: RcloneFileSystem,
    ) {
        companion object {
            fun create(
                context: Context,
                executor: ProcessExecutor,
                ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
            ): Components {
                val runner = RcloneProcessRunner(context, executor)
                return Components(
                    runner = runner,
                    configuration = RcloneConfiguration(context, runner, ioDispatcher = ioDispatcher),
                    remote = RcloneRemote(context, runner, ioDispatcher = ioDispatcher),
                    fileSystem = RcloneFileSystem(context, runner),
                )
            }
        }
    }

    constructor(context: Context) : this(
        context,
        ProcessExecutor(spoolDirectory = context.cacheDir),
    )

    internal constructor(
        context: Context,
        executor: ProcessExecutor,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(context, Components.create(context, executor, ioDispatcher))

    internal val processRunner: RcloneProcessRunner get() = components.runner
    internal val configuration: RcloneConfiguration get() = components.configuration
    internal val remoteCatalog: RcloneRemote get() = components.remote
    internal val fileSystem: RcloneFileSystem get() = components.fileSystem

    fun getRcloneEnv(vararg overwriteOptions: String): Array<String> = processRunner.getRcloneEnv(*overwriteOptions)

    fun logErrorOutput(process: Process?) = processRunner.logErrorOutput(process)

    fun getDirectoryContent(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
    ): List<FileItem>? = fileSystem.getDirectoryContent(remote, path, startAtRoot)

    internal fun listDirectory(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
        request: ProcessRequest,
    ): List<FileItem>? = fileSystem.listDirectory(remote, path, startAtRoot, request)

    internal fun listDirectoryOutcome(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
        request: ProcessRequest,
    ) = fileSystem.listDirectoryOutcome(remote, path, startAtRoot, request)

    val remotes: List<RemoteItem> get() = remoteCatalog.remotes

    fun getRemoteItemFromName(remoteName: String?): RemoteItem? = remoteCatalog.getRemoteItemFromName(remoteName)

    internal suspend fun lookupRemote(remoteName: String?): RemoteLookupResult = remoteCatalog.lookupRemote(remoteName)

    internal suspend fun loadRemotesCancellable(timeoutMillis: Long = 5_000L): RemoteCatalogResult =
        remoteCatalog.loadRemotesCancellable(timeoutMillis)

    fun configCreate(options: MutableList<String>): Process? = configuration.configCreate(options)

    fun configUpdate(options: MutableList<String>): Process? = configuration.configUpdate(options)

    fun config(
        task: String,
        options: List<String>,
    ): Process? = configuration.config(task, options)

    fun getConfig(name: String?): HashMap<String, String>? = configuration.getConfig(name)

    internal fun getConfigOrThrow(
        name: String?,
        request: ProcessRequest = ProcessRequest(),
    ): HashMap<String, String>? = configuration.getConfigOrThrow(name, request)

    @Throws(IOException::class)
    fun configInteractive(): Process = configuration.configInteractive()

    suspend fun deleteRemote(remoteName: String) = configuration.deleteRemote(remoteName)

    fun obscure(pass: String): String? = configuration.obscure(pass)

    @Suppress("LongParameterList")
    fun serve(
        protocol: Int,
        port: Int,
        allowRemoteAccess: Boolean,
        user: String?,
        password: String?,
        remote: RemoteItem,
        servePath: String?,
        baseUrl: String?,
        startAtRoot: Boolean = false,
    ): Process? =
        fileSystem.serve(
            ServeConfig(protocol, port, allowRemoteAccess, user, password),
            remote,
            servePath,
            baseUrl,
            startAtRoot,
        )

    @Suppress("LongParameterList")
    fun serve(
        protocol: Int,
        port: Int,
        allowRemoteAccess: Boolean,
        user: String?,
        password: String?,
        remote: RemoteItem,
        servePath: String?,
        startAtRoot: Boolean = false,
    ): Process? =
        fileSystem.serve(
            ServeConfig(protocol, port, allowRemoteAccess, user, password),
            remote,
            servePath,
            null,
            startAtRoot,
        )

    @Deprecated("Only kept for legacy purposes. It was used before md5-checksum was introduced.")
    fun sync(
        remoteItem: RemoteItem,
        localPath: String,
        remotePath: String,
        syncDirection: Int,
    ): Process? = fileSystem.sync(remoteItem, localPath, remotePath, syncDirection)

    fun sync(
        remoteItem: RemoteItem,
        localPath: String,
        remotePath: String,
        syncDirection: Int,
        useMD5Sum: Boolean,
        filters: ArrayList<FilterEntry>,
        deleteExcluded: Boolean,
    ): Process? =
        fileSystem.sync(
            remoteItem,
            localPath,
            remotePath,
            syncDirection,
            SyncOptions(useMD5Sum, filters, deleteExcluded),
        )

    fun sync(
        remoteItem: RemoteItem,
        localPath: String,
        syncTarget: SyncRemoteTarget,
        syncDirection: Int,
    ): Process? = fileSystem.sync(remoteItem, localPath, syncTarget, syncDirection, SyncOptions())

    @Suppress("LongParameterList")
    fun sync(
        remoteItem: RemoteItem,
        localPath: String,
        syncTarget: SyncRemoteTarget,
        syncDirection: Int,
        useMD5Sum: Boolean,
        filters: ArrayList<FilterEntry>,
        deleteExcluded: Boolean,
    ): Process? =
        fileSystem.sync(
            remoteItem,
            localPath,
            syncTarget,
            syncDirection,
            SyncOptions(useMD5Sum, filters, deleteExcluded),
        )

    fun downloadFile(
        remote: RemoteItem,
        downloadItem: FileItem,
        downloadPath: String?,
    ): Process? = fileSystem.downloadFile(remote, downloadItem, downloadPath)

    fun uploadFile(
        remote: RemoteItem,
        uploadPath: String?,
        uploadFile: String?,
        startAtRoot: Boolean = false,
    ): Process? = fileSystem.uploadFile(remote, uploadPath, uploadFile, startAtRoot)

    fun deleteItems(
        remote: RemoteItem,
        deleteItem: FileItem,
        startAtRoot: Boolean = false,
    ): Process? = fileSystem.deleteItems(remote, deleteItem, startAtRoot)

    fun makeDirectory(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean = false,
    ): Boolean = fileSystem.makeDirectory(remote, path, startAtRoot)

    suspend fun makeDirectoryCancellable(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean = false,
    ): Boolean = fileSystem.makeDirectoryCancellable(remote, path, startAtRoot)

    fun moveTo(
        remote: RemoteItem,
        moveItem: FileItem,
        newLocation: String?,
        startAtRoot: Boolean = false,
    ): Process? = fileSystem.moveTo(remote, moveItem, newLocation, startAtRoot)

    fun moveTo(
        remote: RemoteItem,
        oldFile: String?,
        newFile: String?,
        startAtRoot: Boolean = false,
    ): Boolean = fileSystem.moveTo(remote, oldFile, newFile, startAtRoot)

    @Throws(IOException::class)
    fun downloadToPipe(rclonePath: String): InputStream = fileSystem.downloadToPipe(rclonePath)

    @Throws(IOException::class)
    fun uploadFromPipe(rclonePath: String): OutputStream = fileSystem.uploadFromPipe(rclonePath)

    fun emptyTrashCan(remote: String?): Boolean = fileSystem.emptyTrashCan(remote)

    fun link(
        remote: RemoteItem,
        filePath: String,
        startAtRoot: Boolean = false,
    ): String? = fileSystem.link(remote, filePath, startAtRoot)

    fun calculateMD5(
        remote: RemoteItem,
        fileItem: FileItem,
    ): String = fileSystem.calculateMD5(remote, fileItem)

    fun calculateSHA1(
        remote: RemoteItem,
        fileItem: FileItem,
    ): String = fileSystem.calculateSHA1(remote, fileItem)

    fun getRcloneVersion(): String = processRunner.getRcloneVersion()

    /**
     * Serializes an interactive reconnect process with configuration transactions and destroys
     * the process when [block] finishes, throws or is cancelled.
     */
    suspend fun <T> reconnectRemote(
        remoteItem: RemoteItem,
        block: suspend (Process) -> T,
    ): T? = remoteCatalog.reconnectRemote(remoteItem, block = block)

    fun aboutRemote(remoteItem: RemoteItem): AboutResult = remoteCatalog.aboutRemote(remoteItem)

    fun isConfigEncrypted(): Boolean = configuration.isConfigEncrypted()

    suspend fun isConfigEncryptedCancellable(): Boolean = configuration.isConfigEncryptedCancellable()

    suspend fun decryptConfig(password: String): Boolean = configuration.decryptConfig(password)

    fun isConfigFileCreated(): Boolean = configuration.isConfigFileCreated()

    fun searchExternalConfig(): Uri? = configuration.searchExternalConfig()

    suspend fun searchExternalConfigCancellable(): Uri? = configuration.searchExternalConfigCancellable()

    @Throws(IOException::class)
    fun getFileFromZip(
        uri: Uri,
        target: String,
        targetfile: java.io.File,
    ): java.io.File? = configuration.getFileFromZip(uri, target, targetfile)

    @Throws(Exception::class)
    fun readDatabaseJson(uri: Uri): String = configuration.readDatabaseJson(uri)

    @Throws(Exception::class)
    fun readSharedPrefs(uri: Uri): String = configuration.readSharedPrefs(uri)

    @Throws(Exception::class)
    fun readTextfileFromZip(
        uri: Uri,
        tempfile: String,
        targetfile: String,
    ): String = configuration.readTextfileFromZip(uri, tempfile, targetfile)

    @Throws(Exception::class)
    suspend fun copyConfigFileFromZip(uri: Uri): Boolean = configuration.copyConfigFileFromZip(uri)

    @Throws(IOException::class)
    suspend fun copyConfigFile(uri: Uri): Boolean = configuration.copyConfigFile(uri)

    fun isValidConfig(path: String): Boolean = configuration.isValidConfig(path)

    @Throws(IOException::class)
    fun exportConfigFile(uri: Uri) = configuration.exportConfigFile(uri)

    @Throws(IOException::class)
    suspend fun exportConfigFileCancellable(uri: Uri) = configuration.exportConfigFileCancellable(uri)

    fun isCompatible(): Boolean = configuration.isCompatible()

    @get:Throws(JSONException::class)
    val providers: ArrayList<Provider> get() = remoteCatalog.providers

    @Throws(JSONException::class)
    fun getProviders(silent: Boolean): ArrayList<Provider> = remoteCatalog.getProviders(silent)

    @Throws(JSONException::class)
    fun getProvider(name: String?): Provider = remoteCatalog.getProvider(name)

    @Throws(JSONException::class)
    internal suspend fun loadProviders(silent: Boolean = false): ProviderLoadResult =
        remoteCatalog.loadProviders(silent)

    companion object {
        const val SYNC_DIRECTION_LOCAL_TO_REMOTE = 1
        const val SYNC_DIRECTION_REMOTE_TO_LOCAL = 2
        const val SERVE_PROTOCOL_HTTP = 1
        const val SERVE_PROTOCOL_WEBDAV = 2
        const val SERVE_PROTOCOL_FTP = 3
        const val SERVE_PROTOCOL_DLNA = 4

        const val RCLONE_CONFIG_NAME_KEY = RcloneConfiguration.RCLONE_CONFIG_NAME_KEY

        @JvmStatic
        fun getLocalRemotePathPrefix(
            item: RemoteItem,
            context: Context,
        ): String = RclonePaths.localRemotePathPrefix(item, context)
    }
}
