package ca.pkay.rcloneexplorer.util

import android.util.Log
import java.util.IllegalFormatException
import ca.pkay.rcloneexplorer.BuildConfig

/**
 * A simple wrapper around [Log] to enable easier debugging without
 * slowing down all app functions.
 */
object FLog {

    private const val PATTERN_PATH = "/"
    private const val REPLACE_PATH = "***anonymized_path***"
    private const val PATTERN_URI = "content://"
    private const val REPLACE_URI = "***anonymized_uri***"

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
            Log.w(tag, applyFormatting(message, args), e)
        }
    }

    private class LoggedError : Throwable() {

        init {
            removeLogTrace()
        }

        private fun removeLogTrace() {
            val traces = stackTrace
            // The constuructor is called indirectly, i.e. rewind by 2
            val trim = 1
            if (traces.size > trim) {
                val trimmed = Array(traces.size - trim) { traces[it + trim] }
                setStackTrace(trimmed)
            }
        }
    }

    // Callers must ensure that any potentially tainted in formatting args
    // is filtered by anonymizeArgument()
    @JvmStatic
    fun e(tag: String, message: String, vararg args: Any?) {
        if (isLoggable(tag, Log.ERROR)) {
            Log.e(tag, applyFormatting(message, args))
        }
    }

    // Callers must ensure that any potentially tainted in formatting args
    // is filtered by anonymizeArgument()
    @JvmStatic
    fun e(tag: String, message: String, e: Throwable, vararg args: Any?) {
        val formatted = applyFormatting(message, args)
        if (isLoggable(tag, Log.ERROR)) {
            Log.e(tag, formatted, e)
        }
    }

    private fun applyFormatting(message: String, args: Array<out Any?>): String {
        return if (args.isEmpty()) {
            message
        } else {
            try {
                String.format(message, *args)
            } catch (e: IllegalFormatException) {
                // We really shouldn't crash here even if there is a format
                // error since this is usally used without in error logging
                // itself.
                message
            }
        }
    }

    private fun applyAnonimizedFormatting(message: String, args: Array<Any?>): String {
        for (i in args.indices) {
            if (args[i] is String) {
                args[i] = anonymizeArgument(args[i] as String)
            }
        }
        return applyFormatting(message, args)
    }

    // Ensure regulatory compliance by removing any potentially tainted data.
    private fun anonymizeArgument(arg: String): String {
        // Anonymize file paths (may contain private data in file names)
        if (arg.startsWith(PATTERN_PATH)) {
            return REPLACE_PATH
            // Anonymize content uris (may contain private data in uri)
        } else if (arg.startsWith(PATTERN_URI)) {
            return REPLACE_URI
        }
        return arg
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
