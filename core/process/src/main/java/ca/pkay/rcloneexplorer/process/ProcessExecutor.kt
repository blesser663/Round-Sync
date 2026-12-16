package ca.pkay.rcloneexplorer.process

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/** One cancellation handle per invocation. Never reuse a cancelled request. */
class ProcessRequest {
    private val lock = Any()

    private var cancelled = false

    private var child: Process? = null

    fun cancel() {
        val process =
            synchronized(lock) {
                cancelled = true
                child.also { child = null }
            }
        process?.let(::destroyQuietly)
    }

    /** Returns false when the request was already cancelled; [process] is destroyed in that case. */
    fun attach(process: Process): Boolean {
        val alreadyCancelled =
            synchronized(lock) {
                if (cancelled) {
                    true
                } else {
                    child = process
                    false
                }
            }
        if (alreadyCancelled) {
            destroyQuietly(process)
        }
        return !alreadyCancelled
    }

    fun detach() {
        synchronized(lock) {
            child = null
        }
    }

    fun checkActive() {
        val isCancelled = synchronized(lock) { cancelled }
        if (isCancelled) throw InterruptedException()
    }
}

class ProcessExecutor(
    private val spawn: (Array<String>, Array<String>) -> Process = { args, env ->
        Runtime.getRuntime().exec(args, env)
    },
) {
    data class Output(
        val code: Int,
        val text: String,
        val diagnostic: String,
    ) {
        fun accepted(localListing: Boolean = false) = code == 0 || (localListing && code == 6)
    }

    // The caller owns stdin, stdout and termination for streaming transfers.
    fun stream(
        args: Array<String>,
        env: Array<String>,
    ) = spawn(args, env)

    // Daemons have no interactive streams. Drain both for their complete lifetime and
    // release the drains when the owner destroys the returned process.
    fun daemon(
        args: Array<String>,
        env: Array<String>,
    ): Process {
        val child = spawn(args, env)
        val drains = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        drains.launch { drain(child.inputStream) }
        drains.launch { drain(child.errorStream) }
        return DrainedProcess(child, drains)
    }

    fun capture(
        args: Array<String>,
        env: Array<String> = emptyArray(),
        request: ProcessRequest = ProcessRequest(),
        timeoutMillis: Long = 120000,
    ): Output =
        runBlocking {
            captureCancellable(args, env, request, timeoutMillis)
        }

    suspend fun captureCancellable(
        args: Array<String>,
        env: Array<String> = emptyArray(),
        request: ProcessRequest = ProcessRequest(),
        timeoutMillis: Long = 120000,
    ): Output {
        currentCoroutineContext().ensureActive()
        request.checkActive()
        val child = spawn(args, env)
        try {
            if (!request.attach(child)) throw InterruptedException()
            return captureChild(child, request, timeoutMillis)
        } finally {
            request.detach()
            cleanupChild(child)
        }
    }

    private suspend fun captureChild(
        child: Process,
        request: ProcessRequest,
        timeoutMillis: Long,
    ): Output =
        coroutineScope {
            val output = async(Dispatchers.IO) { readOutput(child.inputStream) }
            val diagnostic = async(Dispatchers.IO) { readDiagnosticSafely(child.errorStream) }
            val wait = async(Dispatchers.IO) { runInterruptible { child.waitFor() } }
            val timedOut = AtomicBoolean()
            val watchdog =
                launch {
                    delay(timeoutMillis)
                    timedOut.set(true)
                    cleanupChild(child)
                }
            try {
                child.outputStream.close()
                val code = wait.await()
                request.checkActive()
                if (timedOut.get()) throw IOException("Native command timed out")
                val text =
                    when (val read = output.await()) {
                        is StreamRead.Success -> {
                            read.text
                        }

                        is StreamRead.Failure -> {
                            request.checkActive()
                            throw read.failure
                        }
                    }
                request.checkActive()
                if (timedOut.get()) throw IOException("Native command timed out")
                val diagnosticText =
                    withTimeoutOrNull(DIAGNOSTIC_TIMEOUT_MILLIS) {
                        diagnostic.await()
                    } ?: ""
                if (timedOut.get()) throw IOException("Native command timed out")
                Output(code, text, diagnosticText)
            } finally {
                watchdog.cancel()
                cleanupChild(child)
                wait.cancel()
                output.cancel()
                diagnostic.cancel()
            }
        }

    private suspend fun drain(source: InputStream) {
        try {
            source.use {
                val buffer = ByteArray(8192)
                while (it.read(buffer) >= 0) Unit
            }
        } catch (_: IOException) {
            // The service may have stopped the child.
        }
    }

    private sealed interface StreamRead {
        class Success(
            val text: String,
        ) : StreamRead

        class Failure(
            val failure: IOException,
        ) : StreamRead
    }

    private suspend fun readOutput(source: InputStream): StreamRead =
        try {
            StreamRead.Success(
                runInterruptible {
                    source.bufferedReader().use { it.readText() }
                },
            )
        } catch (e: IOException) {
            StreamRead.Failure(e)
        }

    private fun readDiagnosticSafely(source: InputStream): String =
        try {
            readDiagnostic(source)
        } catch (_: IOException) {
            ""
        }

    private fun readDiagnostic(source: InputStream): String =
        source.bufferedReader().use { stream ->
            val prefix = StringBuilder()
            val buffer = CharArray(4096)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                prefix.append(buffer, 0, minOf(count, 4096 - prefix.length))
            }
            Diagnostics.sanitize(prefix.toString())
        }

    private class DrainedProcess(
        private val delegate: Process,
        private val drains: CoroutineScope,
    ) : Process() {
        private val destroyed = AtomicBoolean()

        override fun getOutputStream() = delegate.outputStream

        override fun getInputStream() = delegate.inputStream

        override fun getErrorStream() = delegate.errorStream

        override fun waitFor(): Int = delegate.waitFor()

        override fun exitValue(): Int = delegate.exitValue()

        override fun destroy() {
            if (!destroyed.compareAndSet(false, true)) return
            destroyQuietly(delegate)
            closeQuietly(runCatching { delegate.inputStream }.getOrNull())
            closeQuietly(runCatching { delegate.errorStream }.getOrNull())
            drains.cancel()
        }
    }

    private companion object {
        const val DIAGNOSTIC_TIMEOUT_MILLIS = 2000L
    }
}

private fun destroyQuietly(process: Process) {
    runCatching { process.destroy() }
}

private fun cleanupChild(child: Process) {
    destroyQuietly(child)
    closeQuietly(runCatching { child.outputStream }.getOrNull())
    closeQuietly(runCatching { child.inputStream }.getOrNull())
    closeQuietly(runCatching { child.errorStream }.getOrNull())
}

private fun closeQuietly(source: AutoCloseable?) {
    runCatching { source?.close() }
}
