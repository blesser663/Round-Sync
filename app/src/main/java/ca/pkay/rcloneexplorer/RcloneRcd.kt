@file:Suppress("ktlint:standard:backing-property-naming")

package ca.pkay.rcloneexplorer

import android.content.Context
import android.util.Base64
import android.util.SparseArray
import androidx.annotation.IntDef
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rcd.AboutRcOpParam
import ca.pkay.rcloneexplorer.rcd.CacheExpireRcOpParam
import ca.pkay.rcloneexplorer.rcd.CacheFetchRcOpParam
import ca.pkay.rcloneexplorer.rcd.ConfigCreateRcOpParam
import ca.pkay.rcloneexplorer.rcd.CopyFileRcOpParam
import ca.pkay.rcloneexplorer.rcd.CopyRcOpParam
import ca.pkay.rcloneexplorer.rcd.DeleteFileRcOpParam
import ca.pkay.rcloneexplorer.rcd.DeleteRcOpParam
import ca.pkay.rcloneexplorer.rcd.FsInfoRcOpParam
import ca.pkay.rcloneexplorer.rcd.JobStatusRcOpParam
import ca.pkay.rcloneexplorer.rcd.ListRcOpParam
import ca.pkay.rcloneexplorer.rcd.MkDirRcOpParam
import ca.pkay.rcloneexplorer.rcd.MoveFileRcOpParam
import ca.pkay.rcloneexplorer.rcd.MoveRcOpParam
import ca.pkay.rcloneexplorer.rcd.NoParamRcOpParam
import ca.pkay.rcloneexplorer.rcd.PublicLinkRcOpParam
import ca.pkay.rcloneexplorer.rcd.PurgeRcOpParam
import ca.pkay.rcloneexplorer.rcd.RcOpParam
import ca.pkay.rcloneexplorer.rcd.RcdEnvironment
import ca.pkay.rcloneexplorer.rcd.RcdJobMonitor
import ca.pkay.rcloneexplorer.rcd.RcdPathFormatter
import ca.pkay.rcloneexplorer.rcd.RcdProcessCleanup
import ca.pkay.rcloneexplorer.rcd.RcdRpcClient
import ca.pkay.rcloneexplorer.rcd.RmDirRcOpParam
import ca.pkay.rcloneexplorer.rcd.RmDirsRcOpParam
import ca.pkay.rcloneexplorer.rcd.SyncRcOpParam
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.Rfc3339Deserializer
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.annotation.JsonDeserialize
import java.io.IOException
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.Arrays
import java.util.HashMap
import java.util.concurrent.TimeUnit

private const val TAG = "RcloneRcd"

private const val RUNNING = 0
private const val EXITED = -1
private const val ERROR = 1

/**
 * The NG version of rclone command runner using rc/rcd. The backbone for
 * VirtualContentProvider.
 */
class RcloneRcd internal constructor(
    context: Context,
    private val jobsUpdateHandler: JobsUpdateHandler?,
    private val executor: ProcessExecutor,
    private val cleanup: RcdProcessCleanup = RcdProcessCleanup.shared,
    private val portAllocator: () -> Int,
) {
    constructor(
        context: Context,
        jobsUpdateHandler: JobsUpdateHandler?,
    ) : this(
        context,
        jobsUpdateHandler,
        ProcessExecutor(spoolDirectory = context.cacheDir),
        RcdProcessCleanup.shared,
        { nextAvailablePort() },
    )

    @Retention(AnnotationRetention.SOURCE)
    @IntDef(RUNNING, EXITED, ERROR)
    annotation class ProcessState

    private val context: Context = context

    // private final Log2File log2File;
    private val configPath: String
    private val rclone: String

    @Volatile
    private var rcd: Process? = null

    @Volatile
    private var stopped = false

    private val jobMonitorDelegate =
        lazy {
            RcdJobMonitor(::getJobStatus, jobsUpdateHandler)
        }
    private val jobMonitor by jobMonitorDelegate
    private val rpcClient by lazy {
        RcdRpcClient(rcUser, rcPass, { port })
    }
    private var port = 0

    init {
        configPath = context.filesDir.path + "/rclone.conf"
        rclone = context.applicationInfo.nativeLibraryDir + "/librclone.so"
    }

    /**
     * Starts the rclone daemon subprocess and a job monitor thread
     */
    @Synchronized
    fun startRcd() {
        if (isAlive()) return
        check(cleanupPreviousProcess()) {
            "Previous rclone process is still running; refusing to spawn a duplicate"
        }
        stopped = false
        var process: Process? = null
        var started = false
        try {
            FLog.d(TAG, "startRcd: starting rclone process")
            val selectedPort = portAllocator()
            val addr = "localhost:$selectedPort"
            val parameters =
                ArrayList(
                    Arrays.asList(
                        rclone,
                        "--config",
                        configPath,
                        "--rc-addr",
                        addr,
                        "--rc-user",
                        rcUser,
                        "--rc-pass",
                        rcPass,
                        "--rc-serve",
                    ),
                )
            parameters.add("rcd")
            process =
                try {
                    executor.daemon(parameters.toTypedArray(), env)
                } catch (e: IOException) {
                    FLog.e(TAG, "startRcd: error", e)
                    throw RuntimeException(e)
                }
            port = selectedPort
            rcd = process
            jobMonitor.start()
            started = true
        } finally {
            if (!started) cleanupFailedStart(process)
        }
    }

    private fun cleanupPreviousProcess(): Boolean {
        val previous = rcd
        rcd = null
        stopMonitor()
        cleanup.retryPending()
        previous?.let(cleanup::destroyWithRetry)
        return !cleanup.hasPending()
    }

    private fun cleanupFailedStart(process: Process?) {
        stopped = true
        if (rcd === process) {
            rcd = null
        }
        stopMonitor()
        process?.let(cleanup::destroyWithRetry)
    }

    private fun stopMonitor() {
        if (jobMonitorDelegate.isInitialized()) {
            runCatching { jobMonitor.stop() }
        }
    }

    val env: Array<String>
        get() = RcdEnvironment.build(context)

    /**
     * Warning: do not hand out to clients, this contains rc auth data!
     * @return
     */
    val serveBase: String
        get() = "http://$rcUser:$rcPass@127.0.0.1:$port"

    /**
     * Stop the rcd server
     */
    @Synchronized
    fun stopRcd() {
        cleanup.retryPending()
        stopRcdProcess(async = false)
    }

    @Synchronized
    internal fun stopRcdAfterFailedStart() {
        stopRcdProcess(async = false)
    }

    @Synchronized
    internal fun stopRcdAsync() {
        cleanup.retryPendingAsync()
        stopRcdProcess(async = true)
    }

    private fun stopRcdProcess(async: Boolean) {
        stopped = true
        val process = rcd
        rcd = null
        stopMonitor()
        process?.let {
            FLog.d(TAG, "Stopping Rclone")
            if (async) {
                cleanup.destroyWithRetryAsync(it)
            } else {
                cleanup.destroyWithRetry(it)
            }
        }
    }

    /**
     * Check if the server is still alive
     * @return
     */
    fun isAlive(): Boolean {
        val process = rcd ?: return false
        return !stopped && processState(process) == RUNNING
    }

    // A live child can still be initializing its HTTP listener.
    internal fun awaitListening(): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        var listening = false
        while (!listening && isAlive() && System.nanoTime() < deadline) {
            listening =
                try {
                    java.net.Socket().use {
                        it.connect(java.net.InetSocketAddress("localhost", port), 100)
                    }
                    isAlive()
                } catch (_: IOException) {
                    if (!pauseBeforeRetry()) break
                    false
                }
        }
        return listening
    }

    private fun pauseBeforeRetry(): Boolean =
        try {
            Thread.sleep(40)
            true
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }

    fun hasCrashed(): Boolean {
        val process = rcd ?: return false
        return processState(process) == ERROR
    }

    /**
     * Retrieve the process state
     * @param process
     * @return 0: running, -1 exited normally, 1 exited with error
     */
    @ProcessState
    private fun processState(process: Process): Int =
        try {
            if (process.exitValue() != 0) ERROR else EXITED
        } catch (e: IllegalThreadStateException) {
            RUNNING
        }

    private fun remoteNameAsFs(remoteName: String): String = RcdPathFormatter.remoteNameAsFs(remoteName)

    private fun pathAsPath(
        remoteName: String,
        path: String,
    ): String = RcdPathFormatter.pathAsPath(remoteName, path)

    /**
     * Perform an RC call using a defined response type
     * @param method method name for rclone
     * @param params a method specific param definition
     * @param responseType reponse type used for deserialization
     * @param <T> call return value type (responseType)
     * @return call return value
     */
    private fun <T : RcOpResponse> performRcCall(
        method: String,
        params: RcOpParam,
        responseType: Class<T>,
    ): T = rpcClient.call(method, params, responseType)

    /**
     * Perform an RC call using a Jackson typed reference (e.g. for Generics)
     * @param method method name for rclone
     * @param params a method specific param definition
     * @param typeReference Jackson generic type reference
     * @param <T> call return value type (responseType)
     * @return call return value
     */
    private fun <T> performRcCall(
        method: String,
        params: RcOpParam,
        typeReference: TypeReference<T>,
    ): T = rpcClient.call(method, params, typeReference)

    // /
    // / Job Handling
    // /
    fun hasPendingJobs(): Boolean = jobMonitorDelegate.isInitialized() && jobMonitor.hasPendingJobs()

    fun interface JobsUpdateHandler {
        fun onRcdJobsUpdate(status: SparseArray<JobStatusResponse>)
    }

    //
    // Rclone rc API
    //

    fun cacheExpire(
        directoryPath: String,
        deleteData: Boolean,
    ) {
        performRcCall(
            "cache/expire",
            CacheExpireRcOpParam(directoryPath, deleteData),
            EmptyOkResponse::class.java,
        )
    }

    fun cacheFetch(
        file: String,
        chunks: String,
    ) {
        performRcCall("cache/fetch", CacheFetchRcOpParam(chunks, file), EmptyOkResponse::class.java)
    }

    fun createConfig(
        name: String,
        type: String,
        keyValue: HashMap<String, String>,
    ) {
        performRcCall(
            "config/create",
            ConfigCreateRcOpParam(name, type, keyValue),
            EmptyOkResponse::class.java,
        )
    }

    fun configListremotes(): ListRemotesResponse =
        performRcCall(
            "config/listremotes",
            NoParamRcOpParam(),
            ListRemotesResponse::class.java,
        )

    fun configDump(): Map<String, ConfigDumpRemote> =
        performRcCall(
            "config/dump",
            NoParamRcOpParam(),
            object : TypeReference<Map<String, ConfigDumpRemote>>() {
            },
        )

    @Throws(RcdIOException::class)
    fun isOnline() {
        performRcCall("rc/noopauth", NoParamRcOpParam(), EmptyOkResponse::class.java)
    }

    fun sync(
        srcFs: String,
        dstFs: String,
        handler: JobStatusHandler,
    ): Int {
        val response =
            performRcCall(
                "sync/sync",
                SyncRcOpParam(srcFs, dstFs),
                JobIdResponse::class.java,
            )
        jobMonitor.register(response.jobid, handler)
        return response.jobid
    }

    fun copy(
        srcFs: String,
        dstFs: String,
        handler: JobStatusHandler,
    ): Int {
        val response =
            performRcCall(
                "sync/copy",
                CopyRcOpParam(srcFs, dstFs),
                JobIdResponse::class.java,
            )
        jobMonitor.register(response.jobid, handler)
        return response.jobid
    }

    fun copyFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: JobStatusHandler,
    ): Int {
        val srcFs = remoteNameAsFs(srcRemoteName)
        val dstFs = remoteNameAsFs(dstRemoteName)
        val srcPath = pathAsPath(srcRemoteName, srcPath)
        val dstPath = pathAsPath(dstRemoteName, dstPath)
        val response =
            performRcCall(
                "operations/copyfile",
                CopyFileRcOpParam(srcPath, srcFs, dstPath, dstFs),
                JobIdResponse::class.java,
            )
        jobMonitor.register(response.jobid, handler)
        return response.jobid
    }

    fun move(
        srcFs: String,
        dstFs: String,
        handler: JobStatusHandler,
    ): Int {
        val response =
            performRcCall(
                "sync/move",
                MoveRcOpParam.forDirectoryMove(srcFs, dstFs),
                JobIdResponse::class.java,
            )
        jobMonitor.register(response.jobid, handler)
        return response.jobid
    }

    fun stopJob(jobId: Int): Boolean =
        try {
            performRcCall("job/stop", JobStatusRcOpParam(jobId), EmptyOkResponse::class.java)
            true
        } catch (e: RcdOpException) {
            FLog.w(TAG, "stopJob: failed to stop job %d: %s", jobId, e.getError())
            false
        }

    fun list(
        remoteName: String,
        path: String,
    ): Array<ListItem>? {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        val response =
            performRcCall(
                "operations/list",
                ListRcOpParam(fs, path),
                ListRcOpResponse::class.java,
            )
        return response.list
    }

    fun getJobStatus(jobId: Int): JobStatusResponse =
        performRcCall(
            "job/status",
            JobStatusRcOpParam(jobId),
            JobStatusResponse::class.java,
        )

    fun listJobs(): JobListResponse = performRcCall("job/list", NoParamRcOpParam(), JobListResponse::class.java)

    fun getStorageUsage(remoteName: String): AboutResponse =
        performRcCall(
            "operations/about",
            AboutRcOpParam(remoteNameAsFs(remoteName)),
            AboutResponse::class.java,
        )

    // TODO: figure out how this works - docu unclear!
    fun delete(fs: String) {
        performRcCall("operations/delete", DeleteRcOpParam(fs), EmptyOkResponse::class.java)
    }

    fun deleteFile(
        remoteName: String,
        path: String,
        handler: JobStatusHandler,
    ): Int {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        val response =
            performRcCall(
                "operations/deletefile",
                DeleteFileRcOpParam(fs, path),
                JobIdResponse::class.java,
            )
        jobMonitor.register(response.jobid, handler)
        return response.jobid
    }

    fun purge(
        remoteName: String,
        path: String,
        handler: JobStatusHandler,
    ): Int {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        val response =
            performRcCall(
                "operations/purge",
                PurgeRcOpParam(fs, path),
                JobIdResponse::class.java,
            )
        jobMonitor.register(response.jobid, handler)
        return response.jobid
    }

    fun getFsInfo(remoteName: String): FsInfoRcOpResponse {
        val fs = remoteNameAsFs(remoteName)
        return performRcCall(
            "operations/fsinfo",
            FsInfoRcOpParam(fs),
            FsInfoRcOpResponse::class.java,
        )
    }

    fun mkDir(
        remoteName: String,
        path: String,
    ) {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        performRcCall("operations/mkdir", MkDirRcOpParam(fs, path), EmptyOkResponse::class.java)
    }

    fun moveFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: JobStatusHandler,
    ): Int {
        val srcFs = remoteNameAsFs(srcRemoteName)
        val srcRemote = pathAsPath(srcRemoteName, srcPath)
        val dstFs = remoteNameAsFs(dstRemoteName)
        val dstRemote = pathAsPath(dstRemoteName, dstPath)
        val response =
            performRcCall(
                "operations/movefile",
                MoveFileRcOpParam(srcFs, srcRemote, dstFs, dstRemote),
                JobIdResponse::class.java,
            )
        jobMonitor.register(response.jobid, handler)
        return response.jobid
    }

    fun getPublicLink(
        remoteName: String,
        path: String,
    ): String? {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        val response =
            performRcCall(
                "operations/publiclink",
                PublicLinkRcOpParam(fs, path),
                PublicLinkRcOpResponse::class.java,
            )
        return response.url
    }

    fun rmDir(
        remoteName: String,
        path: String,
    ) {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        performRcCall("operations/rmdir", RmDirRcOpParam(fs, path), EmptyOkResponse::class.java)
    }

    fun rmDirs(
        remoteName: String,
        path: String,
    ) {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        performRcCall("operations/rmdirs", RmDirsRcOpParam(fs, path), EmptyOkResponse::class.java)
    }

    /**
     * Marker interface for RC Responses
     */
    interface RcOpResponse

    fun interface JobStatusHandler {
        fun handleJobStatus(jobStatusResponse: JobStatusResponse)
    }

    open class RcdOpException : RuntimeException {
        private var error: ErrorResponse? = null

        constructor(error: ErrorResponse) : super("Error when executing " + error.operation) {
            this.error = error
        }

        protected constructor() : super()

        open fun getError(): String? = error!!.getError()
    }

    open class RcdIOException(
        private val exception: IOException,
    ) : RcdOpException() {
        override fun getError(): String = exception.javaClass.simpleName + ": " + exception.message
    }

    // /
    // / Operation Response DTOs
    // /
    open class GenericResponse

    @JsonIgnoreProperties(ignoreUnknown = true)
    private class EmptyOkResponse :
        GenericResponse(),
        RcOpResponse

    @JsonIgnoreProperties(ignoreUnknown = true)
    class ErrorResponse :
        GenericResponse(),
        RcOpResponse {
        @JvmField
        @field:JsonProperty("error")
        var error: String? = null

        @JvmField
        @field:JsonProperty("path")
        var operation: String? = null

        @JvmField
        @field:JsonProperty("status")
        var status: Int = 0

        fun getError(): String? = error

        fun getOperation(): String? = operation

        fun getStatus(): Int = status
    }

    class ListRemotesResponse : RcOpResponse {
        @JvmField
        var remotes: Array<String>? = null
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    class ConfigDumpRemote {
        @JvmField
        var type: String? = null
    }

    class AboutResponse : RcOpResponse {
        @JvmField
        var free: Long = 0

        @JvmField
        var total: Long = 0

        @JvmField
        var trashed: Long = 0

        @JvmField
        var used: Long = 0
    }

    // Example
    // ===
    // {
    // 	"duration": 0.514823698,
    // 	"endTime": "2021-05-11T22:21:41.780060917Z",
    // 	"error": "mkdir /Alarms: read-only file system",
    // 	"finished": true,
    // 	"group": "job/1",
    // 	"id": 1,
    // 	"output": {},
    // 	"startTime": "2021-05-11T22:21:41.265237323Z",
    // 	"success": false
    // }
    @JsonIgnoreProperties(ignoreUnknown = true)
    class JobStatusResponse : RcOpResponse {
        @JvmField
        var id: Int = 0

        @JvmField
        var finished: Boolean = false

        @JvmField
        var success: Boolean = false

        @JvmField
        @field:JsonDeserialize(using = Rfc3339Deserializer::class)
        var startTime: Long = 0

        @JvmField
        @field:JsonDeserialize(using = Rfc3339Deserializer::class)
        var endTime: Long = 0

        @JvmField
        var error: String? = null

        @JvmField
        var output: Any? = null

        @JvmField
        var progress: String? = null
    }

    class JobListResponse : RcOpResponse {
        @JvmField
        var jobids: IntArray? = null
    }

    private class JobIdResponse : RcOpResponse {
        @JvmField
        var jobid: Int = 0
    }

    private class ListRcOpResponse : RcOpResponse {
        @JvmField
        var list: Array<ListItem>? = null
    }

    /**
     * Less memory overhead than [ca.pkay.rcloneexplorer.Items.FileItem] by removing pregenerated formatting
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    class ListItem {
        @JvmField
        @field:JsonProperty("Path")
        var path: String? = null

        @JvmField
        @field:JsonProperty("Name")
        var name: String? = null

        @JvmField
        @field:JsonProperty("MimeType")
        var mimeType: String? = null

        @JvmField
        @field:JsonProperty("Size")
        var size: Long = 0

        @JvmField
        @field:JsonProperty("ModTime")
        @field:JsonDeserialize(using = Rfc3339Deserializer::class)
        var lastModified: Long = 0

        @JvmField
        @field:JsonProperty("IsDir")
        var isDir: Boolean = false
    }

    class FsInfoRcOpResponse : RcOpResponse {
        @JsonIgnoreProperties(ignoreUnknown = true)
        class FsInfoFeatures {
            @JvmField
            @field:JsonProperty("About")
            var about: Boolean = false

            @JvmField
            @field:JsonProperty("Copy")
            var copy: Boolean = false

            @JvmField
            @field:JsonProperty("DirMove")
            var dirMove: Boolean = false

            @JvmField
            @field:JsonProperty("Move")
            var move: Boolean = false

            @JvmField
            @field:JsonProperty("PublicLink")
            var publicLink: Boolean = false

            @JvmField
            @field:JsonProperty("PutStream")
            var putStream: Boolean = false

            @JvmField
            @field:JsonProperty("WrapFs")
            var wrapFs: Boolean = false
        }

        @JvmField
        @field:JsonProperty("Features")
        var features: FsInfoFeatures? = null

        @JvmField
        @field:JsonProperty("Hashes")
        var hashes: Array<String>? = null

        @JvmField
        @field:JsonProperty("Name")
        var name: String? = null

        @JvmField
        @field:JsonProperty("Precision")
        var precision: Int = 0

        @JvmField
        @field:JsonProperty("String")
        var inLogsAs: String? = null
    }

    private class PublicLinkRcOpResponse : RcOpResponse {
        @JvmField
        var url: String? = null
    }

    companion object {
        private var rcUser = "admin"
        private var rcPass: String = initPass()

        private fun initPass(): String {
            val random = SecureRandom()
            val values = ByteArray(16)
            random.nextBytes(values)
            return Base64.encodeToString(values, Base64.NO_WRAP or Base64.URL_SAFE)
        }

        private fun nextAvailablePort(): Int {
            try {
                ServerSocket(0).use { serverSocket ->
                    serverSocket.reuseAddress = true
                    return serverSocket.localPort
                }
            } catch (e: IOException) {
                FLog.e(TAG, "nextAvailablePort: could not get port", e)
            }
            throw IllegalStateException("No port available")
        }
    }
}
