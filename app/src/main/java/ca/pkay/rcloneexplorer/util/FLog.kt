package ca.pkay.rcloneexplorer.util

import ca.pkay.rcloneexplorer.process.Diagnostics

import android.util.Log
import java.util.IllegalFormatException
import ca.pkay.rcloneexplorer.BuildConfig

/**
 * A simple wrapper around [Log] to enable easier debugging without
 * slowing down all app functions.
 */
object FLog {

    /**
     * Use this log tag to set a lower than default (<=INFO) log tag for all
     * app log messages.
     *
     * Example:
     * ```
     * adb shell setprop log.tag.APP_MIN VERBOSE
     * ```
     */
    const val LOGGING_MIN_LEVEL_TAG = "APP_MIN"

    @JvmStatic
    fun v(tag: String, message: String, vararg args: Any?) {
        if (!BuildConfig.DEBUG) {
            return
        }
        if (isLoggable(tag, Log.VERBOSE)) {
            Log.v(tag, applyFormatting(message, args))
        }
    }

    @JvmStatic
    fun d(tag: String, message: String, vararg args: Any?) {
        if (!BuildConfig.DEBUG) {
            return
        }
        if (isLoggable(tag, Log.DEBUG)) {
            Log.d(tag, applyFormatting(message, args))
        }
    }

    @JvmStatic
    fun i(tag: String, message: String, vararg args: Any?) {
        if (isLoggable(tag, Log.INFO)) {
            Log.i(tag, applyFormatting(message, args))
        }
    }

    @JvmStatic
    fun w(tag: String, message: String, vararg args: Any?) {
        if (isLoggable(tag, Log.WARN)) {
            Log.w(tag, applyFormatting(message, args))
        }
    }

    @JvmStatic
    fun w(tag: String, message: String, e: Exception, vararg args: Any?) {
        if (isLoggable(tag, Log.WARN)) {
            Log.w(tag, applyFormatting(message, args) + " (" + e.javaClass.simpleName + ")")
        }
    }

    @JvmStatic
    fun e(tag: String, message: String, vararg args: Any?) {
        if (isLoggable(tag, Log.ERROR)) {
            Log.e(tag, applyFormatting(message, args))
        }
    }

    @JvmStatic
    fun e(tag: String, message: String, e: Throwable, vararg args: Any?) {
        val formatted = applyFormatting(message, args)
        if (isLoggable(tag, Log.ERROR)) {
            Log.e(tag, formatted + " (" + e.javaClass.simpleName + ")")
        }
    }

    private fun applyFormatting(message: String, args: Array<out Any?>): String {
        val formatted = try {
            if (args.isEmpty()) message else String.format(message, *args)
        } catch (_: IllegalFormatException) {
            "Invalid diagnostic format"
        }
        return Diagnostics.sanitize(formatted)
    }

    private fun isLoggable(tag: String, level: Int): Boolean {
        return if (BuildConfig.DEBUG) {
            Log.isLoggable(tag, level) ||
                (level != Log.INFO && Log.isLoggable(LOGGING_MIN_LEVEL_TAG, level))
        } else {
            Log.isLoggable(tag, level)
        }
    }
}
