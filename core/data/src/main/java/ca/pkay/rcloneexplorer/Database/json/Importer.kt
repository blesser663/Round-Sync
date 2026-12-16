package ca.pkay.rcloneexplorer.Database.json

import android.content.Context
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import org.json.JSONException

object Importer {
    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(
        json: String,
        context: Context,
    ) {
        importJson(json, context, advanceGeneration = true)
    }

    /**
     * Replaces the database without advancing the configuration generation.
     * Rollback restores the captured generation explicitly, while transactional
     * importers advance only after every stage has committed successfully.
     */
    @JvmStatic
    @Throws(JSONException::class)
    fun importJsonForRollback(
        json: String,
        context: Context,
    ) {
        importJson(json, context, advanceGeneration = false)
    }

    @Suppress("ThrowsCount")
    private fun importJson(
        json: String,
        context: Context,
        advanceGeneration: Boolean,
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
        if (advanceGeneration) {
            ConfigurationGeneration.advance(context)
        }
    }
}
