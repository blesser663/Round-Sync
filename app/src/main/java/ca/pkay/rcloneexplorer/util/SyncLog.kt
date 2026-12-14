package ca.pkay.rcloneexplorer.util

import ca.pkay.rcloneexplorer.process.Diagnostics

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

/** Copyright (C) 2021 Felix Nüsse */
object SyncLog {
    const val TIMESTAMP = "timestamp"
    const val TITLE = "title"
    const val CONTENT = "content"
    const val TYPE = "type"
    const val TYPE_ERROR = 0
    const val TYPE_INFO = 1

    private fun file(context: Context) = File(context.filesDir, "sync.log")

    @JvmStatic
    fun getLog(context: Context): ArrayList<JSONObject> {
        val entries = ArrayList<JSONObject>()
        val log = file(context)
        if (!log.exists()) return entries
        try {
            log.forEachLine { line ->
                if (line.isNotBlank()) {
                    try {
                        entries.add(JSONObject(line))
                    } catch (_: JSONException) {
                        // A truncated entry must not hide earlier sync results.
                    }
                }
            }
        } catch (error: IOException) {
            Log.e("SyncLog", "Unable to read sync history", error)
        }
        entries.reverse()
        return entries
    }

    @JvmStatic
    @Synchronized
    fun log(context: Context, title: String?, content: String?, type: Int): Long {
        val now = System.currentTimeMillis()
        val entry = JSONObject().put(TIMESTAMP, now).put(CONTENT, content?.let(Diagnostics::sanitize))
            .put(TITLE, title?.let(Diagnostics::sanitize)).put(TYPE, type)
        try {
            file(context).appendText("\n$entry")
        } catch (error: IOException) {
            Log.e("SyncLog", "Unable to append sync result", error)
        }
        return now
    }

    @JvmStatic fun error(context: Context, title: String?, content: String?) =
        log(context, title, content, TYPE_ERROR)

    @JvmStatic fun info(context: Context, title: String?, content: String?) =
        log(context, title, content, TYPE_INFO)

    @JvmStatic
    @Synchronized
    fun delete(context: Context) {
        val log = file(context)
        if (log.exists() && !log.delete()) Log.w("SyncLog", "Unable to delete sync history")
    }
}
