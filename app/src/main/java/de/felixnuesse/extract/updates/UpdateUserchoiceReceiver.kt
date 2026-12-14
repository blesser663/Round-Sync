package de.felixnuesse.extract.updates

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Build.VERSION_CODES
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.notifications.AppUpdateNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URL

class UpdateUserchoiceReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_IGNORE = "ACTION_IGNORE"
        const val ACTION_DOWNLOAD = "ACTION_DOWNLOAD"
        const val IGNORE_VERSION_EXTRA = "IGNORE_VERSION_EXTRA"
    }

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val preferenceManager = PreferenceManager.getDefaultSharedPreferences(context)
        if (intent.action == ACTION_IGNORE) {
            Log.e(tag(), "Ignore current update!")
            val key = context.getString(R.string.pref_key_app_update_dismiss_current_update)
            preferenceManager.edit().putString(key, intent.getStringExtra(IGNORE_VERSION_EXTRA)).apply()
            AppUpdateNotification(context).cancelNotification()
        }

        if (intent.action == ACTION_DOWNLOAD) {
            val versionKey = context.getString(R.string.pref_key_app_updates_found_update_for_version)
            val version = preferenceManager.getString(versionKey, "") ?: ""

            val stored = preferenceManager.getString("fork_release_asset", null) ?: return
            val asset =
                ForkRelease.asset(version, BuildConfig.FLAVOR, Build.SUPPORTED_ABIS.toList(), setOf(stored))
                    ?: return
            if (!BuildConfig.DEBUG && Build.VERSION.SDK_INT >= VERSION_CODES.N) {
                val pendingResult = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        downloadAndInstall(
                            URL(
                                "https://github.com/${ForkRelease.REPOSITORY}/releases/download/" +
                                    "$version/$asset",
                            ),
                            context,
                            asset,
                        )
                    } catch (error: IOException) {
                        Log.e(tag(), "Could not download app update", error)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            AppUpdateNotification(context).cancelNotification()
        }
    }

    @RequiresApi(VERSION_CODES.N)
    private suspend fun downloadAndInstall(
        url: URL,
        context: Context,
        asset: String,
    ) {
        val dir = context.externalCacheDir ?: return
        val target = File(dir, asset)
        url.openStream().use { input ->
            FileOutputStream(target).use { output ->
                input.copyTo(output)
            }
        }

        var fileUri = Uri.fromFile(target)
        if (Build.VERSION.SDK_INT >= VERSION_CODES.N) {
            fileUri =
                FileProvider.getUriForFile(
                    context,
                    BuildConfig.APPLICATION_ID + ".fileprovider",
                    target,
                )
        }

        val intent = Intent(Intent.ACTION_VIEW)
        intent.setDataAndType(fileUri, "application/vnd.android.package-archive")
        intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(intent)
    }
}
