package ca.pkay.rcloneexplorer.workmanager

import org.json.JSONException
import org.json.JSONObject

/**
 * Classifies one rclone JSON output line for [SyncWorker.handleSync].
 *
 * Keeping the line filter independent of notification updates and process
 * ownership makes the accepted/skipped/malformed contract directly testable
 * without constructing a worker or child process.
 */
internal object SyncOutputPolicy {
    sealed interface Classification {
        data class Malformed(
            val error: JSONException,
        ) : Classification

        data object Ignored : Classification

        data class Progress(
            val record: JSONObject,
            val isError: Boolean,
        ) : Classification
    }

    fun classify(line: String): Classification {
        val record =
            try {
                JSONObject(line)
            } catch (e: JSONException) {
                return Classification.Malformed(e)
            }
        val isError = record.optString("level") == "error"
        return if (isError || record.has("stats")) {
            Classification.Progress(record = record, isError = isError)
        } else {
            Classification.Ignored
        }
    }
}
