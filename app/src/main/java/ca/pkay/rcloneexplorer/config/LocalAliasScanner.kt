package ca.pkay.rcloneexplorer.config

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.util.FLog
import java.io.File
import java.util.UUID

internal fun scanLocalAliases(context: Context): List<LocalAliasDescriptor> {
    val aliases = LinkedHashMap<String, LocalAliasDescriptor>()
    context.getExternalFilesDirs(null).forEach { file ->
        if (file != null && file.path.contains(BuildConfig.APPLICATION_ID)) {
            val alias = findLocalAlias(context, file)
            if (alias != null && alias.id !in aliases) {
                aliases[alias.id] = alias
            }
        }
    }
    return aliases.values.toList()
}

private fun findLocalAlias(
    context: Context,
    file: File,
): LocalAliasDescriptor? =
    runCatching {
        val root = getVolumeRoot(file)
        val selected =
            when {
                root.canRead() -> root
                file.canRead() -> file
                else -> null
            }
        selected?.let { describeAlias(context, it) }
    }.onFailure {
        FLog.w(TAG, "refreshLocalAliases: could not read file", it)
    }.getOrNull()

private fun describeAlias(
    context: Context,
    root: File,
): LocalAliasDescriptor {
    var name = root.canonicalPath
    var id = UUID.randomUUID().toString()
    try {
        if (Environment.isExternalStorageEmulated(root)) {
            id = EMULATED_VOLUME
        }
    } catch (e: IllegalArgumentException) {
        FLog.e(
            TAG,
            "refreshLocalAliases/addLocalRemote: %s is not a valid path",
            e,
            name,
        )
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        val storageVolume: StorageVolume? = storageManager.getStorageVolume(root)
        if (storageVolume != null) {
            name = storageVolume.getDescription(context) ?: name
            val uuid = storageVolume.getUuid()
            if (uuid != null) {
                id = uuid
            }
        }
    }
    val path = root.absolutePath
    FLog.d(TAG, "Adding local remote [%s] remote = %s", id, path)
    return LocalAliasDescriptor(id = id, name = name, path = path)
}

internal fun accessibleStorageLocations(context: Context): List<String> =
    context
        .getExternalFilesDirs(null)
        .filterNotNull()
        .map { getRootOrSelf(it) }
        .filter { isPermissable(it) }
        .map { it.absolutePath }

private fun isPermissable(file: File): Boolean =
    if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
        Environment.isExternalStorageLegacy(file)
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager(file)
    } else {
        true
    }

private fun getRootOrSelf(file: File): File {
    val root = getVolumeRoot(file)
    return if (root.canRead()) root else file
}

internal fun getVolumeRoot(file: File): File {
    var current = file
    repeat(4) {
        current = current.parentFile ?: return file
    }
    return current
}

private const val TAG = "LocalAliasManager"
private const val EMULATED_VOLUME = "5d44cd8d-397c-4107-b79b-17f2b6a071e8"
