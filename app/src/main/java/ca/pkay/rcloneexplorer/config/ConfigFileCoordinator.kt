package ca.pkay.rcloneexplorer.config

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.Reader
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Serializes configuration transactions, preference updates and configuration-file operations.
 *
 * Locking model and ordering (must remain acyclic):
 * - [transactionMutex] is a cancellable coroutine mutex held for configuration transactions such
 *   as backup import/export, settings writes, config replacement, remote-list persistence and
 *   interactive reconnect.
 * - `settingsLock` in `SettingsStore` orders DataStore updates and their compatibility mirror while
 *   a settings transaction is active.
 * - [preferencesLock] is a synchronous leaf lock for SharedPreferences read-modify-write
 *   critical sections: remote-list writers, local alias persistence, settings mirror commits and
 *   post-import cleanup. It is never held across suspending calls, lock waits or rclone process
 *   invocations.
 * - [fileLock] is a synchronous leaf lock for individual configuration-file operations. It is
 *   separate from [preferencesLock] so long file holders (for example config decryption) cannot
 *   block preference writes.
 *
 * Permitted nesting order is `transactionMutex -> settingsLock -> preferencesLock` and
 * `transactionMutex -> fileLock`. [preferencesLock] and [fileLock] are independent leaf locks:
 * code holding either must never wait for [transactionMutex], `settingsLock` or the other leaf
 * lock. Coroutine operations that need the transaction lock (including remote-list persistence
 * moved off the main thread) wait without holding a leaf lock, so long-lived transactions such as
 * interactive reconnect cannot deadlock UI preference writers. Callers that must stay responsive
 * while waiting on [transactionMutex] dispatch the blocking call off the main thread.
 */
@Suppress("TooManyFunctions")
internal object ConfigFileCoordinator {
    private const val COPY_BUFFER_SIZE = 8192

    @Volatile
    private var transactionMutex = Mutex()

    @Volatile
    private var fileLock = Any()

    @Volatile
    private var preferencesLock = Any()

    /**
     * Starts a fresh lock set for a new application instance. Production creates one application
     * per process, while Robolectric creates a new application for every test in the same JVM;
     * a coroutine left waiting on a lock from an earlier test must not stall the next one.
     */
    @Synchronized
    internal fun resetLocksForApplicationStart() {
        transactionMutex = Mutex()
        fileLock = Any()
        preferencesLock = Any()
    }

    private class TransactionElement : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<TransactionElement>
    }

    private val transactionMarker = TransactionElement()

    /**
     * Runs [block] inside the process-wide configuration transaction lock. Nested calls in the
     * same coroutine context reuse the active transaction so backup import can invoke settings
     * code, and so rollback code under [kotlinx.coroutines.NonCancellable] can reuse the lock
     * without deadlocking. The lock is also held by settings writes, remote-list writes, backup
     * import/export, configuration-file replacement operations and local alias reconciliation.
     *
     * Waiting for the lock is cancellable. [onWait] is invoked immediately before waiting for an
     * uncontended lock and exists so tests can synchronize on lock-wait entry.
     */
    suspend fun <T> withTransaction(block: suspend () -> T): T = withTransaction(onWait = null, block = block)

    internal suspend fun <T> withTransaction(
        onWait: (() -> Unit)?,
        block: suspend () -> T,
    ): T {
        if (currentCoroutineContext()[TransactionElement] != null) {
            return block()
        }
        onWait?.invoke()
        return transactionMutex.withLock {
            currentCoroutineContext().ensureActive()
            withContext(transactionMarker) { block() }
        }
    }

    /** Short, non-suspending critical section for individual configuration-file operations. */
    fun <T> withFileLock(block: () -> T): T = synchronized(fileLock) { block() }

    /**
     * Runs blocking I/O [block] interruptibly. Cancellation wins over an exception caused by
     * interrupting the worker thread, while an interruption raised by the block itself for an
     * active coroutine is reported as an [IOException] with the interrupt status restored.
     */
    suspend fun <T> runInterruptibleIo(block: () -> T): T {
        currentCoroutineContext().ensureActive()
        val result =
            try {
                runInterruptible { block() }
            } catch (e: IOException) {
                throw rethrowIoOrCancellation(e)
            } catch (e: CancellationException) {
                throw cancellationOrActiveInterruption(e)
            }
        currentCoroutineContext().ensureActive()
        return result
    }

    private suspend fun rethrowIoOrCancellation(e: IOException): IOException {
        currentCoroutineContext().ensureActive()
        return e
    }

    // kotlinx-coroutines wraps InterruptedException from the block (possibly more than once) in a
    // CancellationException even when this coroutine is still active.
    private suspend fun cancellationOrActiveInterruption(e: CancellationException): Throwable {
        val interrupted = findInterruptedCause(e)
        return if (interrupted != null && currentCoroutineContext().isActive) {
            Thread.currentThread().interrupt()
            IOException("Interrupted while performing configuration I/O", interrupted)
        } else {
            e
        }
    }

    private fun findInterruptedCause(throwable: Throwable?): InterruptedException? {
        var current = throwable
        while (current != null) {
            if (current is InterruptedException) {
                return current
            }
            current = current.cause
        }
        return null
    }

    /**
     * Acquires a [Closeable] with [runInterruptibleIo] and closes it if cancellation wins before
     * the resource is handed to the caller. This prevents leaking a resource that was opened
     * successfully just as cancellation was requested.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun <T : Closeable> openInterruptibleIo(block: () -> T): T {
        currentCoroutineContext().ensureActive()
        var acquired: T? = null
        try {
            val resource =
                runInterruptibleIo {
                    block().also { acquired = it }
                }
            acquired = null
            return resource
        } catch (e: Throwable) {
            val opened = acquired
            acquired = null
            if (opened != null) {
                closeAfterFailedOpen(opened, e)
            }
            throw e
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun closeAfterFailedOpen(
        closeable: Closeable,
        failure: Throwable,
    ) {
        withContext(NonCancellable) {
            try {
                runInterruptibleIo { closeable.close() }
            } catch (closeFailure: Throwable) {
                if (closeFailure !== failure) {
                    failure.addSuppressed(closeFailure)
                }
            }
        }
    }

    /**
     * Copies [input] to [target] with cancellation checks between chunks and interruptible
     * blocking reads. A partial target is removed on failure or cancellation.
     */
    suspend fun copyStreamCancellable(
        input: InputStream,
        target: File,
    ) {
        currentCoroutineContext().ensureActive()
        var completed = false
        try {
            withCloseOnCancellation(input) {
                FileOutputStream(target).use { output ->
                    copyStreamBytes(input, output)
                    output.flush()
                }
            }
            currentCoroutineContext().ensureActive()
            completed = true
        } finally {
            if (!completed) {
                target.delete()
            }
        }
    }

    /**
     * Copies [input] to [output] with cancellation checks between chunks and interruptible
     * blocking reads/writes. On cancellation both streams are closed to unblock
     * interrupt-ignoring implementations.
     */
    suspend fun copyStreamCancellable(
        input: InputStream,
        output: OutputStream,
    ) {
        currentCoroutineContext().ensureActive()
        withCloseOnCancellation(input) {
            withCloseOnCancellation(output) {
                copyStreamBytes(input, output)
                currentCoroutineContext().ensureActive()
                runInterruptibleIo { output.flush() }
            }
        }
        currentCoroutineContext().ensureActive()
    }

    private suspend fun copyStreamBytes(
        input: InputStream,
        output: OutputStream,
    ) {
        val buffer = ByteArray(COPY_BUFFER_SIZE)
        while (true) {
            val read = runInterruptibleIo { input.read(buffer) }
            if (read < 0) {
                return
            }
            if (read > 0) {
                runInterruptibleIo { output.write(buffer, 0, read) }
            }
        }
    }

    /** Reads a UTF-8 text file with cancellation checks between chunks and interruptible reads. */
    suspend fun readTextCancellable(file: File): String {
        currentCoroutineContext().ensureActive()
        return file.bufferedReader(StandardCharsets.UTF_8).use { reader ->
            readTextCancellable(reader)
        }
    }

    internal suspend fun readTextCancellable(reader: Reader): String {
        val content = StringBuilder()
        withCloseOnCancellation(reader) {
            readTextContent(reader, content)
        }
        currentCoroutineContext().ensureActive()
        return content.toString()
    }

    private suspend fun readTextContent(
        reader: Reader,
        content: StringBuilder,
    ) {
        val buffer = CharArray(COPY_BUFFER_SIZE)
        while (true) {
            val read = runInterruptibleIo { reader.read(buffer) }
            if (read < 0) {
                return
            }
            if (read > 0) {
                content.append(buffer, 0, read)
            }
        }
    }

    /**
     * Runs suspending [block] and closes [closeable] if the surrounding coroutine is cancelled
     * while the block is stuck in an interrupt-ignoring blocking read. The close runs on the
     * cancelling thread via [Dispatchers.Unconfined] so an interrupt-ignoring stream unblocks
     * promptly instead of waiting for the worker thread to return.
     */
    internal suspend fun <T> withCloseOnCancellation(
        closeable: Closeable,
        block: suspend () -> T,
    ): T =
        coroutineScope {
            val completed = AtomicBoolean(false)
            val closer =
                launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        if (!completed.get()) {
                            closeForCancellation(closeable)
                        }
                    }
                }
            try {
                val result = block()
                completed.set(true)
                result
            } finally {
                closer.cancel()
            }
        }

    @Suppress("TooGenericExceptionCaught")
    private fun closeForCancellation(closeable: Closeable) {
        try {
            closeable.close()
        } catch (_: Throwable) {
            // Best-effort close used to unblock an interrupt-ignoring read and must not replace
            // the primary failure or cancellation.
        }
    }

    /**
     * Short, non-suspending critical section for SharedPreferences read-modify-write updates.
     *
     * This lock is independent from [withFileLock] and from [withTransaction]. It must remain a
     * leaf lock: never call suspending functions or wait on another coordinator lock inside
     * [block].
     */
    fun <T> withPreferencesLock(block: () -> T): T = synchronized(preferencesLock) { block() }

    @Throws(IOException::class)
    fun replaceFile(
        stagedFile: File,
        targetFile: File,
    ) {
        requireStagedFile(stagedFile)
        ensureTargetParent(targetFile)
        if (targetFile.isDirectory) {
            throw IOException("Configuration target is a directory")
        }
        syncFile(stagedFile)
        if (!stagedFile.renameTo(targetFile)) {
            throw IOException("Unable to replace configuration file")
        }
    }

    @Throws(IOException::class)
    private fun requireStagedFile(stagedFile: File) {
        if (!stagedFile.isFile) {
            throw IOException("Staged configuration is missing")
        }
    }

    @Throws(IOException::class)
    private fun ensureTargetParent(targetFile: File) {
        val parent = targetFile.parentFile ?: throw IOException("Configuration directory is missing")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Unable to create configuration directory")
        }
    }

    @Throws(IOException::class)
    fun writeBytes(
        file: File,
        bytes: ByteArray,
    ) {
        try {
            FileOutputStream(file).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
        } catch (e: IOException) {
            file.delete()
            throw e
        }
    }

    @Throws(IOException::class)
    fun writeText(
        file: File,
        content: String,
    ) {
        writeBytes(file, content.toByteArray(StandardCharsets.UTF_8))
    }

    @Throws(IOException::class)
    private fun syncFile(file: File) {
        try {
            FileOutputStream(file, true).use { output -> output.fd.sync() }
        } catch (e: IOException) {
            throw IOException("Unable to persist staged configuration", e)
        }
    }
}
