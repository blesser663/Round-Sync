package ca.pkay.rcloneexplorer.config

import android.content.Context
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
