package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.os.Build
import ca.pkay.rcloneexplorer.Log2File
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.logsEnabled
import ca.pkay.rcloneexplorer.preferences.proxyEnvironmentSettings
import ca.pkay.rcloneexplorer.process.DiagnosticProcess
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.process.ProcessRequest
import ca.pkay.rcloneexplorer.process.StreamingProcess
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.SyncLog
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.InterruptedIOException
import java.util.ArrayList

/** Builds native rclone invocations and owns the process execution boundary. */
internal class RcloneProcessRunner(
    private val context: Context,
    internal val executor: ProcessExecutor = ProcessExecutor(spoolDirectory = context.cacheDir),
) {
    val binary: String = context.applicationInfo.nativeLibraryDir + "/librclone.so"
    val configFile: String = context.filesDir.path + "/rclone.conf"
    private val log2File = Log2File(context)
    private val settingsStore = SettingsStore(context)

    internal fun isLoggingEnabled(): Boolean = settingsStore.logsEnabled()

    internal fun createCommand(vararg args: String): Array<String> {
        val command = ArrayList<String>()
        command.add(binary)
        command.add("--config")
        command.add(configFile)
        if (isLoggingEnabled()) {
            command.add("-vvv")
        }
        command.addAll(args)
        return command.toTypedArray()
    }

    internal fun createCommandWithOptions(vararg args: String): Array<String> = createCommandWithOptions(args.toList())

    internal fun createCommandWithOptions(args: List<String>): Array<String> {
        val command = ArrayList<String>()
        val cachePath = context.cacheDir.absolutePath
        command.add(binary)
        command.add("--cache-chunk-path")
        command.add(cachePath)
        command.add("--cache-db-path")
        command.add(cachePath)
        command.add("--config")
        command.add(configFile)
        if (isLoggingEnabled()) {
            command.add("-vvv")
        }
        command.addAll(args)
        return command.toTypedArray()
    }

    fun getRcloneEnv(vararg overwriteOptions: String): Array<String> {
        val defaults = ArrayList<String>()
        val settings = settingsStore.proxyEnvironmentSettings()
        if (settings != null) {
            val noProxy = settings.noProxyHosts
            val protocol = settings.protocol
            val host = settings.host
            val user = settings.username
            val pass = settings.password
            val port = settings.port
            val auth = if ((user + pass).isNotEmpty()) "$user:$pass@" else ""
            val url = "$protocol://$auth$host:$port"
            // per https://golang.org/pkg/net/http/#ProxyFromEnvironment
            defaults.add("http_proxy=$url")
            defaults.add("https_proxy=$url")
            defaults.add("no_proxy=$noProxy")
        }

        // if TMPDIR is not set, golang uses /data/local/tmp which is only
        // accessible for the shell user
        defaults.add("TMPDIR=${context.cacheDir.absolutePath}")

        // Android 6 and older can reject chtimes on shared storage (rclone issues
        // #2446 and #4471). That flag makes the local backend report
        // ModTimeNotSupported, turning syncs into size-only comparisons; keep it
        // scoped to the affected OS versions.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            defaults.add("RCLONE_LOCAL_NO_SET_MODTIME=true")
        }

        val environmentValues = ArrayList(defaults)
        for (overwrite in overwriteOptions) {
            val optionName = overwrite.substringBefore('=')
            val iterator = environmentValues.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().startsWith(optionName)) {
                    iterator.remove()
                }
            }
            environmentValues.add(overwrite)
        }
        return environmentValues.toTypedArray()
    }

    fun capture(
        command: Array<String>,
        env: Array<String> = emptyArray(),
        request: ProcessRequest = ProcessRequest(),
    ): ProcessExecutor.Output = executor.capture(command, env, request)

    fun stream(
        command: Array<String>,
        env: Array<String> = emptyArray(),
    ): StreamingProcess = executor.stream(command, env)

    fun logDiagnostic(output: ProcessExecutor.Output) {
        val text = "Exit ${output.code}: ${output.diagnostic}"
        log2File.log(text)
        SyncLog.error(context, "Rclone operation", text)
    }

    fun logErrorOutput(process: Process?) {
        if (process == null) {
            return
        }
        if (!isLoggingEnabled()) {
            return
        }
        val logOutput =
            if (process is DiagnosticProcess) {
                process.awaitDiagnosticText()
            } else {
                readLegacyErrorOutput(process, TAG) ?: return
            }
        log2File.log(logOutput)
        SyncLog.error(context, "Rclone operation", logOutput)
    }

    fun getRcloneVersion(): String {
        val command = createCommand("--version")
        return try {
            val output = capture(command)
            if (!output.accepted()) {
                logDiagnostic(output)
                return "-1"
            }
            val firstLine = output.text.lineSequence().firstOrNull() ?: return "-1"
            val version = firstLine.split("\\s+".toRegex())
            if (version.size > 1) version[1] else "-1"
        } catch (e: IOException) {
            FLog.e(TAG, "getRcloneVersion: error running rclone", e)
            "-1"
        } catch (e: InterruptedException) {
            FLog.e(TAG, "getRcloneVersion: error running rclone", e)
            "-1"
        }
    }

    private companion object {
        const val TAG = "RcloneProcessRunner"
    }
}

private const val DEFAULT_CAPTURE_TIMEOUT_MILLIS = 120_000L

internal suspend fun RcloneProcessRunner.captureCancellable(
    command: Array<String>,
    env: Array<String> = emptyArray(),
    timeoutMillis: Long = DEFAULT_CAPTURE_TIMEOUT_MILLIS,
): ProcessExecutor.Output = executor.captureCancellable(command, env, timeoutMillis = timeoutMillis)

private fun readLegacyErrorOutput(
    process: Process,
    tag: String,
): String? {
    val stringBuilder = StringBuilder(100)
    try {
        BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                stringBuilder.append(line).append("\n")
            }
        }
    } catch (iioe: InterruptedIOException) {
        FLog.i(
            tag,
            "logErrorOutput: process died while reading (${iioe.javaClass.simpleName}). Log may be incomplete.",
        )
    } catch (e: IOException) {
        if ("Stream closed" == e.message) {
            FLog.d(tag, "logErrorOutput: could not read stderr, process stream is already closed")
        } else {
            FLog.e(tag, "logErrorOutput: ", e)
        }
        return null
    }
    return stringBuilder.toString()
}
