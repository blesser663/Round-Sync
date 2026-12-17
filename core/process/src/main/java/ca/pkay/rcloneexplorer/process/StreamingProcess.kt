package ca.pkay.rcloneexplorer.process

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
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
 * Process wrapper that supports graceful-only termination.
 *
 * [StreamingProcess.destroy] keeps a bounded self-escalation path for direct cancellation callers,
 * but process watchers with a configured grace period and injected force killer should call
 * [destroyGracefully] so escalation remains driven by the watcher instead of hidden inside the
 * wrapper.
 */
interface GracefullyDestroyableProcess {
    fun destroyGracefully()
}

/**
 * Wraps a streaming child process so stderr is drained concurrently from spawn.
 *
 * The drain never blocks on the caller and retains a bounded 16 KiB diagnostic tail. Raw stderr
 * consumers read a lossless spooled view through [getErrorStream]. The normal disk spool is
 * bounded to 16 MiB while unclaimed or while a consumer lags, compacts consumed prefixes, lives
 * under the configured cache directory, and is removed when consumed to EOF, closed, expired if
 * abandoned (unclaimed output is retained for 5 minutes after process exit), destroyed or
 * cancelled. The 16 MiB disk cap bounds cache usage for processes whose raw stderr is never
 * consumed; if unclaimed output exceeds the cap, the spool is discarded and the drain continues
 * without blocking so the child can never deadlock on a full stderr pipe, at the cost of late raw
 * losslessness beyond 16 MiB. If temp-file creation/open/write/read fails, the spool degrades to a
 * bounded 1 MiB in-memory fallback and eventually drains without blocking; raw consumers receive
 * any retained bytes followed by EOF instead of spool IOExceptions.
 *
 * [getErrorStream] returns one shared lossless raw stream with a single cursor; repeated calls
 * return the same instance and multiple concurrent readers share (interleave) that cursor, so
 * callers should use one consumer. After the child exits, unclaimed output up to 16 MiB is
 * retained so a consumer attaching after [waitFor] still receives the exact bytes; an attached
 * unread stream is kept until it reaches EOF/close or the wrapper is destroyed (callers should
 * close it or destroy the wrapper so disk backing is reclaimed promptly). Callers that have no
 * late-raw contract, such as pipe transfers that only read bounded diagnostics, should call
 * [releaseUnclaimedStderr] when finished or cancelled so the retained cache file is removed
 * immediately instead of waiting for the abandoned-output retention window.
 */
@Suppress("TooManyFunctions")
class StreamingProcess internal constructor(
    private val delegate: Process,
    private val forceDestroyer: (Process) -> Boolean,
    diagnosticLimitBytes: Int = MAX_DIAGNOSTIC_BYTES,
    spoolDirectory: File? = null,
    spoolFileFactory: ((File?) -> File?)? = null,
) : Process(),
    DiagnosticProcess,
    GracefullyDestroyableProcess {
    private val diagnostics = BoundedDiagnosticBuffer(diagnosticLimitBytes)
    private val spool = StderrSpool(spoolDirectory, spoolFileFactory ?: ::createSpoolFile)
    private val readerDone = CountDownLatch(1)
    private val destroyed = AtomicBoolean(false)
    private val forcedDestroyAttempted = AtomicBoolean(false)
    private val exitCleanupStarted = AtomicBoolean(false)
    private val gracefulCleanupCompleted = AtomicBoolean(false)
    private val terminationCleanupCompleted = AtomicBoolean(false)
    private val cleanupCompleted = AtomicBoolean(false)
    private val cleanupLock = Any()

    // Exposed to ProcessWatcher's reflective PID extraction for force-kill escalation.
    @Suppress("unused")
    private val pid: Long = extractProcessId(delegate) ?: 0L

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

    override fun destroyGracefully() {
        val firstDestroy = destroyed.compareAndSet(false, true)
        if (firstDestroy) {
            runCatching { delegate.destroy() }
        }
        cleanupGracefully()
    }

    @Suppress("NewApi")
    override fun destroyForcibly(): Process {
        destroyed.set(true)
        if (forcedDestroyAttempted.compareAndSet(false, true)) {
            val forced = forceDelegateIfAlive()
            if (!forced) {
                runCatching { delegate.destroy() }
            }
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

    override fun awaitDiagnosticReader(timeoutMillis: Long): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        return try {
            if (!readerDone.await(timeoutMillis, TimeUnit.MILLISECONDS)) {
                false
            } else {
                joinReaderUntil(deadline)
                !readerThread.isAlive
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    /**
     * Immediately discards any unclaimed retained stderr spool.
     *
     * Intended for callers that never consume the raw error stream, such as pipe transfers that
     * only rely on bounded diagnostics. An already attached unread raw consumer is left intact
     * until it closes or reads to EOF.
     */
    fun releaseUnclaimedStderr() {
        spool.releaseUnclaimed()
    }

    internal fun spoolFileForTest(): File? = spool.fileForTest()

    internal fun spoolBackingOpenForTest(): Boolean = spool.isBackingOpen()

    internal fun spoolBufferedBytesForTest(): Int = spool.available()

    internal fun failSpoolBackingForTest() {
        spool.failBackingForTest()
    }

    internal fun expireUnclaimedRetentionForTest() {
        spool.expireUnclaimedRetentionForTest()
    }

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

    private fun forceDelegateIfAlive(): Boolean {
        if (hasExited()) return true
        return runCatching { forceDestroyer(delegate) }.getOrDefault(false)
    }

    private fun cleanupGracefully() {
        synchronized(cleanupLock) {
            if (gracefulCleanupCompleted.get()) return
            gracefulCleanupCompleted.set(true)
            if (terminationCleanupCompleted.get()) return
            spool.close()
            closeDelegateStreams()
            readerThread.interrupt()
            joinReaderUntil(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(GRACEFUL_READER_JOIN_TIMEOUT_MILLIS))
            cleanupCompleted.set(true)
        }
    }

    private fun cleanupAfterTermination(forceIfReaderStuck: Boolean) {
        synchronized(cleanupLock) {
            if (terminationCleanupCompleted.get()) return
            spool.close()
            closeDelegateStreams()
            readerThread.interrupt()
            if (forceIfReaderStuck) {
                val graceDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(DESTROY_GRACE_MILLIS)
                joinReaderUntil(graceDeadline)
                awaitExitUntil(graceDeadline)
                if (readerThread.isAlive || !hasExited()) {
                    if (!hasExited() && forcedDestroyAttempted.compareAndSet(false, true)) {
                        forceDelegateIfAlive()
                    }
                    closeDelegateStreams()
                    readerThread.interrupt()
                    joinReaderUntil(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(FORCE_JOIN_TIMEOUT_MILLIS))
                }
            } else {
                joinReaderUntil(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(READER_JOIN_TIMEOUT_MILLIS))
            }
            terminationCleanupCompleted.set(true)
            cleanupCompleted.set(true)
        }
    }

    private fun stopReader() {
        closeQuietly(runCatching { delegate.errorStream }.getOrNull())
        readerThread.interrupt()
        joinReader()
    }

    private fun joinReader(timeoutMillis: Long = READER_JOIN_TIMEOUT_MILLIS) {
        joinReaderUntil(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis))
    }

    private fun joinReaderUntil(deadlineNanos: Long) {
        while (readerThread.isAlive) {
            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0L) return
            val millis = TimeUnit.NANOSECONDS.toMillis(remainingNanos)
            val nanos = (remainingNanos - TimeUnit.MILLISECONDS.toNanos(millis)).toInt()
            try {
                readerThread.join(millis, nanos)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    private fun awaitExitUntil(deadlineNanos: Long) {
        while (!hasExited()) {
            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0L) return
            val sleepMillis = minOf(TimeUnit.NANOSECONDS.toMillis(remainingNanos), 10L)
            try {
                Thread.sleep(maxOf(1L, sleepMillis))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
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
        private const val DESTROY_GRACE_MILLIS = 250L
        private const val GRACEFUL_READER_JOIN_TIMEOUT_MILLIS = 50L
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
 * Bounded stderr queue. The normal backing is a temp file (16 MiB unclaimed/lag cap, compacted as
 * bytes are consumed). The cap bounds cache-directory usage and backpressure; unclaimed output
 * beyond the cap is discarded while the producer keeps draining. Temp-file
 * creation/open/write/read failures degrade to a 1 MiB in-memory fallback and ultimately to
 * drain-without-blocking/discard so raw consumers see available bytes then EOF instead of spool
 * IOExceptions. Unclaimed output is retained after producer exit until consumed/closed, destroyed,
 * explicitly released by callers without a late-raw contract, or the unclaimed retention deadline
 * expires; an attached unread raw stream is kept until EOF, close, or explicit wrapper destroy.
 * Compaction copies unread bytes to a replacement temp file before swapping, so a mid-write I/O
 * failure cannot corrupt unread source bytes.
 */
@Suppress(
    "ComplexCondition",
    "CyclomaticComplexMethod",
    "LoopWithTooManyJumpStatements",
    "NestedBlockDepth",
    "ReturnCount",
    "TooManyFunctions",
)
private class StderrSpool(
    spoolDirectory: File? = null,
    private val spoolFileFactory: (File?) -> File? = ::createSpoolFile,
) {
    private val lock = ReentrantLock()
    private val dataAvailable = lock.newCondition()
    private val consumerProgress = lock.newCondition()
    private var file: File? = runCatching { spoolFileFactory(spoolDirectory) }.getOrNull()
    private var storage: SpoolStorage? = openFileStorage(file)
    private var backingActive = storage != null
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
    private var retentionFuture: ScheduledFuture<*>? = null

    init {
        cleanupStaleSpoolFiles(spoolDirectory ?: defaultSpoolDirectory())
        if (spoolDirectory != null) {
            cleanupStaleSpoolFiles(defaultSpoolDirectory())
        }
        if (storage == null) {
            deleteSpoolFile()
            storage = MemorySpoolStorage(MAX_MEMORY_SPOOL_BYTES)
            backingActive = true
        }
    }

    fun fileForTest(): File? = file

    fun isBackingOpen(): Boolean = lock.withLock { backingActive && storage != null }

    fun inputStream(): InputStream =
        lock.withLock {
            inputStream?.let { return it }
            val stream = SpoolErrorInputStream(this)
            inputStream = stream
            if (!closed) {
                cancelRetentionLocked()
                if (rawDiscarded && backingActive) {
                    resetAfterDiscardLocked()
                }
                rawRequested = true
                if (producerDone && availableBytes - consumerPosition <= 0L) {
                    eofReached = true
                    cleanupBackingLocked()
                }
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
        var fallbackAttempted = false
        while (true) {
            if (!canAcceptLocked()) return
            val writable =
                if (!rawRequested) {
                    hasUnclaimedCapacityLocked(length)
                } else {
                    awaitConsumerCapacityLocked(length)
                }
            if (!writable) return
            val current = storage ?: return
            if (current is MemorySpoolStorage && writerPosition + length > current.capacity) {
                maybeCompactLocked(force = true)
            }
            if (!canAcceptLocked()) return
            val out = storage ?: return
            if (out is MemorySpoolStorage && writerPosition + length > out.capacity) {
                if (!rawRequested) discardUnclaimedLocked()
                return
            }
            try {
                out.writeAt(writerPosition, source, offset, length)
                writerPosition += length
                availableBytes += length
                dataAvailable.signalAll()
                maybeCompactLocked()
                return
            } catch (_: IOException) {
                if (!fallbackAttempted && recoverFromBackingFailureLocked()) {
                    fallbackAttempted = true
                    continue
                }
                degradeAfterFailureLocked()
                return
            }
        }
    }

    private fun canAcceptLocked(): Boolean {
        if (closed || producerDone || consumerClosed || rawDiscarded) return false
        if (!backingActive) return false
        return storage != null
    }

    private fun hasUnclaimedCapacityLocked(nextChunk: Int): Boolean {
        val retained = availableBytes - fileBaseOffset
        if (retained + nextChunk > maxUnclaimedBytesLocked()) {
            discardUnclaimedLocked()
            return false
        }
        return true
    }

    private fun maxUnclaimedBytesLocked(): Long =
        if (storage is MemorySpoolStorage) {
            MAX_MEMORY_SPOOL_BYTES.toLong()
        } else {
            MAX_UNCLAIMED_SPOOL_BYTES
        }

    private fun maxLagBytesLocked(): Long =
        if (storage is MemorySpoolStorage) {
            MAX_MEMORY_SPOOL_BYTES.toLong()
        } else {
            MAX_CONSUMER_LAG_BYTES
        }

    fun finishProducer() {
        lock.withLock {
            if (producerDone) return
            producerDone = true
            when {
                rawDiscarded || consumerClosed -> {
                    cleanupBackingLocked()
                }

                availableBytes - consumerPosition <= 0L -> {
                    eofReached = true
                    cleanupBackingLocked()
                }

                !rawRequested -> {
                    scheduleUnclaimedCleanupLocked()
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
            cleanupBackingLocked()
            dataAvailable.signalAll()
            consumerProgress.signalAll()
        }
    }

    fun failBackingForTest() {
        lock.withLock {
            recoverFromBackingFailureLocked()
        }
    }

    fun expireUnclaimedRetentionForTest() {
        expireUnclaimedRetention()
    }

    fun releaseUnclaimed() {
        lock.withLock {
            if (rawRequested || rawDiscarded) return
            rawDiscarded = true
            fileBaseOffset = 0L
            writerPosition = 0L
            availableBytes = 0L
            consumerPosition = 0L
            eofReached = true
            cleanupBackingLocked()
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
            if (closed || eofReached || rawDiscarded) return -1
            val unread = availableBytes - consumerPosition
            if (unread > 0L) {
                return readAvailableLocked(destination, offset, length)
            }
            if (producerDone) {
                eofReached = true
                cleanupBackingLocked()
                return -1
            }
            awaitReadableLocked()
        }
    }

    private fun readAvailableLocked(
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        var fallbackAttempted = false
        while (true) {
            if (rawDiscarded) return -1
            val unread = availableBytes - consumerPosition
            if (unread <= 0L) return -1
            val out = storage ?: return -1
            val count = minOf(length.toLong(), unread).toInt()
            val read =
                try {
                    out.readAt(consumerPosition - fileBaseOffset, destination, offset, count)
                } catch (_: IOException) {
                    if (!fallbackAttempted && recoverFromBackingFailureLocked()) {
                        fallbackAttempted = true
                        continue
                    }
                    degradeAfterFailureLocked()
                    return -1
                }
            if (read <= 0) {
                if (!fallbackAttempted && recoverFromBackingFailureLocked()) {
                    fallbackAttempted = true
                    continue
                }
                degradeAfterFailureLocked()
                return -1
            }
            consumerPosition += read
            consumerProgress.signalAll()
            if (producerDone && consumerPosition >= availableBytes) {
                eofReached = true
                cleanupBackingLocked()
            } else {
                maybeCompactLocked()
            }
            return read
        }
    }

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
        if (closed || consumerClosed || eofReached || rawDiscarded) return true
        if (!backingActive) return true
        return storage == null
    }

    fun closeConsumer() {
        lock.withLock {
            if (consumerClosed) return
            consumerClosed = true
            dataAvailable.signalAll()
            consumerProgress.signalAll()
            cleanupBackingLocked()
        }
    }

    private fun awaitConsumerCapacityLocked(nextChunk: Int): Boolean {
        var interrupted = false
        try {
            while (!closed &&
                !consumerClosed &&
                !rawDiscarded &&
                availableBytes - consumerPosition + nextChunk > maxLagBytesLocked()
            ) {
                consumerProgress.await()
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            interrupted = true
        }
        return !interrupted && !closed && !consumerClosed && !rawDiscarded
    }

    private fun resetAfterDiscardLocked() {
        rawDiscarded = false
        fileBaseOffset = 0L
        writerPosition = 0L
        availableBytes = 0L
        consumerPosition = 0L
        eofReached = false
        runCatching { storage?.truncate(0) }
        dataAvailable.signalAll()
        consumerProgress.signalAll()
    }

    private fun maybeCompactLocked(force: Boolean = false) {
        val consumedPrefix = consumerPosition - fileBaseOffset
        val out = storage
        if (out == null || !shouldCompactLocked(consumedPrefix, force)) return
        val unread = availableBytes - consumerPosition
        if (out is FileSpoolStorage) {
            compactFileStorageLocked(out, consumedPrefix, unread)
            return
        }
        try {
            val moved = unread <= 0L || moveUnreadLocked(out, consumedPrefix, unread)
            if (moved) {
                out.truncate(unread)
                fileBaseOffset = consumerPosition
                writerPosition = unread
            } else {
                recoverFromBackingFailureLocked()
            }
        } catch (_: IOException) {
            recoverFromBackingFailureLocked()
        }
    }

    // Copy unread bytes into a fresh sibling temp file before replacing the active spool so a
    // mid-write I/O failure never overwrites unread source bytes in place.
    private fun compactFileStorageLocked(
        out: FileSpoolStorage,
        consumedPrefix: Long,
        unread: Long,
    ) {
        val replacementFile =
            runCatching {
                val parent = out.backingFile.parentFile
                if (parent != null) {
                    File.createTempFile(SPOOL_FILE_PREFIX, SPOOL_FILE_SUFFIX, parent)
                } else {
                    File.createTempFile(SPOOL_FILE_PREFIX, SPOOL_FILE_SUFFIX)
                }
            }.getOrNull() ?: return
        val replacementRaf =
            runCatching { RandomAccessFile(replacementFile, "rw") }.getOrNull()
        if (replacementRaf == null) {
            deleteSpoolFileIfRegular(replacementFile)
            return
        }
        val replacement = FileSpoolStorage(replacementRaf, replacementFile)
        val chunk = ByteArray(COMPACT_BUFFER_BYTES)
        var moved = 0L
        try {
            while (moved < unread) {
                val toRead = minOf(unread - moved, chunk.size.toLong()).toInt()
                val read =
                    try {
                        out.readAt(consumedPrefix + moved, chunk, 0, toRead)
                    } catch (_: IOException) {
                        discardReplacement(replacement)
                        if (storage === out) recoverFromBackingFailureLocked()
                        return
                    }
                if (read <= 0) {
                    discardReplacement(replacement)
                    if (storage === out) recoverFromBackingFailureLocked()
                    return
                }
                try {
                    replacement.writeAt(moved, chunk, 0, read)
                } catch (_: IOException) {
                    // The original spool is untouched; skip this compaction attempt.
                    discardReplacement(replacement)
                    return
                }
                moved += read
            }
            closeAndDeleteStorageLocked(out)
            file = replacementFile
            storage = replacement
            backingActive = true
            fileBaseOffset = consumerPosition
            writerPosition = unread
        } catch (_: IOException) {
            discardReplacement(replacement)
            if (storage === out) recoverFromBackingFailureLocked()
        }
    }

    private fun discardReplacement(replacement: FileSpoolStorage) {
        runCatching { replacement.close() }
        deleteSpoolFileIfRegular(replacement.backingFile)
    }

    private fun shouldCompactLocked(
        consumedPrefix: Long,
        force: Boolean,
    ): Boolean {
        if (consumedPrefix <= 0L) return false
        if (!force && consumedPrefix < COMPACT_THRESHOLD_BYTES) return false
        if (!rawRequested || rawDiscarded || consumerClosed) return false
        return backingActive && storage != null
    }

    private fun moveUnreadLocked(
        out: SpoolStorage,
        consumedPrefix: Long,
        unread: Long,
    ): Boolean {
        var moved = 0L
        val chunk = ByteArray(COMPACT_BUFFER_BYTES)
        while (moved < unread) {
            val toRead = minOf(unread - moved, chunk.size.toLong()).toInt()
            val read = out.readAt(consumedPrefix + moved, chunk, 0, toRead)
            if (read <= 0) return false
            out.writeAt(moved, chunk, 0, read)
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
        runCatching { storage?.truncate(0) }.onFailure { degradeAfterFailureLocked() }
        dataAvailable.signalAll()
        consumerProgress.signalAll()
    }

    private fun recoverFromBackingFailureLocked(): Boolean {
        if (!backingActive) return false
        val old = storage ?: return false
        val unread = availableBytes - consumerPosition
        val preserved = readUnreadForFallbackLocked(old, unread)
        closeAndDeleteStorageLocked(old)
        val memory = MemorySpoolStorage(MAX_MEMORY_SPOOL_BYTES)
        storage = memory
        backingActive = true
        if (preserved != null) {
            val restored =
                runCatching {
                    if (preserved.isNotEmpty()) {
                        memory.writeAt(0L, preserved, 0, preserved.size)
                    }
                    true
                }.getOrDefault(false)
            if (restored) {
                fileBaseOffset = 0L
                writerPosition = preserved.size.toLong()
                availableBytes = preserved.size.toLong()
                consumerPosition = 0L
                eofReached = false
                rawDiscarded = false
            } else {
                clearForDegradedFallbackLocked(unread = unread)
            }
        } else {
            clearForDegradedFallbackLocked(unread = unread)
        }
        dataAvailable.signalAll()
        consumerProgress.signalAll()
        return true
    }

    private fun readUnreadForFallbackLocked(
        old: SpoolStorage,
        unread: Long,
    ): ByteArray? {
        if (unread < 0L || unread > MAX_MEMORY_SPOOL_BYTES) return null
        if (unread == 0L) return ByteArray(0)
        val bytes = ByteArray(unread.toInt())
        return try {
            var copied = 0
            while (copied < bytes.size) {
                val read =
                    old.readAt(
                        consumerPosition - fileBaseOffset + copied,
                        bytes,
                        copied,
                        bytes.size - copied,
                    )
                if (read <= 0) return null
                copied += read
            }
            bytes
        } catch (_: IOException) {
            null
        }
    }

    private fun clearForDegradedFallbackLocked(unread: Long) {
        fileBaseOffset = 0L
        writerPosition = 0L
        availableBytes = 0L
        consumerPosition = 0L
        if (rawRequested && unread > 0L) {
            rawDiscarded = true
            eofReached = true
        }
    }

    private fun closeAndDeleteStorageLocked(old: SpoolStorage) {
        runCatching { old.close() }
        runCatching { old.delete() }
        deleteSpoolFile()
    }

    private fun degradeAfterFailureLocked() {
        cancelRetentionLocked()
        val old = storage
        storage = null
        if (old != null) {
            closeAndDeleteStorageLocked(old)
        } else {
            deleteSpoolFile()
        }
        backingActive = false
        rawDiscarded = true
        fileBaseOffset = 0L
        writerPosition = 0L
        availableBytes = 0L
        consumerPosition = 0L
        eofReached = true
        dataAvailable.signalAll()
        consumerProgress.signalAll()
    }

    private fun cleanupBackingLocked() {
        cancelRetentionLocked()
        val old = storage
        storage = null
        if (old != null) {
            closeAndDeleteStorageLocked(old)
        } else {
            deleteSpoolFile()
        }
        backingActive = false
        dataAvailable.signalAll()
        consumerProgress.signalAll()
    }

    private fun deleteSpoolFile() {
        file?.let(::deleteSpoolFileIfRegular)
    }

    private fun scheduleUnclaimedCleanupLocked() {
        if (retentionFuture != null) return
        retentionFuture =
            runCatching {
                spoolRetentionExecutor.schedule(
                    { expireUnclaimedRetention() },
                    UNCLAIMED_RETENTION_MILLIS,
                    TimeUnit.MILLISECONDS,
                )
            }.getOrNull()
    }

    private fun cancelRetentionLocked() {
        retentionFuture?.cancel(false)
        retentionFuture = null
    }

    private fun expireUnclaimedRetention() {
        lock.withLock {
            retentionFuture = null
            if (closed || rawRequested || consumerClosed || !producerDone || rawDiscarded) return
            fileBaseOffset = 0L
            writerPosition = 0L
            availableBytes = 0L
            consumerPosition = 0L
            eofReached = true
            cleanupBackingLocked()
        }
    }

    companion object {
        private const val MAX_UNCLAIMED_SPOOL_BYTES = 16L * 1024 * 1024
        private const val MAX_CONSUMER_LAG_BYTES = 16L * 1024 * 1024
        private const val MAX_MEMORY_SPOOL_BYTES = 1024 * 1024
        private const val COMPACT_THRESHOLD_BYTES = 64L * 1024
        private const val COMPACT_BUFFER_BYTES = 8192
        private const val UNCLAIMED_RETENTION_MILLIS = 5L * 60 * 1000
    }
}

private interface SpoolStorage : AutoCloseable {
    fun writeAt(
        position: Long,
        source: ByteArray,
        offset: Int,
        length: Int,
    )

    fun readAt(
        position: Long,
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int

    fun truncate(length: Long)

    fun delete()

    override fun close()
}

private class FileSpoolStorage(
    private val raf: RandomAccessFile,
    private val file: File,
) : SpoolStorage {
    val backingFile: File get() = file

    override fun writeAt(
        position: Long,
        source: ByteArray,
        offset: Int,
        length: Int,
    ) {
        raf.seek(position)
        raf.write(source, offset, length)
    }

    override fun readAt(
        position: Long,
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        raf.seek(position)
        return raf.read(destination, offset, length)
    }

    override fun truncate(length: Long) {
        raf.setLength(length)
    }

    override fun delete() {
        runCatching { raf.close() }
        deleteSpoolFileIfRegular(file)
    }

    override fun close() {
        raf.close()
    }
}

private class MemorySpoolStorage(
    val capacity: Int,
) : SpoolStorage {
    private var data = ByteArray(minOf(capacity, 8192))
    private var dataLength = 0

    override fun writeAt(
        position: Long,
        source: ByteArray,
        offset: Int,
        length: Int,
    ) {
        if (position < 0L || position > Int.MAX_VALUE.toLong()) {
            throw IOException("Invalid spool position")
        }
        val start = position.toInt()
        val end = start + length
        if (end < start || end > capacity) {
            throw IOException("Spool memory capacity exceeded")
        }
        ensureCapacity(end)
        System.arraycopy(source, offset, data, start, length)
        if (end > dataLength) {
            dataLength = end
        }
    }

    override fun readAt(
        position: Long,
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (position < 0L || position >= dataLength.toLong()) return -1
        val start = position.toInt()
        val count = minOf(length, dataLength - start)
        System.arraycopy(data, start, destination, offset, count)
        return count
    }

    override fun truncate(length: Long) {
        if (length < 0L || length > capacity.toLong()) {
            throw IOException("Invalid spool length")
        }
        val newLength = length.toInt()
        if (newLength > dataLength) {
            ensureCapacity(newLength)
            data.fill(0, dataLength, newLength)
        }
        dataLength = newLength
    }

    override fun delete() {
        data = ByteArray(0)
        dataLength = 0
    }

    override fun close() = Unit

    private fun ensureCapacity(required: Int) {
        if (required <= data.size) return
        val next = minOf(capacity, maxOf(required, data.size * 2))
        data = data.copyOf(next)
    }
}

private fun deleteSpoolFileIfRegular(file: File) {
    runCatching {
        if (file.isFile) {
            file.delete()
        }
    }
}

private fun openFileStorage(file: File?): SpoolStorage? {
    if (file == null) return null
    return runCatching {
        FileSpoolStorage(RandomAccessFile(file, "rw"), file)
    }.getOrNull()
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

private fun defaultSpoolDirectory(): File = File(System.getProperty("java.io.tmpdir") ?: "/tmp")

private val cleanedSpoolDirectories = ConcurrentHashMap.newKeySet<String>()

private fun cleanupStaleSpoolFiles(directory: File) {
    val key = runCatching { directory.absolutePath }.getOrNull() ?: return
    if (!cleanedSpoolDirectories.add(key)) return
    runCatching {
        val cutoff = System.currentTimeMillis() - STALE_SPOOL_AGE_MILLIS
        directory.listFiles()?.forEach { candidate ->
            if (isStaleSpoolFile(candidate, cutoff)) {
                runCatching { candidate.delete() }
            }
        }
    }
}

private fun isStaleSpoolFile(
    candidate: File,
    cutoff: Long,
): Boolean =
    candidate.isFile &&
        candidate.lastModified() < cutoff &&
        candidate.name.startsWith(SPOOL_FILE_PREFIX) &&
        candidate.name.endsWith(SPOOL_FILE_SUFFIX)

private const val SPOOL_FILE_PREFIX = "rclone-stderr-"
private const val SPOOL_FILE_SUFFIX = ".log"
private const val STALE_SPOOL_AGE_MILLIS = 6L * 60 * 60 * 1000

private val spoolRetentionExecutor =
    Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "rclone-stderr-retention").apply { isDaemon = true }
    }

private class SpoolErrorInputStream(
    private val spool: StderrSpool,
) : InputStream() {
    override fun read(): Int {
        val single = ByteArray(1)
        val count = spool.read(single, 0, 1)
        return if (count <= 0) -1 else single[0].toInt() and 0xFF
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

private fun closeQuietly(source: AutoCloseable?) {
    runCatching { source?.close() }
}
