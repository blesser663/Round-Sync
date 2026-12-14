package ca.pkay.rcloneexplorer.Database.json

import android.content.Context
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import org.json.JSONException

object Exporter {
    @JvmStatic
    @Throws(JSONException::class)
    fun create(context: Context): String = DatabaseHandler(context).use { db ->
        DatabaseBackup(db.allTasks, db.allTrigger, db.allFilters).encode()
    }
}
