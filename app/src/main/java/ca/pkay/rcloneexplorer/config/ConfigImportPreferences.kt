package ca.pkay.rcloneexplorer.config

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Removes remote-specific legacy preferences after a configuration import.
 *
 * The write uses [SharedPreferences.Editor.commit] so it is durable before the configuration
 * transaction finishes and reports failure to the caller instead of dropping the cleanup.
 */
internal object ConfigImportPreferences {
    suspend fun clear(
        context: Context,
        preferences: SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context),
    ): Boolean =
        withContext(Dispatchers.IO) {
            ConfigFileCoordinator.withPreferencesLock {
                preferences
                    .edit()
                    .remove(context.getString(R.string.shared_preferences_pinned_remotes))
                    .remove(context.getString(R.string.shared_preferences_drawer_pinned_remotes))
                    .remove(context.getString(R.string.shared_preferences_hidden_remotes))
                    .remove(context.getString(R.string.pref_key_accessible_storage_locations))
                    .commit()
            }
        }
}
