package ca.pkay.rcloneexplorer.Database.json

import android.content.Context
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import org.json.JSONException

object Importer {
    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(
        json: String,
        context: Context,
    ) {
        val backup =
            try {
                DatabaseBackup.decode(json)
            } catch (e: IllegalArgumentException) {
                throw JSONException("Invalid database backup").apply { initCause(e) }
            } catch (e: NoSuchElementException) {
                throw JSONException("Incomplete database backup").apply { initCause(e) }
            }
        DatabaseHandler(context).use { db ->
            try {
                db.replaceFromBackup(backup.tasks, backup.triggers, backup.filters)
            } catch (e: IllegalArgumentException) {
                throw JSONException("Invalid database backup").apply { initCause(e) }
            }
        }
    }
}
