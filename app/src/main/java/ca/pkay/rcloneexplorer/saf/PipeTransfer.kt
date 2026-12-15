package ca.pkay.rcloneexplorer.saf

import android.os.CancellationSignal
import android.system.ErrnoException
import android.system.OsConstants
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "VirtualContentProvider"

/** A stream backed by an rclone process that must exit successfully for the transfer to succeed. */
internal interface ProcessBackedStream {
    val process: Process

    fun onProcessExit()
}

/** Copies bytes between SAF pipe ends on the provider's structured IO scope. */
internal class PipeTransfer(
    private val scope: CoroutineScope,
) {
    fun start(
        src: InputStream,
        dst: OutputStream,
        signal: CancellationSignal,
        onFailure: (String) -> Unit = {},
    ): Deferred<Unit>? {
        val processStream = (src as? ProcessBackedStream) ?: (dst as? ProcessBackedStream)
        val failureReported = AtomicBoolean(false)
        val reportFailure: (String) -> Unit = { message ->
            if (failureReported.compareAndSet(false, true)) {
                runCatching { onFailure(message) }
            }
        }
        if (signal.isCanceled()) {
            processStream?.process?.destroy()
            reportFailure("Transfer cancelled")
            runCatching { src.close() }
            runCatching { dst.close() }
            return null
        }
        val transfer =
            scope.async {
                val buffer = ByteArray(4096)
                var failure: Throwable? = null
                var processFinished = false
                var dstClosed = false
                try {
                    FLog.v(TAG, "Running Pipe Transfer...")
                    while (isActive && !signal.isCanceled()) {
                        val len = runInterruptible { src.read(buffer) }
                        if (len <= 0) break
                        runInterruptible { dst.write(buffer, 0, len) }
                    }
                    if (!isActive || signal.isCanceled()) {
                        throw CancellationException("Pipe transfer cancelled")
                    }
                    FLog.v(TAG, "Stopping Pipe Transfer, cancelled=" + signal.isCanceled())
                    if (dst is ProcessBackedStream) {
                        // Close rclone's stdin so it can flush and exit after the last chunk.
                        runInterruptible { dst.flush() }
                        runInterruptible { dst.close() }
                        dstClosed = true
                    }
                    if (processStream != null) {
                        val exitCode = runInterruptible { processStream.process.waitFor() }
                        processFinished = true
                        processStream.onProcessExit()
                        if (exitCode != 0) {
                            throw IOException("rclone process exited with code $exitCode")
                        }
                    }
                } catch (e: CancellationException) {
                    if (!processFinished) processStream?.process?.destroy()
                    failure = e
                    reportFailure("Transfer cancelled")
                    throw e
                } catch (e: InterruptedException) {
                    if (!processFinished) processStream?.process?.destroy()
                    val cancelled = CancellationException("Pipe transfer interrupted")
                    cancelled.initCause(e)
                    failure = cancelled
                    reportFailure("Transfer cancelled")
                    throw cancelled
                } catch (e: IOException) {
                    val cause = e.cause
                    if (cause is ErrnoException && cause.errno == OsConstants.EPIPE) {
                        FLog.v(TAG, "Pipe closed unexpectedly, Pipe Transfer stopped")
                    } else {
                        FLog.e(TAG, "PipeTransfer, cancelled=%s", signal.isCanceled(), e)
                    }
                    if (!processFinished) processStream?.process?.destroy()
                    failure = e
                    reportFailure(e.message ?: "Pipe transfer failed")
                    throw e
                } catch (e: Throwable) {
                    if (!processFinished) processStream?.process?.destroy()
                    failure = e
                    reportFailure(e.message ?: "Pipe transfer failed")
                    throw e
                } finally {
                    if (!processFinished) {
                        processStream?.process?.destroy()
                    }
                    runCatching { src.close() }
                    if (!dstClosed) {
                        if (failure == null && isActive && !signal.isCanceled()) {
                            runCatching {
                                dst.flush()
                                dst.close()
                            }
                        } else {
                            runCatching { dst.close() }
                        }
                    }
                }
            }
        val cancel: () -> Unit = {
            transfer.cancel()
            processStream?.process?.destroy()
            reportFailure("Transfer cancelled")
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
            transfer.invokeOnCompletion { signal.setOnCancelListener(null) }
        }
        return transfer
    }
}
