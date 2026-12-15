package ca.pkay.rcloneexplorer.config

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.text.TextUtils
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

internal data class LocalAliasDescriptor(
    val id: String,
    val name: String,
    val path: String,
) {
    val createOptions: List<String> get() = listOf(id, "alias", "remote", path)
    val updateOptions: List<String> get() = listOf(id, "remote", path)
}

internal interface LocalAliasOperations {
    fun configOf(remoteId: String): Map<String, String>?

    fun createAlias(alias: LocalAliasDescriptor): Boolean

    fun updateAlias(alias: LocalAliasDescriptor): Boolean

    fun deleteAlias(remoteId: String): Boolean

    fun restoreAlias(
        remoteId: String,
        config: Map<String, String>,
    ): Boolean
}

private class LocalAliasRefreshException(
    message: String,
) : Exception(message)

/** Detects storage-volume changes and rebuilds generated local alias remotes. */
internal class LocalAliasManager(
    context: Context,
    private val operations: LocalAliasOperations,
    private val desiredAliasesProvider: () -> List<LocalAliasDescriptor>,
) {
    private val appContext = context.applicationContext

    constructor(context: Context, rclone: Rclone) : this(
        context,
        RcloneLocalAliasOperations(rclone),
        { scanLocalAliases(context.applicationContext) },
    )

    fun isRefreshRequired(): Boolean {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(appContext)
        val persisted =
            sharedPreferences.getString(
                appContext.getString(R.string.pref_key_accessible_storage_locations),
                null,
            )
        val externalVolumes = persisted?.split("|")?.toTypedArray()
        val current = accessibleStorageLocations(appContext).toTypedArray()

        if (externalVolumes != null && externalVolumes.contentDeepEquals(current)) {
            FLog.d(LOG_TAG, "Storage volumes not changed, no refresh required")
            return false
        }
        FLog.d(LOG_TAG, "Storage volumes changed, refresh required")
        return true
    }

    suspend fun refreshLocalAliases() =
        withContext(Dispatchers.IO) {
            refreshMutex.withLock {
                refreshLocked()
            }
        }

    private suspend fun refreshLocked() {
        currentCoroutineContext().ensureActive()
        val desiredAliases = desiredAliasesProvider().distinctBy { it.id }
        val desiredIds = desiredAliases.map { it.id }.toSet()
        val pref = PreferenceManager.getDefaultSharedPreferences(appContext)
        val oldGenerated = pref.getStringSet(localAliasPrefKey(), emptySet()).orEmpty().toSet()
        val oldRenamed = pref.getStringSet(renamedRemotesPrefKey(), emptySet()).orEmpty().toSet()
        val oldPinned = pref.getStringSet(pinnedRemotesPrefKey(), emptySet()).orEmpty().toSet()
        val obsolete = oldGenerated - desiredIds

        val created = mutableListOf<LocalAliasDescriptor>()
        val updated = mutableListOf<Pair<String, Map<String, String>>>()
        val deleted = mutableListOf<Pair<String, Map<String, String>>>()
        var committed = false
        var rolledBack = false

        fun rollbackOnce() {
            if (committed || rolledBack) return
            rolledBack = true
            rollback(created, updated, deleted)
        }

        try {
            for (alias in desiredAliases) {
                currentCoroutineContext().ensureActive()
                val existing = operations.configOf(alias.id)
                if (existing != null && aliasMatches(existing, alias)) {
                    continue
                }
                if (existing == null) {
                    if (!operations.createAlias(alias)) {
                        throw LocalAliasRefreshException("Could not create local alias ${alias.id}")
                    }
                    created += alias
                } else {
                    if (alias.id !in oldGenerated) {
                        throw LocalAliasRefreshException("Refusing to overwrite unmanaged remote ${alias.id}")
                    }
                    if (!operations.updateAlias(alias)) {
                        throw LocalAliasRefreshException("Could not update local alias ${alias.id}")
                    }
                    updated += alias.id to existing
                }
            }
            for (remoteId in obsolete) {
                currentCoroutineContext().ensureActive()
                val existing = operations.configOf(remoteId) ?: continue
                if (!operations.deleteAlias(remoteId)) {
                    throw LocalAliasRefreshException("Could not delete obsolete local alias $remoteId")
                }
                deleted += remoteId to existing
            }
            currentCoroutineContext().ensureActive()
            persistAliasPreferences(
                pref = pref,
                desiredAliases = desiredAliases,
                obsolete = obsolete,
                oldRenamed = oldRenamed,
                oldPinned = oldPinned,
            )
            committed = true
        } catch (e: CancellationException) {
            if (!committed && !rolledBack) {
                withContext(NonCancellable) { rollbackOnce() }
            }
            throw e
        } catch (e: Exception) {
            if (!committed && !rolledBack) {
                withContext(NonCancellable) { rollbackOnce() }
            }
            currentCoroutineContext().ensureActive()
            FLog.e(LOG_TAG, "refreshLocalAliases failed; existing aliases preserved", e)
        }
    }

    private fun rollback(
        created: List<LocalAliasDescriptor>,
        updated: List<Pair<String, Map<String, String>>>,
        deleted: List<Pair<String, Map<String, String>>>,
    ) {
        for (alias in created.asReversed()) {
            runCatching { operations.deleteAlias(alias.id) }.onFailure {
                FLog.e(LOG_TAG, "Could not remove partially created alias %s", it, alias.id)
            }
        }
        for ((remoteId, config) in updated.asReversed() + deleted.asReversed()) {
            runCatching { operations.restoreAlias(remoteId, config) }.onFailure {
                FLog.e(LOG_TAG, "Could not restore alias %s", it, remoteId)
            }
        }
    }

    private fun persistAliasPreferences(
        pref: SharedPreferences,
        desiredAliases: List<LocalAliasDescriptor>,
        obsolete: Set<String>,
        oldRenamed: Set<String>,
        oldPinned: Set<String>,
    ) {
        val desiredIds = desiredAliases.map { it.id }.toSet()
        val renamed = (oldRenamed - obsolete) + desiredIds
        val pinned = (oldPinned - obsolete) + desiredIds
        val editor =
            pref
                .edit()
                .putStringSet(localAliasPrefKey(), desiredIds)
                .putStringSet(renamedRemotesPrefKey(), renamed)
                .putStringSet(pinnedRemotesPrefKey(), pinned)
        for (remoteId in obsolete) {
            editor.remove(renamedRemotePrefixKey(remoteId))
        }
        for (alias in desiredAliases) {
            editor.putString(renamedRemotePrefixKey(alias.id), alias.name)
        }
        val accessibleLocations = TextUtils.join("|", accessibleStorageLocations(appContext))
        editor.putString(
            appContext.getString(R.string.pref_key_accessible_storage_locations),
            accessibleLocations,
        )
        editor.apply()
    }

    private fun aliasMatches(
        config: Map<String, String>,
        alias: LocalAliasDescriptor,
    ): Boolean = config["type"] == "alias" && config["remote"] == alias.path

    private fun localAliasPrefKey(): String = appContext.getString(R.string.pref_key_local_alias_remotes)

    private fun renamedRemotesPrefKey(): String = appContext.getString(R.string.pref_key_renamed_remotes)

    private fun pinnedRemotesPrefKey(): String = appContext.getString(R.string.shared_preferences_drawer_pinned_remotes)

    private fun renamedRemotePrefixKey(remoteId: String): String =
        appContext.getString(R.string.pref_key_renamed_remote_prefix, remoteId)

    private companion object {
        const val LOG_TAG = "LocalAliasManager"
        val refreshMutex = Mutex()
    }
}

private class RcloneLocalAliasOperations(
    private val rclone: Rclone,
) : LocalAliasOperations {
    override fun configOf(remoteId: String): Map<String, String>? =
        rclone.getConfig(remoteId)?.filterKeys { it != Rclone.RCLONE_CONFIG_NAME_KEY }

    override fun createAlias(alias: LocalAliasDescriptor): Boolean =
        awaitSuccess(rclone.configCreate(alias.createOptions.toMutableList()))

    override fun updateAlias(alias: LocalAliasDescriptor): Boolean =
        awaitSuccess(rclone.config("update", alias.updateOptions))

    override fun deleteAlias(remoteId: String): Boolean {
        val existed = configOf(remoteId) != null
        rclone.deleteRemote(remoteId)
        return !existed || configOf(remoteId) == null
    }

    override fun restoreAlias(
        remoteId: String,
        config: Map<String, String>,
    ): Boolean {
        val type = config["type"] ?: return false
        val existing = configOf(remoteId)
        val options = mutableListOf(remoteId)
        if (existing == null) {
            options.add(type)
        }
        config.forEach { (key, value) ->
            if (key != "type" && key != Rclone.RCLONE_CONFIG_NAME_KEY) {
                options.add(key)
                options.add(value)
            }
        }
        val process =
            if (existing == null) {
                rclone.configCreate(options)
            } else {
                rclone.config("update", options)
            }
        return awaitSuccess(process)
    }

    private fun awaitSuccess(process: Process?): Boolean {
        if (process == null) return false
        return try {
            val exitCode = process.waitFor()
            if (exitCode != 0) {
                FLog.w(TAG, "rclone config process ended with exit code %d", exitCode)
                false
            } else {
                true
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            process.destroy()
            FLog.e(TAG, "Interrupted while waiting for rclone config process", e)
            false
        }
    }
}

private fun scanLocalAliases(context: Context): List<LocalAliasDescriptor> {
    val aliases = LinkedHashMap<String, LocalAliasDescriptor>()
    for (file in context.getExternalFilesDirs(null)) {
        if (file == null) continue
        if (!file.path.contains(BuildConfig.APPLICATION_ID)) continue
        try {
            val root = getVolumeRoot(file)
            val selected =
                when {
                    root.canRead() -> root
                    file.canRead() -> file
                    else -> null
                } ?: continue
            val alias = describeAlias(context, selected)
            if (alias.id !in aliases) {
                aliases[alias.id] = alias
            }
        } catch (e: NullPointerException) {
            FLog.w(TAG, "refreshLocalAliases: could not read file", e)
        } catch (e: IOException) {
            FLog.w(TAG, "refreshLocalAliases: could not read file", e)
        } catch (e: RuntimeException) {
            FLog.w(TAG, "refreshLocalAliases: could not read file", e)
        }
    }
    return aliases.values.toList()
}

private fun describeAlias(
    context: Context,
    root: File,
): LocalAliasDescriptor {
    var name = root.canonicalPath
    var id = UUID.randomUUID().toString()
    try {
        if (Environment.isExternalStorageEmulated(root)) {
            id = EMULATED_VOLUME
        }
    } catch (e: IllegalArgumentException) {
        FLog.e(
            TAG,
            "refreshLocalAliases/addLocalRemote: %s is not a valid path",
            e,
            name,
        )
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        val storageVolume: StorageVolume? = storageManager.getStorageVolume(root)
        if (storageVolume != null) {
            name = storageVolume.getDescription(context) ?: name
            val uuid = storageVolume.getUuid()
            if (uuid != null) {
                id = uuid
            }
        }
    }
    val path = root.absolutePath
    FLog.d(TAG, "Adding local remote [%s] remote = %s", id, path)
    return LocalAliasDescriptor(id = id, name = name, path = path)
}

private fun accessibleStorageLocations(context: Context): List<String> =
    context
        .getExternalFilesDirs(null)
        .filterNotNull()
        .map { getRootOrSelf(it) }
        .filter { isPermissable(it) }
        .map { it.absolutePath }

private fun isPermissable(file: File): Boolean =
    if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
        Environment.isExternalStorageLegacy(file)
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager(file)
    } else {
        true
    }

private fun getRootOrSelf(file: File): File {
    val root = getVolumeRoot(file)
    return if (root.canRead()) root else file
}

private fun getVolumeRoot(file: File): File {
    val path = file.absolutePath
    var levelsUp = 0
    var index = path.length
    while (levelsUp++ <= 3) {
        index = path.lastIndexOf('/', index - 1)
    }
    return File(path.substring(0, index))
}

private const val TAG = "LocalAliasManager"
private const val EMULATED_VOLUME = "5d44cd8d-397c-4107-b79b-17f2b6a071e8"
