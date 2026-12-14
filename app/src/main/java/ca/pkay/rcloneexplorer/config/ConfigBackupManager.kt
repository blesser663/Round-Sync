package ca.pkay.rcloneexplorer.config

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.Database.json.SharedPreferencesBackup
import ca.pkay.rcloneexplorer.Rclone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException

/** Imports and exports configuration ZIP backups away from the UI layer. */
internal class ConfigBackupManager(
    context: Context,
    private val rclone: Rclone,
    private val contentResolver: ContentResolver = context.applicationContext.contentResolver
) {
    private val appContext = context.applicationContext

    enum class ImportFailure {
        UNSPECIFIED,
        RCLONE_CONF_NOT_VALID,
        ZIP_MISSING_CONF,
        ZIP_INVALID_CONF,
        ZIP_NO_JSON,
        ZIP_INVALID_JSON
    }

    sealed class ImportResult {
        object Success : ImportResult()
        data class Failure(val reason: ImportFailure) : ImportResult()
    }

    suspend fun import(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val mime = contentResolver.getType(uri)
        if (mime == "application/zip") {
            try {
                if (!rclone.copyConfigFileFromZip(uri)) {
                    return@withContext ImportResult.Failure(ImportFailure.ZIP_INVALID_CONF)
                }
            } catch (e: Exception) {
                return@withContext ImportResult.Failure(ImportFailure.ZIP_MISSING_CONF)
            }
            try {
                val databaseJson = rclone.readDatabaseJson(uri)
                Importer.importJson(databaseJson, appContext)
                val prefsJson = rclone.readSharedPrefs(uri)
                SharedPreferencesBackup.importJson(prefsJson, appContext)
            } catch (e: JSONException) {
                return@withContext ImportResult.Failure(ImportFailure.ZIP_INVALID_JSON)
            } catch (e: Exception) {
                return@withContext ImportResult.Failure(ImportFailure.ZIP_NO_JSON)
            }
            return@withContext ImportResult.Success
        }

        try {
            return@withContext if (rclone.copyConfigFile(uri)) {
                ImportResult.Success
            } else {
                ImportResult.Failure(ImportFailure.RCLONE_CONF_NOT_VALID)
            }
        } catch (e: IOException) {
            ImportResult.Failure(ImportFailure.RCLONE_CONF_NOT_VALID)
        }
    }

    suspend fun export(uri: Uri) = withContext(Dispatchers.IO) {
        rclone.exportConfigFile(uri)
    }
}
