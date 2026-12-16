package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rclone.Provider
import ca.pkay.rcloneexplorer.util.FLog
import es.dmoral.toasty.Toasty
import io.github.x0b.safdav.file.SafConstants
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileWriter
import java.io.IOException
import java.nio.charset.Charset
import java.util.ArrayList
import java.util.HashSet

private const val REMOTE_CATALOG_TAG = "RcloneRemote"
private const val REMOTE_CATALOG_TIMEOUT_MILLIS = 5_000L

private sealed interface RemoteCatalogLoad {
    data class Success(
        val remotes: List<RemoteItem>,
        val issues: List<RemoteCatalogIssue>,
        val structurallyIncomplete: Boolean = false,
    ) : RemoteCatalogLoad

    data class Failure(
        val reason: String,
        val cause: Throwable? = null,
    ) : RemoteCatalogLoad
}

private data class RemoteCatalogIssue(
    val key: String,
    val message: String,
    val cause: Throwable? = null,
)

private sealed interface CatalogDump {
    data class Text(
        val json: String,
    ) : CatalogDump

    data class Failure(
        val failure: RemoteCatalogLoad.Failure,
    ) : CatalogDump
}

private sealed interface EntryParse {
    data class Success(
        val remote: RemoteItem,
    ) : EntryParse

    data class Invalid(
        val message: String,
    ) : EntryParse

    data class Malformed(
        val cause: JSONException,
    ) : EntryParse
}

private sealed interface WrapperStep {
    object Complete : WrapperStep

    object LocalPath : WrapperStep

    object Invalid : WrapperStep

    data class Next(
        val remoteName: String,
    ) : WrapperStep
}

private fun lookupInCatalog(
    catalog: RemoteCatalogLoad.Success,
    remoteName: String,
): RemoteLookupResult =
    if (catalog.structurallyIncomplete) {
        val reason =
            "remote catalog parse was incomplete: " +
                catalog.issues.joinToString("; ") { "${it.key}: ${it.message}" }
        FLog.e(REMOTE_CATALOG_TAG, "lookupRemote: $reason")
        RemoteLookupResult.Failure(reason)
    } else {
        val targetIssue = catalog.issues.firstOrNull { it.key == remoteName }
        if (targetIssue != null) {
            val reason = "remote '$remoteName' is invalid: ${targetIssue.message}"
            FLog.e(REMOTE_CATALOG_TAG, "lookupRemote: $reason", targetIssue.cause)
            RemoteLookupResult.Failure(reason, targetIssue.cause)
        } else {
            catalog.remotes
                .firstOrNull { it.name == remoteName }
                ?.let { RemoteLookupResult.Found(it) }
                ?: RemoteLookupResult.Missing
        }
    }

private fun captureFailure(
    message: String,
    e: Exception,
): CatalogDump {
    FLog.e(REMOTE_CATALOG_TAG, message, e)
    val reason =
        if (e is InterruptedException) {
            "remote catalog lookup was interrupted"
        } else {
            "could not run rclone config dump"
        }
    return CatalogDump.Failure(RemoteCatalogLoad.Failure(reason, e))
}

private fun applyPins(
    remote: RemoteItem,
    pinnedRemotes: Set<String>?,
    favoriteRemotes: Set<String>?,
): RemoteItem {
    if (pinnedRemotes!!.contains(remote.name)) remote.pin(true)
    if (favoriteRemotes!!.contains(remote.name)) remote.setDrawerPinned(true)
    return remote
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

@Suppress("TooManyFunctions")
private class RemoteCatalogLoader(
    private val context: Context,
    private val runner: RcloneProcessRunner,
    private val remoteTypeResolver: (JSONObject, RemoteItem, String, Int) -> RemoteItem?,
) {
    val remotes: List<RemoteItem>
        get() =
            when (val catalog = loadCatalog(notifyErrors = true)) {
                is RemoteCatalogLoad.Success -> catalog.remotes
                is RemoteCatalogLoad.Failure -> ArrayList()
            }

    suspend fun lookupRemote(remoteName: String?): RemoteLookupResult =
        if (remoteName.isNullOrEmpty()) {
            RemoteLookupResult.Missing
        } else {
            when (val catalog = loadCatalogCancellable(notifyErrors = false)) {
                is RemoteCatalogLoad.Failure -> {
                    FLog.e(
                        REMOTE_CATALOG_TAG,
                        "lookupRemote: failed to load remote catalog for '$remoteName': ${catalog.reason}",
                        catalog.cause,
                    )
                    RemoteLookupResult.Failure(catalog.reason, catalog.cause)
                }

                is RemoteCatalogLoad.Success -> {
                    lookupInCatalog(catalog, remoteName)
                }
            }
        }

    private fun loadCatalog(notifyErrors: Boolean): RemoteCatalogLoad =
        when (val dump = captureDump(notifyErrors)) {
            is CatalogDump.Failure -> dump.failure
            is CatalogDump.Text -> parseCatalog(dump.json, notifyErrors)
        }

    internal suspend fun loadCatalogCancellable(notifyErrors: Boolean): RemoteCatalogLoad =
        when (val dump = captureDumpCancellable(notifyErrors)) {
            is CatalogDump.Failure -> dump.failure
            is CatalogDump.Text -> parseCatalog(dump.json, notifyErrors)
        }

    suspend fun loadRemotes(timeoutMillis: Long): RemoteCatalogResult {
        val catalog =
            withTimeoutOrNull(timeoutMillis) {
                loadCatalogCancellable(notifyErrors = false)
            } ?: return RemoteCatalogResult.Failure("remote catalog lookup timed out")
        return when (catalog) {
            is RemoteCatalogLoad.Failure -> {
                RemoteCatalogResult.Failure(catalog.reason, catalog.cause)
            }

            is RemoteCatalogLoad.Success -> {
                if (catalog.structurallyIncomplete) {
                    RemoteCatalogResult.Failure(
                        "remote catalog parse was incomplete: " +
                            catalog.issues.joinToString("; ") { "${it.key}: ${it.message}" },
                    )
                } else {
                    RemoteCatalogResult.Success(catalog.remotes)
                }
            }
        }
    }

    private fun captureDump(notifyErrors: Boolean): CatalogDump =
        try {
            outputToDump(
                runner.capture(runner.createCommand("config", "dump")),
                notifyErrors,
            )
        } catch (e: IOException) {
            captureFailure("getRemotes: error retrieving remotes", e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            captureFailure("getRemotes: error retrieving remotes", e)
        }

    private suspend fun captureDumpCancellable(notifyErrors: Boolean): CatalogDump =
        try {
            outputToDump(
                runner.captureCancellable(runner.createCommand("config", "dump")),
                notifyErrors,
            )
        } catch (e: IOException) {
            captureFailure("getRemotes: error retrieving remotes", e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            captureFailure("getRemotes: error retrieving remotes", e)
        }

    private fun outputToDump(
        output: ProcessExecutor.Output,
        notifyErrors: Boolean,
    ): CatalogDump =
        if (output.accepted()) {
            CatalogDump.Text(output.text)
        } else {
            showErrorToast(notifyErrors, context.getString(R.string.error_getting_remotes))
            CatalogDump.Failure(
                RemoteCatalogLoad.Failure("rclone config dump exited with ${output.code}"),
            )
        }

    private fun parseCatalog(
        json: String,
        notifyErrors: Boolean,
    ): RemoteCatalogLoad {
        val remotesJSON =
            try {
                JSONObject(json)
            } catch (e: JSONException) {
                FLog.e(REMOTE_CATALOG_TAG, "getRemotes: error retrieving remotes", e)
                return RemoteCatalogLoad.Failure("rclone config dump was not valid JSON", e)
            }
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val pinnedRemotes =
            sharedPreferences.getStringSet(
                context.getString(R.string.shared_preferences_pinned_remotes),
                HashSet(),
            )
        val favoriteRemotes =
            sharedPreferences.getStringSet(
                context.getString(R.string.shared_preferences_drawer_pinned_remotes),
                HashSet(),
            )
        val remoteItemList = ArrayList<RemoteItem>()
        val issues = ArrayList<RemoteCatalogIssue>()
        val iterator = remotesJSON.keys()
        var malformed = false
        while (iterator.hasNext() && !malformed) {
            val key = iterator.next()
            when (val parsed = parseEntry(remotesJSON, key, notifyErrors)) {
                is EntryParse.Success -> {
                    remoteItemList.add(applyPins(parsed.remote, pinnedRemotes, favoriteRemotes))
                }

                is EntryParse.Invalid -> {
                    issues.add(RemoteCatalogIssue(key, parsed.message))
                }

                is EntryParse.Malformed -> {
                    issues.add(RemoteCatalogIssue(key, "malformed remote configuration", parsed.cause))
                    malformed = true
                }
            }
        }
        return if (malformed) {
            RemoteCatalogLoad.Success(emptyList(), issues, structurallyIncomplete = true)
        } else {
            RemoteCatalogLoad.Success(remoteItemList, issues)
        }
    }

    private fun parseEntry(
        remotesJSON: JSONObject,
        key: String,
        notifyErrors: Boolean,
    ): EntryParse {
        val remoteJSON =
            try {
                JSONObject(remotesJSON.get(key).toString())
            } catch (e: JSONException) {
                FLog.e(REMOTE_CATALOG_TAG, "getRemotes: error decoding remotes", e)
                return EntryParse.Malformed(e)
            }
        return parseValidEntry(remotesJSON, key, remoteJSON, notifyErrors)
    }

    private fun parseValidEntry(
        remotesJSON: JSONObject,
        key: String,
        remoteJSON: JSONObject,
        notifyErrors: Boolean,
    ): EntryParse {
        var type = remoteJSON.optString("type")
        if (type.trim().isEmpty()) {
            showErrorToast(
                notifyErrors,
                context.resources.getString(R.string.error_retrieving_remote, key),
            )
            return EntryParse.Invalid("missing remote type")
        }
        if (type == "webdav" && remoteJSON.optString("url").startsWith(SafConstants.SAF_REMOTE_URL)) {
            type = SafConstants.SAF_REMOTE_NAME
        }
        val baseRemote = RemoteItem(key, type)
        val wrapped = type == "crypt" || type == "alias" || type == "cache"
        val resolved = if (wrapped) remoteTypeResolver(remotesJSON, baseRemote, key, 8) else baseRemote
        return if (resolved == null) {
            showErrorToast(
                notifyErrors,
                context.resources.getString(R.string.error_retrieving_remote, key),
            )
            EntryParse.Invalid("invalid $type remote configuration")
        } else {
            EntryParse.Success(resolved)
        }
    }

    private fun showErrorToast(
        notifyErrors: Boolean,
        message: String,
    ) {
        if (!notifyErrors) return
        Handler(Looper.getMainLooper()).post {
            Toasty
                .error(context, message, Toast.LENGTH_SHORT, true)
                .show()
        }
    }
}

/** Remote catalog, metadata, quota and provider discovery. */
@Suppress("TooManyFunctions")
internal class RcloneRemote(
    private val context: Context,
    private val runner: RcloneProcessRunner,
) {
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
    fun getProviders(silent: Boolean): ArrayList<Provider> {
        val remotesJSON: JSONArray
        val versionCode = BuildConfig.VERSION_CODE
        val file = File(context.cacheDir, "rclone.provider.$versionCode")
        if (!file.exists()) {
            val command = runner.createCommand("config", "providers")
            try {
                val output = runner.capture(command, runner.getRcloneEnv())
                if (!output.accepted()) {
                    if (!silent) {
                        Toasty
                            .error(
                                context,
                                context.getString(R.string.error_getting_remotes),
                                Toast.LENGTH_SHORT,
                                true,
                            ).show()
                    }
                    runner.logDiagnostic(output)
                    return ArrayList()
                }
                remotesJSON = JSONArray(output.text)
            } catch (e: IOException) {
                FLog.e(TAG, "getRemotes: error retrieving remotes", e)
                return ArrayList()
            } catch (e: InterruptedException) {
                FLog.e(TAG, "getRemotes: error retrieving remotes", e)
                return ArrayList()
            } catch (e: JSONException) {
                FLog.e(TAG, "getRemotes: error retrieving remotes", e)
                return ArrayList()
            }
            try {
                FileWriter(file.absoluteFile).use { fw ->
                    BufferedWriter(fw).use { bw ->
                        bw.write(remotesJSON.toString(4))
                    }
                }
            } catch (e: IOException) {
                Toasty
                    .error(
                        context,
                        context.getString(R.string.error_getting_remotes),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
                FLog.e(TAG, "Could not save providers to cache!", e)
                return ArrayList()
            }
        } else {
            val fileContent = StringBuilder()
            try {
                FileInputStream(file).use { inputstream ->
                    val buffer = ByteArray(8128)
                    var size = inputstream.read(buffer)
                    while (size != -1) {
                        fileContent.append(String(buffer, 0, size, Charset.defaultCharset()))
                        size = inputstream.read(buffer)
                    }
                }
            } catch (e: IOException) {
                Toasty
                    .error(
                        context,
                        context.getString(R.string.error_getting_remotes),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
                FLog.e(
                    TAG,
                    "Could not read cached providers, but the file exists! Please clear your app cache.",
                    e,
                )
                return ArrayList()
            }
            remotesJSON = JSONArray(fileContent.toString())
        }
        val providerItems = ArrayList<Provider>()
        for (i in 0 until remotesJSON.length()) {
            providerItems.add(Provider.newInstance(remotesJSON.getJSONObject(i)))
        }
        return providerItems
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
