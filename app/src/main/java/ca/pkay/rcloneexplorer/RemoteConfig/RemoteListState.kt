package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import ca.pkay.rcloneexplorer.rclone.RemoteCatalogResult
import java.io.IOException
import java.util.Locale

internal enum class RemoteListAbiState { SUPPORTED, ARM_DOWNGRADE, UNSUPPORTED }

internal data class RemoteListItem(
    val name: String,
    val type: Int,
    val typeReadable: String,
    val displayName: String,
    val isCrypt: Boolean = false,
    val isAlias: Boolean = false,
    val isPathAlias: Boolean = false,
    val isCache: Boolean = false,
    val isPinned: Boolean = false,
    val isDrawerPinned: Boolean = false,
)

private val ARM_DOWNGRADE_LEADING_ABIS = setOf("arm64-v8a", "x86", "x86_64")
private val ARM_DOWNGRADE_TARGET_ABIS = setOf("armeabi-v7a", "armeabi")

internal fun remoteListAbiState(abis: Array<String>): RemoteListAbiState {
    if (abis.size < 2 || abis[0] !in ARM_DOWNGRADE_LEADING_ABIS) {
        return RemoteListAbiState.UNSUPPORTED
    }
    return if (abis.drop(1).any { it in ARM_DOWNGRADE_TARGET_ABIS }) {
        RemoteListAbiState.ARM_DOWNGRADE
    } else {
        RemoteListAbiState.UNSUPPORTED
    }
}

@Suppress("DEPRECATION")
internal fun RemoteItem.toListItem(): RemoteListItem =
    RemoteListItem(
        name = name,
        type = type,
        typeReadable = typeReadable,
        displayName = displayName,
        isCrypt = isCrypt,
        isAlias = isAlias,
        isPathAlias = isPathAlias,
        isCache = isCache,
        isPinned = isPinned,
        isDrawerPinned = isDrawerPinned,
    )

@Suppress("DEPRECATION")
internal fun RemoteListItem.toRemoteItem(): RemoteItem =
    RemoteItem(name, type, typeReadable).also { item ->
        item.setIsCrypt(isCrypt)
        item.setIsAlias(isAlias)
        item.setIsPathAlias(isPathAlias)
        item.setIsCache(isCache)
        item.pin(isPinned)
        item.setDrawerPinned(isDrawerPinned)
        item.displayName = displayName
    }

internal fun RemoteListItem.getRemoteIcon(): Int = toRemoteItem().getRemoteIcon()

internal fun sortRemotes(remotes: List<RemoteListItem>): List<RemoteListItem> =
    remotes.sortedWith(
        compareBy<RemoteListItem> { !it.isPinned }
            .thenBy { it.displayName.lowercase(Locale.getDefault()) },
    )

internal fun visibleRemotes(
    remotes: List<RemoteListItem>,
    hiddenNames: Set<String>,
): List<RemoteListItem> = sortRemotes(remotes.filterNot { it.name in hiddenNames })

internal fun normalizeHiddenRemotes(
    remotes: List<RemoteListItem>,
    selectedNames: Set<String>,
): Set<String> {
    val availableNames = remotes.mapTo(HashSet()) { it.name }
    return selectedNames.filterTo(HashSet()) { it in availableNames }
}

internal class RemoteInUseException(
    val remoteName: String,
    val taskIds: List<Long>,
) : Exception(
        "Remote '$remoteName' is referenced by ${taskIds.size} task(s): ${taskIds.joinToString()}",
    )

internal data class RemoteListConfiguration(
    val compatible: Boolean,
    val configFileCreated: Boolean,
    val remotes: List<RemoteItem>,
    val hiddenRemoteNames: Set<String>,
    val abis: List<String>,
    val supportsHomeScreenShortcuts: Boolean,
)

internal class RemoteListLoadException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

internal interface RemoteListStore {
    suspend fun loadConfiguration(): RemoteListConfiguration

    suspend fun setHiddenRemotes(names: Set<String>)

    suspend fun setRemotePinned(
        remoteName: String,
        pinned: Boolean,
    )

    suspend fun setRemoteDrawerPinned(
        remoteName: String,
        pinned: Boolean,
    )

    suspend fun renameRemote(
        remoteName: String,
        displayName: String,
    )

    suspend fun deleteRemote(remoteName: String)

    suspend fun removeShortcut(remoteName: String)

    suspend fun populateShortcuts(remotes: List<RemoteItem>)
}

internal class AndroidRemoteListStore(
    context: Context,
    private val prefs: SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext),
    private val transactionOnWait: (() -> Unit)? = null,
) : RemoteListStore {
    private val appContext = context.applicationContext
    private val rclone by lazy { appContext.appContainer.rclone }
    private val dataRepository by lazy { appContext.appContainer.dataRepository }

    override suspend fun loadConfiguration(): RemoteListConfiguration {
        val compatible = rclone.isCompatible()
        val configFileCreated = compatible && rclone.isConfigFileCreated()
        val remotes =
            if (configFileCreated) {
                when (val result = rclone.loadRemotesCancellable()) {
                    is RemoteCatalogResult.Success -> {
                        val loaded = result.remotes.toMutableList()
                        RemoteItem.prepareDisplay(appContext, loaded)
                        loaded
                    }

                    is RemoteCatalogResult.Failure -> {
                        throw RemoteListLoadException(result.reason, result.cause)
                    }
                }
            } else {
                emptyList()
            }
        return RemoteListConfiguration(
            compatible = compatible,
            configFileCreated = configFileCreated,
            remotes = remotes,
            hiddenRemoteNames = hiddenRemoteNames(),
            abis =
                android.os.Build.SUPPORTED_ABIS
                    .toList(),
            supportsHomeScreenShortcuts = AppShortcutsHelper.isRequestPinShortcutSupported(appContext),
        )
    }

    private fun hiddenRemoteNames(): Set<String> =
        prefs
            .getStringSet(
                appContext.getString(R.string.shared_preferences_hidden_remotes),
                emptySet(),
            ).orEmpty()
            .toSet()

    override suspend fun setHiddenRemotes(names: Set<String>) {
        ConfigFileCoordinator.withTransaction(onWait = transactionOnWait) {
            ConfigFileCoordinator.withPreferencesLock {
                val key = appContext.getString(R.string.shared_preferences_hidden_remotes)
                prefs.edit {
                    if (names.isEmpty()) {
                        remove(key)
                    } else {
                        putStringSet(key, HashSet(names))
                    }
                }
            }
        }
    }

    override suspend fun setRemotePinned(
        remoteName: String,
        pinned: Boolean,
    ) {
        updateRemoteNameSet(
            key = appContext.getString(R.string.shared_preferences_pinned_remotes),
            remoteName = remoteName,
            present = pinned,
        )
    }

    override suspend fun setRemoteDrawerPinned(
        remoteName: String,
        pinned: Boolean,
    ) {
        updateRemoteNameSet(
            key = appContext.getString(R.string.shared_preferences_drawer_pinned_remotes),
            remoteName = remoteName,
            present = pinned,
        )
    }

    private suspend fun updateRemoteNameSet(
        key: String,
        remoteName: String,
        present: Boolean,
    ) {
        ConfigFileCoordinator.withTransaction(onWait = transactionOnWait) {
            ConfigFileCoordinator.withPreferencesLock {
                val updated = prefs.getStringSet(key, emptySet()).orEmpty().toMutableSet()
                if (present) {
                    updated.add(remoteName)
                } else {
                    updated.remove(remoteName)
                }
                prefs.edit { putStringSet(key, updated) }
            }
        }
    }

    override suspend fun renameRemote(
        remoteName: String,
        displayName: String,
    ) {
        ConfigFileCoordinator.withTransaction(onWait = transactionOnWait) {
            ConfigFileCoordinator.withPreferencesLock {
                val renamedRemotes =
                    prefs
                        .getStringSet(
                            appContext.getString(R.string.pref_key_renamed_remotes),
                            emptySet(),
                        ).orEmpty()
                        .toMutableSet()
                renamedRemotes.add(remoteName)
                prefs.edit {
                    putString(
                        appContext.getString(R.string.pref_key_renamed_remote_prefix, remoteName),
                        displayName,
                    )
                    putStringSet(
                        appContext.getString(R.string.pref_key_renamed_remotes),
                        renamedRemotes,
                    )
                }
            }
        }
    }

    override suspend fun deleteRemote(remoteName: String) {
        ConfigFileCoordinator.withTransaction(onWait = transactionOnWait) {
            // Task reference check and config deletion are serialized here, but task
            // creation/update is not yet under ConfigFileCoordinator (residual race).
            val referencingTaskIds =
                dataRepository
                    .allTasks()
                    .filter { it.remoteId == remoteName }
                    .map { it.id }
            if (referencingTaskIds.isNotEmpty()) {
                throw RemoteInUseException(remoteName, referencingTaskIds)
            }
            rclone.deleteRemote(remoteName)
            ConfigFileCoordinator.withPreferencesLock {
                val keys =
                    listOf(
                        appContext.getString(R.string.shared_preferences_pinned_remotes),
                        appContext.getString(R.string.shared_preferences_hidden_remotes),
                        appContext.getString(R.string.shared_preferences_drawer_pinned_remotes),
                    )
                prefs.edit {
                    keys.forEach { key ->
                        val current = prefs.getStringSet(key, emptySet()).orEmpty()
                        if (remoteName in current) {
                            val updated = current.toMutableSet()
                            updated.remove(remoteName)
                            putStringSet(key, updated)
                        }
                    }
                }
            }
        }
    }

    override suspend fun removeShortcut(remoteName: String) {
        AppShortcutsHelper.removeAppShortcut(appContext, remoteName)
    }

    override suspend fun populateShortcuts(remotes: List<RemoteItem>) {
        AppShortcutsHelper.populateAppShortcuts(appContext, remotes)
    }
}
