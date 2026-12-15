package ca.pkay.rcloneexplorer.config

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Serializes configuration-file replacements with other configuration transactions and
 * exposes file-write helpers that persist content before it becomes visible.
 */
internal object ConfigFileCoordinator {
    private val transactionMutex = Mutex()
    private val fileLock = Any()

    private class TransactionElement : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<TransactionElement>
    }

    private val transactionMarker = TransactionElement()

    /**
     * Runs [block] inside the process-wide configuration transaction lock. Nested calls in the
     * same coroutine context reuse the active transaction so backup import can invoke settings
     * code, and so rollback code under [kotlinx.coroutines.NonCancellable] can reuse the lock
     * without deadlocking. The lock is also held by settings writes, backup import/export,
     * configuration-file replacement operations and local alias reconciliation.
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

    /** Serializes configuration preference writes with durable import cleanup. */
    fun <T> withPreferencesLock(block: () -> T): T = synchronized(fileLock) { block() }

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
