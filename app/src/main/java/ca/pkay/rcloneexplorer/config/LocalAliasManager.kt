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
import org.json.JSONException
import org.json.JSONObject
import java.io.File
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
    suspend fun configOf(remoteId: String): Map<String, String>?

    suspend fun createAlias(alias: LocalAliasDescriptor): Boolean

    suspend fun updateAlias(alias: LocalAliasDescriptor): Boolean

    suspend fun deleteAlias(remoteId: String): Boolean

    suspend fun restoreAlias(
        remoteId: String,
        config: Map<String, String>,
    ): Boolean
}

private class LocalAliasRefreshException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Detects storage-volume changes and rebuilds generated local alias remotes. */
internal class LocalAliasManager(
    context: Context,
    private val operations: LocalAliasOperations,
    private val accessibleLocationsProvider: () -> List<String> = {
        accessibleStorageLocations(context.applicationContext)
    },
    private val desiredAliasesProvider: () -> List<LocalAliasDescriptor>,
) {
    private val appContext = context.applicationContext
    private val preferences = AliasPreferences(appContext)

    constructor(context: Context, rclone: Rclone) : this(
        context,
        RcloneLocalAliasOperations(rclone),
        desiredAliasesProvider = { scanLocalAliases(context.applicationContext) },
    )

    fun isRefreshRequired(): Boolean {
        val sharedPreferences = preferences.sharedPreferences()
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

    suspend fun refreshLocalAliases() = refreshLocalAliases(onWait = null)

    internal suspend fun refreshLocalAliases(onWait: (() -> Unit)?) =
        withContext(Dispatchers.IO) {
            onWait?.invoke()
            refreshMutex.withLock {
                refreshLocked()
            }
        }

    private suspend fun refreshLocked() {
        currentCoroutineContext().ensureActive()
        ConfigFileCoordinator.withTransaction {
            currentCoroutineContext().ensureActive()
            val desiredAliases = desiredAliasesProvider().distinctBy { it.id }
            refreshInTransaction(desiredAliases)
        }
    }

    private suspend fun refreshInTransaction(desiredAliases: List<LocalAliasDescriptor>) {
        val desiredIds = desiredAliases.map { it.id }.toSet()
        val pref = preferences.sharedPreferences()
        val initialPreferences =
            ConfigFileCoordinator.withPreferencesLock {
                InitialAliasPreferences(
                    oldGenerated =
                        pref
                            .getStringSet(preferences.localAliasPrefKey(), emptySet())
                            .orEmpty()
                            .toSet(),
                    oldAccessibleLocations =
                        pref.getString(preferences.accessibleLocationsPrefKey(), null),
                )
            }
        val oldGenerated = initialPreferences.oldGenerated
        val obsolete = oldGenerated - desiredIds
        val changes = AliasChanges()

        val failure =
            runCatching {
                val accessibleLocations = accessibleLocationsProvider()
                applyAliasChanges(desiredAliases, obsolete, oldGenerated, changes)
                currentCoroutineContext().ensureActive()
                preferences.persist(
                    pref = pref,
                    snapshot =
                        AliasPreferenceSnapshot(
                            desiredAliases = desiredAliases,
                            accessibleLocations = accessibleLocations,
                            oldGenerated = oldGenerated,
                            obsolete = obsolete,
                            oldAccessibleLocations = initialPreferences.oldAccessibleLocations,
                        ),
                )
            }.exceptionOrNull()
        if (failure == null) return
        withContext(NonCancellable) { changes.rollbackOnce(operations) }
        if (failure is CancellationException) throw failure
        if (failure !is Exception) throw failure
        currentCoroutineContext().ensureActive()
        FLog.e(LOG_TAG, "refreshLocalAliases failed; existing aliases preserved", failure)
    }

    private suspend fun applyAliasChanges(
        desiredAliases: List<LocalAliasDescriptor>,
        obsolete: Set<String>,
        oldGenerated: Set<String>,
        changes: AliasChanges,
    ) {
        for (alias in desiredAliases) {
            currentCoroutineContext().ensureActive()
            reconcileDesiredAlias(alias, oldGenerated, changes)
        }
        for (remoteId in obsolete) {
            currentCoroutineContext().ensureActive()
            deleteObsoleteAlias(remoteId, changes)
        }
    }

    private suspend fun reconcileDesiredAlias(
        alias: LocalAliasDescriptor,
        oldGenerated: Set<String>,
        changes: AliasChanges,
    ) {
        val existing = operations.configOf(alias.id)
        when {
            existing != null && aliasMatches(existing, alias) -> {
                Unit
            }

            existing == null -> {
                if (!operations.createAlias(alias)) {
                    aliasRefreshFailure("Could not create local alias ${alias.id}")
                }
                changes.created += alias
            }

            alias.id !in oldGenerated -> {
                aliasRefreshFailure("Refusing to overwrite unmanaged remote ${alias.id}")
            }

            else -> {
                changes.updated += alias.id to existing
                if (!operations.updateAlias(alias)) {
                    aliasRefreshFailure("Could not update local alias ${alias.id}")
                }
            }
        }
    }

    private suspend fun deleteObsoleteAlias(
        remoteId: String,
        changes: AliasChanges,
    ) {
        val existing = operations.configOf(remoteId) ?: return
        changes.deleted += remoteId to existing
        if (!operations.deleteAlias(remoteId)) {
            aliasRefreshFailure("Could not delete obsolete local alias $remoteId")
        }
    }

    private fun aliasRefreshFailure(message: String): Nothing = throw LocalAliasRefreshException(message)

    private fun aliasMatches(
        config: Map<String, String>,
        alias: LocalAliasDescriptor,
    ): Boolean = config["type"] == "alias" && config["remote"] == alias.path

    private companion object {
        const val LOG_TAG = "LocalAliasManager"
        val refreshMutex = Mutex()
    }
}

private data class InitialAliasPreferences(
    val oldGenerated: Set<String>,
    val oldAccessibleLocations: String?,
)

private data class AliasPreferenceSnapshot(
    val desiredAliases: List<LocalAliasDescriptor>,
    val accessibleLocations: List<String>,
    val oldGenerated: Set<String>,
    val obsolete: Set<String>,
    val oldAccessibleLocations: String?,
)

private class AliasPreferences(
    private val appContext: Context,
) {
    fun sharedPreferences(): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(appContext)

    fun persist(
        pref: SharedPreferences,
        snapshot: AliasPreferenceSnapshot,
    ) {
        val desiredAliases = snapshot.desiredAliases
        val obsolete = snapshot.obsolete
        val desiredIds = desiredAliases.map { it.id }.toSet()
        // Only aliases that did not exist before this refresh receive default pin/rename
        // metadata. Existing generated aliases keep the user's pin and rename choices.
        val addedIds = desiredIds - snapshot.oldGenerated
        val accessibleLocations = TextUtils.join("|", snapshot.accessibleLocations)
        val committed =
            ConfigFileCoordinator.withPreferencesLock {
                // Re-read the managed set and user-managed preference sets inside the preference
                // critical section so cleanup/settings updates that landed while aliases were
                // reconciled are merged instead of overwritten by the start-of-refresh snapshot.
                val currentGenerated =
                    pref.getStringSet(localAliasPrefKey(), emptySet()).orEmpty().toSet()
                if (currentGenerated != snapshot.oldGenerated) {
                    throw LocalAliasRefreshException(
                        "Local alias preferences changed during refresh",
                    )
                }
                val currentRenamed =
                    pref.getStringSet(renamedRemotesPrefKey(), emptySet()).orEmpty().toSet()
                val currentPinned =
                    pref.getStringSet(pinnedRemotesPrefKey(), emptySet()).orEmpty().toSet()
                val renamed = (currentRenamed - obsolete) + addedIds
                val pinned = (currentPinned - obsolete) + addedIds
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
                    val key = renamedRemotePrefixKey(alias.id)
                    if (alias.id in addedIds || !pref.contains(key)) {
                        editor.putString(key, alias.name)
                    }
                }
                val currentAccessibleLocations =
                    pref.getString(accessibleLocationsPrefKey(), null)
                if (currentAccessibleLocations == snapshot.oldAccessibleLocations) {
                    editor.putString(accessibleLocationsPrefKey(), accessibleLocations)
                }
                editor.commit()
            }
        if (!committed) {
            throw LocalAliasRefreshException("Could not persist local alias preferences")
        }
    }

    fun localAliasPrefKey(): String = appContext.getString(R.string.pref_key_local_alias_remotes)

    fun renamedRemotesPrefKey(): String = appContext.getString(R.string.pref_key_renamed_remotes)

    fun pinnedRemotesPrefKey(): String = appContext.getString(R.string.shared_preferences_drawer_pinned_remotes)

    fun accessibleLocationsPrefKey(): String = appContext.getString(R.string.pref_key_accessible_storage_locations)

    private fun renamedRemotePrefixKey(remoteId: String): String =
        appContext.getString(R.string.pref_key_renamed_remote_prefix, remoteId)
}

private class AliasChanges {
    val created = mutableListOf<LocalAliasDescriptor>()
    val updated = mutableListOf<Pair<String, Map<String, String>>>()
    val deleted = mutableListOf<Pair<String, Map<String, String>>>()
    private var rolledBack = false

    @Suppress("TooGenericExceptionCaught")
    suspend fun rollbackOnce(operations: LocalAliasOperations) {
        if (rolledBack) return
        rolledBack = true
        for (alias in created.asReversed()) {
            val removed =
                try {
                    operations.deleteAlias(alias.id)
                } catch (e: Exception) {
                    FLog.e(TAG, "Could not remove partially created alias %s", e, alias.id)
                    false
                }
            if (!removed) {
                FLog.w(TAG, "Could not remove partially created alias %s", alias.id)
            }
        }
        for ((remoteId, config) in updated.asReversed() + deleted.asReversed()) {
            val restored =
                try {
                    operations.restoreAlias(remoteId, config)
                } catch (e: Exception) {
                    FLog.e(TAG, "Could not restore alias %s", e, remoteId)
                    false
                }
            if (!restored) {
                FLog.w(TAG, "Could not restore alias %s", remoteId)
            }
        }
    }
}

internal class RcloneLocalAliasOperations(
    private val rclone: Rclone,
) : LocalAliasOperations {
    override suspend fun configOf(remoteId: String): Map<String, String>? =
        inConfigTransaction {
            val output =
                AliasProcessSupport.capture(rclone.config("dump", emptyList()))
                    ?: throw LocalAliasRefreshException("Could not read rclone config for $remoteId")
            if (output.exitCode != 0) {
                FLog.w(TAG, "rclone config dump ended with exit code %d", output.exitCode)
                throw LocalAliasRefreshException("Could not read rclone config for $remoteId")
            }
            val selected =
                try {
                    JSONObject(output.stdout).optJSONObject(remoteId)
                } catch (e: JSONException) {
                    throw LocalAliasRefreshException("Invalid rclone config output", e)
                } ?: return@inConfigTransaction null
            val options = HashMap<String, String>()
            val keys = selected.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                options[key] = selected.optString(key)
            }
            options
        }

    override suspend fun createAlias(alias: LocalAliasDescriptor): Boolean =
        inConfigTransaction {
            awaitSuccess(rclone.configCreate(alias.createOptions.toMutableList()))
        }

    override suspend fun updateAlias(alias: LocalAliasDescriptor): Boolean =
        inConfigTransaction {
            awaitSuccess(rclone.config("update", alias.updateOptions))
        }

    override suspend fun deleteAlias(remoteId: String): Boolean =
        inConfigTransaction {
            val existed = configOf(remoteId) != null
            val exitCode = AliasProcessSupport.await(rclone.config("delete", listOf(remoteId)))
            if (exitCode != null && exitCode != 0) {
                FLog.w(TAG, "rclone config delete ended with exit code %d", exitCode)
            }
            !existed || configOf(remoteId) == null
        }

    override suspend fun restoreAlias(
        remoteId: String,
        config: Map<String, String>,
    ): Boolean =
        inConfigTransaction {
            val type = config["type"] ?: return@inConfigTransaction false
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
            awaitSuccess(process)
        }

    private suspend fun <T> inConfigTransaction(block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            ConfigFileCoordinator.withTransaction { block() }
        }

    private suspend fun awaitSuccess(process: Process?): Boolean {
        val exitCode = AliasProcessSupport.await(process) ?: return false
        if (exitCode != 0) {
            FLog.w(TAG, "rclone config process ended with exit code %d", exitCode)
        }
        return exitCode == 0
    }
}

private fun scanLocalAliases(context: Context): List<LocalAliasDescriptor> {
    val aliases = LinkedHashMap<String, LocalAliasDescriptor>()
    context.getExternalFilesDirs(null).forEach { file ->
        if (file != null && file.path.contains(BuildConfig.APPLICATION_ID)) {
            val alias = findLocalAlias(context, file)
            if (alias != null && alias.id !in aliases) {
                aliases[alias.id] = alias
            }
        }
    }
    return aliases.values.toList()
}

private fun findLocalAlias(
    context: Context,
    file: File,
): LocalAliasDescriptor? =
    runCatching {
        val root = getVolumeRoot(file)
        val selected =
            when {
                root.canRead() -> root
                file.canRead() -> file
                else -> null
            }
        selected?.let { describeAlias(context, it) }
    }.onFailure {
        FLog.w(TAG, "refreshLocalAliases: could not read file", it)
    }.getOrNull()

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
    var current = file
    repeat(4) {
        current = current.parentFile ?: return file
    }
    return current
}

private const val TAG = "LocalAliasManager"
private const val EMULATED_VOLUME = "5d44cd8d-397c-4107-b79b-17f2b6a071e8"
