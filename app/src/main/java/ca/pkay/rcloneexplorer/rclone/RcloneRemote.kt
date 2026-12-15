package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import ca.pkay.rcloneexplorer.rclone.Provider
import ca.pkay.rcloneexplorer.util.FLog
import es.dmoral.toasty.Toasty
import io.github.x0b.safdav.file.SafConstants
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Remote catalog, metadata, quota and provider discovery. */
internal class RcloneRemote(
    private val context: Context,
    private val runner: RcloneProcessRunner,
) {
    val remotes: List<RemoteItem>
        get() {
            val command = runner.createCommand("config", "dump")
            val remotesJSON: JSONObject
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
            try {
                val output = runner.capture(command)
                if (!output.accepted()) {
                    Handler(Looper.getMainLooper()).post {
                        Toasty
                            .error(
                                context,
                                context.getString(R.string.error_getting_remotes),
                                Toast.LENGTH_SHORT,
                                true,
                            ).show()
                    }
                    return ArrayList()
                }
                remotesJSON = JSONObject(output.text)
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

            val remoteItemList = ArrayList<RemoteItem>()
            val iterator = remotesJSON.keys()
            while (iterator.hasNext()) {
                val key = iterator.next()
                try {
                    val remoteJSON = JSONObject(remotesJSON.get(key).toString())
                    var type = remoteJSON.optString("type")
                    if (type.trim().isEmpty()) {
                        Handler(Looper.getMainLooper()).post {
                            Toasty
                                .error(
                                    context,
                                    context.resources.getString(R.string.error_retrieving_remote, key),
                                    Toast.LENGTH_SHORT,
                                    true,
                                ).show()
                        }
                        continue
                    }
                    if (type == "webdav") {
                        val url = remoteJSON.optString("url")
                        if (url.startsWith(SafConstants.SAF_REMOTE_URL)) {
                            type = SafConstants.SAF_REMOTE_NAME
                        }
                    }

                    var newRemote = RemoteItem(key, type)
                    if (type == "crypt" || type == "alias" || type == "cache") {
                        val typedRemote = getRemoteType(remotesJSON, newRemote, key, 8)
                        if (typedRemote == null) {
                            Handler(Looper.getMainLooper()).post {
                                Toasty
                                    .error(
                                        context,
                                        context.resources.getString(R.string.error_retrieving_remote, key),
                                        Toast.LENGTH_SHORT,
                                        true,
                                    ).show()
                            }
                            continue
                        }
                        newRemote = typedRemote
                    }
                    if (pinnedRemotes!!.contains(newRemote.name)) {
                        newRemote.pin(true)
                    }
                    if (favoriteRemotes!!.contains(newRemote.name)) {
                        newRemote.setDrawerPinned(true)
                    }
                    remoteItemList.add(newRemote)
                } catch (e: JSONException) {
                    FLog.e(TAG, "getRemotes: error decoding remotes", e)
                    return ArrayList()
                }
            }
            return remoteItemList
        }

    fun getRemoteItemFromName(remoteName: String?): RemoteItem? = remotes.firstOrNull { it.name == remoteName }

    private fun getRemoteType(
        remotesJSON: JSONObject,
        remoteItem: RemoteItem,
        remoteName: String,
        maxDepth: Int,
    ): RemoteItem? {
        val iterator = remotesJSON.keys()
        while (iterator.hasNext()) {
            val key = iterator.next()
            if (key != remoteName) {
                continue
            }
            try {
                val remoteJSON = JSONObject(remotesJSON.get(key).toString())
                val type = remoteJSON.optString("type")
                if (type.trim().isEmpty()) {
                    return null
                }
                var recurse = true
                when (type) {
                    "crypt" -> remoteItem.setIsCrypt(true)
                    "alias" -> remoteItem.setIsAlias(true)
                    "cache" -> remoteItem.setIsCache(true)
                    else -> recurse = false
                }
                if (recurse && maxDepth > 0) {
                    var remote = remoteJSON.optString("remote")
                    if (remote.trim().isEmpty() || (!remote.contains(":") && !remote.startsWith("/"))) {
                        return null
                    }
                    if (remote.startsWith("/")) { // local remote
                        remoteItem.setType("local")
                        remoteItem.setIsPathAlias(true)
                        return remoteItem
                    } else {
                        val index = remote.indexOf(":")
                        remote = remote.substring(0, index)
                        return getRemoteType(remotesJSON, remoteItem, remote, maxDepth - 1)
                    }
                }
                remoteItem.setType(type)
                return remoteItem
            } catch (e: JSONException) {
                FLog.e(TAG, "getRemoteType: error decoding remote type", e)
            }
        }
        return null
    }

    private val activeReconnect = AtomicReference<Process?>()
    private val reconnectGeneration = AtomicLong()

    /**
     * Runs an interactive reconnect and its config-file transaction together so the process
     * cannot rewrite the configuration while backup import or settings writes are in flight.
     * A newer reconnect supersedes any active attempt so its transaction can be released.
     */
    suspend fun <T> reconnectRemote(
        remoteItem: RemoteItem,
        block: suspend (Process) -> T,
    ): T? {
        val generation = reconnectGeneration.incrementAndGet()
        activeReconnect.getAndSet(null)?.destroy()
        return ConfigFileCoordinator.withTransaction {
            currentCoroutineContext().ensureActive()
            if (reconnectGeneration.get() != generation) {
                return@withTransaction null
            }
            val process = startReconnectRemote(remoteItem) ?: return@withTransaction null
            activeReconnect.set(process)
            try {
                currentCoroutineContext().ensureActive()
                if (reconnectGeneration.get() != generation) {
                    return@withTransaction null
                }
                block(process)
            } finally {
                activeReconnect.compareAndSet(process, null)
                process.destroy()
            }
        }
    }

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
