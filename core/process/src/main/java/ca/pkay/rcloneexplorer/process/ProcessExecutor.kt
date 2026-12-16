package ca.pkay.rcloneexplorer.process

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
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
        process?.destroy()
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
            process.destroy()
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

    // Daemons have no interactive streams. Drain both for their complete lifetime.
    fun daemon(
        args: Array<String>,
        env: Array<String>,
    ): Process {
        val child = spawn(args, env)
        CoroutineScope(Dispatchers.IO).launch {
            coroutineScope {
                launch { drain(child.inputStream) }
                launch { drain(child.errorStream) }
            }
        }
        return child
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
            child.destroy()
        }
    }

    private suspend fun captureChild(
        child: Process,
        request: ProcessRequest,
        timeoutMillis: Long,
    ): Output =
        coroutineScope {
            val destroyer =
                launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        child.destroy()
                    }
                }
            try {
                val diagnostic = async(Dispatchers.IO) { readDiagnostic(child.errorStream) }
                val timedOut = AtomicBoolean()
                val watchdog =
                    launch {
                        delay(timeoutMillis)
                        timedOut.set(true)
                        child.destroy()
                    }
                try {
                    child.outputStream.close()
                    val output =
                        withContext(Dispatchers.IO) {
                            runInterruptible {
                                child.inputStream.bufferedReader().use { it.readText() }
                            }
                        }
                    val code = runInterruptible { child.waitFor() }
                    request.checkActive()
                    if (timedOut.get()) throw IOException("Native command timed out")
                    val diagnosticText =
                        withTimeoutOrNull(DIAGNOSTIC_TIMEOUT_MILLIS) {
                            diagnostic.await()
                        } ?: ""
                    Output(code, output, diagnosticText)
                } finally {
                    watchdog.cancelAndJoin()
                    child.destroy()
                    diagnostic.cancelAndJoin()
                }
            } finally {
                destroyer.cancel()
                child.destroy()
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

    private companion object {
        const val DIAGNOSTIC_TIMEOUT_MILLIS = 2000L
    }
}
