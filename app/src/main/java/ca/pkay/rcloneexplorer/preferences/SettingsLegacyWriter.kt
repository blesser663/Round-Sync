package ca.pkay.rcloneexplorer.preferences

import android.content.SharedPreferences

internal fun putPreference(
    editor: SharedPreferences.Editor,
    key: String,
    value: Any?,
) {
    when (value) {
        is Boolean -> {
            editor.putBoolean(key, value)
        }

        is Int -> {
            editor.putInt(key, value)
        }

        is Long -> {
            editor.putLong(key, value)
        }

        is Float -> {
            editor.putFloat(key, value)
        }

        is String -> {
            editor.putString(key, value)
        }

        is Set<*> -> {
            editor.putStringSet(key, value.filterIsInstance<String>().toSet())
        }
    }
}
