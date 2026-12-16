package ca.pkay.rcloneexplorer.shell

import android.content.SharedPreferences

/**
 * Owns a single SharedPreferences listener for the explorer and guarantees it
 * is removed exactly once when the hosting view goes away.
 */
internal class ExplorerPreferenceObserver(
    private val preferences: SharedPreferences,
    private val key: String,
    private val onValueChanged: (Boolean) -> Unit,
) {
    private var registered = false
    private val listener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, changedKey ->
            if (changedKey == key) {
                onValueChanged(preferences.getBoolean(key, true))
            }
        }

    fun register() {
        if (registered) return
        preferences.registerOnSharedPreferenceChangeListener(listener)
        registered = true
    }

    fun unregister() {
        if (!registered) return
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
        registered = false
    }
}
