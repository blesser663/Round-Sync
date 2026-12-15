package ca.pkay.rcloneexplorer.saf

import android.os.CancellationSignal
import android.system.ErrnoException
import android.system.OsConstants
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "VirtualContentProvider"

// Reasonable bounds for streamed SAF transfers.
private const val PIPE_BUFFER_SIZE = 4096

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
        val reporter = FailureReporter(onFailure)
        if (signal.isCanceled()) {
            stopTransfer(processStream, reporter, src, dst)
            return null
        }
        val transfer =
            scope.async {
                executeTransfer(src, dst, signal, processStream, reporter)
            }
        val cancel = {
            transfer.cancel()
            stopTransfer(processStream, reporter, src, dst)
        }
        attachCancellationListener(signal, transfer, cancel)
        return transfer
    }

    private suspend fun executeTransfer(
        src: InputStream,
        dst: OutputStream,
        signal: CancellationSignal,
        processStream: ProcessBackedStream?,
        reporter: FailureReporter,
    ) {
        val progress = TransferProgress()
        var failed = false
        try {
            val result =
                runCatching {
                    copyPipe(src, dst, signal)
                    finalizeTransfer(dst, processStream, progress, signal)
                }
            val failure = result.exceptionOrNull()
            if (failure != null) {
                failed = true
                throw processFailure(
                    failure,
                    progress.processFinished,
                    processStream,
                    signal,
                    reporter,
                )
            }
        } finally {
            if (!progress.processFinished) {
                processStream?.process?.destroy()
            }
            runCatching { src.close() }
            if (!progress.dstClosed) {
                if (!failed && currentCoroutineContext().isActive && !signal.isCanceled()) {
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

    private suspend fun copyPipe(
        src: InputStream,
        dst: OutputStream,
        signal: CancellationSignal,
    ) {
        FLog.v(TAG, "Running Pipe Transfer...")
        val buffer = ByteArray(PIPE_BUFFER_SIZE)
        while (currentCoroutineContext().isActive && !signal.isCanceled()) {
            val len = runInterruptible { src.read(buffer) }
            if (len <= 0) break
            runInterruptible { dst.write(buffer, 0, len) }
        }
        if (!currentCoroutineContext().isActive || signal.isCanceled()) {
            throw CancellationException("Pipe transfer cancelled")
        }
    }

    private suspend fun finalizeTransfer(
        dst: OutputStream,
        processStream: ProcessBackedStream?,
        progress: TransferProgress,
        signal: CancellationSignal,
    ) {
        FLog.v(TAG, "Stopping Pipe Transfer, cancelled=" + signal.isCanceled())
        if (dst is ProcessBackedStream) {
            // Close rclone's stdin so it can flush and exit after the last chunk.
            runInterruptible { dst.flush() }
            runInterruptible { dst.close() }
            progress.dstClosed = true
        }
        if (processStream != null) {
            val exitCode = runInterruptible { processStream.process.waitFor() }
            progress.processFinished = true
            processStream.onProcessExit()
            if (exitCode != 0) {
                throw IOException("rclone process exited with code $exitCode")
            }
        }
    }

    private fun processFailure(
        error: Throwable,
        processFinished: Boolean,
        processStream: ProcessBackedStream?,
        signal: CancellationSignal,
        reporter: FailureReporter,
    ): Throwable {
        if (!processFinished) {
            processStream?.process?.destroy()
        }
        return when (error) {
            is CancellationException -> {
                reporter.reportCancelled()
                error
            }

            is InterruptedException -> {
                val cancelled = CancellationException("Pipe transfer interrupted")
                cancelled.initCause(error)
                reporter.reportCancelled()
                cancelled
            }

            is IOException -> {
                val cause = error.cause
                if (cause is ErrnoException && cause.errno == OsConstants.EPIPE) {
                    FLog.v(TAG, "Pipe closed unexpectedly, Pipe Transfer stopped")
                } else {
                    FLog.e(TAG, "PipeTransfer, cancelled=%s", signal.isCanceled(), error)
                }
                reporter.report(error.message ?: "Pipe transfer failed")
                error
            }

            else -> {
                reporter.report(error.message ?: "Pipe transfer failed")
                error
            }
        }
    }

    private fun attachCancellationListener(
        signal: CancellationSignal,
        transfer: Deferred<Unit>,
        cancel: () -> Unit,
    ) {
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
    }

    private fun stopTransfer(
        processStream: ProcessBackedStream?,
        reporter: FailureReporter,
        src: InputStream,
        dst: OutputStream,
    ) {
        processStream?.process?.destroy()
        reporter.reportCancelled()
        runCatching { src.close() }
        runCatching { dst.close() }
    }

    private class TransferProgress {
        var dstClosed = false
        var processFinished = false
    }

    private class FailureReporter(
        private val onFailure: (String) -> Unit,
    ) {
        private val failureReported = AtomicBoolean(false)

        fun report(message: String) {
            if (failureReported.compareAndSet(false, true)) {
                runCatching { onFailure(message) }
            }
        }

        fun reportCancelled() = report("Transfer cancelled")
    }
}
