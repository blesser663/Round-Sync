package ca.pkay.rcloneexplorer

import android.content.Context
import android.util.Log
import ca.pkay.rcloneexplorer.process.Diagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class Log2File(context: Context) {
    private val app = context.applicationContext

    fun log(message: String?) {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val sanitized = Diagnostics.sanitize(message.orEmpty())
        writerScope.launch {
            val directory = app.getExternalFilesDir("logs") ?: return@launch
            val file = File(directory, "log.txt")
            try {
                // Keep the existing rotation threshold in KiB.
                if (file.length() / 1024 > MAX_KIB) file.delete()
                file.appendText("$timestamp - $sanitized\n")
            } catch (error: IOException) {
                Log.e("Log2File", "Could not write log file", error)
            }
        }
    }

    private companion object {
        const val MAX_KIB = 10_000_000L
        // Process-wide application scope with a single-lane dispatcher so writes stay ordered.
        val writerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    }
}
