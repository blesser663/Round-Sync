package de.felixnuesse.extract.updates.workmanager

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import de.felixnuesse.extract.notifications.AppUpdateNotification
import de.felixnuesse.extract.updates.ForkRelease
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

class UpdateWorker(
    context: Context,
    params: WorkerParameters,
) : Worker(context, params) {
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)

    override fun doWork(): Result {
        val enabledKey = applicationContext.getString(R.string.pref_key_app_updates)
        if (!preferences.getBoolean(enabledKey, false)) return Result.success()

        val request =
            Request
                .Builder()
                .url("https://api.github.com/repos/${ForkRelease.REPOSITORY}/releases/latest")
                .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (response.code == 404) return Result.success()
                if (!response.isSuccessful) {
                    return if (response.code >= 500) Result.retry() else Result.failure()
                }
                val release = JSONObject(response.body?.string() ?: return Result.failure())
                val tag = release.getString("tag_name")
                val current = BuildConfig.VERSION_NAME
                val assets = release.getJSONArray("assets")
                val names = (0 until assets.length()).map { assets.getJSONObject(it).getString("name") }.toSet()
                val asset = ForkRelease.asset(tag, BuildConfig.FLAVOR, Build.SUPPORTED_ABIS.toList(), names)
                val newer = !BuildConfig.DEBUG && asset != null && isNewer(tag, current)
                val versionKey = applicationContext.getString(R.string.pref_key_app_updates_found_update_for_version)
                val notesKey = applicationContext.getString(R.string.pref_key_app_updates_changelog)
                preferences.edit {
                    putString(versionKey, if (newer) tag else current)
                    putString("fork_release_asset", if (newer) asset else null)
                    putString(notesKey, if (newer) release.optString("body") else "")
                }

                val ignoredKey = applicationContext.getString(R.string.pref_key_app_update_dismiss_current_update)
                if (newer && tag != preferences.getString(ignoredKey, "")) {
                    AppUpdateNotification(applicationContext).showNotification(tag)
                }
                Result.success()
            }
        } catch (error: IOException) {
            Log.w("UpdateWorker", "Could not fetch release", error)
            Result.retry()
        } catch (error: JSONException) {
            Log.w("UpdateWorker", "Invalid release response", error)
            Result.failure()
        }
    }

    private fun isNewer(
        tag: String,
        current: String,
    ): Boolean {
        fun components(version: String): List<Int?> =
            version
                .removePrefix("v")
                .substringBefore('-')
                .split('.')
                .map { it.toIntOrNull() }
        val candidate = components(tag)
        val installed = components(current)
        var result = false
        if (null !in candidate && null !in installed) {
            for (index in 0 until maxOf(candidate.size, installed.size)) {
                val next = candidate.getOrNull(index) ?: 0
                val previous = installed.getOrNull(index) ?: 0
                if (next != previous) {
                    result = next > previous
                    break
                }
            }
        }
        return result
    }

    private companion object {
        val client = OkHttpClient()
    }
}
