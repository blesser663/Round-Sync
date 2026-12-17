package ca.pkay.rcloneexplorer.process

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.io.RandomAccessFile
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
 * The drain never blocks on the caller and retains a bounded diagnostic tail. Raw stderr
 * consumers read a lossless spooled view through [getErrorStream]; the spool is compacted as
 * bytes are consumed, bounded while unclaimed or while a consumer lags, and removed on exit,
 * close, destroy or cancellation. When the child exits, is destroyed or is cancelled, the
 * reader thread and spool are stopped promptly.
 */
@Suppress("TooManyFunctions")
class StreamingProcess internal constructor(
    private val delegate: Process,
    private val forceDestroyer: (Process) -> Boolean,
    diagnosticLimitBytes: Int = MAX_DIAGNOSTIC_BYTES,
    spoolDirectory: File? = null,
) : Process(),
    DiagnosticProcess {
    private val diagnostics = BoundedDiagnosticBuffer(diagnosticLimitBytes)
    private val spool = StderrSpool(spoolDirectory)
    private val readerDone = CountDownLatch(1)
    private val destroyed = AtomicBoolean(false)
    private val exitCleanupStarted = AtomicBoolean(false)
    private val cleanupCompleted = AtomicBoolean(false)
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

    override fun getErrorStream(): InputStream = spool.inputStream()

    override fun waitFor(): Int {
        val code = delegate.waitFor()
        finishAfterExit()
        return code
    }

    // Polls exitValue instead of calling the API 26 Process.waitFor(timeout, unit) implementation.
    @Suppress("NewApi")
    override fun waitFor(
        timeout: Long,
        unit: TimeUnit,
    ): Boolean {
        var exited = hasExited()
        if (!exited && timeout > 0L) {
            val deadline = System.nanoTime() + unit.toNanos(timeout)
            while (!exited) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0L) break
                val sleepMillis = minOf(TimeUnit.NANOSECONDS.toMillis(remaining), 10L)
                try {
                    Thread.sleep(maxOf(1L, sleepMillis))
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
                exited = hasExited()
            }
        }
        if (exited) finishAfterExit()
        return exited
    }

    override fun exitValue(): Int = delegate.exitValue()

    override fun destroy() {
        val firstDestroy = destroyed.compareAndSet(false, true)
        if (firstDestroy) {
            runCatching { delegate.destroy() }
        }
        cleanupAfterTermination(forceIfReaderStuck = true)
    }

    @Suppress("NewApi")
    override fun destroyForcibly(): Process {
        destroyed.set(true)
        val forced = runCatching { forceDestroyer(delegate) }.getOrDefault(false)
        if (!forced) {
            runCatching { delegate.destroy() }
        }
        cleanupAfterTermination(forceIfReaderStuck = false)
        return this
    }

    override fun toString(): String = delegate.toString()

    override fun diagnosticText(): String = diagnostics.snapshot()

    override fun awaitDiagnosticText(): String {
        var done = false
        while (!done) {
            done =
                try {
                    readerDone.await(READER_JOIN_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS) ||
                        cleanupCompleted.get()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    true
                }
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

    internal fun spoolFileForTest(): File? = spool.fileForTest()

    internal fun spoolBackingOpenForTest(): Boolean = spool.isBackingOpen()

    private fun hasExited(): Boolean =
        try {
            delegate.exitValue()
            true
        } catch (_: IllegalThreadStateException) {
            false
        } catch (_: RuntimeException) {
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
            spool.finishProducer()
            readerDone.countDown()
        }
    }

    private fun drainErrorStream(input: InputStream) {
        val buffer = ByteArray(DRAIN_BUFFER_BYTES)
        var count = input.read(buffer)
        while (count >= 0) {
            if (count > 0) {
                diagnostics.append(buffer, 0, count)
                spool.append(buffer, 0, count)
            }
            if (Thread.currentThread().isInterrupted) return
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
                spool.close()
                stopReader()
            }
            // Keep stdout open after waitFor so callers can read remaining output bytes.
            closeQuietly(runCatching { delegate.outputStream }.getOrNull())
            closeQuietly(runCatching { delegate.errorStream }.getOrNull())
            cleanupCompleted.set(true)
        }
    }

    private fun cleanupAfterTermination(forceIfReaderStuck: Boolean) {
        synchronized(cleanupLock) {
            spool.close()
            closeDelegateStreams()
            readerThread.interrupt()
            joinReader()
            if (forceIfReaderStuck && readerThread.isAlive) {
                runCatching { forceDestroyer(delegate) }
                closeDelegateStreams()
                readerThread.interrupt()
                joinReader(FORCE_JOIN_TIMEOUT_MILLIS)
            }
            cleanupCompleted.set(true)
        }
    }

    private fun stopReader() {
        closeQuietly(runCatching { delegate.errorStream }.getOrNull())
        readerThread.interrupt()
        joinReader()
    }

    private fun joinReader(timeoutMillis: Long = READER_JOIN_TIMEOUT_MILLIS) {
        try {
            readerThread.join(timeoutMillis)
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

        private const val DRAIN_BUFFER_BYTES = 8192
        private const val EXIT_DRAIN_TIMEOUT_MILLIS = 1000L
        private const val READER_JOIN_TIMEOUT_MILLIS = 250L
        private const val FORCE_JOIN_TIMEOUT_MILLIS = 1000L
    }
}

internal class BoundedDiagnosticBuffer(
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
            decodeUtf8Tail(bytes)
        }
}

private fun decodeUtf8Tail(bytes: ByteArray): String {
    var start = 0
    while (start < bytes.size && (bytes[start].toInt() and 0xC0) == 0x80) {
        start++
    }
    var end = bytes.size
    var leadIndex = end - 1
    while (leadIndex >= start && (bytes[leadIndex].toInt() and 0xC0) == 0x80) {
        leadIndex--
    }
    if (leadIndex >= start) {
        val lead = bytes[leadIndex].toInt() and 0xFF
        val expectedLength =
            when {
                lead < 0x80 -> 1
                lead in 0xC2..0xDF -> 2
                lead in 0xE0..0xEF -> 3
                lead in 0xF0..0xF4 -> 4
                else -> 1
            }
        if (expectedLength > 1 && end - leadIndex < expectedLength) {
            end = leadIndex
        }
    }
    return if (start >= end) "" else String(bytes, start, end - start, Charsets.UTF_8)
}

/**
 * Disk-backed raw stderr queue. Keeps bytes lossless for an attached consumer and bounded in
 * memory/disk while unclaimed or when the consumer lags. The producer blocks under backpressure
 * only after an explicit raw consumer attaches; with no raw consumer, bytes are discarded after
 * the unclaimed cap so the child can always be drained.
 */
@Suppress("TooManyFunctions")
private class StderrSpool(
    spoolDirectory: File? = null,
) {
    private val lock = ReentrantLock()
    private val dataAvailable = lock.newCondition()
    private val consumerProgress = lock.newCondition()
    private val file: File? = createSpoolFile(spoolDirectory)
    private var raf: RandomAccessFile? =
        file?.let { backing -> runCatching { RandomAccessFile(backing, "rw") }.getOrNull() }
    private var backingFailed = false
    private var fileBaseOffset = 0L
    private var writerPosition = 0L
    private var availableBytes = 0L
    private var consumerPosition = 0L
    private var producerDone = false
    private var closed = false
    private var rawRequested = false
    private var rawDiscarded = false
    private var consumerClosed = false
    private var eofReached = false
    private var inputStream: SpoolErrorInputStream? = null

    init {
        if (raf == null) {
            backingFailed = true
            runCatching { file?.delete() }
        }
    }

    fun fileForTest(): File? = file

    fun isBackingOpen(): Boolean = lock.withLock { raf != null }

    fun inputStream(): InputStream =
        lock.withLock {
            inputStream?.let { return it }
            val stream = SpoolErrorInputStream(this)
            inputStream = stream
            if (!closed) {
                if (rawDiscarded) {
                    resetAfterDiscardLocked()
                }
                rawRequested = true
            }
            stream
        }

    fun append(
        source: ByteArray,
        offset: Int,
        length: Int,
    ) {
        if (length > 0) {
            lock.withLock { appendLocked(source, offset, length) }
        }
    }

    private fun appendLocked(
        source: ByteArray,
        offset: Int,
        length: Int,
    ) {
        if (!canAcceptLocked()) return
        val writable =
            if (!rawRequested) {
                hasUnclaimedCapacityLocked(length)
            } else {
                awaitConsumerCapacityLocked(length)
            }
        val out = raf
        if (!writable || out == null) return
        try {
            out.seek(writerPosition)
            out.write(source, offset, length)
            writerPosition += length
            availableBytes += length
            dataAvailable.signalAll()
            maybeCompactLocked()
        } catch (_: IOException) {
            failBackingLocked()
        }
    }

    private fun canAcceptLocked(): Boolean =
        when {
            closed || producerDone -> false
            consumerClosed || rawDiscarded -> false
            else -> !backingFailed
        }

    private fun hasUnclaimedCapacityLocked(nextChunk: Int): Boolean {
        val retained = availableBytes - fileBaseOffset
        return if (retained + nextChunk > MAX_UNCLAIMED_SPOOL_BYTES) {
            discardUnclaimedLocked()
            false
        } else {
            true
        }
    }

    fun finishProducer() {
        lock.withLock {
            if (producerDone) return
            producerDone = true
            when {
                !rawRequested -> {
                    resetAfterDiscardLocked()
                    rawDiscarded = true
                    cleanupFileLocked()
                }

                rawDiscarded || consumerClosed -> {
                    cleanupFileLocked()
                }

                consumerPosition >= availableBytes -> {
                    eofReached = true
                    cleanupFileLocked()
                }
            }
            dataAvailable.signalAll()
            consumerProgress.signalAll()
        }
    }

    fun close() {
        lock.withLock {
            if (closed) return
            closed = true
            producerDone = true
            dataAvailable.signalAll()
            consumerProgress.signalAll()
            cleanupFileLocked()
        }
    }

    fun read(
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (length == 0) return 0
        return lock.withLock { readLocked(destination, offset, length) }
    }

    private fun readLocked(
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        while (true) {
            if (consumerClosed) throw IOException("Stream closed")
            val unread = availableBytes - consumerPosition
            val result =
                when {
                    closed || eofReached -> {
                        -1
                    }

                    unread > 0 -> {
                        readAvailableLocked(destination, offset, length, unread)
                    }

                    backingFailed -> {
                        throw IOException("Stderr spool unavailable")
                    }

                    producerDone -> {
                        eofReached = true
                        cleanupFileLocked()
                        -1
                    }

                    else -> {
                        awaitReadableLocked()
                        null
                    }
                }
            if (result != null) return result
        }
    }

    private fun readAvailableLocked(
        destination: ByteArray,
        offset: Int,
        length: Int,
        unread: Long,
    ): Int {
        val out = requireBackingLocked()
        val count = minOf(length.toLong(), unread).toInt()
        out.seek(consumerPosition - fileBaseOffset)
        val read = out.read(destination, offset, count)
        if (read < 0) throw IOException("Unexpected end of stderr spool")
        consumerPosition += read
        consumerProgress.signalAll()
        if (producerDone && consumerPosition >= availableBytes) {
            eofReached = true
            cleanupFileLocked()
        } else {
            maybeCompactLocked()
        }
        return read
    }

    private fun requireBackingLocked(): RandomAccessFile = raf ?: throw IOException("Stderr spool unavailable")

    private fun awaitReadableLocked() {
        try {
            dataAvailable.await()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Interrupted while reading process stderr")
        }
    }

    fun available(): Int =
        lock.withLock {
            if (isUnavailableForReadLocked()) {
                0
            } else {
                (availableBytes - consumerPosition).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            }
        }

    private fun isUnavailableForReadLocked(): Boolean {
        if (closed || consumerClosed || eofReached) return true
        return backingFailed || raf == null
    }

    fun closeConsumer() {
        lock.withLock {
            if (consumerClosed) return
            consumerClosed = true
            dataAvailable.signalAll()
            consumerProgress.signalAll()
            cleanupFileLocked()
        }
    }

    private fun awaitConsumerCapacityLocked(nextChunk: Int): Boolean {
        var interrupted = false
        try {
            while (!closed &&
                !consumerClosed &&
                availableBytes - consumerPosition + nextChunk > MAX_CONSUMER_LAG_BYTES
            ) {
                consumerProgress.await()
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            interrupted = true
        }
        return !interrupted && !closed && !consumerClosed
    }

    private fun resetAfterDiscardLocked() {
        rawDiscarded = false
        fileBaseOffset = 0L
        writerPosition = 0L
        availableBytes = 0L
        consumerPosition = 0L
        eofReached = false
        runCatching { raf?.setLength(0) }
    }

    private fun maybeCompactLocked() {
        val consumedPrefix = consumerPosition - fileBaseOffset
        val out = raf
        if (!shouldCompactLocked(consumedPrefix) || out == null) return
        val unread = availableBytes - consumerPosition
        try {
            val moved = unread <= 0 || moveUnreadLocked(out, consumedPrefix, unread)
            if (moved) {
                out.setLength(unread)
                fileBaseOffset = consumerPosition
                writerPosition = unread
            } else {
                failBackingLocked()
            }
        } catch (_: IOException) {
            failBackingLocked()
        }
    }

    private fun shouldCompactLocked(consumedPrefix: Long): Boolean =
        when {
            consumedPrefix < COMPACT_THRESHOLD_BYTES -> false
            !rawRequested || rawDiscarded -> false
            else -> !consumerClosed && !backingFailed
        }

    private fun moveUnreadLocked(
        out: RandomAccessFile,
        consumedPrefix: Long,
        unread: Long,
    ): Boolean {
        var moved = 0L
        val chunk = ByteArray(COMPACT_BUFFER_BYTES)
        while (moved < unread) {
            val toRead = minOf(unread - moved, chunk.size.toLong()).toInt()
            out.seek(consumedPrefix + moved)
            val read = out.read(chunk, 0, toRead)
            if (read <= 0) return false
            out.seek(moved)
            out.write(chunk, 0, read)
            moved += read
        }
        return true
    }

    private fun discardUnclaimedLocked() {
        rawDiscarded = true
        fileBaseOffset = 0L
        writerPosition = 0L
        availableBytes = 0L
        consumerPosition = 0L
        eofReached = false
        runCatching { raf?.setLength(0) }
            .onFailure { failBackingLocked() }
    }

    private fun failBackingLocked() {
        backingFailed = true
        rawDiscarded = true
        runCatching { raf?.close() }
        raf = null
        cleanupFileLocked()
        dataAvailable.signalAll()
        consumerProgress.signalAll()
    }

    private fun cleanupFileLocked() {
        val out = raf
        raf = null
        runCatching { out?.close() }
        runCatching { file?.delete() }
    }

    companion object {
        private const val MAX_UNCLAIMED_SPOOL_BYTES = 16L * 1024 * 1024
        private const val MAX_CONSUMER_LAG_BYTES = 16L * 1024 * 1024
        private const val COMPACT_THRESHOLD_BYTES = 64L * 1024
        private const val COMPACT_BUFFER_BYTES = 8192
    }
}

private fun createSpoolFile(directory: File?): File? {
    if (directory != null) {
        val inDirectory =
            runCatching {
                File.createTempFile(SPOOL_FILE_PREFIX, SPOOL_FILE_SUFFIX, directory)
            }.getOrNull()
        if (inDirectory != null) return inDirectory
    }
    return runCatching {
        File.createTempFile(SPOOL_FILE_PREFIX, SPOOL_FILE_SUFFIX)
    }.getOrNull()
}

private const val SPOOL_FILE_PREFIX = "rclone-stderr-"
private const val SPOOL_FILE_SUFFIX = ".log"

private class SpoolErrorInputStream(
    private val spool: StderrSpool,
) : InputStream() {
    private val single = ByteArray(1)

    override fun read(): Int {
        val count = spool.read(single, 0, 1)
        return if (count < 0) -1 else single[0].toInt() and 0xFF
    }

    override fun read(destination: ByteArray): Int = spool.read(destination, 0, destination.size)

    override fun read(
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (offset < 0 || length < 0 || offset > destination.size - length) {
            throw IndexOutOfBoundsException("Invalid offset or length")
        }
        return spool.read(destination, offset, length)
    }

    override fun available(): Int = spool.available()

    override fun close() {
        spool.closeConsumer()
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
