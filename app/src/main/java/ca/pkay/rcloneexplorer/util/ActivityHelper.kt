package ca.pkay.rcloneexplorer.util

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.currentThemeMode
import es.dmoral.toasty.Toasty

object ActivityHelper {
    private const val TAG = "ActivityHelper"

    const val FOLLOW_SYSTEM = 0
    const val DARK = 1
    const val LIGHT = 2

    @SuppressLint("CheckResult")
    @JvmStatic
    fun tryStartActivity(
        context: Context,
        intent: Intent,
    ) {
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            FLog.w(TAG, "Could not start activity for ${intent.action}", e)
            showErrorToast(context, intent)
        }
    }

    @JvmStatic
    fun launchSafely(
        launcher: ActivityResultLauncher<Intent>,
        context: Context?,
        intent: Intent,
    ): Boolean =
        try {
            launcher.launch(intent)
            true
        } catch (e: ActivityNotFoundException) {
            showErrorToast(context, requiresDocumentsUI(intent))
            false
        }

    @JvmStatic
    fun <I> launchSafely(
        launcher: ActivityResultLauncher<I>,
        context: Context?,
        input: I,
        requiresDocumentsUi: Boolean,
    ) {
        try {
            launcher.launch(input)
        } catch (e: ActivityNotFoundException) {
            showErrorToast(context, requiresDocumentsUi)
        }
    }

    private fun requiresDocumentsUI(intent: Intent?): Boolean {
        if (null == intent || null == intent.action) {
            return false
        }
        return when (intent.action) {
            Intent.ACTION_GET_CONTENT,
            Intent.ACTION_CREATE_DOCUMENT,
            Intent.ACTION_OPEN_DOCUMENT,
            Intent.ACTION_OPEN_DOCUMENT_TREE,
            -> true

            else -> false
        }
    }

    private fun showErrorToast(
        context: Context?,
        intent: Intent?,
    ) {
        showErrorToast(context, requiresDocumentsUI(intent))
    }

    private fun showErrorToast(
        context: Context?,
        requiresDocumentsUi: Boolean,
    ) {
        if (context == null) {
            return
        }
        val main = Looper.getMainLooper()
        val errorMessage =
            if (requiresDocumentsUi) {
                context.getString(R.string.documentsui_missing)
            } else {
                context.getString(R.string.no_app_found_for_this_link)
            }
        val errorToast = Toasty.error(context, errorMessage, Toast.LENGTH_LONG, true)
        if (main == Looper.myLooper()) {
            errorToast.show()
        } else {
            Handler(main).post(errorToast::show)
        }
    }

    @JvmStatic
    fun tryStartForegroundService(
        context: Context,
        intent: Intent,
    ) {
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: IllegalStateException) {
            FLog.e(TAG, "Foreground service cannot start from this state", e)
        } catch (e: SecurityException) {
            FLog.e(TAG, "Foreground service start was denied", e)
        }
    }

    @JvmStatic
    fun applyTheme(activity: Activity) {
        applyDarkMode(activity)
    }

    @JvmStatic
    fun isDarkTheme(context: Context): Boolean {
        val mode = SettingsStore(context).currentThemeMode().ifEmpty { FOLLOW_SYSTEM.toString() }

        if (mode.equals(LIGHT.toString())) {
            return false
        } else if (mode.equals(DARK.toString())) {
            return true
        } else {
            val config = context.applicationContext.resources.configuration
            val currentNightMode = config.uiMode and Configuration.UI_MODE_NIGHT_MASK
            return when (currentNightMode) {
                Configuration.UI_MODE_NIGHT_NO -> false
                Configuration.UI_MODE_NIGHT_YES -> true
                else -> false
            }
        }
    }

    @JvmStatic
    fun applyDarkMode(activity: Activity) {
        val mode = SettingsStore(activity).currentThemeMode().ifEmpty { FOLLOW_SYSTEM.toString() }

        if (mode.equals(LIGHT.toString())) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        } else if (mode.equals(DARK.toString())) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        } else {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        }
    }
}
