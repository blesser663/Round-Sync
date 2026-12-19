package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import ca.pkay.rcloneexplorer.BuildConfig
import org.json.JSONArray
import org.json.JSONException
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileWriter
import java.io.IOException
import java.nio.charset.Charset
import java.util.ArrayList

internal enum class ProviderLoadFailure {
    COMMAND_FAILED,
    CAPTURE_FAILED,
    CACHE_READ_FAILED,
    CACHE_WRITE_FAILED,
}

internal data class ProviderLoadResult(
    val providers: ArrayList<Provider>,
    val failure: ProviderLoadFailure? = null,
    val cause: Throwable? = null,
    val notifyUser: Boolean =
        failure == ProviderLoadFailure.COMMAND_FAILED ||
            failure == ProviderLoadFailure.CACHE_READ_FAILED ||
            failure == ProviderLoadFailure.CACHE_WRITE_FAILED,
)

/** Reads and writes the versioned provider metadata cache. */
internal class ProviderCache(
    context: Context,
    versionCode: Int = BuildConfig.VERSION_CODE,
) {
    private val file = File(context.cacheDir, "rclone.provider.$versionCode")

    fun exists(): Boolean = file.exists()

    @Throws(IOException::class, JSONException::class)
    fun readJson(): JSONArray {
        val fileContent = StringBuilder()
        FileInputStream(file).use { inputstream ->
            val buffer = ByteArray(8128)
            var size = inputstream.read(buffer)
            while (size != -1) {
                fileContent.append(String(buffer, 0, size, Charset.defaultCharset()))
                size = inputstream.read(buffer)
            }
        }
        return JSONArray(fileContent.toString())
    }

    @Throws(IOException::class)
    fun writeJson(remotesJSON: JSONArray) {
        val parent = cacheDirectory()
        val tempFile = File.createTempFile("${file.name}.", ".tmp", parent)
        try {
            writeTempFile(tempFile, remotesJSON)
            if (!tempFile.renameTo(file)) {
                throw IOException("Unable to replace provider cache")
            }
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    @Throws(IOException::class)
    private fun cacheDirectory(): File {
        val parent = file.parentFile ?: throw IOException("Provider cache directory is missing")
        if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("Unable to create provider cache directory")
        }
        return parent
    }

    @Throws(IOException::class)
    private fun writeTempFile(
        tempFile: File,
        remotesJSON: JSONArray,
    ) {
        FileWriter(tempFile.absoluteFile).use { fw ->
            BufferedWriter(fw).use { bw ->
                bw.write(remotesJSON.toString(4))
            }
        }
    }
}

@Throws(JSONException::class)
internal fun parseProviderList(remotesJSON: JSONArray): ArrayList<Provider> {
    val providerItems = ArrayList<Provider>()
    for (i in 0 until remotesJSON.length()) {
        providerItems.add(Provider.newInstance(remotesJSON.getJSONObject(i)))
    }
    return providerItems
}
