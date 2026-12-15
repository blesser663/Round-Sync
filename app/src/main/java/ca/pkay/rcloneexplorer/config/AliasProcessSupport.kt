package ca.pkay.rcloneexplorer.config

import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.io.InputStream

/** Cancellation-aware process execution for local alias configuration commands. */
internal object AliasProcessSupport {
    data class Output(
        val exitCode: Int,
        val stdout: String,
    )

    suspend fun await(process: Process?): Int? = capture(process)?.exitCode

    suspend fun capture(
        process: Process?,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    ): Output? {
        if (process == null) return null
        return try {
            withTimeout(timeoutMillis) {
                withProcessDestruction(process) {
                    coroutineScope {
                        val stdout = async(Dispatchers.IO) { readOutput(process.inputStream) }
                        val stderr = launch(Dispatchers.IO) { drain(process.errorStream) }
                        closeStdin(process)
                        val exitCode = runInterruptible(Dispatchers.IO) { process.waitFor() }
                        val text = stdout.await()
                        stderr.join()
                        Output(exitCode, text)
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw IOException("Native config command timed out", e)
        }
    }

    private suspend fun <T> withProcessDestruction(
        process: Process,
        block: suspend () -> T,
    ): T =
        coroutineScope {
            val destroyer =
                launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        process.destroy()
                    }
                }
            try {
                block()
            } finally {
                destroyer.cancel()
                process.destroy()
            }
        }

    private fun closeStdin(process: Process) {
        try {
            process.outputStream.close()
        } catch (e: IOException) {
            // The process may already have closed stdin.
            FLog.d(TAG, "rclone process stdin already closed: %s", e.message)
        }
    }

    private suspend fun readOutput(source: InputStream): String =
        runInterruptible(Dispatchers.IO) {
            try {
                source.use { it.readBytes().toString(Charsets.UTF_8) }
            } catch (e: IOException) {
                // The process may exit or be destroyed while its output is being read.
                FLog.w(TAG, "Could not read rclone process output: %s", e.message)
                ""
            }
        }

    private suspend fun drain(source: InputStream) {
        runInterruptible(Dispatchers.IO) {
            try {
                source.use { stream ->
                    val buffer = ByteArray(4096)
                    while (stream.read(buffer) >= 0) {
                        Unit
                    }
                }
            } catch (e: IOException) {
                // The process may exit or be destroyed while its output is being drained.
                FLog.d(TAG, "rclone process output drain ended: %s", e.message)
            }
        }
    }

    private const val DEFAULT_TIMEOUT_MILLIS = 120_000L
}

private const val TAG = "AliasProcessSupport"
