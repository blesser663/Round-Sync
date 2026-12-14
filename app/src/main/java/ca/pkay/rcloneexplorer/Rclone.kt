package ca.pkay.rcloneexplorer

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Database.json.Exporter
import ca.pkay.rcloneexplorer.Database.json.SharedPreferencesBackup
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.rclone.Provider
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.SyncLog
import es.dmoral.toasty.Toasty
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.SafDAVServer
import io.github.x0b.safdav.file.SafConstants
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FileWriter
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.InterruptedIOException
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Reader
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.ArrayList
import java.util.Arrays
import java.util.Collections
import java.util.HashMap
import java.util.HashSet
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class Rclone(private val context: Context) {

    private val rclone: String = context.applicationInfo.nativeLibraryDir + "/librclone.so"
    private val rcloneConf: String = context.filesDir.path + "/rclone.conf"
    private val log2File: Log2File = Log2File(context)

    private fun createCommand(args: ArrayList<String>): Array<String> {
        return args.toTypedArray()
    }

    private fun createCommand(vararg args: String): Array<String> {
        val loggingEnabled = PreferenceManager
            .getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.pref_key_logs), false)
        val command = ArrayList<String>()

        command.add(rclone)
        command.add("--config")
        command.add(rcloneConf)

        if (loggingEnabled) {
            command.add("-vvv")
        }

        command.addAll(Arrays.asList(*args))
        return createCommand(command)
    }

    private fun createCommandWithOptions(vararg args: String): Array<String> {
        val arguments = ArrayList<String>(Arrays.asList(*args))
        return createCommandWithOptions(arguments)
    }

    private fun createCommandWithOptions(args: ArrayList<String>): Array<String> {
        val loggingEnabled = PreferenceManager
            .getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.pref_key_logs), false)
        val command = ArrayList<String>()

        val cachePath = context.cacheDir.absolutePath

        command.add(rclone)
        command.add("--cache-chunk-path")
        command.add(cachePath)
        command.add("--cache-db-path")
        command.add(cachePath)

        /*

        This fixed some bug. I dont know which one, but it breaks transfer of big files where
        the checksum needs to be calculated.
        This was probably due to some timeout for connecting misconfigured remotes.

        command.add("--low-level-retries");
        command.add("2");

        command.add("--timeout");
        command.add("5s");
        command.add("--contimeout");
        command.add("5s");
        */

        command.add("--config")
        command.add(rcloneConf)

        if (loggingEnabled) {
            command.add("-vvv")
        }

        command.addAll(args)
        return createCommand(command)
    }

    fun getRcloneEnv(vararg overwriteOptions: String): Array<String> {
        val environmentValues = ArrayList<String>()
        val pref = PreferenceManager.getDefaultSharedPreferences(context)

        val proxyEnabled = pref.getBoolean(context.getString(R.string.pref_key_use_proxy), false)
        if (proxyEnabled) {
            val noProxy = pref.getString(context.getString(R.string.pref_key_no_proxy_hosts), "localhost")
            val protocol = pref.getString(context.getString(R.string.pref_key_proxy_protocol), "http")
            val host = pref.getString(context.getString(R.string.pref_key_proxy_host), "localhost")
            val user = pref.getString(context.getString(R.string.pref_key_proxy_username), "")
            val pass = pref.getString(context.getString(R.string.pref_key_proxy_password), "")
            val port = pref.getInt(context.getString(R.string.pref_key_proxy_port), 8080)
            var auth = ""
            if (!(user + pass).isEmpty()) {
                auth = "$user:$pass@"
            }
            val url = "$protocol://$auth$host:$port"
            // per https://golang.org/pkg/net/http/#ProxyFromEnvironment
            environmentValues.add("http_proxy=$url")
            environmentValues.add("https_proxy=$url")
            environmentValues.add("no_proxy=$noProxy")
        }

        // if TMPDIR is not set, golang uses /data/local/tmp which is only
        // only accessible for the shell user
        val tmpDir = context.cacheDir.absolutePath
        environmentValues.add("TMPDIR=$tmpDir")

        // ignore chtimes errors
        // ref: https://github.com/rclone/rclone/issues/2446
        environmentValues.add("RCLONE_LOCAL_NO_SET_MODTIME=true")

        // Allow the caller to overwrite any option for special cases
        val envVarIter = environmentValues.iterator()
        while (envVarIter.hasNext()) {
            val envVar = envVarIter.next()
            val optionName = envVar.substring(0, envVar.indexOf('='))
            for (overwrite in overwriteOptions) {
                if (overwrite.startsWith(optionName)) {
                    envVarIter.remove()
                    environmentValues.add(overwrite)
                }
            }
        }
        return environmentValues.toTypedArray()
    }

    fun logErrorOutput(process: Process?) {
        if (process == null) {
            return
        }

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val isLoggingEnable = sharedPreferences.getBoolean(context.getString(R.string.pref_key_logs), false)
        if (!isLoggingEnable) {
            return
        }

        val stringBuilder = StringBuilder(100)
        try {
            BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    stringBuilder.append(line).append("\n")
                }
            }
        } catch (iioe: InterruptedIOException) {
            FLog.i(TAG, "logErrorOutput: process died while reading. Log may be incomplete.")
        } catch (e: IOException) {
            if ("Stream closed" == e.message) {
                FLog.d(TAG, "logErrorOutput: could not read stderr, process stream is already closed")
            } else {
                FLog.e(TAG, "logErrorOutput: ", e)
            }
            return
        }
        val logOutput = stringBuilder.toString()
        log2File.log(logOutput)
        SyncLog.error(context, "Rclone operation", logOutput)
    }

    fun getDirectoryContent(remote: RemoteItem, path: String?, startAtRoot: Boolean): List<FileItem>? {
        var remoteAndPath = remote.name + ":"
        if (startAtRoot) {
            remoteAndPath += "/"
        }
        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isCrypt && !remote.isAlias && !remote.isCache)) {
            remoteAndPath += getLocalRemotePathPrefix(remote, context) + "/"
        }
        if (path!!.compareTo("//" + remote.name) != 0) {
            remoteAndPath += path
        }
        // if SAFW, start emulation server
        if (remote.isRemoteType(RemoteItem.SAFW) && path == "//" + remote.name && safDAVServer == null) {
            try {
                safDAVServer = SafAccessProvider.getServer(context)
            } catch (e: IOException) {
                // TODO: Provide port checking / alt port functionality
                FLog.e(TAG, "Cannot connect to SAF DAV emulation server")
                return null
            }
        }

        val command: Array<String>
        if (remote.isRemoteType(RemoteItem.LOCAL) || remote.isPathAlias) {
            // ignore .android_secure errors
            // ref: https://github.com/rclone/rclone/issues/3179
            command = createCommandWithOptions("--ignore-errors", "lsjson", remoteAndPath)
        } else {
            command = createCommandWithOptions("lsjson", remoteAndPath)
        }
        val env = getRcloneEnv()
        val results: JSONArray
        var process: Process? = null
        try {
            process = getRuntimeProcess(command, env)

            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val output = StringBuilder()
            while (true) {
                val line = reader.readLine() ?: break
                output.append(line)
            }

            process.waitFor()
            // For local/alias remotes, exit(6) is not a fatal error.
            if (process.exitValue() != 0 && (process.exitValue() != 6 || !remote.isRemoteType(RemoteItem.LOCAL, RemoteItem.ALIAS))) {
                logErrorOutput(process)
                return null
            }

            val outputStr = output.toString()
            results = JSONArray(outputStr)
        } catch (e: InterruptedException) {
            logErrorOutput(process)
            FLog.d(TAG, "getDirectoryContent: Aborted refreshing folder")
            return null
        } catch (e: IOException) {
            logErrorOutput(process)
            FLog.e(TAG, "getDirectoryContent: Could not get folder content", e)
            return null
        } catch (e: JSONException) {
            logErrorOutput(process)
            FLog.e(TAG, "getDirectoryContent: Could not get folder content", e)
            return null
        }

        val fileItemList = ArrayList<FileItem>()
        for (i in 0 until results.length()) {
            try {
                val jsonObject = results.getJSONObject(i)
                var filePath = if (path.compareTo("//" + remote.name) == 0) "" else "$path/"
                filePath += jsonObject.getString("Path")
                val fileName = jsonObject.getString("Name")
                val fileSize = jsonObject.getLong("Size")
                val fileModTime = jsonObject.getString("ModTime")
                val fileIsDir = jsonObject.getBoolean("IsDir")
                var mimeType = jsonObject.getString("MimeType")

                if (remote.isCrypt) {
                    val extension = fileName.substring(fileName.lastIndexOf(".") + 1)
                    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                    if (type != null) {
                        mimeType = type
                    }
                }

                val fileItem = FileItem(remote, filePath, fileName, fileSize, fileModTime, mimeType, fileIsDir, startAtRoot)
                fileItemList.add(fileItem)
            } catch (e: JSONException) {
                logErrorOutput(process)
                FLog.e(TAG, "getDirectoryContent: Could not decode JSON", e)
                return null
            }
        }
        return fileItemList
    }

    val remotes: List<RemoteItem>
        get() {
            val command = createCommand("config", "dump")
            val output = StringBuilder()
            var process: Process? = null
            val remotesJSON: JSONObject
            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
            val pinnedRemotes = sharedPreferences.getStringSet(context.getString(R.string.shared_preferences_pinned_remotes), HashSet())
            val favoriteRemotes = sharedPreferences.getStringSet(context.getString(R.string.shared_preferences_drawer_pinned_remotes), HashSet())

            try {
                process = getRuntimeProcess(command)
                val reader = BufferedReader(InputStreamReader(process.inputStream))
                while (true) {
                    val line = reader.readLine() ?: break
                    output.append(line)
                }

                process.waitFor()
                if (process.exitValue() != 0) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        Toasty.error(context, context.getString(R.string.error_getting_remotes), Toast.LENGTH_SHORT, true).show()
                    }
                    logErrorOutput(process)
                    return ArrayList()
                }

                remotesJSON = JSONObject(output.toString())
            } catch (e: IOException) {
                logErrorOutput(process)
                FLog.e(TAG, "getRemotes: error retrieving remotes", e)
                return ArrayList()
            } catch (e: InterruptedException) {
                logErrorOutput(process)
                FLog.e(TAG, "getRemotes: error retrieving remotes", e)
                return ArrayList()
            } catch (e: JSONException) {
                logErrorOutput(process)
                FLog.e(TAG, "getRemotes: error retrieving remotes", e)
                return ArrayList()
            }

            val remoteItemList = ArrayList<RemoteItem>()
            val iterator = remotesJSON.keys()
            while (iterator.hasNext()) {
                val key = iterator.next()
                try {
                    val remoteJSON = JSONObject(remotesJSON.get(key).toString())
                    var type = remoteJSON.optString("type")
                    if (type.trim().isEmpty()) {
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            Toasty.error(context, context.resources.getString(R.string.error_retrieving_remote, key), Toast.LENGTH_SHORT, true).show()
                        }
                        continue
                    }
                    if (type == "webdav") {
                        val url = remoteJSON.optString("url")
                        if (url.startsWith(SafConstants.SAF_REMOTE_URL)) {
                            type = SafConstants.SAF_REMOTE_NAME
                        }
                    }

                    var newRemote = RemoteItem(key, type)
                    if (type == "crypt" || type == "alias" || type == "cache") {
                        val typedRemote = getRemoteType(remotesJSON, newRemote, key, 8)
                        if (typedRemote == null) {
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                Toasty.error(context, context.resources.getString(R.string.error_retrieving_remote, key), Toast.LENGTH_SHORT, true).show()
                            }
                            continue
                        }
                        newRemote = typedRemote
                    }

                    if (pinnedRemotes!!.contains(newRemote.name)) {
                        newRemote.pin(true)
                    }

                    if (favoriteRemotes!!.contains(newRemote.name)) {
                        newRemote.setDrawerPinned(true)
                    }

                    remoteItemList.add(newRemote)
                } catch (e: JSONException) {
                    logErrorOutput(process)
                    FLog.e(TAG, "getRemotes: error decoding remotes", e)
                    return ArrayList()
                }
            }

            return remoteItemList
        }

    fun getRemoteItemFromName(remoteName: String?): RemoteItem? {
        val remoteItemList = remotes
        for (remoteItem in remoteItemList) {
            if (remoteItem.name == remoteName) {
                return remoteItem
            }
        }
        return null
    }

    @Throws(IOException::class)
    private fun getRuntimeProcess(command: Array<String>): Process {
        return getRuntimeProcess(command, arrayOf())
    }

    @Throws(IOException::class)
    private fun getRuntimeProcess(command: Array<String>, env: Array<String>): Process {
        return Runtime.getRuntime().exec(command, env)
    }

    private fun getRemoteType(remotesJSON: JSONObject, remoteItem: RemoteItem, remoteName: String, maxDepth: Int): RemoteItem? {
        val iterator = remotesJSON.keys()

        while (iterator.hasNext()) {
            val key = iterator.next()

            if (key != remoteName) {
                continue
            }

            try {
                val remoteJSON = JSONObject(remotesJSON.get(key).toString())
                val type = remoteJSON.optString("type")
                if (type.trim().isEmpty()) {
                    return null
                }

                var recurse = true
                when (type) {
                    "crypt" -> remoteItem.setIsCrypt(true)
                    "alias" -> remoteItem.setIsAlias(true)
                    "cache" -> remoteItem.setIsCache(true)
                    else -> recurse = false
                }

                if (recurse && maxDepth > 0) {
                    var remote = remoteJSON.optString("remote")
                    if (remote.trim().isEmpty() || (!remote.contains(":") && !remote.startsWith("/"))) {
                        return null
                    }

                    if (remote.startsWith("/")) { // local remote
                        remoteItem.setType("local")
                        remoteItem.setIsPathAlias(true)
                        return remoteItem
                    } else {
                        val index = remote.indexOf(":")
                        remote = remote.substring(0, index)
                        return getRemoteType(remotesJSON, remoteItem, remote, maxDepth - 1)
                    }
                }
                remoteItem.setType(type)
                return remoteItem
            } catch (e: JSONException) {
                FLog.e(TAG, "getRemoteType: error decoding remote type", e)
            }
        }

        return null
    }

    fun configCreate(options: MutableList<String>): Process? {
        // https://rclone.org/commands/rclone_config_create/
        // See the NB-comment why we need to pass --obscure.
        // Otherwise long passwords fail.
        options.add("--obscure")
        return config("create", options)
    }

    fun configUpdate(options: MutableList<String>): Process? {
        return configCreate(options)
    }

    fun config(task: String, options: List<String>): Process? {
        val command = createCommand("config", task)
        val opt = options.toTypedArray()
        val commandWithOptions = command + opt

        try {
            return getRuntimeProcess(commandWithOptions)
        } catch (e: IOException) {
            FLog.e(TAG, "configCreate: error starting rclone", e)
            return null
        }
    }

    fun getConfig(name: String?): HashMap<String, String>? {
        val command = createCommand("config", "dump")
        val output = StringBuilder()
        val process: Process
        var configs = JSONObject()

        val options = HashMap<String, String>()

        try {
            process = getRuntimeProcess(command)
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            while (true) {
                val line = reader.readLine() ?: break
                output.append(line)
            }

            process.waitFor()
            if (process.exitValue() != 0) {
                Toasty.error(context, context.getString(R.string.error_getting_config), Toast.LENGTH_SHORT, true).show()
                logErrorOutput(process)
            }

            configs = JSONObject(output.toString())
        } catch (e: IOException) {
            FLog.e(TAG, "getRemotes: error retrieving remotes", e)
        } catch (e: InterruptedException) {
            FLog.e(TAG, "getRemotes: error retrieving remotes", e)
        } catch (e: JSONException) {
            FLog.e(TAG, "getRemotes: error retrieving remotes", e)
        }

        val selectedConfig = configs.optJSONObject(name)!!
        val keys = selectedConfig.keys()

        while (keys.hasNext()) {
            val key = keys.next()
            options[key] = selectedConfig.optString(key)
        }

        options[RCLONE_CONFIG_NAME_KEY] = name!!
        return options
    }

    @Throws(IOException::class)
    fun configInteractive(): Process {
        val command = createCommand("config")
        val environment = getRcloneEnv()
        return getRuntimeProcess(command, environment)
    }

    fun deleteRemote(remoteName: String) {
        val command = createCommandWithOptions("config", "delete", remoteName)
        val process: Process

        try {
            process = getRuntimeProcess(command)
            process.waitFor()
        } catch (e: IOException) {
            FLog.e(TAG, "deleteRemote: error starting rclone", e)
        } catch (e: InterruptedException) {
            FLog.e(TAG, "deleteRemote: error starting rclone", e)
        }
    }

    fun obscure(pass: String): String? {
        val command = createCommand("obscure", pass)

        val process: Process
        try {
            process = getRuntimeProcess(command)
            process.waitFor()
            if (process.exitValue() != 0) {
                return null
            }

            val reader = BufferedReader(InputStreamReader(process.inputStream))
            return reader.readLine()
        } catch (e: IOException) {
            FLog.e(TAG, "obscure: error starting rclone", e)
            // TODO: guard callers against null result
            return null
        } catch (e: InterruptedException) {
            FLog.e(TAG, "obscure: error starting rclone", e)
            // TODO: guard callers against null result
            return null
        }
    }

    fun serve(
        protocol: Int,
        port: Int,
        allowRemoteAccess: Boolean,
        user: String?,
        password: String?,
        remote: RemoteItem,
        servePath: String?,
        baseUrl: String?
    ): Process? {
        val remoteName = remote.name
        val localRemotePath = if (remote.isRemoteType(RemoteItem.LOCAL)) getLocalRemotePathPrefix(remote, context) + "/" else ""
        val path = if (servePath!!.compareTo("//" + remoteName) == 0) remoteName + ":" + localRemotePath else remoteName + ":" + localRemotePath + servePath
        val address: String
        val commandProtocol: String

        when (protocol) {
            SERVE_PROTOCOL_HTTP -> commandProtocol = "http"
            SERVE_PROTOCOL_FTP -> commandProtocol = "ftp"
            SERVE_PROTOCOL_DLNA -> commandProtocol = "dlna"
            else -> commandProtocol = "webdav"
        }

        address = if (allowRemoteAccess) {
            ":" + port.toString()
        } else {
            "127.0.0.1:" + port.toString()
        }

        val params = ArrayList(createCommandWithOptions("serve", commandProtocol, "--addr", address, path).asList())

        if (null != user && user.length > 0) {
            params.add("--user")
            params.add(user)
        }

        if (null != password && password.length > 0) {
            params.add("--pass")
            params.add(password)
        }

        if (null != baseUrl && baseUrl.length > 0) {
            params.add("--baseurl")
            params.add(baseUrl)
        }

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val isLoggingEnabled = sharedPreferences.getBoolean(context.getString(R.string.pref_key_logs), false)
        if (isLoggingEnabled) {
            val serveLog = File(context.getExternalFilesDir("logs"), "serve.log")
            params.add("--log-file")
            params.add(serveLog.absolutePath)
        }

        val env = getRcloneEnv()
        val command = params.toTypedArray()
        try {
            return getRuntimeProcess(command, env)
        } catch (e: IOException) {
            FLog.e(TAG, "serve: error starting rclone", e)
            // todo: guard callers against null result
            return null
        }
    }

    fun serve(protocol: Int, port: Int, allowRemoteAccess: Boolean, user: String?, password: String?, remote: RemoteItem, servePath: String?): Process? {
        return serve(protocol, port, allowRemoteAccess, user, password, remote, servePath, null)
    }

    /**
     * This is only kept for legacy purposes. It was used before md5-checksum was introduced.
     * @param remoteItem
     * @param localPath
     * @param remotePath
     * @param syncDirection
     * @return
     */
    @Deprecated("Only kept for legacy purposes. It was used before md5-checksum was introduced.")
    fun sync(remoteItem: RemoteItem, localPath: String, remotePath: String, syncDirection: Int): Process? {
        return sync(remoteItem, localPath, remotePath, syncDirection, false, ArrayList(0), false)
    }

    fun sync(
        remoteItem: RemoteItem,
        localPath: String,
        remotePath: String,
        syncDirection: Int,
        useMD5Sum: Boolean,
        filters: ArrayList<FilterEntry>,
        deleteExcluded: Boolean
    ): Process? {
        val command: Array<String>
        val remoteName = remoteItem.name
        val localRemotePath = if (remoteItem.isRemoteType(RemoteItem.LOCAL)) getLocalRemotePathPrefix(remoteItem, context) + "/" else ""
        val remoteSection = if (remotePath.compareTo("//" + remoteName) == 0) remoteName + ":" + localRemotePath else remoteName + ":" + localRemotePath + remotePath

        val defaultParameter = ArrayList(Arrays.asList("--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log"))
        val directionParameter = ArrayList<String>()

        if (useMD5Sum) {
            defaultParameter.add("--checksum")
        }
        if (deleteExcluded) {
            defaultParameter.add("--delete-excluded")
        }

        for (filter in filters) {
            defaultParameter.add("--filter")
            defaultParameter.add((if (filter.filterType == FilterEntry.FILTER_INCLUDE) "+ " else "- ") + filter.filter)
        }

        if (syncDirection == SyncDirectionObject.SYNC_LOCAL_TO_REMOTE) {
            Collections.addAll(directionParameter, "sync", localPath, remoteSection)
            directionParameter.addAll(defaultParameter)
            command = createCommandWithOptions(directionParameter)
        } else if (syncDirection == SyncDirectionObject.SYNC_REMOTE_TO_LOCAL) {
            Collections.addAll(directionParameter, "sync", remoteSection, localPath)
            directionParameter.addAll(defaultParameter)
            command = createCommandWithOptions(directionParameter)
        } else if (syncDirection == SyncDirectionObject.COPY_LOCAL_TO_REMOTE) {
            Collections.addAll(directionParameter, "copy", localPath, remoteSection)
            directionParameter.addAll(defaultParameter)
            command = createCommandWithOptions(directionParameter)
        } else if (syncDirection == SyncDirectionObject.COPY_REMOTE_TO_LOCAL) {
            Collections.addAll(directionParameter, "copy", remoteSection, localPath)
            directionParameter.addAll(defaultParameter)
            command = createCommandWithOptions(directionParameter)
        } else {
            return null
        }

        val env = getRcloneEnv()
        try {
            return getRuntimeProcess(command, env)
        } catch (e: IOException) {
            FLog.e(TAG, "sync: error starting rclone", e)
            return null
        }
    }

    fun downloadFile(remote: RemoteItem, downloadItem: FileItem, downloadPath: String?): Process? {
        val command: Array<String>
        var remoteFilePath: String
        val localFilePath: String

        remoteFilePath = remote.name + ":"
        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias && !remote.isCrypt && !remote.isCache)) {
            remoteFilePath += getLocalRemotePathPrefix(remote, context) + "/"
        }
        remoteFilePath += downloadItem.path

        localFilePath = if (downloadItem.isDir) {
            encodePath(downloadPath + "/" + downloadItem.name)
        } else {
            encodePath(downloadPath!!)
        }

        command = createCommandWithOptions("copy", remoteFilePath, localFilePath, "--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log")

        val env = getRcloneEnv()
        try {
            return getRuntimeProcess(command, env)
        } catch (e: IOException) {
            FLog.e(TAG, "downloadFile: error starting rclone", e)
            return null
        }
    }

    fun uploadFile(remote: RemoteItem, uploadPath: String?, uploadFile: String?): Process? {
        val remoteName = remote.name
        val path: String
        val command: Array<String>
        val localRemotePath: String

        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias && !remote.isCrypt && !remote.isCache)) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/"
        } else {
            localRemotePath = ""
        }

        val uploadFilePath = uploadFile!!
        val file = File(uploadFilePath)
        if (file.isDirectory) {
            val index = uploadFilePath.lastIndexOf('/')
            val dirName = uploadFilePath.substring(index + 1)
            path = if (uploadPath!!.compareTo("//" + remoteName) == 0) remoteName + ":" + localRemotePath + dirName else remoteName + ":" + localRemotePath + uploadPath + "/" + dirName
        } else {
            path = if (uploadPath!!.compareTo("//" + remoteName) == 0) remoteName + ":" + localRemotePath else remoteName + ":" + localRemotePath + uploadPath
        }

        command = createCommandWithOptions("copy", uploadFilePath, path, "--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log")

        val env = getRcloneEnv()
        try {
            return getRuntimeProcess(command, env)
        } catch (e: IOException) {
            FLog.e(TAG, "uploadFile: error starting rclone", e)
            return null
        }
    }

    // Can't pass \u0000 as cmd arg - encode like rclone with U+2400
    // Ref: Appcenter #22305285
    // TODO Appcenter #170195533 - rclone serve
    private fun encodePath(localFilePath: String): String {
        if (localFilePath.indexOf('\u0000') < 0) {
            return localFilePath
        }
        val localPathBuilder = StringBuilder(localFilePath.length)
        for (c in localFilePath.toCharArray()) {
            if (c == '\u0000') {
                localPathBuilder.append('\u2400')
            } else {
                localPathBuilder.append(c)
            }
        }
        return localPathBuilder.toString()
    }

    fun deleteItems(remote: RemoteItem, deleteItem: FileItem): Process? {
        val command: Array<String>
        val filePath: String
        var process: Process? = null
        val localRemotePath: String

        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias && !remote.isCrypt && !remote.isCache)) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/"
        } else {
            localRemotePath = ""
        }

        filePath = remote.name + ":" + localRemotePath + deleteItem.path
        command = if (deleteItem.isDir) {
            createCommandWithOptions("purge", filePath)
        } else {
            createCommandWithOptions("deletefile", filePath)
        }

        val env = getRcloneEnv()
        try {
            process = getRuntimeProcess(command, env)
        } catch (e: IOException) {
            FLog.e(TAG, "deleteItems: error starting rclone", e)
        }
        return process
    }

    fun makeDirectory(remote: RemoteItem, path: String?): Boolean {
        val localRemotePath: String

        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias && !remote.isCrypt && !remote.isCache)) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/"
        } else {
            localRemotePath = ""
        }

        val newDir = remote.name + ":" + localRemotePath + path
        val command = createCommandWithOptions("mkdir", newDir)
        val env = getRcloneEnv()
        try {
            val process = getRuntimeProcess(command, env)
            process.waitFor()
            if (process.exitValue() != 0) {
                logErrorOutput(process)
                return false
            }
        } catch (e: IOException) {
            FLog.e(TAG, "makeDirectory: error running rclone", e)
            return false
        } catch (e: InterruptedException) {
            FLog.e(TAG, "makeDirectory: error running rclone", e)
            return false
        }
        return true
    }

    fun moveTo(remote: RemoteItem, moveItem: FileItem, newLocation: String?): Process? {
        val remoteName = remote.name
        val command: Array<String>
        val oldFilePath: String
        val newFilePath: String
        var process: Process? = null
        val localRemotePath: String

        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias && !remote.isCrypt && !remote.isCache)) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/"
        } else {
            localRemotePath = ""
        }

        oldFilePath = remoteName + ":" + localRemotePath + moveItem.path
        newFilePath = if (newLocation!!.compareTo("//" + remoteName) == 0) remoteName + ":" + localRemotePath + moveItem.name else remoteName + ":" + localRemotePath + newLocation + "/" + moveItem.name
        command = createCommandWithOptions("moveto", oldFilePath, newFilePath)
        val env = getRcloneEnv()
        try {
            process = getRuntimeProcess(command, env)
        } catch (e: IOException) {
            FLog.e(TAG, "moveTo: error starting rclone", e)
        }

        return process
    }

    fun moveTo(remote: RemoteItem, oldFile: String?, newFile: String?): Boolean {
        val remoteName = remote.name
        val localRemotePath: String

        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias && !remote.isCrypt && !remote.isCache)) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/"
        } else {
            localRemotePath = ""
        }

        val oldFilePath = remoteName + ":" + localRemotePath + oldFile
        val newFilePath = remoteName + ":" + localRemotePath + newFile
        val command = createCommandWithOptions("moveto", oldFilePath, newFilePath)
        val env = getRcloneEnv()
        try {
            val process = getRuntimeProcess(command, env)
            process.waitFor()
            if (process.exitValue() != 0) {
                logErrorOutput(process)
                return false
            }
        } catch (e: IOException) {
            FLog.e(TAG, "moveTo: error running rclone", e)
            return false
        } catch (e: InterruptedException) {
            FLog.e(TAG, "moveTo: error running rclone", e)
            return false
        }
        return true
    }

    @Throws(IOException::class)
    fun downloadToPipe(rclonePath: String): InputStream {
        val command = createCommandWithOptions("cat", rclonePath)
        val env = getRcloneEnv()
        val process = getRuntimeProcess(command, env)
        object : Thread() {
            override fun run() {
                try {
                    process.waitFor()
                    logErrorOutput(process)
                } catch (e: InterruptedException) {
                    FLog.e(TAG, "downloadToPipe: error waiting for process", e)
                }
            }
        }.start()
        return process.inputStream
    }

    @Throws(IOException::class)
    fun uploadFromPipe(rclonePath: String): OutputStream {
        val command = createCommandWithOptions("rcat", rclonePath, "--streaming-upload-cutoff", "500K")
        val env = getRcloneEnv()
        val process = getRuntimeProcess(command, env)
        object : Thread() {
            override fun run() {
                try {
                    process.waitFor()
                    logErrorOutput(process)
                } catch (e: InterruptedException) {
                    FLog.e(TAG, "uploadFromPipe: error waiting for process", e)
                }
            }
        }.start()
        return process.outputStream
    }

    fun emptyTrashCan(remote: String?): Boolean {
        val command = createCommandWithOptions("cleanup", "$remote:")
        var process: Process? = null
        val env = getRcloneEnv()
        try {
            process = getRuntimeProcess(command, env)
            process.waitFor()
        } catch (e: IOException) {
            FLog.e(TAG, "emptyTrashCan: error running rclone", e)
        } catch (e: InterruptedException) {
            FLog.e(TAG, "emptyTrashCan: error running rclone", e)
        }

        return process != null && process.exitValue() == 0
    }

    fun link(remote: RemoteItem, filePath: String): String? {
        var linkPath = remote.name + ":"
        linkPath += if (remote.isRemoteType(RemoteItem.LOCAL)) getLocalRemotePathPrefix(remote, context) + "/" else ""
        if (filePath != "//" + remote.name) {
            linkPath += filePath
        }
        val command = createCommandWithOptions("link", linkPath)
        var process: Process? = null
        val env = getRcloneEnv()

        try {
            process = getRuntimeProcess(command, env)
            process.waitFor()
            if (process.exitValue() != 0) {
                logErrorOutput(process)
                return null
            }

            val reader = BufferedReader(InputStreamReader(process.inputStream))
            return reader.readLine()
        } catch (e: IOException) {
            FLog.e(TAG, "link: error running rclone", e)
            if (process != null) {
                logErrorOutput(process)
            }
        } catch (e: InterruptedException) {
            FLog.e(TAG, "link: error running rclone", e)
            if (process != null) {
                logErrorOutput(process)
            }
        }
        return null
    }

    fun calculateMD5(remote: RemoteItem, fileItem: FileItem): String {
        val localRemotePath: String

        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias && !remote.isCrypt && !remote.isCache)) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/"
        } else {
            localRemotePath = ""
        }

        val remoteAndPath = remote.name + ":" + localRemotePath + fileItem.name
        val command = createCommandWithOptions("md5sum", remoteAndPath)
        val env = getRcloneEnv()
        val process: Process
        try {
            process = getRuntimeProcess(command, env)
            process.waitFor()
            if (process.exitValue() != 0) {
                return context.getString(R.string.hash_error)
            }

            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val line = reader.readLine()
            val split = line!!.split("\\s+".toRegex())
            return if (split[0].trim().isEmpty()) {
                context.getString(R.string.hash_unsupported)
            } else {
                split[0]
            }
        } catch (e: IOException) {
            FLog.e(TAG, "calculateMD5: error running rclone", e)
            return context.getString(R.string.hash_error)
        } catch (e: InterruptedException) {
            FLog.v(TAG, "calculateMD5: calculation stopped")
            return context.getString(R.string.hash_error)
        }
    }

    fun calculateSHA1(remote: RemoteItem, fileItem: FileItem): String {
        val localRemotePath: String

        if (remote.isRemoteType(RemoteItem.LOCAL) && (!remote.isAlias && !remote.isCrypt && !remote.isCache)) {
            localRemotePath = getLocalRemotePathPrefix(remote, context) + "/"
        } else {
            localRemotePath = ""
        }

        val remoteAndPath = remote.name + ":" + localRemotePath + fileItem.name
        val command = createCommandWithOptions("sha1sum", remoteAndPath)
        val env = getRcloneEnv()
        val process: Process
        try {
            process = getRuntimeProcess(command, env)
            process.waitFor()
            if (process.exitValue() != 0) {
                return context.getString(R.string.hash_error)
            }

            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val line = reader.readLine()
            val split = line!!.split("\\s+".toRegex())
            return if (split[0].trim().isEmpty()) {
                context.getString(R.string.hash_unsupported)
            } else {
                split[0]
            }
        } catch (e: IOException) {
            FLog.e(TAG, "calculateSHA1: error running rclone", e)
            return context.getString(R.string.hash_error)
        } catch (e: InterruptedException) {
            FLog.e(TAG, "calculateSHA1: error running rclone", e)
            return context.getString(R.string.hash_error)
        }
    }

    fun getRcloneVersion(): String {
        val command = createCommand("--version")
        val result = ArrayList<String>()
        try {
            val process = getRuntimeProcess(command)
            process.waitFor()
            if (process.exitValue() != 0) {
                logErrorOutput(process)
                return "-1"
            }

            val reader = BufferedReader(InputStreamReader(process.inputStream))
            while (true) {
                val line = reader.readLine() ?: break
                result.add(line)
            }
        } catch (e: IOException) {
            FLog.e(TAG, "getRcloneVersion: error running rclone", e)
            return "-1"
        } catch (e: InterruptedException) {
            FLog.e(TAG, "getRcloneVersion: error running rclone", e)
            return "-1"
        }

        val version = result[0].split("\\s+".toRegex())
        return version[1]
    }

    fun reconnectRemote(remoteItem: RemoteItem): Process? {
        val remoteName = remoteItem.name + ':'
        val command = createCommand("config", "reconnect", remoteName)

        try {
            return getRuntimeProcess(command, getRcloneEnv())
        } catch (e: IOException) {
            return null
        }
    }

    fun aboutRemote(remoteItem: RemoteItem): AboutResult {
        val remoteName = remoteItem.name + ':'
        val command = createCommand("about", "--json", remoteName)
        val output = StringBuilder()
        val stats: AboutResult
        val process: Process
        val aboutJSON: JSONObject

        try {
            process = getRuntimeProcess(command, getRcloneEnv())
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    output.append(line)
                }
            }
            process.waitFor()
            if (0 != process.exitValue()) {
                FLog.e(TAG, "aboutRemote: rclone error, exit(%d)", process.exitValue())
                FLog.e(TAG, "aboutRemote: ", output)
                logErrorOutput(process)
                return AboutResult()
            }

            aboutJSON = JSONObject(output.toString())
        } catch (e: IOException) {
            FLog.e(TAG, "aboutRemote: unexpected error", e)
            return AboutResult()
        } catch (e: InterruptedException) {
            FLog.e(TAG, "aboutRemote: unexpected error", e)
            return AboutResult()
        } catch (e: JSONException) {
            FLog.e(TAG, "aboutRemote: unexpected error", e)
            return AboutResult()
        }

        try {
            stats = AboutResult(
                if (aboutJSON.opt("used") != null) aboutJSON.getLong("used") else -1L,
                if (aboutJSON.opt("total") != null) aboutJSON.getLong("total") else -1L,
                if (aboutJSON.opt("free") != null) aboutJSON.getLong("free") else -1L,
                if (aboutJSON.opt("trashed") != null) aboutJSON.getLong("trashed") else -1L
            )
        } catch (e: JSONException) {
            FLog.e(TAG, "aboutRemote: JSON format error ", e)
            return AboutResult()
        }

        return stats
    }

    inner class AboutResult {
        private val usedValue: Long
        private val totalValue: Long
        private val freeValue: Long
        private val trashedValue: Long
        private var failed = false

        constructor(used: Long, total: Long, free: Long, trashed: Long) {
            usedValue = used
            totalValue = total
            freeValue = free
            trashedValue = trashed
            failed = false
        }

        constructor() : this(-1L, -1L, -1L, -1L) {
            failed = true
        }

        val used: Long
            get() = usedValue

        val total: Long
            get() = totalValue

        val free: Long
            get() = freeValue

        val trashed: Long
            get() = trashedValue

        fun hasFailed(): Boolean {
            return failed
        }
    }

    fun isConfigEncrypted(): Boolean {
        if (!isConfigFileCreated()) {
            return false
        }
        val command = createCommand("--ask-password=false", "listremotes")
        val process: Process
        try {
            process = getRuntimeProcess(command)
            process.waitFor()
        } catch (e: IOException) {
            FLog.e(TAG, "Error running rclone %s", e, Arrays.toString(command))
            return false
        } catch (e: InterruptedException) {
            FLog.e(TAG, "Error running rclone %s", e, Arrays.toString(command))
            return false
        }
        return process.exitValue() != 0
    }

    fun decryptConfig(password: String): Boolean {
        val command = createCommand("--ask-password=false", "config", "show")
        val environmentalVars = arrayOf("RCLONE_CONFIG_PASS=$password")
        val process: Process

        try {
            process = getRuntimeProcess(command, environmentalVars)
        } catch (e: IOException) {
            FLog.e(TAG, "decryptConfig: error running rclone", e)
            return false
        }

        val result = ArrayList<String>()
        val reader = BufferedReader(InputStreamReader(process.inputStream))
        try {
            while (true) {
                val line = reader.readLine() ?: break
                result.add(line)
            }
        } catch (e: IOException) {
            FLog.e(TAG, "decryptConfig: error copying rclone stdout", e)
            return false
        }

        try {
            process.waitFor()
        } catch (e: InterruptedException) {
            FLog.e(TAG, "decryptConfig: error waiting for rclone", e)
            return false
        }

        if (process.exitValue() != 0) {
            return false
        }

        val appsFileDir = context.filesDir.path
        val file = File(appsFileDir, "rclone.conf")

        try {
            file.delete()
            file.createNewFile()
            val fileOutputStream = FileOutputStream(file)
            val outputStreamWriter = OutputStreamWriter(fileOutputStream)
            for (line2 in result) {
                outputStreamWriter.append(line2)
                outputStreamWriter.append("\n")
            }
            outputStreamWriter.close()
            fileOutputStream.flush()
            fileOutputStream.close()
        } catch (e: IOException) {
            FLog.e(TAG, "decryptConfig: error reading stdout", e)
            return false
        }
        return true
    }

    fun isConfigFileCreated(): Boolean {
        val appsFileDir = context.filesDir.path
        val configFile = appsFileDir + "/rclone.conf"
        val file = File(configFile)
        return file.exists()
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
    fun getFileFromZip(uri: Uri, target: String, targetfile: File): File? {

        // The exact cause of the NPE is unknown, but the effect is the same
        // - the copy process has failed, therefore bubble an IOException
        // for handling at the appropriate layers.
        var inputStream: InputStream?
        try {
            inputStream = context.contentResolver.openInputStream(uri)
        } catch (e: NullPointerException) {
            throw IOException(e)
        }
        val zipInputStream = ZipInputStream(BufferedInputStream(inputStream!!))

        var count: Int
        val buffer = ByteArray(1024)

        while (true) {
            val zipEntry: ZipEntry = zipInputStream.nextEntry ?: break
            if (zipEntry.name == target) {
                val fileOutputStream = FileOutputStream(targetfile)
                count = zipInputStream.read(buffer)
                while (count != -1) {
                    fileOutputStream.write(buffer, 0, count)
                    count = zipInputStream.read(buffer)
                }
                fileOutputStream.flush()
                fileOutputStream.close()
                zipInputStream.closeEntry()
                zipInputStream.close()
                return targetfile
            }
            zipInputStream.closeEntry()
        }
        zipInputStream.close()
        return null
    }

    @Throws(Exception::class)
    fun readDatabaseJson(uri: Uri): String {
        return readTextfileFromZip(uri, "rcx.json-tmp", "rcx.json")
    }

    @Throws(Exception::class)
    fun readSharedPrefs(uri: Uri): String {
        return readTextfileFromZip(uri, "rcx.prefs-tmp", "rcx.prefs")
    }

    @Throws(Exception::class)
    fun readTextfileFromZip(uri: Uri, tempfile: String, targetfile: String): String {
        val temp = getFileFromZip(uri, targetfile, File(context.filesDir.path, tempfile))!!

        val buffer = CharArray(4096)
        val json = StringBuilder()
        val inputStream = FileInputStream(temp)
        val reader: Reader = InputStreamReader(inputStream, StandardCharsets.UTF_8)
        var numRead = reader.read(buffer, 0, buffer.size)
        while (numRead > 0) {
            json.append(buffer, 0, numRead)
            numRead = reader.read(buffer, 0, buffer.size)
        }
        return json.toString()
    }

    @Throws(Exception::class)
    fun copyConfigFileFromZip(uri: Uri): Boolean {
        val appsFileDir = context.filesDir.path

        val tempFile = getFileFromZip(uri, "rclone.conf", File(appsFileDir, "rclone.conf-tmp"))!!
        val configFile = File(appsFileDir, "rclone.conf")

        if (isValidConfig(tempFile.absolutePath)) {
            if (!(tempFile.renameTo(configFile) && !tempFile.delete())) {
                throw IOException()
            }
            return true
        }
        return false
    }


    /***
     * This function replaces the config by replacing rclone.conf.
     * First a rclone.conf-tmp is created, which is then verified to be working.
     * Then the rclone.conf is beeing replaced by the temp file.
     * @param uri Uri to the new rclone file.
     * @return True if rclone.conf has been replaced, false if not.
     * @throws IOException
     */
    @Throws(IOException::class)
    fun copyConfigFile(uri: Uri): Boolean {
        val appsFileDir = context.filesDir.path
        var inputStream: InputStream?
        // The exact cause of the NPE is unknown, but the effect is the same
        // - the copy process has failed, therefore bubble an IOException
        // for handling at the appropriate layers.
        try {
            inputStream = context.contentResolver.openInputStream(uri)
        } catch (e: NullPointerException) {
            throw IOException(e)
        }
        val tempFile = File(appsFileDir, "rclone.conf-tmp")
        val configFile = File(appsFileDir, "rclone.conf")
        val fileOutputStream = FileOutputStream(tempFile)

        val buffer = ByteArray(4096)
        val stream = inputStream!!
        var offset = stream.read(buffer)
        while (offset > 0) {
            fileOutputStream.write(buffer, 0, offset)
            offset = stream.read(buffer)
        }
        stream.close()
        fileOutputStream.flush()
        fileOutputStream.close()

        if (isValidConfig(tempFile.absolutePath)) {
            if (!(tempFile.renameTo(configFile) && !tempFile.delete())) {
                throw IOException()
            }
            return true
        }
        return false
    }

    fun isValidConfig(path: String): Boolean {
        val command = arrayOf(rclone, "-vvv", "--ask-password=false", "--config", path, "listremotes")
        try {
            val process = getRuntimeProcess(command)
            process.waitFor()
            if (process.exitValue() != 0) { //
                BufferedReader(InputStreamReader(process.inputStream)).use { stdOut ->
                    BufferedReader(InputStreamReader(process.errorStream)).use { stdErr ->
                        while (true) {
                            var line = stdOut.readLine()
                            if (line == null) {
                                line = stdErr.readLine()
                                if (line == null) {
                                    break
                                }
                            }
                            if (line.contains("could not parse line")) {
                                return false
                            }
                        }
                    }
                }
            }
        } catch (e: IOException) {
            return false
        } catch (e: InterruptedException) {
            return false
        }
        return true
    }

    @Throws(IOException::class)
    fun exportConfigFile(uri: Uri) {
        val configFile = File(rcloneConf)
        val config = Uri.fromFile(configFile)
        val inputStream = context.contentResolver.openInputStream(config)
        val outputStream = context.contentResolver.openOutputStream(uri)

        if (inputStream == null || outputStream == null) {
            return
        }
        val buffer = CharArray(4096)
        val out = StringBuilder()
        val reader: Reader = InputStreamReader(inputStream, StandardCharsets.UTF_8)
        var numRead = reader.read(buffer, 0, buffer.size)
        while (numRead > 0) {
            out.append(buffer, 0, numRead)
            numRead = reader.read(buffer, 0, buffer.size)
        }

        val zos = ZipOutputStream(outputStream)
        try {
            var zipEntry = ZipEntry("rcx.json")
            zos.putNextEntry(zipEntry)
            zos.write(Exporter.create(context).toByteArray(Charset.defaultCharset()))
            zos.closeEntry()
            zipEntry = ZipEntry("rcx.prefs")
            zos.putNextEntry(zipEntry)
            zos.write(SharedPreferencesBackup.export(context).toByteArray(Charset.defaultCharset()))
            zos.closeEntry()
            zipEntry = ZipEntry("rclone.conf")
            zos.putNextEntry(zipEntry)
            zos.write(out.toString().toByteArray(Charset.defaultCharset()))
            zos.closeEntry()
        } catch (e: Exception) {
            // unable to write zip
        } finally {
            zos.close()
            inputStream.close()
            outputStream.flush()
            outputStream.close()
        }
    }

    fun isCompatible(): Boolean {
        if (compatibility != null) {
            return compatibility!!
        }
        synchronized(Rclone::class.java) {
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
        if ("-1" == getRcloneVersion()) {
            return false
        }
        return true
    }

    /**
     * Prefixes local remotes with a base path on the primary external storage.
     * @param item
     * @param context
     * @return
     */
    companion object {
        private const val TAG = "Rclone"
        const val SYNC_DIRECTION_LOCAL_TO_REMOTE = 1
        const val SYNC_DIRECTION_REMOTE_TO_LOCAL = 2
        const val SERVE_PROTOCOL_HTTP = 1
        const val SERVE_PROTOCOL_WEBDAV = 2
        const val SERVE_PROTOCOL_FTP = 3
        const val SERVE_PROTOCOL_DLNA = 4

        const val RCLONE_CONFIG_NAME_KEY = "rclone_remote_name"

        @Volatile
        private var compatibility: Boolean? = null
        private var safDAVServer: SafDAVServer? = null

        @JvmStatic
        fun getLocalRemotePathPrefix(item: RemoteItem, context: Context): String {
            if (item.isPathAlias) {
                return ""
            }
            // lower version boundary check if legacy external storage = false
            if (Build.VERSION.SDK_INT > Build.VERSION_CODES.Q) {
                val extDir = context.getExternalFilesDir(null)
                if (null != extDir) {
                    return extDir.absolutePath
                } else {
                    val internalDir = context.filesDir
                    val fallbackLocal = File(internalDir, "fallback-local")
                    if (!fallbackLocal.exists() && !fallbackLocal.mkdir()) {
                        throw IllegalStateException()
                    }
                    return fallbackLocal.absolutePath
                }
            } else {
                return Environment.getExternalStorageDirectory().absolutePath
            }
        }
    }

    @get:Throws(JSONException::class)
    val providers: ArrayList<Provider>
        get() = getProviders(false)

    @Throws(JSONException::class)
    fun getProviders(silent: Boolean): ArrayList<Provider> {

        val remotesJSON: JSONArray
        val versionCode = BuildConfig.VERSION_CODE
        val file = File(context.cacheDir, "rclone.provider.$versionCode")

        if (!file.exists()) {
            val command = createCommand("config", "providers")
            val output = StringBuilder()
            val process: Process

            try {
                process = getRuntimeProcess(command, getRcloneEnv())
                val reader = BufferedReader(InputStreamReader(process.inputStream))
                while (true) {
                    val line = reader.readLine() ?: break
                    output.append(line)
                }

                process.waitFor()
                if (process.exitValue() != 0) {
                    if (!silent) {
                        Toasty.error(context, context.getString(R.string.error_getting_remotes), Toast.LENGTH_SHORT, true).show()
                    }
                    logErrorOutput(process)
                    return ArrayList()
                }

                remotesJSON = JSONArray(output.toString())
            } catch (e: IOException) {
                FLog.e(TAG, "getRemotes: error retrieving remotes", e)
                return ArrayList()
            } catch (e: InterruptedException) {
                FLog.e(TAG, "getRemotes: error retrieving remotes", e)
                return ArrayList()
            } catch (e: JSONException) {
                FLog.e(TAG, "getRemotes: error retrieving remotes", e)
                return ArrayList()
            }

            try {
                val fw = FileWriter(file.absoluteFile)
                val bw = BufferedWriter(fw)
                bw.write(remotesJSON.toString(4))
                bw.close()
            } catch (e: IOException) {
                Toasty.error(context, context.getString(R.string.error_getting_remotes), Toast.LENGTH_SHORT, true).show()
                FLog.e(TAG, "Could not save providers to cache!", e)
                return ArrayList()
            }
        } else {
            val fileContent = StringBuilder()
            try {
                val inputstream = FileInputStream(file)
                val buffer = ByteArray(8128)
                var size = inputstream.read(buffer)
                while (size != -1) {
                    fileContent.append(String(buffer, 0, size, Charset.defaultCharset()))
                    size = inputstream.read(buffer)
                }
            } catch (e: IOException) {
                Toasty.error(context, context.getString(R.string.error_getting_remotes), Toast.LENGTH_SHORT, true).show()
                FLog.e(TAG, "Could not read cached providers, but the file exists! Please clear your app cache.", e)
                return ArrayList()
            }

            remotesJSON = JSONArray(fileContent.toString())
        }

        val providerItems = ArrayList<Provider>()

        for (i in 0 until remotesJSON.length()) {
            providerItems.add(Provider.newInstance(remotesJSON.getJSONObject(i)))
        }

        return providerItems
    }

    // The original Java method returned null when the provider was missing.
    // The non-null return type keeps the platform-type behavior for Kotlin
    // callers while the actual null value is still returned at runtime.
    @Suppress("UNCHECKED_CAST")
    private fun <T> unsafeNull(): T = null as T

    @Throws(JSONException::class)
    fun getProvider(name: String?): Provider {
        for (provider in providers) {
            if (provider.name == name) {
                return provider
            }
        }
        return unsafeNull()
    }
}
