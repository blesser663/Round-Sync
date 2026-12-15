package ca.pkay.rcloneexplorer

import android.content.Context
import android.os.Environment
import android.text.TextUtils
import ca.pkay.rcloneexplorer.util.FLog
import java.io.File
import java.io.IOException

/** Discovers readable local storage roots for the file picker. */
internal object FilePickerStorage {
    private const val TAG = "FilePickerStorage"

    fun discover(
        context: Context,
        destinationPickerType: Boolean,
    ): List<String> {
        val storageDirectories = linkedSetOf<String>()
        val primary = primaryExternalStorage()
        storageDirectories.add(primary)
        if (destinationPickerType) {
            addExternalMediaDirs(context, primary, storageDirectories)
        } else {
            addSecondaryStorages(storageDirectories)
        }
        addExternalFilesDirs(context, storageDirectories)
        return storageDirectories.filter { File(it).canRead() }
    }

    private fun primaryExternalStorage(): String {
        val rawExternalStorage = System.getenv("EXTERNAL_STORAGE")
        val rawEmulatedStorageTarget = System.getenv("EMULATED_STORAGE_TARGET")
        return if (TextUtils.isEmpty(rawEmulatedStorageTarget)) {
            if (TextUtils.isEmpty(rawExternalStorage)) {
                if (File("/storage/sdcard0").exists()) {
                    "/storage/sdcard0"
                } else {
                    Environment.getExternalStorageDirectory().absolutePath
                }
            } else {
                canonicalizePath(rawExternalStorage!!)
            }
        } else {
            val path = Environment.getExternalStorageDirectory().absolutePath
            val lastFolder = path.split("/").last()
            val rawUserId = if (lastFolder.toIntOrNull() != null) lastFolder else ""
            if (rawUserId.isEmpty()) {
                rawEmulatedStorageTarget!!
            } else {
                rawEmulatedStorageTarget + File.separator + rawUserId
            }
        }
    }

    private fun addExternalMediaDirs(
        context: Context,
        internalStorage: String,
        storageDirectories: MutableSet<String>,
    ) {
        for (directory in context.getExternalMediaDirs()) {
            if (directory != null && !directory.absolutePath.startsWith(internalStorage)) {
                storageDirectories.add(directory.absolutePath)
            }
        }
    }

    private fun addSecondaryStorages(storageDirectories: MutableSet<String>) {
        val rawSecondaryStorages = System.getenv("SECONDARY_STORAGE")
        if (!TextUtils.isEmpty(rawSecondaryStorages)) {
            storageDirectories.addAll(rawSecondaryStorages!!.split(File.pathSeparator))
        }
    }

    private fun addExternalFilesDirs(
        context: Context,
        storageDirectories: MutableSet<String>,
    ) {
        for (directory in context.getExternalFilesDirs(null)) {
            if (directory != null) {
                addExternalFilesDirectory(directory, storageDirectories)
            }
        }
    }

    private fun addExternalFilesDirectory(
        directory: File,
        storageDirectories: MutableSet<String>,
    ) {
        try {
            val target =
                directory.parentFile
                    ?.parentFile
                    ?.parentFile
                    ?.parentFile
            if (target != null && target.canRead()) {
                storageDirectories.add(target.canonicalPath)
            } else if (directory.canRead()) {
                storageDirectories.add(directory.canonicalPath)
            }
        } catch (e: IOException) {
            FLog.i(TAG, "File discovery exception", e)
        } catch (e: SecurityException) {
            FLog.i(TAG, "File discovery exception", e)
        }
    }

    private fun canonicalizePath(path: String): String =
        try {
            File(path).canonicalPath
        } catch (e: IOException) {
            FLog.w(TAG, "Could not canonicalize path: $path", e)
            path
        }
}
