package ca.pkay.rcloneexplorer.config

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.text.TextUtils
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.ArrayList
import java.util.HashSet
import java.util.UUID

/** Detects storage-volume changes and rebuilds generated local alias remotes. */
internal class LocalAliasManager(
    context: Context,
    private val rclone: Rclone
) {
    private val appContext = context.applicationContext

    fun isRefreshRequired(): Boolean {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(appContext)
        var persisted = sharedPreferences.getString(
            appContext.getString(R.string.pref_key_accessible_storage_locations), null
        )
        val externalVolumes: Array<String>? = persisted?.split("|")?.toTypedArray()
        val current = appContext.getExternalFilesDirs(null)
            .filterNotNull()
            .map { getRootOrSelf(it) }
            .filter { isPermissable(it) }
            .map { it.absolutePath }
            .toTypedArray()

        if (externalVolumes.contentDeepEquals(current)) {
            FLog.d(TAG, "Storage volumes not changed, no refresh required")
            return false
        }
        FLog.d(TAG, "Storage volumnes changed, refresh required")
        persisted = TextUtils.join("|", current)
        sharedPreferences.edit()
            .putString(appContext.getString(R.string.pref_key_accessible_storage_locations), persisted)
            .apply()
        return true
    }

    suspend fun refreshLocalAliases() = withContext(Dispatchers.IO) {
        val pref = PreferenceManager.getDefaultSharedPreferences(appContext)
        val generated = pref.getStringSet(
            appContext.getString(R.string.pref_key_local_alias_remotes), HashSet()
        ) ?: HashSet()
        val renamed = pref.getStringSet(
            appContext.getString(R.string.pref_key_renamed_remotes), HashSet()
        ) ?: HashSet()
        val editor = pref.edit()
        for (remote in generated) {
            currentCoroutineContext().ensureActive()
            rclone.deleteRemote(remote)
            renamed.remove(remote)
            editor.remove(appContext.getString(R.string.pref_key_renamed_remote_prefix, remote))
        }
        editor.putStringSet(appContext.getString(R.string.pref_key_renamed_remotes), renamed)
        editor.apply()
        val dirs = appContext.getExternalFilesDirs(null)
        for (file in dirs) {
            currentCoroutineContext().ensureActive()
            if (file == null) {
                continue
            }
            if (file.path.contains(BuildConfig.APPLICATION_ID)) {
                try {
                    val root = getVolumeRoot(file)
                    if (root.canRead()) {
                        addLocalRemote(root)
                    } else if (file.canRead()) {
                        addLocalRemote(file)
                    }
                } catch (e: NullPointerException) {
                    FLog.w(TAG, "refreshLocalAliases: could not read file", e)
                } catch (e: IOException) {
                    FLog.w(TAG, "refreshLocalAliases: could not read file", e)
                }
            }
        }
    }

    private fun isPermissable(file: File): Boolean {
        return if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            Environment.isExternalStorageLegacy(file)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager(file)
        } else {
            true
        }
    }

    private fun getRootOrSelf(file: File): File {
        val root = getVolumeRoot(file)
        return if (root.canRead()) root else file
    }

    private fun getVolumeRoot(file: File): File {
        val path = file.absolutePath
        var levelsUp = 0
        var index = path.length
        while (levelsUp++ <= 3) {
            index = path.lastIndexOf('/', index - 1)
        }
        return File(path.substring(0, index))
    }

    private fun addLocalRemote(root: File) {
        val pref = PreferenceManager.getDefaultSharedPreferences(appContext)
        var name = root.canonicalPath
        var id = UUID.randomUUID().toString()
        try {
            if (Environment.isExternalStorageEmulated(root)) {
                id = EMULATED_VOLUME
            }
        } catch (e: IllegalArgumentException) {
            FLog.e(TAG, "refreshLocalAliases/addLocalRemote: %s is not a valid path", e, name)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val storageManager = appContext.getSystemService(Context.STORAGE_SERVICE) as StorageManager
            val storageVolume: StorageVolume? = storageManager.getStorageVolume(root)
            if (null != storageVolume) {
                name = storageVolume.getDescription(appContext) ?: name
                val uuid = storageVolume.getUuid()
                if (null != uuid) {
                    id = uuid
                }
            }
        }
        val path = root.absolutePath
        val options = ArrayList<String>()
        options.add(id)
        options.add("alias")
        options.add("remote")
        options.add(path)
        FLog.d(TAG, "Adding local remote [%s] remote = %s", id, path)
        val process = rclone.configCreate(options) ?: return
        try {
            process.waitFor()
            if (process.exitValue() != 0) {
                FLog.w(TAG, "addLocalRemote: process error")
                return
            }
        } catch (e: InterruptedException) {
            FLog.e(TAG, "addLocalRemote: process error", e)
            return
        }
        val renamedRemotes = pref.getStringSet(
            appContext.getString(R.string.pref_key_renamed_remotes), HashSet()
        ) ?: HashSet()
        val pinnedRemotes = pref.getStringSet(
            appContext.getString(R.string.shared_preferences_drawer_pinned_remotes), HashSet()
        ) ?: HashSet()
        val generatedRemotes = pref.getStringSet(
            appContext.getString(R.string.pref_key_local_alias_remotes), HashSet()
        ) ?: HashSet()
        renamedRemotes.add(id)
        pinnedRemotes.add(id)
        generatedRemotes.add(id)
        pref.edit()
            .putStringSet(appContext.getString(R.string.pref_key_renamed_remotes), renamedRemotes)
            .putString(appContext.getString(R.string.pref_key_renamed_remote_prefix, id), name)
            .putStringSet(appContext.getString(R.string.shared_preferences_drawer_pinned_remotes), pinnedRemotes)
            .putStringSet(appContext.getString(R.string.pref_key_local_alias_remotes), generatedRemotes)
            .apply()
    }

    private companion object {
        const val TAG = "LocalAliasManager"
        const val EMULATED_VOLUME = "5d44cd8d-397c-4107-b79b-17f2b6a071e8"
    }
}
