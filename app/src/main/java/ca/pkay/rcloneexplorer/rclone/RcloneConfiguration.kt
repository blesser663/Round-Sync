package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.net.Uri
import android.widget.Toast
import ca.pkay.rcloneexplorer.Database.json.Exporter
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.config.SharedPreferencesBackup
import ca.pkay.rcloneexplorer.util.FLog
import es.dmoral.toasty.Toasty
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.Arrays
import java.util.HashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal class RcloneConfigReadException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/** Rclone configuration commands and configuration-file backup/replacement. */
internal class RcloneConfiguration(
    private val context: Context,
    private val runner: RcloneProcessRunner,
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
    fun getConfigOrThrow(name: String?): HashMap<String, String>? {
        val targetName = name ?: return null
        val configs = readConfigDump()
        val selectedConfig = configs.optJSONObject(targetName) ?: return null
        val options = HashMap<String, String>()
        val keys = selectedConfig.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            options[key] = selectedConfig.optString(key)
        }
        options[RCLONE_CONFIG_NAME_KEY] = targetName
        return options
    }

    private fun readConfigDump(): JSONObject {
        val command = runner.createCommand("config", "dump")
        val output =
            try {
                runner.capture(command)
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

    fun deleteRemote(remoteName: String) {
        val command = runner.createCommandWithOptions("config", "delete", remoteName)
        try {
            runner.capture(command)
        } catch (e: IOException) {
            FLog.e(TAG, "deleteRemote: error starting rclone", e)
        } catch (e: InterruptedException) {
            FLog.e(TAG, "deleteRemote: error starting rclone", e)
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

    fun isConfigEncrypted(): Boolean {
        if (!isConfigFileCreated()) {
            return false
        }
        val command = runner.createCommand("--ask-password=false", "listremotes")
        return try {
            !runner.capture(command).accepted()
        } catch (e: IOException) {
            FLog.e(TAG, "Error running rclone %s", e, Arrays.toString(command))
            false
        } catch (e: InterruptedException) {
            FLog.e(TAG, "Error running rclone %s", e, Arrays.toString(command))
            false
        }
    }

    fun decryptConfig(password: String): Boolean {
        val command = runner.createCommand("--ask-password=false", "config", "show")
        val environmentalVars = arrayOf("RCLONE_CONFIG_PASS=$password")
        val output =
            try {
                runner.capture(command, environmentalVars)
            } catch (e: IOException) {
                FLog.e(TAG, "decryptConfig: error running rclone", e)
                return false
            } catch (e: InterruptedException) {
                FLog.e(TAG, "decryptConfig: error waiting for rclone", e)
                return false
            }
        if (!output.accepted()) {
            return false
        }
        val appsFileDir = context.filesDir.path
        val file = File(appsFileDir, "rclone.conf")
        try {
            file.delete()
            file.createNewFile()
            OutputStreamWriter(FileOutputStream(file)).use { writer ->
                output.text.lineSequence().forEach { line ->
                    writer.append(line)
                    writer.append("\n")
                }
            }
        } catch (e: IOException) {
            FLog.e(TAG, "decryptConfig: error reading stdout", e)
            return false
        }
        return true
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
        val inputStream = openConfigInputStream(uri)
        ZipInputStream(BufferedInputStream(inputStream)).use { zipInputStream ->
            var zipEntry = zipInputStream.nextEntry
            while (zipEntry != null) {
                if (zipEntry.name == target) {
                    copyZipEntry(zipInputStream, targetfile)
                    zipInputStream.closeEntry()
                    return targetfile
                }
                zipInputStream.closeEntry()
                zipEntry = zipInputStream.nextEntry
            }
        }
        return null
    }

    private fun copyZipEntry(
        zipInputStream: ZipInputStream,
        targetfile: File,
    ) {
        val buffer = ByteArray(1024)
        try {
            FileOutputStream(targetfile).use { fileOutputStream ->
                var count = zipInputStream.read(buffer)
                while (count != -1) {
                    fileOutputStream.write(buffer, 0, count)
                    count = zipInputStream.read(buffer)
                }
                fileOutputStream.flush()
            }
        } catch (e: IOException) {
            targetfile.delete()
            throw e
        }
    }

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
            getFileFromZip(uri, targetfile, File(context.filesDir.path, tempfile))
                ?: throw IOException("Missing $targetfile in backup archive")
        return try {
            temp.readText(StandardCharsets.UTF_8)
        } finally {
            temp.delete()
        }
    }

    fun configFile(): File = File(runner.configFile)

    @Throws(Exception::class)
    fun copyConfigFileFromZip(uri: Uri): Boolean {
        val tempFile =
            getFileFromZip(uri, "rclone.conf", File(context.filesDir.path, "rclone.conf-tmp"))
                ?: return false
        val valid = isValidConfig(tempFile.absolutePath)
        if (valid) {
            try {
                replaceConfigFile(tempFile)
            } catch (e: IOException) {
                tempFile.delete()
                throw e
            }
        } else {
            tempFile.delete()
        }
        return valid
    }

    @Throws(IOException::class)
    fun replaceConfigFile(stagedFile: File) {
        val target = configFile()
        if (!stagedFile.renameTo(target)) {
            throw IOException("Unable to replace rclone configuration")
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
    fun copyConfigFile(uri: Uri): Boolean {
        val appsFileDir = context.filesDir.path
        val stream = openConfigInputStream(uri)
        val tempFile = File(appsFileDir, "rclone.conf-tmp")
        try {
            stream.use { input ->
                FileOutputStream(tempFile).use { fileOutputStream ->
                    val buffer = ByteArray(4096)
                    var offset = input.read(buffer)
                    while (offset > 0) {
                        fileOutputStream.write(buffer, 0, offset)
                        offset = input.read(buffer)
                    }
                    fileOutputStream.flush()
                }
            }
        } catch (e: IOException) {
            tempFile.delete()
            throw e
        }
        val valid = isValidConfig(tempFile.absolutePath)
        if (valid) {
            try {
                replaceConfigFile(tempFile)
            } catch (e: IOException) {
                tempFile.delete()
                throw e
            }
        } else {
            tempFile.delete()
        }
        return valid
    }

    fun isValidConfig(path: String): Boolean {
        val command = arrayOf(runner.binary, "-vvv", "--ask-password=false", "--config", path, "listremotes")
        return try {
            val output = runner.capture(command)
            if (!output.accepted()) {
                val combined = output.text + "\n" + output.diagnostic
                return !combined.contains("could not parse line")
            }
            true
        } catch (e: IOException) {
            false
        } catch (e: InterruptedException) {
            false
        }
    }

    @Throws(IOException::class)
    fun exportConfigFile(uri: Uri) {
        val databaseJson = exportDatabaseJson()
        val preferencesJson = exportPreferencesJson()
        val configJson = configFile().readText(StandardCharsets.UTF_8)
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
