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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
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
        withContext(ioDispatcher) {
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
        withContext(ioDispatcher) {
            ConfigValidationEngine.isConfigEncryptedCancellable(configFile(), runner, timeoutMillis)
        }

    suspend fun decryptConfig(password: String): Boolean =
        withContext(ioDispatcher) {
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

    suspend fun searchExternalConfigCancellable(): Uri? =
        withContext(ioDispatcher) {
            currentCoroutineContext().ensureActive()
            val extDir = context.getExternalFilesDirs(null)
            for (dir in extDir) {
                currentCoroutineContext().ensureActive()
                val file = File("$dir/rclone.conf")
                if (file.exists() && isValidConfigCancellable(file.absolutePath)) {
                    return@withContext Uri.fromFile(file)
                }
            }
            null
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
    ): File? = ConfigZipExtractor.extractZipEntryCancellable(archive, entryName, targetFile, hooks)

    @Throws(IOException::class)
    internal fun extractZipEntry(
        archive: File,
        entryName: String,
        targetFile: File,
    ): File? = ConfigZipExtractor.extractZipEntry(archive, entryName, targetFile)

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
        withContext(ioDispatcher) {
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
        withContext(ioDispatcher) {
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
        withContext(ioDispatcher) {
            ConfigValidationEngine.validateCancellable(context, runner, path)
        }

    @Throws(IOException::class)
    fun exportConfigFile(uri: Uri) {
        val configJson = ConfigFileCoordinator.withFileLock { configFile().readText(StandardCharsets.UTF_8) }
        val databaseJson = exportDatabaseJson()
        val preferencesJson = exportPreferencesJson()
        val staged = File.createTempFile("rclone-backup-", ".zip", context.cacheDir)
        try {
            writeBackupArchive(staged, databaseJson, preferencesJson, configJson)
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
    suspend fun exportConfigFileCancellable(uri: Uri) {
        withContext(ioDispatcher) {
            currentCoroutineContext().ensureActive()
            val configJson =
                ConfigFileCoordinator.runInterruptibleIo {
                    ConfigFileCoordinator.withFileLock { configFile().readText(StandardCharsets.UTF_8) }
                }
            currentCoroutineContext().ensureActive()
            val databaseJson = ConfigFileCoordinator.runInterruptibleIo { exportDatabaseJson() }
            currentCoroutineContext().ensureActive()
            val preferencesJson = ConfigFileCoordinator.runInterruptibleIo { exportPreferencesJson() }
            currentCoroutineContext().ensureActive()
            val staged = File.createTempFile("rclone-backup-", ".zip", context.cacheDir)
            try {
                ConfigFileCoordinator.runInterruptibleIo {
                    writeBackupArchive(staged, databaseJson, preferencesJson, configJson)
                }
                currentCoroutineContext().ensureActive()
                val input = ConfigFileCoordinator.openInterruptibleIo { staged.inputStream() }
                input.use { inputStream ->
                    val outputStream =
                        ConfigFileCoordinator.openInterruptibleIo {
                            context.contentResolver.openOutputStream(uri)
                                ?: throw IOException("Unable to open configuration export destination")
                        }
                    outputStream.use { output ->
                        ConfigFileCoordinator.copyStreamCancellable(inputStream, output)
                    }
                }
            } finally {
                staged.delete()
            }
        }
    }

    @Throws(IOException::class)
    private fun writeBackupArchive(
        staged: File,
        databaseJson: String,
        preferencesJson: String,
        configJson: String,
    ) {
        FileOutputStream(staged).use { fileOutput ->
            ZipOutputStream(fileOutput).use { zipOutputStream ->
                writeZipEntry(zipOutputStream, "rcx.json", databaseJson)
                writeZipEntry(zipOutputStream, "rcx.prefs", preferencesJson)
                writeZipEntry(zipOutputStream, "rclone.conf", configJson)
            }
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
