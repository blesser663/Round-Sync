package ca.pkay.rcloneexplorer.saf

import android.os.CancellationSignal
import android.system.ErrnoException
import android.system.OsConstants
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val TAG = "VirtualContentProvider"

/** Copies bytes between SAF pipe ends on the provider's structured IO scope. */
internal class PipeTransfer(
    private val scope: CoroutineScope,
) {
    fun start(
        src: InputStream,
        dst: OutputStream,
        signal: CancellationSignal,
    ): Job? {
        if (signal.isCanceled()) {
            runCatching { src.close() }
            runCatching { dst.close() }
            return null
        }
        val job =
            scope.launch {
                val buffer = ByteArray(4096)
                try {
                    FLog.v(TAG, "Running Pipe Transfer...")
                    while (isActive && !signal.isCanceled()) {
                        val len = runInterruptible { src.read(buffer) }
                        if (len <= 0) break
                        runInterruptible { dst.write(buffer, 0, len) }
                    }
                    FLog.v(TAG, "Stopping Pipe Transfer, cancelled=" + signal.isCanceled())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    val cause = e.cause
                    if (cause is ErrnoException && cause.errno == OsConstants.EPIPE) {
                        FLog.v(TAG, "Pipe closed unexpectedly, Pipe Transfer stopped")
                    } else {
                        FLog.e(TAG, "PipeTransfer, cancelled=%s", signal.isCanceled(), e)
                    }
                } finally {
                    runCatching { src.close() }
                    runCatching { dst.flush() }
                    runCatching { dst.close() }
                }
            }
        val cancel: () -> Unit = {
            job.cancel()
            runCatching { src.close() }
            runCatching { dst.close() }
            Unit
        }
        val listenerAttached =
            try {
                signal.setOnCancelListener(cancel)
                true
            } catch (e: IllegalArgumentException) {
                FLog.w(TAG, "Cancellation listener rejected, stopping transfer", e)
                cancel()
                false
            }
        if (listenerAttached) {
            if (signal.isCanceled()) cancel()
            job.invokeOnCompletion { signal.setOnCancelListener(null) }
        }
        return job
    }
}
