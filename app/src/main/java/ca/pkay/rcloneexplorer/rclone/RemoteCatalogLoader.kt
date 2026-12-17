package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.util.FLog
import es.dmoral.toasty.Toasty
import io.github.x0b.safdav.file.SafConstants
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.ArrayList
import java.util.HashSet

private const val REMOTE_CATALOG_TAG = "RcloneRemote"

internal sealed interface RemoteCatalogLoad {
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

internal data class RemoteCatalogIssue(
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

@Suppress("TooManyFunctions")
internal class RemoteCatalogLoader(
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
