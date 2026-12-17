package ca.pkay.rcloneexplorer.process

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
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
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/** One cancellation handle per invocation. Never reuse a cancelled request. */
class ProcessRequest {
    private val lock = Any()

    private var cancelled = false

    private var child: Process? = null

    private val cancelSignal = CompletableDeferred<Unit>()

    internal val cancellationSignal: Deferred<Unit>
        get() = cancelSignal

    fun cancel() {
        val process =
            synchronized(lock) {
                cancelled = true
                child.also { child = null }
            }
        cancelSignal.complete(Unit)
        process?.let(::terminateQuietly)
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
            terminateQuietly(process)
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

class ProcessExecutor internal constructor(
    private val spawn: (Array<String>, Array<String>) -> Process,
    private val forceDestroyer: (Process) -> Boolean,
    private val spoolDirectory: File? = null,
    private val spoolFileFactory: ((File?) -> File?)? = null,
) {
    constructor() : this(spawn = ::defaultSpawn)

    constructor(spawn: (Array<String>, Array<String>) -> Process) :
        this(spawn = spawn, forceDestroyer = ::forceDestroyByDefault)

    constructor(spawn: (Array<String>, Array<String>) -> Process, spoolDirectory: File?) :
        this(spawn = spawn, forceDestroyer = ::forceDestroyByDefault, spoolDirectory = spoolDirectory)

    constructor(spoolDirectory: File?) :
        this(spawn = ::defaultSpawn, forceDestroyer = ::forceDestroyByDefault, spoolDirectory = spoolDirectory)

    data class Output(
        val code: Int,
        val text: String,
        val diagnostic: String,
    ) {
        fun accepted(localListing: Boolean = false) = code == 0 || (localListing && code == 6)
    }

    // The caller owns stdin, stdout and termination for streaming transfers. Stderr is
    // drained concurrently from spawn with bounded diagnostic retention and a live view.
    fun stream(
        args: Array<String>,
        env: Array<String>,
    ): StreamingProcess =
        StreamingProcess(
            delegate = spawn(args, env),
            forceDestroyer = forceDestroyer,
            spoolDirectory = spoolDirectory,
            spoolFileFactory = spoolFileFactory,
        )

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
        return DrainedProcess(child, drains, forceDestroyer)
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
    ): Output {
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val output = ioScope.async { readOutput(child.inputStream) }
        val diagnostic = ioScope.async { readDiagnosticSafely(child.errorStream) }
        val wait = ioScope.async { runInterruptible { child.waitFor() } }
        val timeoutSignal = CompletableDeferred<Unit>()
        try {
            return coroutineScope {
                val watchdog =
                    launch {
                        delay(timeoutMillis)
                        timeoutSignal.complete(Unit)
                    }
                try {
                    runCatching { child.outputStream.close() }
                    val code =
                        awaitCaptureStep(wait, request.cancellationSignal, timeoutSignal)
                    request.checkActive()
                    val read =
                        awaitCaptureStep(output, request.cancellationSignal, timeoutSignal)
                    val text =
                        when (read) {
                            is StreamRead.Success -> {
                                read.text
                            }

                            is StreamRead.Failure -> {
                                request.checkActive()
                                throw read.failure
                            }
                        }
                    request.checkActive()
                    val diagnosticText =
                        withTimeoutOrNull(DIAGNOSTIC_TIMEOUT_MILLIS) {
                            awaitCaptureStep(diagnostic, request.cancellationSignal, timeoutSignal)
                        } ?: ""
                    Output(code, text, diagnosticText)
                } finally {
                    watchdog.cancel()
                }
            }
        } catch (_: CaptureTimeoutSignal) {
            throw IOException("Native command timed out")
        } finally {
            ioScope.cancel()
        }
    }

    private suspend fun <T> awaitCaptureStep(
        deferred: Deferred<T>,
        cancellation: Deferred<Unit>,
        timeout: Deferred<Unit>,
    ): T =
        select {
            deferred.onAwait { it }
            cancellation.onAwait {
                throw InterruptedException()
            }
            timeout.onAwait {
                throw CaptureTimeoutSignal()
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
        private val forceDestroyer: (Process) -> Boolean,
    ) : Process() {
        private val destroyed = AtomicBoolean()

        override fun getOutputStream() = delegate.outputStream

        override fun getInputStream() = delegate.inputStream

        override fun getErrorStream() = delegate.errorStream

        override fun waitFor(): Int = delegate.waitFor()

        override fun exitValue(): Int = delegate.exitValue()

        @Synchronized
        override fun destroy() {
            if (destroyed.get()) return
            val terminated = terminateProcess(delegate, forceDestroyer)
            closeChildStreams(delegate)
            drains.cancel()
            if (terminated) destroyed.set(true)
        }
    }

    private class CaptureTimeoutSignal : Exception()

    private companion object {
        const val DIAGNOSTIC_TIMEOUT_MILLIS = 2000L
    }
}

private fun defaultSpawn(
    args: Array<String>,
    env: Array<String>,
): Process = Runtime.getRuntime().exec(args, env)

private fun terminateQuietly(process: Process) {
    terminateProcess(process, ::forceDestroyByDefault)
}

private fun terminateProcess(
    process: Process,
    forceDestroyer: (Process) -> Boolean,
): Boolean {
    runCatching { process.destroy() }
    if (!isProcessAlive(process)) return true
    runCatching { forceDestroyer(process) }
    return !isProcessAlive(process)
}

private fun forceDestroyByDefault(process: Process): Boolean = defaultProcessForceKiller.forceKill(process)

private fun isProcessAlive(process: Process): Boolean =
    try {
        process.exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    } catch (_: RuntimeException) {
        true
    }

private fun cleanupChild(child: Process) {
    terminateProcess(child, ::forceDestroyByDefault)
    closeChildStreams(child)
}

private fun closeChildStreams(child: Process) {
    closeQuietly(runCatching { child.outputStream }.getOrNull())
    closeQuietly(runCatching { child.inputStream }.getOrNull())
    closeQuietly(runCatching { child.errorStream }.getOrNull())
}

private fun closeQuietly(source: AutoCloseable?) {
    runCatching { source?.close() }
}
