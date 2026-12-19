package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets

private const val DEFAULT_CAPTURE_TIMEOUT_MILLIS = 120_000L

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
internal object ConfigValidationEngine {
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
            evaluateCaptureCancellable(
                encryption,
                captureCancellable(runner, command, "validateConfig"),
                logFile,
            )
        } finally {
            logFile?.delete()
        }
    }

    private suspend fun evaluateCaptureCancellable(
        encryption: ConfigEncryption,
        result: CaptureResult,
        logFile: File?,
    ): ConfigValidation =
        when (result) {
            CaptureResult.ExecutionError -> {
                ConfigValidation.EXECUTION_ERROR
            }

            is CaptureResult.Completed -> {
                evaluateNativeResultCancellable(encryption, result.output, logFile)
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
            return acceptedResult(encryption)
        }
        return classifyFailure(encryption, output, readValidationLog(logFile))
    }

    private suspend fun evaluateNativeResultCancellable(
        encryption: ConfigEncryption,
        output: ProcessExecutor.Output,
        logFile: File?,
    ): ConfigValidation {
        if (output.accepted()) {
            return acceptedResult(encryption)
        }
        val rawLog = readValidationLogCancellable(logFile)
        currentCoroutineContext().ensureActive()
        return classifyFailure(encryption, output, rawLog)
    }

    private fun acceptedResult(encryption: ConfigEncryption): ConfigValidation =
        if (encryption == ConfigEncryption.ENCRYPTED_V0) {
            ConfigValidation.ENCRYPTED
        } else {
            ConfigValidation.VALID
        }

    private fun classifyFailure(
        encryption: ConfigEncryption,
        output: ProcessExecutor.Output,
        rawLog: String,
    ): ConfigValidation {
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

    private suspend fun readValidationLogCancellable(logFile: File?): String {
        if (logFile == null || !logFile.isFile) {
            return ""
        }
        return try {
            ConfigFileCoordinator.readTextCancellable(logFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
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
