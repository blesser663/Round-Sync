package ca.pkay.rcloneexplorer.process

import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Process with a live stderr view and a bounded diagnostic tail for its lifetime. */
interface DiagnosticProcess {
    /** Returns the retained tail of stderr captured so far, bounded in size. */
    fun diagnosticText(): String

    /** Waits for stderr to reach EOF and returns the retained bounded diagnostic tail. */
    fun awaitDiagnosticText(): String

    fun diagnosticReaderAlive(): Boolean

    fun awaitDiagnosticReader(timeoutMillis: Long): Boolean
}

/**
 * Wraps a streaming child process so stderr is drained concurrently from spawn.
 *
 * The drain never blocks on the caller and retains only a bounded tail for diagnostics.
 * Callers that need the raw stderr stream (JSON progress, interactive prompts) read it through
 * [getErrorStream], which stays live and bounded as well. When the child exits, is destroyed or
 * is cancelled, the reader thread and child streams are closed promptly.
 */
@Suppress("NewApi", "TooManyFunctions")
class StreamingProcess internal constructor(
    private val delegate: Process,
    private val forceDestroyer: (Process) -> Boolean,
    diagnosticLimitBytes: Int = MAX_DIAGNOSTIC_BYTES,
) : Process(),
    DiagnosticProcess {
    private val diagnostics = BoundedDiagnosticBuffer(diagnosticLimitBytes)
    private val errorBuffer = LiveErrorBuffer(LIVE_ERROR_BUFFER_BYTES)
    private val errorStream = LiveErrorInputStream(errorBuffer)
    private val readerDone = CountDownLatch(1)
    private val destroyed = AtomicBoolean(false)
    private val exitCleanupStarted = AtomicBoolean(false)
    private val cleanupLock = Any()

    // Exposed to ProcessWatcher's reflective PID extraction for force-kill escalation.
    @Suppress("unused")
    private val pid: Long = extractProcessId(delegate)

    private val readerThread =
        Thread({ drainErrors() }, "rclone-stderr-drain").apply {
            isDaemon = true
            start()
        }

    override fun getOutputStream(): OutputStream = delegate.outputStream

    override fun getInputStream(): InputStream = delegate.inputStream

    override fun getErrorStream(): InputStream = errorStream

    override fun waitFor(): Int {
        val code = delegate.waitFor()
        finishAfterExit()
        return code
    }

    override fun waitFor(
        timeout: Long,
        unit: TimeUnit,
    ): Boolean {
        val exited = delegate.waitFor(timeout, unit)
        if (exited) finishAfterExit()
        return exited
    }

    override fun exitValue(): Int = delegate.exitValue()

    override fun isAlive(): Boolean =
        try {
            delegate.exitValue()
            false
        } catch (_: IllegalThreadStateException) {
            true
        } catch (_: RuntimeException) {
            true
        }

    override fun destroy() {
        if (destroyed.compareAndSet(false, true)) {
            runCatching { delegate.destroy() }
        }
        stopReaderAndStreams()
    }

    override fun destroyForcibly(): Process {
        destroyed.set(true)
        val forced = runCatching { forceDestroyer(delegate) }.getOrDefault(false)
        if (!forced) {
            runCatching { delegate.destroy() }
        }
        stopReaderAndStreams()
        return this
    }

    override fun toString(): String = delegate.toString()

    override fun diagnosticText(): String = diagnostics.snapshot()

    override fun awaitDiagnosticText(): String {
        try {
            readerDone.await()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return diagnostics.snapshot()
    }

    override fun diagnosticReaderAlive(): Boolean = readerThread.isAlive

    override fun awaitDiagnosticReader(timeoutMillis: Long): Boolean =
        try {
            readerDone.await(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }

    private fun drainErrors() {
        try {
            delegate.errorStream.use { input ->
                drainErrorStream(input)
            }
        } catch (_: Exception) {
            // The child may be terminated or its streams closed during cleanup.
        } finally {
            errorBuffer.finishProducer()
            readerDone.countDown()
        }
    }

    private fun drainErrorStream(input: InputStream) {
        val buffer = ByteArray(DRAIN_BUFFER_BYTES)
        var count = input.read(buffer)
        while (count >= 0) {
            if (count > 0) {
                diagnostics.append(buffer, 0, count)
                errorBuffer.append(buffer, 0, count)
            }
            count = input.read(buffer)
        }
    }

    private fun finishAfterExit() {
        if (!exitCleanupStarted.compareAndSet(false, true)) return
        synchronized(cleanupLock) {
            val drained =
                try {
                    readerDone.await(EXIT_DRAIN_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    false
                }
            if (drained) {
                joinReader()
            } else {
                stopReader()
            }
            errorBuffer.finishProducer()
            closeDelegateStreams()
        }
    }

    private fun stopReaderAndStreams() {
        synchronized(cleanupLock) {
            stopReader()
            errorBuffer.finishProducer()
            closeDelegateStreams()
        }
    }

    private fun stopReader() {
        closeQuietly(runCatching { delegate.errorStream }.getOrNull())
        readerThread.interrupt()
        joinReader()
        // A stream that ignores close and interrupt must not keep diagnostic callers blocked.
        readerDone.countDown()
    }

    private fun joinReader() {
        try {
            readerThread.join(READER_JOIN_TIMEOUT_MILLIS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun closeDelegateStreams() {
        closeQuietly(runCatching { delegate.outputStream }.getOrNull())
        closeQuietly(runCatching { delegate.inputStream }.getOrNull())
        closeQuietly(runCatching { delegate.errorStream }.getOrNull())
    }

    companion object {
        /** Maximum number of trailing stderr bytes retained for diagnostics per process. */
        const val MAX_DIAGNOSTIC_BYTES = 16 * 1024

        private const val LIVE_ERROR_BUFFER_BYTES = 128 * 1024
        private const val DRAIN_BUFFER_BYTES = 8192
        private const val EXIT_DRAIN_TIMEOUT_MILLIS = 1000L
        private const val READER_JOIN_TIMEOUT_MILLIS = 250L
    }
}

private class BoundedDiagnosticBuffer(
    private val capacity: Int,
) {
    private val lock = Any()
    private val buffer = ByteArray(capacity.coerceAtLeast(1))
    private var head = 0
    private var size = 0

    fun append(
        source: ByteArray,
        offset: Int,
        length: Int,
    ) {
        if (length <= 0) return
        synchronized(lock) {
            val cap = buffer.size
            if (length >= cap) {
                val start = offset + length - cap
                System.arraycopy(source, start, buffer, 0, cap)
                head = 0
                size = cap
                return
            }
            if (size + length > cap) {
                val drop = size + length - cap
                head = (head + drop) % cap
                size -= drop
            }
            val tail = (head + size) % cap
            val first = minOf(length, cap - tail)
            System.arraycopy(source, offset, buffer, tail, first)
            if (first < length) {
                System.arraycopy(source, offset + first, buffer, 0, length - first)
            }
            size += length
        }
    }

    fun snapshot(): String =
        synchronized(lock) {
            if (size == 0) return ""
            val bytes = ByteArray(size)
            val first = minOf(size, buffer.size - head)
            System.arraycopy(buffer, head, bytes, 0, first)
            if (first < size) {
                System.arraycopy(buffer, 0, bytes, first, size - first)
            }
            String(bytes, Charsets.UTF_8)
        }
}

private class LiveErrorBuffer(
    private val capacity: Int,
) {
    private val lock = ReentrantLock()
    private val dataAvailable = lock.newCondition()
    private val buffer = ByteArray(capacity.coerceAtLeast(1))
    private var head = 0
    private var size = 0
    private var producerDone = false
    private var consumerClosed = false

    fun append(
        source: ByteArray,
        offset: Int,
        length: Int,
    ) {
        if (length <= 0) return
        lock.withLock {
            if (producerDone || consumerClosed) return
            val cap = buffer.size
            var sourceOffset = offset
            var remaining = length
            if (remaining >= cap) {
                sourceOffset += remaining - cap
                remaining = cap
                head = 0
                size = 0
            } else if (size + remaining > cap) {
                val drop = size + remaining - cap
                head = (head + drop) % cap
                size -= drop
            }
            val tail = (head + size) % cap
            val first = minOf(remaining, cap - tail)
            System.arraycopy(source, sourceOffset, buffer, tail, first)
            if (first < remaining) {
                System.arraycopy(source, sourceOffset + first, buffer, 0, remaining - first)
            }
            size += remaining
            dataAvailable.signalAll()
        }
    }

    fun finishProducer() {
        lock.withLock {
            if (producerDone) return
            producerDone = true
            dataAvailable.signalAll()
        }
    }

    fun read(
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (length == 0) return 0
        return lock.withLock {
            awaitData()
            when {
                consumerClosed -> {
                    throw IOException("Stream closed")
                }

                size == 0 -> {
                    -1
                }

                else -> {
                    val count = minOf(length, size)
                    val first = minOf(count, buffer.size - head)
                    System.arraycopy(buffer, head, destination, offset, first)
                    if (first < count) {
                        System.arraycopy(buffer, 0, destination, offset + first, count - first)
                    }
                    head = (head + count) % buffer.size
                    size -= count
                    count
                }
            }
        }
    }

    private fun awaitData() {
        while (size == 0 && !producerDone && !consumerClosed) {
            try {
                dataAvailable.await()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Interrupted while reading process stderr")
            }
        }
    }

    fun available(): Int =
        lock.withLock {
            if (consumerClosed) 0 else size
        }

    fun closeConsumer() {
        lock.withLock {
            if (consumerClosed) return
            consumerClosed = true
            dataAvailable.signalAll()
        }
    }
}

private class LiveErrorInputStream(
    private val buffer: LiveErrorBuffer,
) : InputStream() {
    private val single = ByteArray(1)

    override fun read(): Int {
        val count = buffer.read(single, 0, 1)
        return if (count < 0) -1 else single[0].toInt() and 0xFF
    }

    override fun read(destination: ByteArray): Int = buffer.read(destination, 0, destination.size)

    override fun read(
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (offset < 0 || length < 0 || offset > destination.size - length) {
            throw IndexOutOfBoundsException("Invalid offset or length")
        }
        return buffer.read(destination, offset, length)
    }

    override fun available(): Int = buffer.available()

    override fun close() {
        buffer.closeConsumer()
    }
}

private fun extractProcessId(process: Process): Long {
    val pidMethod =
        runCatching { Process::class.java.getMethod("pid") }.getOrNull()
            ?: runCatching {
                process.javaClass.getMethod("pid").also { it.isAccessible = true }
            }.getOrNull()
    val fromMethod =
        pidMethod?.let { method ->
            runCatching {
                (method.invoke(process) as? Number)?.toLong()?.takeIf { it > 0 }
            }.getOrNull()
        }
    return fromMethod ?: extractPidFromField(process) ?: extractPidFromToString(process)
}

private fun extractPidFromField(process: Process): Long? {
    var type: Class<*>? = process.javaClass
    while (type != null && type != Process::class.java) {
        val fromField =
            runCatching {
                val field = type.getDeclaredField("pid")
                field.isAccessible = true
                (field.get(process) as? Number)?.toLong()?.takeIf { it > 0 }
            }.getOrNull()
        if (fromField != null) return fromField
        type = type.superclass
    }
    return null
}

private fun extractPidFromToString(process: Process): Long {
    val rendered = runCatching { process.toString() }.getOrDefault("")
    return PROCESS_PID_PATTERN
        .find(rendered)
        ?.groupValues
        ?.getOrNull(1)
        ?.toLongOrNull() ?: 0L
}

private val PROCESS_PID_PATTERN = Regex("""\bpid=(\d+)""")

private fun closeQuietly(source: AutoCloseable?) {
    runCatching { source?.close() }
}
