package ca.pkay.rcloneexplorer.config

import android.content.Context
import android.content.SharedPreferences
import android.text.TextUtils
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R

internal data class InitialAliasPreferences(
    val oldGenerated: Set<String>,
    val oldAccessibleLocations: String?,
)

internal data class AliasPreferenceSnapshot(
    val desiredAliases: List<LocalAliasDescriptor>,
    val accessibleLocations: List<String>,
    val oldGenerated: Set<String>,
    val obsolete: Set<String>,
    val oldAccessibleLocations: String?,
)

internal class AliasPreferences(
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
