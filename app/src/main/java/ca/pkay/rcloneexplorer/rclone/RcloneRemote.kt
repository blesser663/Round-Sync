package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.ArrayList
import java.util.HashSet

private const val REMOTE_CATALOG_TIMEOUT_MILLIS = 5_000L
private const val REMOTE_CATALOG_TAG = "RcloneRemote"

private sealed interface WrapperStep {
    object Complete : WrapperStep

    object LocalPath : WrapperStep

    object Invalid : WrapperStep

    data class Next(
        val remoteName: String,
    ) : WrapperStep
}

private fun findRemoteJSON(
    remotesJSON: JSONObject,
    remoteName: String,
): JSONObject? {
    val iterator = remotesJSON.keys()
    while (iterator.hasNext()) {
        val key = iterator.next()
        if (key != remoteName) {
            continue
        }
        return try {
            JSONObject(remotesJSON.get(key).toString())
        } catch (e: JSONException) {
            FLog.e(REMOTE_CATALOG_TAG, "getRemoteType: error decoding remote type", e)
            null
        }
    }
    return null
}

private fun wrapperStep(
    remoteItem: RemoteItem,
    remoteJSON: JSONObject,
    remainingDepth: Int,
): WrapperStep {
    val type = remoteJSON.optString("type")
    return when {
        type.trim().isEmpty() -> {
            WrapperStep.Invalid
        }

        type == "crypt" || type == "alias" || type == "cache" -> {
            when (type) {
                "crypt" -> remoteItem.setIsCrypt(true)
                "alias" -> remoteItem.setIsAlias(true)
                "cache" -> remoteItem.setIsCache(true)
            }
            wrapperTargetStep(remoteJSON, remainingDepth)
        }

        else -> {
            remoteItem.setType(type)
            WrapperStep.Complete
        }
    }
}

private fun wrapperTargetStep(
    remoteJSON: JSONObject,
    remainingDepth: Int,
): WrapperStep {
    val target = remoteJSON.optString("remote")
    return when {
        remainingDepth <= 0 -> {
            FLog.e(REMOTE_CATALOG_TAG, "getRemoteType: remote wrapper chain too deep")
            WrapperStep.Invalid
        }

        target.trim().isEmpty() ||
            (!target.contains(":") && !target.startsWith("/")) -> {
            WrapperStep.Invalid
        }

        target.startsWith("/") -> {
            WrapperStep.LocalPath
        }

        else -> {
            WrapperStep.Next(target.substringBefore(':'))
        }
    }
}

/** Remote catalog, metadata, quota and provider discovery. */
@Suppress("TooManyFunctions")
internal class RcloneRemote(
    private val context: Context,
    private val runner: RcloneProcessRunner,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val providerCache = ProviderCache(context)
    private val providerLoadMutex = Mutex()
    private val catalogLoader =
        RemoteCatalogLoader(
            context,
            runner,
            remoteTypeResolver = { remotesJSON, remoteItem, remoteName, maxDepth ->
                getRemoteType(remotesJSON, remoteItem, remoteName, maxDepth)
            },
        )

    val remotes: List<RemoteItem> get() = catalogLoader.remotes

    /**
     * Failure-aware catalog lookup for background tasks that must not guess when the
     * catalog cannot be read or is only partially valid.
     */
    suspend fun lookupRemote(remoteName: String?): RemoteLookupResult = catalogLoader.lookupRemote(remoteName)

    /**
     * Cancellable, bounded catalog load for UI callers that must not block on the
     * synchronous [remotes] property. Times out and destroys the child process on expiry.
     */
    suspend fun loadRemotesCancellable(timeoutMillis: Long = REMOTE_CATALOG_TIMEOUT_MILLIS): RemoteCatalogResult =
        catalogLoader.loadRemotes(timeoutMillis)

    /**
     * Cancellable, bounded catalog check for UI callers that must not block on the
     * synchronous [remotes] property. Times out and destroys the child process on expiry.
     */
    suspend fun hasRemotes(timeoutMillis: Long = REMOTE_CATALOG_TIMEOUT_MILLIS): Boolean =
        when (val result = loadRemotesCancellable(timeoutMillis)) {
            is RemoteCatalogResult.Success -> result.remotes.isNotEmpty()
            is RemoteCatalogResult.Failure -> false
        }

    fun getRemoteItemFromName(remoteName: String?): RemoteItem? = remotes.firstOrNull { it.name == remoteName }

    private fun getRemoteType(
        remotesJSON: JSONObject,
        remoteItem: RemoteItem,
        remoteName: String,
        maxDepth: Int,
    ): RemoteItem? {
        var currentName = remoteName
        var remainingDepth = maxDepth
        val visited = HashSet<String>()
        var resolved: RemoteItem? = null
        var complete = false
        while (!complete) {
            if (!visited.add(currentName)) {
                FLog.e(TAG, "getRemoteType: cyclic remote reference involving '$currentName'")
                complete = true
                continue
            }
            val remoteJSON = findRemoteJSON(remotesJSON, currentName)
            if (remoteJSON == null) {
                complete = true
                continue
            }
            when (val step = wrapperStep(remoteItem, remoteJSON, remainingDepth)) {
                WrapperStep.Complete -> {
                    resolved = remoteItem
                    complete = true
                }

                WrapperStep.LocalPath -> {
                    remoteItem.setType("local")
                    remoteItem.setIsPathAlias(true)
                    resolved = remoteItem
                    complete = true
                }

                WrapperStep.Invalid -> {
                    complete = true
                }

                is WrapperStep.Next -> {
                    currentName = step.remoteName
                    remainingDepth--
                }
            }
        }
        return resolved
    }

    /**
     * Runs an interactive reconnect and its config-file transaction together so the process
     * cannot rewrite the configuration while backup import, settings writes, local alias
     * reconciliation or another config writer is in flight. A newer reconnect supersedes any
     * active attempt by cancelling its coroutine and destroying its process so its transaction
     * can be released.
     *
     * The transaction is deliberately held for the full process lifetime, including interactive
     * OAuth waits, because rclone may rewrite the configuration when authorization completes.
     * Callers must keep unrelated UI work (building recipes, showing messages) outside [block],
     * and [block] must suspend cooperatively and use cancellation-aware waits (for example
     * [kotlinx.coroutines.runInterruptible]) so a superseded or cancelled attempt releases the
     * transaction promptly.
     */
    internal suspend fun <T> reconnectRemote(
        remoteItem: RemoteItem,
        onTransactionWait: (() -> Unit)? = null,
        block: suspend (Process) -> T,
    ): T? = reconnectCoordinator.reconnectRemote(remoteItem, onTransactionWait, block)

    private val reconnectCoordinator =
        ReconnectTransactionCoordinator { remoteItem -> startReconnectRemote(remoteItem) }

    private fun startReconnectRemote(remoteItem: RemoteItem): Process? {
        val remoteName = remoteItem.name + ':'
        val command = runner.createCommand("config", "reconnect", remoteName)
        return try {
            runner.stream(command, runner.getRcloneEnv())
        } catch (e: IOException) {
            null
        }
    }

    fun aboutRemote(remoteItem: RemoteItem): AboutResult {
        val remoteName = remoteItem.name + ':'
        val command = runner.createCommand("about", "--json", remoteName)
        val aboutJSON: JSONObject
        try {
            val output = runner.capture(command, runner.getRcloneEnv())
            if (!output.accepted()) {
                FLog.e(TAG, "aboutRemote: rclone error, exit(%d)", output.code)
                runner.logDiagnostic(output)
                return AboutResult()
            }
            aboutJSON = JSONObject(output.text)
        } catch (e: IOException) {
            FLog.e(TAG, "aboutRemote: unexpected error", e)
            return AboutResult()
        } catch (e: InterruptedException) {
            FLog.e(TAG, "aboutRemote: unexpected error", e)
            return AboutResult()
        } catch (e: JSONException) {
            FLog.e(TAG, "aboutRemote: unexpected error", e)
            return AboutResult()
        }
        return try {
            AboutResult(
                if (aboutJSON.opt("used") != null) aboutJSON.getLong("used") else -1L,
                if (aboutJSON.opt("total") != null) aboutJSON.getLong("total") else -1L,
                if (aboutJSON.opt("free") != null) aboutJSON.getLong("free") else -1L,
                if (aboutJSON.opt("trashed") != null) aboutJSON.getLong("trashed") else -1L,
            )
        } catch (e: JSONException) {
            FLog.e(TAG, "aboutRemote: JSON format error ", e)
            AboutResult()
        }
    }

    @get:Throws(JSONException::class)
    val providers: ArrayList<Provider>
        get() = getProviders(false)

    @Throws(JSONException::class)
    fun getProviders(silent: Boolean): ArrayList<Provider> = loadProvidersBlocking(silent).providers

    @Throws(JSONException::class)
    private fun loadProvidersBlocking(silent: Boolean): ProviderLoadResult =
        if (providerCache.exists()) {
            readCachedProvidersBlocking()
        } else {
            captureProvidersBlocking().fold(
                onSuccess = { processCommandOutputBlocking(it, silent) },
                onFailure = { captureFailure(it as Exception) },
            )
        }

    private fun captureProvidersBlocking(): Result<ProcessExecutor.Output> {
        val command = runner.createCommand("config", "providers")
        return try {
            Result.success(runner.capture(command, runner.getRcloneEnv()))
        } catch (e: IOException) {
            Result.failure(e)
        } catch (e: InterruptedException) {
            Result.failure(e)
        }
    }

    @Throws(JSONException::class)
    private fun processCommandOutputBlocking(
        output: ProcessExecutor.Output,
        silent: Boolean,
    ): ProviderLoadResult {
        if (!output.accepted()) {
            runner.logDiagnostic(output)
            return ProviderLoadResult(
                providers = ArrayList(),
                failure = ProviderLoadFailure.COMMAND_FAILED,
                notifyUser = !silent,
            )
        }
        return parseProviderJsonBlocking(output.text).fold(
            onSuccess = { writeAndParseCachedProvidersBlocking(it) },
            onFailure = { captureFailure(it as JSONException) },
        )
    }

    private fun parseProviderJsonBlocking(text: String): Result<JSONArray> =
        try {
            Result.success(JSONArray(text))
        } catch (e: JSONException) {
            Result.failure(e)
        }

    private fun writeAndParseCachedProvidersBlocking(remotesJSON: JSONArray): ProviderLoadResult =
        try {
            providerCache.writeJson(remotesJSON)
            ProviderLoadResult(providers = parseProviderList(remotesJSON))
        } catch (e: IOException) {
            FLog.e(TAG, "Could not save providers to cache!", e)
            ProviderLoadResult(
                providers = ArrayList(),
                failure = ProviderLoadFailure.CACHE_WRITE_FAILED,
                cause = e,
            )
        }

    private fun readCachedProvidersBlocking(): ProviderLoadResult =
        try {
            ProviderLoadResult(providers = parseProviderList(providerCache.readJson()))
        } catch (e: IOException) {
            FLog.e(
                TAG,
                "Could not read cached providers, but the file exists! Please clear your app cache.",
                e,
            )
            ProviderLoadResult(
                providers = ArrayList(),
                failure = ProviderLoadFailure.CACHE_READ_FAILED,
                cause = e,
            )
        }

    private fun captureFailure(cause: Exception): ProviderLoadResult {
        FLog.e(TAG, "getRemotes: error retrieving remotes", cause)
        return ProviderLoadResult(
            providers = ArrayList(),
            failure = ProviderLoadFailure.CAPTURE_FAILED,
            cause = cause,
        )
    }

    /**
     * Loads the provider catalog and its cache off the caller's dispatcher, using a
     * cancellable rclone invocation. User-visible failures are reported to callers through
     * [ProviderLoadResult.notifyUser] instead of showing toasts from this data layer.
     */
    @Throws(JSONException::class)
    suspend fun loadProviders(silent: Boolean = false): ProviderLoadResult =
        providerLoadMutex.withLock {
            withContext(ioDispatcher) {
                currentCoroutineContext().ensureActive()
                if (providerCache.exists()) {
                    return@withContext readCachedProvidersCancellable()
                }
                val command = runner.createCommand("config", "providers")
                val output =
                    try {
                        runner.captureCancellable(command, runner.getRcloneEnv())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        return@withContext captureFailure(e)
                    } catch (e: InterruptedException) {
                        return@withContext captureFailure(e)
                    }
                currentCoroutineContext().ensureActive()
                if (!output.accepted()) {
                    runner.logDiagnostic(output)
                    return@withContext ProviderLoadResult(
                        providers = ArrayList(),
                        failure = ProviderLoadFailure.COMMAND_FAILED,
                        notifyUser = !silent,
                    )
                }
                val remotesJSON =
                    try {
                        JSONArray(output.text)
                    } catch (e: JSONException) {
                        return@withContext captureFailure(e)
                    }
                writeAndParseCachedProvidersCancellable(remotesJSON)
            }
        }

    private suspend fun writeAndParseCachedProvidersCancellable(remotesJSON: JSONArray): ProviderLoadResult =
        try {
            providerCache.writeJson(remotesJSON)
            currentCoroutineContext().ensureActive()
            ProviderLoadResult(providers = parseProviderList(remotesJSON))
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            FLog.e(TAG, "Could not save providers to cache!", e)
            ProviderLoadResult(
                providers = ArrayList(),
                failure = ProviderLoadFailure.CACHE_WRITE_FAILED,
                cause = e,
            )
        }

    private suspend fun readCachedProvidersCancellable(): ProviderLoadResult =
        try {
            val remotesJSON = providerCache.readJson()
            currentCoroutineContext().ensureActive()
            ProviderLoadResult(providers = parseProviderList(remotesJSON))
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            FLog.e(
                TAG,
                "Could not read cached providers, but the file exists! Please clear your app cache.",
                e,
            )
            ProviderLoadResult(
                providers = ArrayList(),
                failure = ProviderLoadFailure.CACHE_READ_FAILED,
                cause = e,
            )
        }

    @Suppress("UNCHECKED_CAST")
    private fun <T> unsafeNull(): T = null as T

    @Throws(JSONException::class)
    fun getProvider(name: String?): Provider {
        for (provider in providers) {
            if (provider.name == name) {
                return provider
            }
        }
        return unsafeNull()
    }

    private companion object {
        const val TAG = "RcloneRemote"
    }
}

internal sealed interface RemoteCatalogResult {
    data class Success(
        val remotes: List<RemoteItem>,
    ) : RemoteCatalogResult

    data class Failure(
        val reason: String,
        val cause: Throwable? = null,
    ) : RemoteCatalogResult
}

internal sealed interface RemoteLookupResult {
    data class Found(
        val remote: RemoteItem,
    ) : RemoteLookupResult

    object Missing : RemoteLookupResult

    data class Failure(
        val reason: String,
        val cause: Throwable? = null,
    ) : RemoteLookupResult
}

class AboutResult {
    private val usedValue: Long
    private val totalValue: Long
    private val freeValue: Long
    private val trashedValue: Long
    private var failed = false

    constructor(used: Long, total: Long, free: Long, trashed: Long) {
        usedValue = used
        totalValue = total
        freeValue = free
        trashedValue = trashed
        failed = false
    }

    constructor() : this(-1L, -1L, -1L, -1L) {
        failed = true
    }

    val used: Long get() = usedValue
    val total: Long get() = totalValue
    val free: Long get() = freeValue
    val trashed: Long get() = trashedValue

    fun hasFailed(): Boolean = failed
}
