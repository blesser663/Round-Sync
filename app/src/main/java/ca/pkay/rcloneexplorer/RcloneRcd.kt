package ca.pkay.rcloneexplorer

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.StrictMode
import android.util.Base64
import android.util.SparseArray
import androidx.annotation.IntDef
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.Rfc3339Deserializer
import com.fasterxml.jackson.annotation.JsonAutoDetect
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.PropertyAccessor
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.annotation.JsonDeserialize
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import java.io.IOException
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.Arrays
import java.util.HashMap
import java.util.concurrent.BlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

private const val TAG = "RcloneRcd"
private val JSON: MediaType? = "application/json".toMediaType()

private const val RUNNING = 0
private const val EXITED = -1
private const val ERROR = 1

/**
 * The NG version of rclone command runner using rc/rcd. The backbone for
 * VirtualContentProvider.
 */
class RcloneRcd(context: Context, private val jobsUpdateHandler: JobsUpdateHandler?) {

    @Retention(AnnotationRetention.SOURCE)
    @IntDef(RUNNING, EXITED, ERROR)
    annotation class ProcessState

    private val context: Context = context
    //private final Log2File log2File;
    private val mapper: ObjectMapper = ObjectMapper()

    private val configPath: String
    private val rclone: String
    private var rcd: Process? = null
    private var stopped = false
    private val mainThreadLock = Any()

    private val pendingJobs: BlockingQueue<Int> = LinkedBlockingQueue()
    private val jobsHandlers = SparseArray<JobStatusHandler>()
    private val lastStatus = SparseArray<JobStatusResponse>()
    private val jobMonitorService: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

    private var jobsUpdateFuture: ScheduledFuture<*>? = null
    private var port = 0
    private var mainHandler: Handler? = null

    init {
        configPath = context.filesDir.path + "/rclone.conf"
        rclone = context.applicationInfo.nativeLibraryDir + "/librclone.so"
        mapper.configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
        mapper.setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.NON_PRIVATE)
    }

    /**
     * Starts the rclone daemon subprocess and a job monitor thread
     */
    fun startRcd() {
        try {
            FLog.d(TAG, "startRcd: starting rclone process")
            port = nextAvailablePort()
            val addr = "localhost:$port"
            val logFile = context.getExternalFilesDir("logs")!!.absolutePath + "/rcd.log"
            val pref: SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
            val parameters = ArrayList(
                Arrays.asList(
                    rclone,
                    "--config", configPath,
                    "--rc-addr", addr,
                    "--rc-user", rcUser,
                    "--rc-pass", rcPass,
                    "--rc-serve"
                )
            )
            if (pref.getBoolean(context.getString(R.string.pref_key_logs), false)) {
                parameters.addAll(
                    Arrays.asList(
                        "--log-file", logFile,
                        "--dump", "headers",
                        "-vvv"
                    )
                )
            }
            parameters.add("rcd")
            rcd = Runtime.getRuntime().exec(parameters.toTypedArray(), env)
        } catch (e: IOException) {
            FLog.e(TAG, "startRcd: error", e)
            throw RuntimeException(e)
        }
        // PendingRcloneJobs blocks thread until first job arrives
        jobsUpdateFuture = jobMonitorService.scheduleWithFixedDelay(
            PendingRcloneJobs(), 0, 1, TimeUnit.SECONDS
        )
    }

    val env: Array<String>
        get() {
            val environmentValues = ArrayList<String>()
            val pref: SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)

            val proxyEnabled =
                pref.getBoolean(context.getString(R.string.pref_key_use_proxy), false)
            if (proxyEnabled) {
                val noProxy =
                    pref.getString(context.getString(R.string.pref_key_no_proxy_hosts), "localhost")
                val protocol =
                    pref.getString(context.getString(R.string.pref_key_proxy_protocol), "http")
                val host = pref.getString(context.getString(R.string.pref_key_proxy_host), "localhost")
                val user =
                    pref.getString(context.getString(R.string.pref_key_proxy_username), "user")
                val pass =
                    pref.getString(context.getString(R.string.pref_key_proxy_password), "pass")
                val port = pref.getInt(context.getString(R.string.pref_key_proxy_port), 8080)
                var auth = ""
                if (!(user + pass).isEmpty()) {
                    auth = "$user:$pass@"
                }
                val url = "$protocol://$auth$host:$port"
                // per https://golang.org/pkg/net/http/#ProxyFromEnvironment
                environmentValues.add("http_proxy=$url")
                environmentValues.add("https_proxy=$url")
                environmentValues.add("no_proxy=$noProxy")
            }

            // if TMPDIR is not set, golang uses /data/local/tmp which is only
            // only accessible for the shell user
            val tmpDir = context.cacheDir.absolutePath
            environmentValues.add("TMPDIR=$tmpDir")

            // ignore chtimes errors
            // ref: https://github.com/rclone/rclone/issues/2446
            environmentValues.add("RCLONE_LOCAL_NO_SET_MODTIME=true")
            return environmentValues.toTypedArray()
        }

    /**
     * Warning: do not hand out to clients, this contains rc auth data!
     * @return
     */
    val serveBase: String
        get() = "http://$rcUser:$rcPass@127.0.0.1:$port"

    /**
     * Stop the rcd server
     */
    fun stopRcd() {
        rcd?.let {
            FLog.d(TAG, "Stopping Rclone")
            it.destroy()
        }
        jobsUpdateFuture?.cancel(true)
        stopped = true
    }

    /**
     * Check if the server is still alive
     * @return
     */
    fun isAlive(): Boolean {
        return !(null == rcd || stopped || getProcessState() != RUNNING)
    }

    fun hasCrashed(): Boolean {
        return rcd != null && getProcessState() == ERROR
    }

    /**
     * Retrieve the process state
     * @param process
     * @return 0: running, -1 exited normally, 1 exited with error
     */
    @ProcessState
    private fun getProcessState(): Int {
        return try {
            if (rcd!!.exitValue() != 0) ERROR else EXITED
        } catch (e: IllegalThreadStateException) {
            RUNNING
        }
    }

    /**
     * Convert a rcloneExplorer remote name into fs parameter format
     * @param remoteName
     * @return
     */
    private fun remoteNameAsFs(remoteName: String): String {
        var remoteName = remoteName
        remoteName += ':'
        // TODO: figure out if this is required or vestigal
        if (':' != remoteName[remoteName.length - 1]) {
            remoteName += ':'
        }
        return remoteName
    }

    /**
     * Convert a rcloneExplorer remote name into "remote" path parameter format
     * @param remoteName
     * @param path
     * @return
     */
    private fun pathAsPath(remoteName: String, path: String): String {
        var path = path
        if (path == "//$remoteName") {
            path = path.substring(remoteName.length + 2)
        }
        return path
    }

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
        responseType: Class<T>
    ): T {
        return if ("main" == Thread.currentThread().threadGroup.name) {
            val previous = StrictMode.getThreadPolicy()
            synchronized(mainThreadLock) {
                val policy = StrictMode.ThreadPolicy.Builder().permitNetwork().build()
                StrictMode.setThreadPolicy(policy)
                val result = performRcCall(method, params, null, responseType)
                StrictMode.setThreadPolicy(previous)
                result
            }
        } else {
            performRcCall(method, params, null, responseType)
        }
    }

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
        typeReference: TypeReference<T>
    ): T {
        return if ("main" == Thread.currentThread().threadGroup.name) {
            val previous = StrictMode.getThreadPolicy()
            // allow network for vcp calls if the caller was dumb enough to use
            // a main thread.
            synchronized(mainThreadLock) {
                if (method != "config/dump") {
                    FLog.w(
                        TAG,
                        "Main thread used for rcd call, method=%s",
                        RuntimeException(),
                        method
                    )
                }
                val policy = StrictMode.ThreadPolicy.Builder().permitNetwork().build()
                StrictMode.setThreadPolicy(policy)
                val result = performRcCall(method, params, typeReference, null)
                StrictMode.setThreadPolicy(previous)
                result
            }
        } else {
            performRcCall(method, params, typeReference, null)
        }
    }

    private var okHttpClient: OkHttpClient? = null

    private fun prepareClient(): OkHttpClient {
        if (null == okHttpClient) {
            val builder = OkHttpClient.Builder()
                .authenticator { _, response ->
                    val credential = Credentials.basic(rcUser, rcPass)
                    response.request.newBuilder()
                        .header("Authorization", credential).build()
                }

            /*if (DEBUG) {
                okhttp3.logging.HttpLoggingInterceptor logging = new okhttp3.logging.HttpLoggingInterceptor();
                logging.level(okhttp3.logging.HttpLoggingInterceptor.Level.HEADERS);
                builder.addInterceptor(logging);
            }*/

            okHttpClient = builder.build()
        }
        return okHttpClient!!
    }

    // throws RcdOpException when the server returns an error message
    // do _not_ call directly
    private fun <T> performRcCall(
        method: String,
        params: RcOpParam,
        typeReference: TypeReference<T>?,
        responseType: Class<T>?
    ): T {
        val client = prepareClient()
        val url = HttpUrl.Builder()
            .scheme("http")
            .host("localhost")
            .port(port)
            .addPathSegments(method)
            .build()
        val callParams: ByteArray
        try {
            callParams = mapper.writeValueAsBytes(params)
        } catch (e: JsonProcessingException) {
            val response = ErrorResponse()
            response.operation = method
            response.error = e.message
            throw RcdOpException(response)
        }
        val body = RequestBody.create(JSON, callParams)
        val request = Request.Builder().url(url).post(body).build()

        try {
            client.newCall(request).execute().use { response ->
                try {
                    if (isErrorCode(response.code)) {
                        val error = mapper.readValue(
                            response.body!!.byteStream(), ErrorResponse::class.java
                        )
                        throw RcdOpException(error)
                    } else {
                        if (typeReference != null) {
                            return mapper.readValue(response.body!!.byteStream(), typeReference)
                        } else {
                            return mapper.readValue(response.body!!.byteStream(), responseType!!)
                        }
                    }
                } catch (e: JsonProcessingException) {
                    FLog.e(TAG, "performRcCall: ", e)
                    throw RuntimeException(e)
                }
            }
        } catch (e: IOException) {
            throw RcdIOException(e)
        }
    }

    private fun isErrorCode(code: Int): Boolean {
        return 400 <= code
    }

    ///
    /// Job Handling
    ///
    private class RunJobStatusHandler(
        private val handler: JobStatusHandler,
        private val response: JobStatusResponse
    ) : Runnable {

        override fun run() {
            handler.handleJobStatus(response)
        }
    }

    private inner class PendingRcloneJobs : Runnable {

        override fun run() {
            // block thread until job
            FLog.v(TAG, "pendingRcloneJobs: waiting for new job")
            val firstJobId: Int
            try {
                firstJobId = pendingJobs.take()
                pendingJobs.add(firstJobId)
            } catch (e: InterruptedException) {
                // The containing runnable is scheduled as a periodic task to
                // monitor the status of pending rclone jobs. If the rcd
                // instance is shutdown while this job is in its blocking
                // phase (.take()), the job will be stopped by this exception.
                FLog.d(TAG, "pendingRcloneJobs: interrupted, exiting")
                return
            }
            FLog.v(TAG, "pendingRcloneJobs: checking status")
            val pending = ArrayList<Int>()
            while (null != pendingJobs.peek()) {
                val jobId = pendingJobs.remove()
                FLog.v(TAG, "checking job: $jobId")
                var response: JobStatusResponse? = null
                try {
                    response = getJobStatus(jobId)
                    lastStatus.put(jobId, response)
                } catch (e: RcdOpException) {
                    FLog.e(TAG, "job error: ", e)
                    if ("job not found" == e.getError()) {
                        continue
                    }
                }
                if (response!!.finished) {
                    val handler = jobsHandlers.get(jobId)
                    if (null != handler) {
                        FLog.v(TAG, "job finished: $jobId")
                        mainThread(handler, response)
                    }
                } else {
                    FLog.v(TAG, "job running: $jobId")
                    pending.add(jobId)
                }
            }
            pendingJobs.addAll(pending)
            val handler = jobsUpdateHandler
            if (null != handler) {
                mainThread { handler.onRcdJobsUpdate(lastStatus) }
            }
        }
    }

    private fun mainThread(handler: JobStatusHandler, response: JobStatusResponse) {
        mainThread(RunJobStatusHandler(handler, response))
    }

    private fun mainThread(runnable: Runnable) {
        if (null == mainHandler) {
            mainHandler = Handler(Looper.getMainLooper())
        }
        mainHandler!!.post(runnable)
    }

    fun hasPendingJobs(): Boolean {
        return pendingJobs.size > 0
    }

    fun interface JobsUpdateHandler {
        fun onRcdJobsUpdate(status: SparseArray<JobStatusResponse>)
    }

    //
    // Rclone rc API
    //

    fun cacheExpire(directoryPath: String, deleteData: Boolean) {
        performRcCall(
            "cache/expire",
            CacheExpireRcOpParam(directoryPath, deleteData),
            EmptyOkResponse::class.java
        )
    }

    fun cacheFetch(file: String, chunks: String) {
        performRcCall("cache/fetch", CacheFetchRcOpParam(chunks, file), EmptyOkResponse::class.java)
    }

    fun createConfig(name: String, type: String, keyValue: HashMap<String, String>) {
        performRcCall(
            "config/create",
            ConfigCreateRcOpParam(name, type, keyValue),
            EmptyOkResponse::class.java
        )
    }

    fun configListremotes(): ListRemotesResponse {
        return performRcCall(
            "config/listremotes",
            NoParamRcOpParam(),
            ListRemotesResponse::class.java
        )
    }

    fun configDump(): Map<String, ConfigDumpRemote> {
        return performRcCall(
            "config/dump",
            NoParamRcOpParam(),
            object : TypeReference<Map<String, ConfigDumpRemote>>() {
            }
        )
    }

    @Throws(RcdIOException::class)
    fun isOnline() {
        performRcCall("rc/noopauth", NoParamRcOpParam(), EmptyOkResponse::class.java)
    }

    fun sync(srcFs: String, dstFs: String, handler: JobStatusHandler) {
        val response = performRcCall(
            "sync/sync",
            SyncRcOpParam(srcFs, dstFs),
            JobIdResponse::class.java
        )
        jobsHandlers.append(response.jobid, handler)
        pendingJobs.add(response.jobid)
    }

    fun copy(srcFs: String, dstFs: String, handler: JobStatusHandler) {
        val response = performRcCall(
            "sync/copy",
            CopyRcOpParam(srcFs, dstFs),
            JobIdResponse::class.java
        )
        jobsHandlers.append(response.jobid, handler)
        pendingJobs.add(response.jobid)
    }

    fun copyFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: JobStatusHandler
    ) {
        val srcFs = remoteNameAsFs(srcRemoteName)
        val dstFs = remoteNameAsFs(dstRemoteName)
        val srcPath = pathAsPath(srcRemoteName, srcPath)
        val dstPath = pathAsPath(dstRemoteName, dstPath)
        val response = performRcCall(
            "operations/copyfile",
            CopyFileRcOpParam(srcPath, srcFs, dstPath, dstFs),
            JobIdResponse::class.java
        )
        jobsHandlers.append(response.jobid, handler)
        pendingJobs.add(response.jobid)
    }

    fun move(srcFs: String, dstFs: String, handler: JobStatusHandler) {
        val response = performRcCall(
            "sync/move",
            MoveRcOpParam(srcFs, dstFs, false),
            JobIdResponse::class.java
        )
        jobsHandlers.append(response.jobid, handler)
        pendingJobs.add(response.jobid)
    }

    fun list(remoteName: String, path: String): Array<ListItem>? {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        val response = performRcCall(
            "operations/list",
            ListRcOpParam(fs, path),
            ListRcOpResponse::class.java
        )
        return response.list
    }

    fun getJobStatus(jobId: Int): JobStatusResponse {
        return performRcCall(
            "job/status",
            JobStatusRcOpParam(jobId),
            JobStatusResponse::class.java
        )
    }

    fun listJobs(): JobListResponse {
        return performRcCall("job/list", NoParamRcOpParam(), JobListResponse::class.java)
    }

    fun getStorageUsage(remoteName: String): AboutResponse {
        return performRcCall(
            "operations/about",
            AboutRcOpParam(remoteNameAsFs(remoteName)),
            AboutResponse::class.java
        )
    }

    // TODO: figure out how this works - docu unclear!
    fun delete(fs: String) {
        performRcCall("operations/delete", DeleteRcOpParam(fs), EmptyOkResponse::class.java)
    }

    fun deleteFile(remoteName: String, path: String, handler: JobStatusHandler) {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        val response = performRcCall(
            "operations/deletefile",
            DeleteFileRcOpParam(fs, path),
            JobIdResponse::class.java
        )
        jobsHandlers.append(response.jobid, handler)
        pendingJobs.add(response.jobid)
    }

    fun purge(remoteName: String, path: String, handler: JobStatusHandler) {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        val response = performRcCall(
            "operations/purge",
            PurgeRcOpParam(fs, path),
            JobIdResponse::class.java
        )
        jobsHandlers.append(response.jobid, handler)
        pendingJobs.add(response.jobid)
    }

    fun getFsInfo(remoteName: String): FsInfoRcOpResponse {
        val fs = remoteNameAsFs(remoteName)
        return performRcCall(
            "operations/fsinfo",
            FsInfoRcOpParam(fs),
            FsInfoRcOpResponse::class.java
        )
    }

    fun mkDir(remoteName: String, path: String) {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        performRcCall("operations/mkdir", MkDirRcOpParam(fs, path), EmptyOkResponse::class.java)
    }

    fun moveFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: JobStatusHandler
    ) {
        val srcFs = remoteNameAsFs(srcRemoteName)
        val srcRemote = pathAsPath(srcRemoteName, srcPath)
        val dstFs = remoteNameAsFs(dstRemoteName)
        val dstRemote = pathAsPath(dstRemoteName, dstPath)
        val response = performRcCall(
            "operations/movefile",
            MoveFileRcOpParam(srcFs, srcRemote, dstFs, dstRemote),
            JobIdResponse::class.java
        )
        pendingJobs.add(response.jobid)
        jobsHandlers.append(response.jobid, handler)
    }

    fun getPublicLink(remoteName: String, path: String): String? {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        val response = performRcCall(
            "operations/publiclink",
            PublicLinkRcOpParam(fs, path),
            PublicLinkRcOpResponse::class.java
        )
        return response.url
    }

    fun rmDir(remoteName: String, path: String) {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        performRcCall("operations/rmdir", RmDirRcOpParam(fs, path), EmptyOkResponse::class.java)
    }

    fun rmDirs(remoteName: String, path: String) {
        val fs = remoteNameAsFs(remoteName)
        val path = pathAsPath(remoteName, path)
        performRcCall("operations/rmdirs", RmDirsRcOpParam(fs, path), EmptyOkResponse::class.java)
    }

    ///
    /// Operation Parameter Classes
    ///

    private class NoParamRcOpParam : RcOpParam

    private class CacheExpireRcOpParam(
        @JvmField var remote: String,
        @JvmField var withData: Boolean
    ) : RcOpParam

    private class CacheFetchRcOpParam(
        @JvmField var chunks: String,
        @JvmField var file: String
    ) : RcOpParam

    private class ConfigCreateRcOpParam(
        @JvmField var name: String,
        @JvmField var type: String,
        @JvmField var parameters: HashMap<String, String>
    ) : RcOpParam

    private class ConfigDeleteRcOpParam(@JvmField var name: String) : RcOpParam

    private class ConfigGetRcOpParam(@JvmField var name: String) : RcOpParam

    private class SyncRcOpParam(
        @JvmField var srcFs: String,
        @JvmField var dstFs: String
    ) : RcOpParam {
        @JvmField
        var _async = true
    }

    private class CopyRcOpParam(
        @JvmField var srcFs: String,
        @JvmField var dstFs: String
    ) : RcOpParam {
        @JvmField
        var _async = true
    }

    private class CopyFileRcOpParam(
        @JvmField var srcRemote: String,
        @JvmField var srcFs: String,
        @JvmField var dstRemote: String,
        @JvmField var dstFs: String
    ) : RcOpParam {
        @JvmField
        var _async = true
    }

    private class CopyUrlRcOpParam(
        @JvmField var fs: String,
        @JvmField var remote: String,
        @JvmField var url: String
    ) : RcOpParam {
        @JvmField
        var _async = true
    }

    private class MoveRcOpParam(
        @JvmField var srcFs: String,
        @JvmField var dstFs: String,
        @JvmField var deleteEmptySrcDirs: Boolean
    ) : RcOpParam {
        @JvmField
        var _async = true
    }

    private class MoveFileRcOpParam(
        @JvmField var srcFs: String,
        @JvmField var srcRemote: String,
        @JvmField var dstFs: String,
        @JvmField var dstRemote: String
    ) : RcOpParam {
        @JvmField
        var _async = true
    }

    // TODO: doc unclear
    private class DeleteRcOpParam(@JvmField var fs: String) : RcOpParam

    private class DeleteFileRcOpParam(
        @JvmField var fs: String,
        @JvmField var remote: String
    ) : RcOpParam {
        @JvmField
        var _async = true
    }

    private class FsInfoRcOpParam(@JvmField var fs: String) : RcOpParam

    private class ListRcOpParam(
        @JvmField var fs: String,
        @JvmField var remote: String
    ) : RcOpParam

    private class MkDirRcOpParam(
        @JvmField var fs: String,
        @JvmField var remote: String
    ) : RcOpParam

    private class RmDirRcOpParam(
        @JvmField var fs: String,
        @JvmField var remote: String
    ) : RcOpParam

    private class PurgeRcOpParam(
        @JvmField var fs: String,
        @JvmField var remote: String
    ) : RcOpParam {
        @JvmField
        var _async = true
    }

    private class RmDirsRcOpParam(
        @JvmField var fs: String,
        @JvmField var remote: String,
        @JvmField var leaveRoot: Boolean = false
    ) : RcOpParam

    private class PublicLinkRcOpParam(
        @JvmField var fs: String,
        @JvmField var remote: String
    ) : RcOpParam

    private class JobStatusRcOpParam(@JvmField var jobid: Int) : RcOpParam

    private class JobStopRcOpParam(@JvmField var jobid: Int) : RcOpParam

    private class AboutRcOpParam(@JvmField var fs: String) : RcOpParam

    private class CleanupRcOpParam(@JvmField var fs: String) : RcOpParam

    /**
     * Marker interface for RC Parameters
     */
    private interface RcOpParam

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

        open fun getError(): String? {
            return error!!.getError()
        }
    }

    open class RcdIOException(private val exception: IOException) : RcdOpException() {
        override fun getError(): String {
            return exception.javaClass.simpleName + ": " + exception.message
        }
    }

    ///
    /// Operation Response DTOs
    ///
    open class GenericResponse

    @JsonIgnoreProperties(ignoreUnknown = true)
    private class EmptyOkResponse : GenericResponse(), RcOpResponse

    @JsonIgnoreProperties(ignoreUnknown = true)
    class ErrorResponse : GenericResponse(), RcOpResponse {

        @JvmField
        @field:JsonProperty("error")
        var error: String? = null

        @JvmField
        @field:JsonProperty("path")
        var operation: String? = null

        @JvmField
        @field:JsonProperty("status")
        var status: Int = 0

        fun getError(): String? {
            return error
        }

        fun getOperation(): String? {
            return operation
        }

        fun getStatus(): Int {
            return status
        }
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
    //	"duration": 0.514823698,
    //	"endTime": "2021-05-11T22:21:41.780060917Z",
    //	"error": "mkdir /Alarms: read-only file system",
    //	"finished": true,
    //	"group": "job/1",
    //	"id": 1,
    //	"output": {},
    //	"startTime": "2021-05-11T22:21:41.265237323Z",
    //	"success": false
    //}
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
