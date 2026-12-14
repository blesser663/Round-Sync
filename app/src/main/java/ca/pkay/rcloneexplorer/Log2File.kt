package ca.pkay.rcloneexplorer

import android.content.Context
import ca.pkay.rcloneexplorer.process.Diagnostics
import android.util.Log
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class Log2File(context: Context) {
    private val app = context.applicationContext

    fun log(message: String?) {
        val time = Date()
        writer.execute {
            val directory = app.getExternalFilesDir("logs") ?: return@execute
            val file = File(directory, "log.txt")
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(time)
            try {
                // Keep the existing rotation threshold in KiB.
                if (file.length() / 1024 > MAX_KIB) file.delete()
                file.appendText("$timestamp - ${Diagnostics.sanitize(message.orEmpty())}\n")
            } catch (error: IOException) {
                Log.e("Log2File", "Could not write log file", error)
            }
        }
    }

    private companion object {
        const val MAX_KIB = 10_000_000L
        val writer = Executors.newSingleThreadExecutor()
    }
}
