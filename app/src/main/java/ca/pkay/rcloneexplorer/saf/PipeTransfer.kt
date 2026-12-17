package ca.pkay.rcloneexplorer.saf

import android.os.CancellationSignal
import android.system.ErrnoException
import android.system.OsConstants
import ca.pkay.rcloneexplorer.process.DiagnosticProcess
import ca.pkay.rcloneexplorer.process.Diagnostics
import ca.pkay.rcloneexplorer.process.StreamingProcess
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
        val stopped = AtomicBoolean(false)
        val abort = {
            if (stopped.compareAndSet(false, true)) {
                stopTransfer(processStream, reporter, src, dst)
            }
        }
        if (signal.isCanceled() || !scope.isActive) {
            abort()
            return null
        }
        val started = AtomicBoolean(false)
        val completed = AtomicBoolean(false)
        val transfer =
            scope.async {
                started.set(true)
                try {
                    executeTransfer(src, dst, signal, processStream, reporter)
                } finally {
                    completed.set(true)
                }
            }
        val cleanup = launchCancellationCleanup(completed, abort)
        transfer.invokeOnCompletion { cause ->
            completed.set(true)
            if (cause != null && !started.get()) {
                abort()
            }
            if (cause == null) {
                stopped.set(true)
            }
            cleanup.cancel()
        }
        return if (signal.isCanceled() || !scope.isActive) {
            completed.set(true)
            transfer.cancel()
            abort()
            cleanup.cancel()
            null
        } else {
            val cancel = {
                if (!completed.get()) {
                    transfer.cancel()
                    abort()
                }
            }
            attachCancellationListener(signal, transfer, cancel)
            transfer
        }
    }

    // Closing pipes from a sibling coroutine guarantees that a blocking stream
    // read unblocks promptly when the provider scope is cancelled.
    private fun launchCancellationCleanup(
        completed: AtomicBoolean,
        abort: () -> Unit,
    ): Job =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!completed.get()) {
                    abort()
                }
            }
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
            releaseUnclaimedStderr(processStream)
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
            val process = processStream.process
            val exitCode = runInterruptible { process.waitFor() }
            progress.processFinished = true
            processStream.onProcessExit()
            if (exitCode != 0) {
                throw IOException(processExitMessage(process, exitCode))
            }
        }
    }

    private fun processExitMessage(
        process: Process,
        exitCode: Int,
    ): String {
        val base = "rclone process exited with code $exitCode"
        val diagnostic =
            (process as? DiagnosticProcess)
                ?.diagnosticText()
                .orEmpty()
                .trim()
                .takeIf { it.isNotEmpty() }
                ?.let(Diagnostics::sanitize)
                ?.takeIf { it.isNotBlank() && it != "[redacted]" }
        return if (diagnostic == null) base else "$base: $diagnostic"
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
                if (signal.isCanceled()) {
                    val cancelled = CancellationException("Pipe transfer cancelled")
                    cancelled.initCause(error)
                    reporter.reportCancelled()
                    return cancelled
                }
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

    private fun releaseUnclaimedStderr(processStream: ProcessBackedStream?) {
        val process = processStream?.process as? StreamingProcess ?: return
        runCatching { process.releaseUnclaimedStderr() }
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
        releaseUnclaimedStderr(processStream)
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
