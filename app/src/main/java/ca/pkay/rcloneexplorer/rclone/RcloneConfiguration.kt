package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.net.Uri
import android.widget.Toast
import ca.pkay.rcloneexplorer.Database.json.Exporter
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import ca.pkay.rcloneexplorer.config.SharedPreferencesBackup
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.process.ProcessRequest
import ca.pkay.rcloneexplorer.util.FLog
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.HashMap
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal class RcloneConfigReadException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/** Raised when rclone could not confirm that a remote was deleted from the config. */
internal class RcloneRemoteDeleteException(
    val remoteName: String,
    val exitCode: Int? = null,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal const val CONFIG_ENCRYPTION_TIMEOUT_MILLIS = 5_000L

private const val DEFAULT_CAPTURE_TIMEOUT_MILLIS = 120_000L

internal class ZipExtractionHooks(
    val openZipFile: (File) -> ZipFile = { ZipFile(it) },
    val openCrcStream: (File) -> InputStream = { it.inputStream() },
    val beforeReturn: () -> Unit = {},
)

/** Outcome of validating a configuration file against the native rclone parser. */
internal enum class ConfigValidation {
    VALID,
    ENCRYPTED,
    MALFORMED,
    EXECUTION_ERROR,
    ;

    val isAccepted: Boolean
        get() = this == VALID || this == ENCRYPTED
}

private enum class ConfigEncryption {
    NONE,
    ENCRYPTED_V0,
    INVALID,
}

/** Inspects the on-disk format of a configuration file without invoking rclone. */
private object ConfigEncryptionInspector {
    private const val ENCRYPTED_V0_HEADER = "RCLONE_ENCRYPT_V0:"
    private const val ENCRYPTED_MIN_DECODED_BYTES = 40
    private const val BASE64_BODY_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    @Throws(IOException::class)
    fun inspectEncryption(file: File): ConfigEncryption = inspectLines(file.readLines(StandardCharsets.UTF_8))

    @Throws(IOException::class)
    suspend fun inspectEncryptionCancellable(file: File): ConfigEncryption {
        val content = ConfigFileCoordinator.readTextCancellable(file)
        return inspectLines(content.reader().use { it.readLines() })
    }

    private fun inspectLines(lines: List<String>): ConfigEncryption {
        val contentLineIndex = lines.indexOfFirst { isContentLine(it) }
        return if (contentLineIndex < 0) {
            ConfigEncryption.NONE
        } else {
            val line = lines[contentLineIndex].trim()
            when {
                line == ENCRYPTED_V0_HEADER -> {
                    val payload = lines.drop(contentLineIndex + 1).joinToString(separator = "")
                    validateEncryptedPayload(payload)
                }

                line.startsWith("RCLONE_ENCRYPT_V") -> {
                    ConfigEncryption.INVALID
                }

                else -> {
                    ConfigEncryption.NONE
                }
            }
        }
    }

    private fun isContentLine(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.isNotEmpty() && !trimmed.startsWith("#") && !trimmed.startsWith(";")
    }

    private fun validateEncryptedPayload(encoded: String): ConfigEncryption =
        when {
            encoded.isEmpty() || encoded.length % 4 != 0 -> {
                ConfigEncryption.INVALID
            }

            else -> {
                val padding =
                    when {
                        encoded.endsWith("==") -> 2
                        encoded.endsWith("=") -> 1
                        else -> 0
                    }
                val body = encoded.substring(0, encoded.length - padding)
                val decodedLength = encoded.length / 4 * 3 - padding
                if (body.any { !isBase64BodyCharacter(it) } ||
                    decodedLength < ENCRYPTED_MIN_DECODED_BYTES
                ) {
                    ConfigEncryption.INVALID
                } else {
                    ConfigEncryption.ENCRYPTED_V0
                }
            }
        }

    private fun isBase64BodyCharacter(character: Char): Boolean = character in BASE64_BODY_CHARS
}

/** Classifies native validation failures from rclone diagnostics and log output. */
private object ConfigFailureClassifier {
    private const val REDACTED_DIAGNOSTIC = "[redacted]"
    private val MALFORMED_CONFIG_MARKERS =
        listOf(
            "could not parse line",
            "empty section name not allowed",
            "unsupported configuration encryption",
            "failed to load base64 encoded data",
            "configuration data too short",
        )
    private val ENCRYPTION_FAILURE_MARKERS =
        listOf(
            "unable to decrypt configuration",
            "couldn't decrypt configuration",
            "could not decrypt configuration",
            "failed to decrypt configuration",
            "incorrect password",
            "config file is encrypted",
            "set rclone_config_pass",
        )

    fun classifyFailure(
        encryption: ConfigEncryption,
        diagnostic: String,
        combined: String,
        hasRawLog: Boolean,
    ): ConfigValidation =
        when {
            encryption == ConfigEncryption.ENCRYPTED_V0 -> {
                classifyEncryptedFailure(diagnostic, combined, hasRawLog)
            }

            isMalformedConfigFailure(combined) -> {
                ConfigValidation.MALFORMED
            }

            else -> {
                ConfigValidation.EXECUTION_ERROR
            }
        }

    private fun classifyEncryptedFailure(
        diagnostic: String,
        combined: String,
        hasRawLog: Boolean,
    ): ConfigValidation =
        when {
            isEncryptionFailure(combined) -> ConfigValidation.ENCRYPTED

            isMalformedConfigFailure(combined) -> ConfigValidation.MALFORMED

            // Without a raw log, a fully redacted nonzero diagnostic is the only native signal
            // available for a structurally valid encrypted config.
            !hasRawLog && diagnostic.trim() == REDACTED_DIAGNOSTIC -> ConfigValidation.ENCRYPTED

            else -> ConfigValidation.EXECUTION_ERROR
        }

    private fun isMalformedConfigFailure(output: String): Boolean {
        val normalized = output.lowercase()
        return MALFORMED_CONFIG_MARKERS.any { normalized.contains(it) }
    }

    fun isEncryptionFailure(output: String): Boolean {
        val normalized = output.lowercase()
        return ENCRYPTION_FAILURE_MARKERS.any { normalized.contains(it) }
    }

    fun combinedOutput(output: ProcessExecutor.Output): String = output.text + "\n" + output.diagnostic
}

/** Runs native config validation and maps its process outcome to a [ConfigValidation]. */
@Suppress("TooManyFunctions")
private object ConfigValidationEngine {
    private const val TAG = "RcloneConfiguration"

    private sealed interface CaptureResult {
        data object ExecutionError : CaptureResult

        data class Completed(
            val output: ProcessExecutor.Output,
        ) : CaptureResult
    }

    private sealed interface ValidationInput {
        data class Ready(
            val encryption: ConfigEncryption,
        ) : ValidationInput

        data class Rejected(
            val result: ConfigValidation,
        ) : ValidationInput
    }

    fun validate(
        context: Context,
        runner: RcloneProcessRunner,
        path: String,
    ): ConfigValidation =
        when (val input = inspectInput(path)) {
            is ValidationInput.Rejected -> input.result
            is ValidationInput.Ready -> runNativeValidation(context, runner, path, input.encryption)
        }

    suspend fun validateCancellable(
        context: Context,
        runner: RcloneProcessRunner,
        path: String,
    ): ConfigValidation {
        currentCoroutineContext().ensureActive()
        val result =
            when (val input = inspectInputCancellable(path)) {
                is ValidationInput.Rejected -> {
                    input.result
                }

                is ValidationInput.Ready -> {
                    runNativeValidationCancellable(context, runner, path, input.encryption)
                }
            }
        currentCoroutineContext().ensureActive()
        return result
    }

    private fun inspectInput(path: String): ValidationInput {
        val file = File(path)
        if (!file.isFile) {
            return ValidationInput.Rejected(ConfigValidation.MALFORMED)
        }
        val encryption =
            try {
                ConfigEncryptionInspector.inspectEncryption(file)
            } catch (e: IOException) {
                FLog.e(TAG, "validateConfig: unable to read config file", e)
                null
            }
        return validationInput(encryption)
    }

    private suspend fun inspectInputCancellable(path: String): ValidationInput {
        currentCoroutineContext().ensureActive()
        val file = File(path)
        if (!file.isFile) {
            return ValidationInput.Rejected(ConfigValidation.MALFORMED)
        }
        val encryption =
            try {
                ConfigEncryptionInspector.inspectEncryptionCancellable(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                FLog.e(TAG, "validateConfig: unable to read config file", e)
                null
            }
        return validationInput(encryption)
    }

    private fun validationInput(encryption: ConfigEncryption?): ValidationInput =
        when (encryption) {
            null -> ValidationInput.Rejected(ConfigValidation.EXECUTION_ERROR)
            ConfigEncryption.INVALID -> ValidationInput.Rejected(ConfigValidation.MALFORMED)
            else -> ValidationInput.Ready(encryption)
        }

    fun isConfigEncrypted(
        file: File,
        runner: RcloneProcessRunner,
    ): Boolean =
        if (!file.exists()) {
            false
        } else {
            inspectAndCheckEncryption(file, runner)
        }

    suspend fun isConfigEncryptedCancellable(
        file: File,
        runner: RcloneProcessRunner,
        timeoutMillis: Long = CONFIG_ENCRYPTION_TIMEOUT_MILLIS,
    ): Boolean {
        currentCoroutineContext().ensureActive()
        if (!file.exists()) {
            return false
        }
        val encryption =
            try {
                ConfigEncryptionInspector.inspectEncryptionCancellable(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                FLog.e(TAG, "isConfigEncrypted: unable to read config file", e)
                ConfigEncryption.INVALID
            }
        return when (encryption) {
            ConfigEncryption.ENCRYPTED_V0 -> true
            ConfigEncryption.INVALID -> false
            ConfigEncryption.NONE -> nativeConfigEncryptedCancellable(runner, timeoutMillis)
        }
    }

    private fun runNativeValidation(
        context: Context,
        runner: RcloneProcessRunner,
        path: String,
        encryption: ConfigEncryption,
    ): ConfigValidation {
        val logFile = createValidationLog(context)
        return try {
            val command = validationCommand(runner, path, logFile)
            evaluateCapture(encryption, capture(runner, command, "validateConfig"), logFile)
        } finally {
            logFile?.delete()
        }
    }

    private suspend fun runNativeValidationCancellable(
        context: Context,
        runner: RcloneProcessRunner,
        path: String,
        encryption: ConfigEncryption,
    ): ConfigValidation {
        val logFile = createValidationLog(context)
        return try {
            val command = validationCommand(runner, path, logFile)
            evaluateCapture(encryption, captureCancellable(runner, command, "validateConfig"), logFile)
        } finally {
            logFile?.delete()
        }
    }

    private fun evaluateCapture(
        encryption: ConfigEncryption,
        result: CaptureResult,
        logFile: File?,
    ): ConfigValidation =
        when (result) {
            CaptureResult.ExecutionError -> {
                ConfigValidation.EXECUTION_ERROR
            }

            is CaptureResult.Completed -> {
                evaluateNativeResult(encryption, result.output, logFile)
            }
        }

    // Injected process executors may fail with unchecked exceptions; validation reports those as
    // execution errors instead of crashing callers.
    @Suppress("TooGenericExceptionCaught")
    private fun capture(
        runner: RcloneProcessRunner,
        command: Array<String>,
        operation: String,
    ): CaptureResult =
        try {
            CaptureResult.Completed(runner.capture(command))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            FLog.e(TAG, "$operation: error running rclone", e)
            CaptureResult.ExecutionError
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            FLog.e(TAG, "$operation: error waiting for rclone", e)
            CaptureResult.ExecutionError
        } catch (e: RuntimeException) {
            FLog.e(TAG, "$operation: error executing rclone", e)
            CaptureResult.ExecutionError
        }

    // Cancellation must destroy the native validation process and propagate instead of being
    // reported as an execution error; unexpected failures keep the same boolean contract.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun captureCancellable(
        runner: RcloneProcessRunner,
        command: Array<String>,
        operation: String,
        timeoutMillis: Long = DEFAULT_CAPTURE_TIMEOUT_MILLIS,
    ): CaptureResult =
        try {
            val output = runner.captureCancellable(command, timeoutMillis = timeoutMillis)
            currentCoroutineContext().ensureActive()
            CaptureResult.Completed(output)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            FLog.e(TAG, "$operation: error running rclone", e)
            CaptureResult.ExecutionError
        } catch (e: InterruptedException) {
            currentCoroutineContext().ensureActive()
            Thread.currentThread().interrupt()
            FLog.e(TAG, "$operation: error waiting for rclone", e)
            CaptureResult.ExecutionError
        } catch (e: RuntimeException) {
            currentCoroutineContext().ensureActive()
            FLog.e(TAG, "$operation: error executing rclone", e)
            CaptureResult.ExecutionError
        }

    private fun createValidationLog(context: Context): File? =
        try {
            File.createTempFile("rclone-config-check-", ".log", context.cacheDir)
        } catch (e: IOException) {
            FLog.e(TAG, "validateConfig: unable to create log file", e)
            null
        }

    private fun validationCommand(
        runner: RcloneProcessRunner,
        path: String,
        logFile: File?,
    ): Array<String> =
        buildList {
            add(runner.binary)
            add("-vvv")
            add("--ask-password=false")
            add("--config")
            add(path)
            if (logFile != null) {
                add("--log-file")
                add(logFile.absolutePath)
            }
            add("listremotes")
        }.toTypedArray()

    private fun evaluateNativeResult(
        encryption: ConfigEncryption,
        output: ProcessExecutor.Output,
        logFile: File?,
    ): ConfigValidation {
        if (output.accepted()) {
            return if (encryption == ConfigEncryption.ENCRYPTED_V0) {
                ConfigValidation.ENCRYPTED
            } else {
                ConfigValidation.VALID
            }
        }
        val rawLog = readValidationLog(logFile)
        val combined = ConfigFailureClassifier.combinedOutput(output) + "\n" + rawLog
        return ConfigFailureClassifier.classifyFailure(
            encryption,
            output.diagnostic,
            combined,
            hasRawLog = rawLog.isNotBlank(),
        )
    }

    private fun readValidationLog(logFile: File?): String =
        if (logFile == null || !logFile.isFile) {
            ""
        } else {
            try {
                logFile.readText(StandardCharsets.UTF_8)
            } catch (e: IOException) {
                FLog.e(TAG, "validateConfig: unable to read rclone log", e)
                ""
            }
        }

    private fun inspectAndCheckEncryption(
        file: File,
        runner: RcloneProcessRunner,
    ): Boolean {
        val encryption =
            try {
                ConfigEncryptionInspector.inspectEncryption(file)
            } catch (e: IOException) {
                FLog.e(TAG, "isConfigEncrypted: unable to read config file", e)
                return false
            }
        return when (encryption) {
            ConfigEncryption.ENCRYPTED_V0 -> true
            ConfigEncryption.INVALID -> false
            ConfigEncryption.NONE -> nativeConfigEncrypted(runner)
        }
    }

    private fun nativeConfigEncrypted(runner: RcloneProcessRunner): Boolean {
        val command = runner.createCommand("--ask-password=false", "listremotes")
        return when (val result = capture(runner, command, "isConfigEncrypted")) {
            CaptureResult.ExecutionError -> {
                false
            }

            is CaptureResult.Completed -> {
                val output = result.output
                !output.accepted() &&
                    ConfigFailureClassifier.isEncryptionFailure(ConfigFailureClassifier.combinedOutput(output))
            }
        }
    }

    private suspend fun nativeConfigEncryptedCancellable(
        runner: RcloneProcessRunner,
        timeoutMillis: Long,
    ): Boolean {
        currentCoroutineContext().ensureActive()
        val command = runner.createCommand("--ask-password=false", "listremotes")
        return when (
            val result =
                captureCancellable(runner, command, "isConfigEncrypted", timeoutMillis)
        ) {
            CaptureResult.ExecutionError -> {
                false
            }

            is CaptureResult.Completed -> {
                val output = result.output
                !output.accepted() &&
                    ConfigFailureClassifier.isEncryptionFailure(ConfigFailureClassifier.combinedOutput(output))
            }
        }
    }
}

/**
 * Rclone configuration commands and configuration-file backup/replacement.
 */
@Suppress("LargeClass")
internal class RcloneConfiguration(
    private val context: Context,
    private val runner: RcloneProcessRunner,
    private val writeDecryptedOutput: (File, String) -> Unit = { file, content ->
        ConfigFileCoordinator.writeText(file, content)
    },
    private val replaceFileOperation: (File, File) -> Unit = { staged, target ->
        ConfigFileCoordinator.replaceFile(staged, target)
    },
) {
    companion object {
        const val RCLONE_CONFIG_NAME_KEY = "rclone_remote_name"
        private const val TAG = "RcloneConfiguration"

        @Volatile
        private var compatibility: Boolean? = null
    }

    fun configCreate(options: MutableList<String>): Process? {
        // https://rclone.org/commands/rclone_config_create/
        // See the NB-comment why we need to pass --obscure.
        // Otherwise long passwords fail.
        options.add("--obscure")
        return config("create", options)
    }

    fun configUpdate(options: MutableList<String>): Process? {
        // https://rclone.org/commands/rclone_config_update/
        // Update preserves existing options instead of deleting/recreating the remote.
        // Do not pass --obscure here: edit forms include already-obscured password
        // values, and --obscure would double-obscure them. rclone still obscures
        // newly entered clear-text passwords automatically.
        return config("update", options)
    }

    fun config(
        task: String,
        options: List<String>,
    ): Process? {
        val command = runner.createCommand("config", task) + options.toTypedArray()
        return try {
            runner.stream(command)
        } catch (e: IOException) {
            FLog.e(TAG, "config $task: error starting rclone", e)
            null
        }
    }

    /**
     * Reads one remote config for callers that must distinguish a missing remote from
     * a failed config dump. Returns null only when the remote is absent.
     */
    fun getConfigOrThrow(
        name: String?,
        request: ProcessRequest = ProcessRequest(),
    ): HashMap<String, String>? {
        val targetName = name
        val selectedConfig = targetName?.let { readConfigDump(request).optJSONObject(it) } ?: return null
        val options = HashMap<String, String>()
        val keys = selectedConfig.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            options[key] = selectedConfig.optString(key)
        }
        options[RCLONE_CONFIG_NAME_KEY] = targetName
        return options
    }

    private fun readConfigDump(request: ProcessRequest): JSONObject {
        val command = runner.createCommand("config", "dump")
        val output =
            try {
                runner.capture(command, request = request)
            } catch (e: IOException) {
                configReadFailure("Could not read rclone config", e)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                configReadFailure("Interrupted while reading rclone config", e)
            }
        if (!output.accepted()) {
            runner.logDiagnostic(output)
            configReadFailure("rclone config dump failed")
        }
        return try {
            JSONObject(output.text)
        } catch (e: JSONException) {
            configReadFailure("Invalid rclone config output", e)
        }
    }

    private fun configReadFailure(
        message: String,
        cause: Throwable? = null,
    ): Nothing = throw RcloneConfigReadException(message, cause)

    fun getConfig(name: String?): HashMap<String, String>? {
        val targetName = name ?: return null
        val command = runner.createCommand("config", "dump")
        var configs = JSONObject()
        val options = HashMap<String, String>()
        try {
            val output = runner.capture(command)
            if (!output.accepted()) {
                Toasty.error(context, context.getString(R.string.error_getting_config), Toast.LENGTH_SHORT, true).show()
                runner.logDiagnostic(output)
            }
            configs = JSONObject(output.text)
        } catch (e: IOException) {
            FLog.e(TAG, "getRemotes: error retrieving remotes", e)
        } catch (e: InterruptedException) {
            FLog.e(TAG, "getRemotes: error retrieving remotes", e)
        } catch (e: JSONException) {
            FLog.e(TAG, "getRemotes: error retrieving remotes", e)
        }
        val selectedConfig = configs.optJSONObject(targetName) ?: return null
        val keys = selectedConfig.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            options[key] = selectedConfig.optString(key)
        }
        options[RCLONE_CONFIG_NAME_KEY] = targetName
        return options
    }

    @Throws(IOException::class)
    fun configInteractive(): Process {
        val command = runner.createCommand("config")
        return runner.stream(command, runner.getRcloneEnv())
    }

    // Each failure path surfaces a distinct user-facing delete error (failure/start/interrupt).
    @Suppress("ThrowsCount")
    suspend fun deleteRemote(remoteName: String) {
        withContext(Dispatchers.IO) {
            val command = runner.createCommandWithOptions("config", "delete", remoteName)
            try {
                val output =
                    ConfigFileCoordinator.withTransaction {
                        runner.captureCancellable(command)
                    }
                if (!output.accepted()) {
                    runner.logDiagnostic(output)
                    throw RcloneRemoteDeleteException(
                        remoteName = remoteName,
                        exitCode = output.code,
                        message = "rclone config delete failed with exit code ${output.code}",
                    )
                }
            } catch (e: IOException) {
                FLog.e(TAG, "deleteRemote: error starting rclone", e)
                throw RcloneRemoteDeleteException(
                    remoteName = remoteName,
                    message = "Could not start rclone to delete remote '$remoteName'",
                    cause = e,
                )
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                FLog.e(TAG, "deleteRemote: error waiting for rclone", e)
                throw RcloneRemoteDeleteException(
                    remoteName = remoteName,
                    message = "Interrupted while deleting remote '$remoteName'",
                    cause = e,
                )
            }
        }
    }

    fun obscure(pass: String): String? {
        val command = runner.createCommand("obscure", pass)
        return try {
            val output = runner.capture(command)
            if (!output.accepted()) {
                return null
            }
            output.text.lineSequence().firstOrNull()
        } catch (e: IOException) {
            FLog.e(TAG, "obscure: error starting rclone", e)
            // TODO: guard callers against null result
            null
        } catch (e: InterruptedException) {
            FLog.e(TAG, "obscure: error starting rclone", e)
            // TODO: guard callers against null result
            null
        }
    }

    fun isConfigEncrypted(): Boolean = ConfigValidationEngine.isConfigEncrypted(configFile(), runner)

    suspend fun isConfigEncryptedCancellable(timeoutMillis: Long = CONFIG_ENCRYPTION_TIMEOUT_MILLIS): Boolean =
        ConfigValidationEngine.isConfigEncryptedCancellable(configFile(), runner, timeoutMillis)

    suspend fun decryptConfig(password: String): Boolean =
        withContext(Dispatchers.IO) {
            ConfigFileCoordinator.withTransaction {
                decryptConfigLocked(password)
            }
        }

    @Suppress("ReturnCount")
    private suspend fun decryptConfigLocked(password: String): Boolean {
        val command = runner.createCommand("--ask-password=false", "config", "show")
        val environmentalVars = arrayOf("RCLONE_CONFIG_PASS=$password")
        val output =
            try {
                runner.captureCancellable(command, environmentalVars)
            } catch (e: IOException) {
                FLog.e(TAG, "decryptConfig: error running rclone", e)
                return false
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                FLog.e(TAG, "decryptConfig: error waiting for rclone", e)
                return false
            }
        if (!output.accepted()) {
            return false
        }
        currentCoroutineContext().ensureActive()
        return ConfigFileCoordinator.withFileLock {
            replaceWithDecryptedConfig(output.text)
        }
    }

    // Writing and replacing the staged config is the decryption commit boundary. Injected writers
    // and replacers can fail with unchecked exceptions; preserve the boolean failure contract and
    // the live configuration instead of letting the failure escape.
    @Suppress("ReturnCount", "TooGenericExceptionCaught")
    private fun replaceWithDecryptedConfig(outputText: String): Boolean {
        val target = configFile()
        val parent = target.parentFile ?: return false
        val staged =
            try {
                if (!parent.exists() && !parent.mkdirs()) {
                    return false
                }
                File.createTempFile("${target.name}.decrypt-", ".tmp", parent)
            } catch (e: IOException) {
                FLog.e(TAG, "decryptConfig: error creating staging file", e)
                return false
            }
        return try {
            val trimmed = outputText.trimEnd('\n', '\r')
            val decrypted =
                if (trimmed.isEmpty()) {
                    ""
                } else {
                    trimmed.lines().joinToString(separator = "\n", postfix = "\n")
                }
            writeDecryptedOutput(staged, decrypted)
            replaceFileOperation(staged, target)
            true
        } catch (e: Exception) {
            FLog.e(TAG, "decryptConfig: error replacing decrypted configuration", e)
            false
        } finally {
            if (staged.exists()) {
                staged.delete()
            }
        }
    }

    fun isConfigFileCreated(): Boolean {
        val configFile = context.filesDir.path + "/rclone.conf"
        return File(configFile).exists()
    }

    // on all devices, look under ./Android/data/ca.pkay.rcloneexplorer/files/rclone.conf
    fun searchExternalConfig(): Uri? {
        val extDir = context.getExternalFilesDirs(null)
        for (dir in extDir) {
            val file = File("$dir/rclone.conf")
            if (file.exists() && isValidConfig(file.absolutePath)) {
                return Uri.fromFile(file)
            }
        }
        return null
    }

    @Throws(IOException::class)
    fun getFileFromZip(
        uri: Uri,
        target: String,
        targetfile: File,
    ): File? {
        val archive = File.createTempFile("rclone-import-", ".zip", context.cacheDir)
        try {
            openConfigInputStream(uri).use { input -> copyStreamToFile(input, archive) }
            return extractZipEntry(archive, target, targetfile)
        } finally {
            archive.delete()
        }
    }

    @Throws(IOException::class)
    internal suspend fun getFileFromZipCancellable(
        uri: Uri,
        target: String,
        targetfile: File,
    ): File? {
        currentCoroutineContext().ensureActive()
        val archive = File.createTempFile("rclone-import-", ".zip", context.cacheDir)
        try {
            openConfigInputStreamCancellable(uri).use { input ->
                ConfigFileCoordinator.copyStreamCancellable(input, archive)
            }
            return extractZipEntryCancellable(archive, target, targetfile)
        } finally {
            archive.delete()
        }
    }

    @Throws(IOException::class)
    internal suspend fun extractZipEntryCancellable(
        archive: File,
        entryName: String,
        targetFile: File,
        hooks: ZipExtractionHooks = ZipExtractionHooks(),
    ): File? {
        currentCoroutineContext().ensureActive()
        return useZipFileCancellable(archive, hooks.openZipFile) { zip ->
            val entry =
                ConfigFileCoordinator.runInterruptibleIo { zip.getEntry(entryName) }
                    ?: return@useZipFileCancellable null
            ConfigFileCoordinator.runInterruptibleIo { prepareExtractionTarget(entry, targetFile) }
            var extracted = false
            try {
                val input = ConfigFileCoordinator.openInterruptibleIo { zip.getInputStream(entry) }
                input.use { stream ->
                    ConfigFileCoordinator.copyStreamCancellable(stream, targetFile)
                }
                verifyZipEntryCancellable(targetFile, entry, hooks.openCrcStream)
                hooks.beforeReturn()
                currentCoroutineContext().ensureActive()
                val result = targetFile
                extracted = true
                result
            } finally {
                if (!extracted) {
                    targetFile.delete()
                }
            }
        }
    }

    @Throws(IOException::class)
    internal fun extractZipEntry(
        archive: File,
        entryName: String,
        targetFile: File,
    ): File? {
        ZipFile(archive).use { zip ->
            val entry = zip.getEntry(entryName) ?: return null
            prepareExtractionTarget(entry, targetFile)
            try {
                zip.getInputStream(entry).use { input ->
                    copyStreamToFile(input, targetFile)
                }
                verifyZipEntry(targetFile, entry)
            } catch (e: IOException) {
                targetFile.delete()
                throw e
            }
        }
        return targetFile
    }

    @Throws(IOException::class)
    private fun prepareExtractionTarget(
        entry: ZipEntry,
        targetFile: File,
    ) {
        if (entry.isDirectory) {
            throw IOException("Zip entry is a directory: ${entry.name}")
        }
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Unable to create staging directory")
        }
    }

    @Throws(IOException::class)
    private fun verifyZipEntry(
        extractedFile: File,
        entry: ZipEntry,
    ) {
        if (entry.size >= 0 && extractedFile.length() != entry.size) {
            throw IOException("Corrupt zip entry size: ${entry.name}")
        }
        if (entry.crc >= 0 && computeCrc32(extractedFile) != entry.crc) {
            throw IOException("Corrupt zip entry checksum: ${entry.name}")
        }
    }

    @Throws(IOException::class)
    private fun computeCrc32(file: File): Long {
        val crc = CRC32()
        CheckedInputStream(file.inputStream(), crc).use { input ->
            val buffer = ByteArray(4096)
            while (input.read(buffer) >= 0) {
                // Read the entry to update the checksum.
            }
        }
        return crc.value
    }

    @Throws(IOException::class)
    private suspend fun verifyZipEntryCancellable(
        extractedFile: File,
        entry: ZipEntry,
        openCrcStream: (File) -> InputStream,
    ) {
        if (entry.size >= 0 && extractedFile.length() != entry.size) {
            throw IOException("Corrupt zip entry size: ${entry.name}")
        }
        if (entry.crc >= 0 && computeCrc32Cancellable(extractedFile, openCrcStream) != entry.crc) {
            throw IOException("Corrupt zip entry checksum: ${entry.name}")
        }
    }

    @Throws(IOException::class)
    private suspend fun computeCrc32Cancellable(
        file: File,
        openCrcStream: (File) -> InputStream,
    ): Long =
        computeCrc32CancellableStream(
            ConfigFileCoordinator.openInterruptibleIo { openCrcStream(file) },
        )

    @Throws(Exception::class)
    fun readDatabaseJson(uri: Uri): String = readTextfileFromZip(uri, "rcx.json-tmp", "rcx.json")

    @Throws(Exception::class)
    fun readSharedPrefs(uri: Uri): String = readTextfileFromZip(uri, "rcx.prefs-tmp", "rcx.prefs")

    @Throws(Exception::class)
    fun readTextfileFromZip(
        uri: Uri,
        tempfile: String,
        targetfile: String,
    ): String {
        val temp =
            getFileFromZip(uri, targetfile, File(context.cacheDir.path, tempfile))
                ?: throw IOException("Missing $targetfile in backup archive")
        return try {
            temp.readText(StandardCharsets.UTF_8)
        } finally {
            temp.delete()
        }
    }

    fun configFile(): File = File(runner.configFile)

    @Throws(Exception::class)
    suspend fun copyConfigFileFromZip(uri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            ConfigFileCoordinator.withTransaction {
                withStagedConfigFile("rclone.conf-zip-") { tempFile ->
                    val extracted = getFileFromZipCancellable(uri, "rclone.conf", tempFile)
                    if (extracted == null) {
                        false
                    } else {
                        commitStagedConfig(tempFile)
                    }
                }
            }
        }

    @Throws(IOException::class)
    internal fun importStagedConfig(
        stagedFile: File,
        beforeReplace: () -> Unit = {},
    ): Boolean =
        runBlocking {
            importStagedConfigCancellable(stagedFile, beforeReplace)
        }

    @Throws(IOException::class)
    internal suspend fun importStagedConfigCancellable(
        stagedFile: File,
        beforeReplace: () -> Unit = {},
    ): Boolean =
        withStagedConfigFile("${configFile().name}-import-") { tempFile ->
            currentCoroutineContext().ensureActive()
            stagedFile.inputStream().use { input ->
                ConfigFileCoordinator.copyStreamCancellable(input, tempFile)
            }
            commitStagedConfig(tempFile, beforeReplace)
        }

    /**
     * Copies an already validated configuration into the configuration directory
     * and replaces the live file. Validation may run before the generation gate
     * is acquired; [beforeReplace] is invoked immediately before the atomic file
     * replacement so callers can persist crash-recovery state first.
     */
    @Throws(IOException::class)
    internal suspend fun importValidatedStagedConfigCancellable(
        stagedFile: File,
        beforeReplace: () -> Unit = {},
    ): Boolean =
        withStagedConfigFile("${configFile().name}-import-") { tempFile ->
            currentCoroutineContext().ensureActive()
            stagedFile.inputStream().use { input ->
                ConfigFileCoordinator.copyStreamCancellable(input, tempFile)
            }
            currentCoroutineContext().ensureActive()
            beforeReplace()
            currentCoroutineContext().ensureActive()
            replaceConfigFile(tempFile)
            true
        }

    private suspend fun commitStagedConfig(
        stagedFile: File,
        beforeReplace: () -> Unit = {},
    ): Boolean =
        try {
            currentCoroutineContext().ensureActive()
            if (!isValidConfigCancellable(stagedFile.absolutePath)) {
                false
            } else {
                currentCoroutineContext().ensureActive()
                beforeReplace()
                currentCoroutineContext().ensureActive()
                replaceConfigFile(stagedFile)
                true
            }
        } finally {
            if (stagedFile.exists()) {
                stagedFile.delete()
            }
        }

    @Throws(IOException::class)
    fun replaceConfigFile(stagedFile: File) {
        ConfigFileCoordinator.withFileLock {
            replaceFileOperation(stagedFile, configFile())
        }
    }

    /**
     * Replaces the config by replacing rclone.conf.
     * First a rclone.conf-tmp is created, which is then verified to be working.
     * Then rclone.conf is replaced by the temp file.
     */
    @Throws(IOException::class)
    private fun openConfigInputStream(uri: Uri): InputStream {
        // The exact cause of the NPE is unknown, but the effect is the same
        // - the copy process has failed, therefore bubble an IOException
        // for handling at the appropriate layers.
        val inputStream =
            try {
                context.contentResolver.openInputStream(uri)
            } catch (e: NullPointerException) {
                throw IOException(e)
            }
        return inputStream ?: throw IOException("Unable to open configuration source")
    }

    @Throws(IOException::class)
    private suspend fun openConfigInputStreamCancellable(uri: Uri): InputStream =
        ConfigFileCoordinator.openInterruptibleIo { openConfigInputStream(uri) }

    @Throws(IOException::class)
    private fun copyStreamToFile(
        input: InputStream,
        target: File,
    ) {
        try {
            FileOutputStream(target).use { output ->
                input.copyTo(output)
                output.flush()
            }
        } catch (e: IOException) {
            target.delete()
            throw e
        }
    }

    @Throws(IOException::class)
    suspend fun copyConfigFile(uri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            ConfigFileCoordinator.withTransaction {
                withStagedConfigFile("${configFile().name}-import-") { tempFile ->
                    openConfigInputStreamCancellable(uri).use { stream ->
                        ConfigFileCoordinator.copyStreamCancellable(stream, tempFile)
                    }
                    commitStagedConfig(tempFile)
                }
            }
        }

    private suspend fun <T> withStagedConfigFile(
        prefix: String,
        block: suspend (File) -> T,
    ): T {
        val target = configFile()
        val parent = target.parentFile ?: context.filesDir
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Unable to create configuration directory")
        }
        val tempFile = File.createTempFile(prefix, ".tmp", parent)
        return try {
            block(tempFile)
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    fun isValidConfig(path: String): Boolean = validateConfig(path).isAccepted

    fun validateConfig(path: String): ConfigValidation = ConfigValidationEngine.validate(context, runner, path)

    suspend fun isValidConfigCancellable(path: String): Boolean = validateConfigCancellable(path).isAccepted

    suspend fun validateConfigCancellable(path: String): ConfigValidation =
        ConfigValidationEngine.validateCancellable(context, runner, path)

    @Throws(IOException::class)
    fun exportConfigFile(uri: Uri) {
        val configJson = ConfigFileCoordinator.withFileLock { configFile().readText(StandardCharsets.UTF_8) }
        val databaseJson = exportDatabaseJson()
        val preferencesJson = exportPreferencesJson()
        val staged = File.createTempFile("rclone-backup-", ".zip", context.cacheDir)
        try {
            FileOutputStream(staged).use { fileOutput ->
                ZipOutputStream(fileOutput).use { zipOutputStream ->
                    writeZipEntry(zipOutputStream, "rcx.json", databaseJson)
                    writeZipEntry(zipOutputStream, "rcx.prefs", preferencesJson)
                    writeZipEntry(zipOutputStream, "rclone.conf", configJson)
                }
            }
            staged.inputStream().use { input ->
                val outputStream =
                    context.contentResolver.openOutputStream(uri)
                        ?: throw IOException("Unable to open configuration export destination")
                outputStream.use { output ->
                    input.copyTo(output)
                    output.flush()
                }
            }
        } finally {
            staged.delete()
        }
    }

    @Throws(IOException::class)
    private fun exportDatabaseJson(): String =
        try {
            Exporter.create(context)
        } catch (e: JSONException) {
            throw IOException("Unable to export database", e)
        }

    @Throws(IOException::class)
    private fun exportPreferencesJson(): String =
        try {
            SharedPreferencesBackup.export(context)
        } catch (e: JSONException) {
            throw IOException("Unable to export preferences", e)
        }

    @Throws(IOException::class)
    private fun writeZipEntry(
        zipOutputStream: ZipOutputStream,
        name: String,
        content: String,
    ) {
        zipOutputStream.putNextEntry(ZipEntry(name))
        zipOutputStream.write(content.toByteArray(StandardCharsets.UTF_8))
        zipOutputStream.closeEntry()
    }

    fun isCompatible(): Boolean {
        compatibility?.let { return it }
        synchronized(RcloneConfiguration::class.java) {
            if (compatibility == null) {
                compatibility = checkCompatibility()
            }
        }
        return compatibility!!
    }

    private fun checkCompatibility(): Boolean {
        val nativelibraryDir = context.applicationInfo.nativeLibraryDir
        val nativeRcloneBinary = File(nativelibraryDir, "librclone.so")
        if (!nativeRcloneBinary.exists()) {
            return false
        }
        if ("-1" == runner.getRcloneVersion()) {
            return false
        }
        return true
    }
}

@Suppress("TooGenericExceptionCaught")
private suspend fun <T> useZipFileCancellable(
    archive: File,
    openZipFile: (File) -> ZipFile,
    block: suspend (ZipFile) -> T,
): T {
    val zip = ConfigFileCoordinator.openInterruptibleIo { openZipFile(archive) }
    var failure: Throwable? = null
    return try {
        block(zip)
    } catch (e: Throwable) {
        failure = e
        throw e
    } finally {
        closeZipFile(zip, failure)
    }
}

@Suppress("TooGenericExceptionCaught")
private suspend fun closeZipFile(
    zip: ZipFile,
    failure: Throwable?,
) {
    var closeFailure: Throwable? = null
    withContext(NonCancellable) {
        try {
            ConfigFileCoordinator.runInterruptibleIo { zip.close() }
        } catch (e: Throwable) {
            closeFailure = e
        }
    }
    closeFailure?.let { error ->
        if (failure != null) {
            if (error !== failure) {
                failure.addSuppressed(error)
            }
        } else {
            throw error
        }
    }
}

private suspend fun computeCrc32CancellableStream(stream: InputStream): Long {
    val crc = CRC32()
    CheckedInputStream(stream, crc).use { input ->
        ConfigFileCoordinator.withCloseOnCancellation(input) {
            updateCrcCancellable(input)
        }
    }
    currentCoroutineContext().ensureActive()
    return crc.value
}

private suspend fun updateCrcCancellable(stream: InputStream) {
    val buffer = ByteArray(4096)
    while (ConfigFileCoordinator.runInterruptibleIo { stream.read(buffer) } >= 0) {
        // Read the entry to update the checksum.
    }
}
