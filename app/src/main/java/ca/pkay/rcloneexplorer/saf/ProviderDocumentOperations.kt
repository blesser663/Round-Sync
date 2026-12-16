package ca.pkay.rcloneexplorer.saf

import android.provider.DocumentsContract.Document
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.util.FLog
import java.io.FileNotFoundException
import java.util.concurrent.TimeUnit

private const val TAG = "VirtualContentProvider"
private const val STATUS_POLL_INTERVAL_MS = 100L

/** Cache operations needed by mutating SAF provider operations. */
internal interface ProviderDocumentCache {
    fun findItem(shortDocumentId: String): ListItem?

    fun resolveItem(shortDocumentId: String): ListItem?

    fun refreshDirectory(directoryDocumentId: String): Boolean

    fun putSticky(
        shortDocumentId: String,
        item: ListItem,
    )

    fun remove(shortDocumentId: String)

    /** Removes a document and cached descendants, returning all removed short ids. */
    fun removeTree(shortDocumentId: String): List<String> {
        remove(shortDocumentId)
        return listOf(shortDocumentId)
    }
}

/** Implements SAF mutations using cached metadata and asynchronous rcd jobs. */
@Suppress("LongParameterList", "TooManyFunctions")
internal class ProviderDocumentOperations(
    private val gateway: ProviderRcdGateway,
    private val cache: ProviderDocumentCache,
    private val permissions: DocumentPermissionManager,
    private val notifier: DocumentNotifier,
    private val jobLockFactory: () -> RcdJobLock = { RcdJobLock() },
    private val reconcileTimeoutMillis: Long = DEFAULT_RECONCILE_TIMEOUT_MS,
    private val stopWaitMillis: Long = DEFAULT_STOP_WAIT_MS,
) {
    private val createLock = Any()

    private data class ReservedDocument(
        val shortId: String,
        val childName: String,
        val item: ListItem,
    )

    fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String,
    ): String {
        val safeName = sanitizeName(displayName)
        val rootedParentInput = rootedId(parentDocumentId)
        if (rootedParentInput == DocumentIds.ROOT_DOC_ID_VALUE) {
            failUnsupported()
        }
        val parentShortId = DocumentIds.getCanonicalDocumentId(rootedParentInput)
        if (!cache.refreshDirectory(parentShortId)) {
            notFound()
        }
        val rootedParent = DocumentIds.getRootedDocumentId(parentShortId)
        val reserved =
            synchronized(createLock) {
                reserveDocumentLocked(rootedParent, safeName, mimeType)
            }
        if (reserved.item.isDir) {
            createRemoteDirectory(reserved)
        }
        val documentId = DocumentIds.getRootedDocumentId(reserved.shortId)
        notifier.notifyDocument(documentId)
        FLog.v(
            TAG,
            "createDocument: created %s, %s, %s, %s",
            documentId,
            mimeType,
            reserved.childName,
            reserved.item.lastModified,
        )
        return documentId
    }

    private fun reserveDocumentLocked(
        rootedParent: String,
        safeName: String,
        mimeType: String,
    ): ReservedDocument {
        val (childName, shortId) = chooseUniqueChild(rootedParent, safeName)
        val item =
            ListItem().apply {
                path = DocumentIds.getRclonePath(shortId)
                name = childName
                lastModified = System.currentTimeMillis()
                this.mimeType = mimeType
                isDir = Document.MIME_TYPE_DIR == mimeType
            }
        // Reserve the chosen name while still holding the lock so concurrent
        // creates pick unique suffixes before any slow rcd work.
        cache.putSticky(shortId, item)
        return ReservedDocument(shortId, childName, item)
    }

    private fun chooseUniqueChild(
        rootedParent: String,
        safeName: String,
        excludeShortId: String? = null,
    ): Pair<String, String> {
        var childName = safeName
        var shortId = canonicalTargetId(rootedParent, childName)
        var noConflictId = 2
        while (shortId != excludeShortId && cache.findItem(shortId) != null) {
            childName = "$safeName (${noConflictId++})"
            shortId = canonicalTargetId(rootedParent, childName)
        }
        return childName to shortId
    }

    private fun canonicalTargetId(
        rootedParent: String,
        childName: String,
    ): String = DocumentIds.getCanonicalDocumentId(DocumentIds.getTargetByChild(rootedParent, childName))

    private fun refreshTargetParent(targetParentShortId: String): String {
        if (!cache.refreshDirectory(targetParentShortId)) {
            notFound()
        }
        return DocumentIds.getRootedDocumentId(targetParentShortId)
    }

    private fun createRemoteDirectory(reserved: ReservedDocument) {
        var mkDirSucceeded = false
        try {
            val client = gateway.acquire() ?: notFound()
            try {
                client.mkDir(DocumentIds.getRemoteName(reserved.shortId), reserved.item.path!!)
            } catch (e: RcloneRcd.RcdOpException) {
                notFound(e)
            }
            mkDirSucceeded = true
        } finally {
            if (!mkDirSucceeded) {
                synchronized(createLock) { cache.remove(reserved.shortId) }
            }
        }
    }

    @Suppress("LongMethod")
    fun renameDocument(
        documentId: String,
        displayName: String,
    ): String {
        val rooted = rootedId(documentId)
        if (isImmutableSource(rooted)) {
            notFound()
        }
        val shortId = DocumentIds.getCanonicalDocumentId(rooted)
        val sourceRooted = DocumentIds.getRootedDocumentId(shortId)
        val remoteName = DocumentIds.getRemoteName(shortId)
        val srcPath = DocumentIds.getRclonePath(shortId)
        val document = cache.findItem(shortId) ?: cache.resolveItem(shortId)
        val isDirectory = document?.isDir == true
        val targetParentShortId =
            DocumentIds.getCanonicalDocumentId(DocumentIds.getParent(sourceRooted))
        val targetParentRooted = refreshTargetParent(targetParentShortId)
        val safeName = sanitizeName(displayName)
        val targetShortId =
            synchronized(createLock) {
                chooseUniqueChild(
                    targetParentRooted,
                    safeName,
                    excludeShortId = shortId,
                ).second
            }
        val targetDocId = DocumentIds.getRootedDocumentId(targetShortId)
        if (targetShortId == shortId) {
            return targetDocId
        }
        val dstPath = DocumentIds.getRclonePath(targetShortId)
        val client = gateway.acquire() ?: notFound()
        val lock = jobLockFactory()
        val listener =
            lock.listener { status ->
                safely {
                    FLog.v(TAG, "rename finished with: %s at %d", status.success, status.endTime)
                }
                if (status.success) {
                    if (isDirectory) {
                        var removed = listOf(shortId)
                        safely { removed = cache.removeTree(shortId) }
                        for (oldShortId in removed) {
                            safely {
                                permissions.revoke(DocumentIds.getRootedDocumentId(oldShortId))
                            }
                        }
                        notifyMovedTree(removed, shortId, targetDocId)
                    } else {
                        safely { cache.remove(shortId) }
                        safely { notifier.notifyDocument(sourceRooted) }
                        safely { notifier.notifyDocument(targetShortId) }
                    }
                } else {
                    safely {
                        FLog.w(TAG, "renameDocument: failed to rename %s to %s", srcPath, dstPath)
                    }
                }
            }
        try {
            val jobId =
                if (isDirectory) {
                    client.submitMove(
                        DocumentIds.getRcloneFullPath(shortId),
                        DocumentIds.getRcloneFullPath(targetShortId),
                        listener,
                    )
                } else {
                    client.submitMoveFile(remoteName, srcPath, remoteName, dstPath, listener)
                }
            awaitJob(lock, client, jobId, listener, "renameDocument")
            return targetDocId
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "RCD move failure", e)
            notFound(e)
        }
    }

    fun deleteDocument(rawDocumentId: String) {
        val rooted = rootedId(rawDocumentId)
        if (rooted == DocumentIds.ROOT_DOC_ID_VALUE) {
            failUnsupported()
        }
        if (isRemoteDocument(rooted)) {
            FLog.e(TAG, "deleteDocument: deleting remotes not supported")
            failUnsupported()
        }
        val shortId = DocumentIds.getCanonicalDocumentId(rooted)
        val remoteName = DocumentIds.getRemoteName(shortId)
        val document = cache.findItem(shortId) ?: cache.resolveItem(shortId) ?: notFound()
        val isDirectory = document.isDir
        val client = gateway.acquire() ?: notFound()
        val lock = jobLockFactory()
        val listener =
            lock.listener { status ->
                safely { FLog.v(TAG, "deleteDocument/onFinish(): success=%s", status.success) }
                if (status.success) {
                    if (isDirectory) {
                        var removed = listOf(shortId)
                        safely { removed = cache.removeTree(shortId) }
                        for (oldShortId in removed) {
                            val oldRooted = DocumentIds.getRootedDocumentId(oldShortId)
                            safely { permissions.revoke(oldRooted) }
                            safely { notifier.notifyDocument(oldRooted) }
                        }
                    } else {
                        safely { cache.remove(shortId) }
                        safely { permissions.revoke(rooted) }
                        safely { notifier.notifyDocument(rooted) }
                    }
                } else {
                    safely { FLog.w(TAG, "deleteDocument failed: %s", status.error) }
                }
            }
        try {
            val path = document.path ?: notFound()
            val jobId =
                if (isDirectory) {
                    client.submitPurge(remoteName, path, listener)
                } else {
                    client.submitDeleteFile(remoteName, path, listener)
                }
            awaitJob(lock, client, jobId, listener, "deleteDocument")
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "deleteDocument() failed", e)
            notFound(e)
        }
    }

    fun copyDocument(
        rootedSrcDocId: String,
        rootedTargetParentDocId: String,
    ): String {
        val srcRooted = rootedId(rootedSrcDocId)
        if (isImmutableSource(srcRooted)) {
            notFound()
        }
        val targetParentInput = rootedId(rootedTargetParentDocId)
        if (targetParentInput == DocumentIds.ROOT_DOC_ID_VALUE) {
            failUnsupported()
        }
        val sourceShortId = DocumentIds.getCanonicalDocumentId(srcRooted)
        val targetParentShortId = DocumentIds.getCanonicalDocumentId(targetParentInput)
        val document = cache.findItem(sourceShortId) ?: cache.resolveItem(sourceShortId) ?: notFound()
        val srcPath = DocumentIds.getRcloneFullPath(sourceShortId)
        val srcRemoteName = DocumentIds.getRemoteName(sourceShortId)
        val targetParentRooted = refreshTargetParent(targetParentShortId)
        val sourceChildName = DocumentIds.getChildName(sourceShortId)
        val targetShortId =
            synchronized(createLock) {
                chooseUniqueChild(targetParentRooted, sourceChildName).second
            }
        val dstFullPath = DocumentIds.getRcloneFullPath(targetShortId)
        val dstPath = DocumentIds.getRclonePath(targetShortId)
        val dstRemoteName = DocumentIds.getRemoteName(targetShortId)
        val client = gateway.acquire() ?: notFound()
        val lock = jobLockFactory()
        val listener =
            lock.listener { status ->
                safely { FLog.v(TAG, "copyDocument/onFinish(): success=%s", status.success) }
                if (status.success) {
                    safely { notifier.notifyDocument(targetShortId) }
                } else {
                    safely { FLog.w(TAG, "copyDocument failed: %s", status.error) }
                }
            }
        try {
            val jobId =
                if (document.isDir) {
                    client.submitCopy(srcPath, dstFullPath, listener)
                } else {
                    client.submitCopyFile(
                        srcRemoteName,
                        document.path ?: notFound(),
                        dstRemoteName,
                        dstPath,
                        listener,
                    )
                }
            awaitJob(lock, client, jobId, listener, "copyDocument")
            return DocumentIds.getRootedDocumentId(targetShortId)
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "copyDocument() failed", e)
            notFound(e)
        }
    }

    @Suppress("LongMethod")
    fun moveDocument(
        rootedSrcDocId: String,
        rootedTargetDocParentId: String,
    ): String {
        val srcRooted = rootedId(rootedSrcDocId)
        if (isImmutableSource(srcRooted)) {
            notFound()
        }
        val targetParentInput = rootedId(rootedTargetDocParentId)
        if (targetParentInput == DocumentIds.ROOT_DOC_ID_VALUE) {
            failUnsupported()
        }
        val sourceShortId = DocumentIds.getCanonicalDocumentId(srcRooted)
        val sourceRooted = DocumentIds.getRootedDocumentId(sourceShortId)
        val targetParentShortId = DocumentIds.getCanonicalDocumentId(targetParentInput)
        val document = cache.findItem(sourceShortId) ?: cache.resolveItem(sourceShortId) ?: notFound()
        val targetParentRooted = refreshTargetParent(targetParentShortId)
        val sourceChildName = DocumentIds.getChildName(sourceShortId)
        val targetShortId =
            synchronized(createLock) {
                chooseUniqueChild(
                    targetParentRooted,
                    sourceChildName,
                    excludeShortId = sourceShortId,
                ).second
            }
        val targetRooted = DocumentIds.getRootedDocumentId(targetShortId)
        if (targetShortId == sourceShortId) {
            return targetRooted
        }
        val client = gateway.acquire() ?: notFound()
        val lock = jobLockFactory()
        val isDirectory = document.isDir
        val listener =
            lock.listener { status ->
                safely {
                    FLog.v(TAG, "move finished with: %s at %d", status.success, status.endTime)
                }
                if (status.success) {
                    if (isDirectory) {
                        var removed = listOf(sourceShortId)
                        safely { removed = cache.removeTree(sourceShortId) }
                        for (oldShortId in removed) {
                            safely {
                                permissions.revoke(DocumentIds.getRootedDocumentId(oldShortId))
                            }
                        }
                        notifyMovedTree(removed, sourceShortId, targetRooted)
                    } else {
                        safely { cache.remove(sourceShortId) }
                        safely { permissions.revoke(sourceRooted) }
                        safely { notifier.notifyDocument(sourceRooted) }
                        safely { notifier.notifyDocument(targetRooted) }
                    }
                } else {
                    safely { FLog.w(TAG, "moveDocument failed: %s", status.error) }
                }
            }
        try {
            val jobId =
                if (isDirectory) {
                    val srcFs = DocumentIds.getRcloneFullPath(sourceShortId)
                    val dstFs = DocumentIds.getRcloneFullPath(targetShortId)
                    client.submitMove(srcFs, dstFs, listener)
                } else {
                    client.submitMoveFile(
                        DocumentIds.getRemoteName(sourceShortId),
                        DocumentIds.getRclonePath(sourceShortId),
                        DocumentIds.getRemoteName(targetShortId),
                        DocumentIds.getRclonePath(targetShortId),
                        listener,
                    )
                }
            awaitJob(lock, client, jobId, listener, "moveDocument")
            return targetRooted
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "moveDocument() failed", e)
            notFound(e)
        }
    }

    private fun awaitJob(
        lock: RcdJobLock,
        client: ProviderRcdClient,
        jobId: Int?,
        handler: RcloneRcd.JobStatusHandler,
        operation: String,
    ): RcloneRcd.JobStatusResponse =
        try {
            awaitJobInternal(lock, client, jobId, handler, operation)
        } catch (e: IllegalStateException) {
            if (Thread.currentThread().isInterrupted || e.cause is InterruptedException) {
                stopJobForInterruption(client, jobId)
            }
            throw e
        }

    @Suppress("ReturnCount")
    private fun awaitJobInternal(
        lock: RcdJobLock,
        client: ProviderRcdClient,
        jobId: Int?,
        handler: RcloneRcd.JobStatusHandler,
        operation: String,
    ): RcloneRcd.JobStatusResponse {
        if (lock.await()) {
            return lock.awaitOrThrow(operation)
        }
        if (reconcileTerminal(lock, client, jobId, handler, reconcileTimeoutMillis)) {
            return lock.awaitOrThrow(operation)
        }
        var stopRequested = false
        if (jobId != null) {
            stopRequested =
                try {
                    client.stopJob(jobId)
                } catch (e: RcloneRcd.RcdOpException) {
                    FLog.w(TAG, "stopJob failed for %d: %s", jobId, e.getError())
                    false
                }
            if (stopRequested &&
                reconcileTerminal(lock, client, jobId, handler, stopWaitMillis)
            ) {
                return lock.awaitOrThrow(operation)
            }
        }
        throw RcdJobPendingException(operation, jobId, stopRequested)
    }

    @Suppress("NestedBlockDepth", "ReturnCount", "SwallowedException")
    private fun reconcileTerminal(
        lock: RcdJobLock,
        client: ProviderRcdClient,
        jobId: Int?,
        handler: RcloneRcd.JobStatusHandler,
        timeoutMillis: Long,
    ): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis.coerceAtLeast(0L))
        var statusSubmitted = false
        while (true) {
            if (lock.await(0)) return true
            if (jobId != null && !statusSubmitted) {
                val status =
                    try {
                        client.jobStatus(jobId)
                    } catch (e: RcloneRcd.RcdOpException) {
                        null
                    }
                if (status != null && status.finished) {
                    statusSubmitted = true
                    handler.handleJobStatus(status)
                    if (lock.await(0)) return true
                }
            }
            val remainingNanos = deadline - System.nanoTime()
            if (remainingNanos <= 0) return lock.await(0)
            val sliceMillis = TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceIn(1L, STATUS_POLL_INTERVAL_MS)
            if (lock.await(sliceMillis)) return true
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun stopJobForInterruption(
        client: ProviderRcdClient,
        jobId: Int?,
    ) {
        if (jobId == null) return
        val interrupted = Thread.interrupted()
        try {
            client.stopJob(jobId)
        } catch (e: Exception) {
            runCatching { FLog.w(TAG, "stopJob failed after interruption for %d: %s", jobId, e.message) }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun notifyMovedTree(
        removedShortIds: List<String>,
        sourceShortId: String,
        targetRootedId: String,
    ) {
        val source = DocumentIds.getCanonicalDocumentId(sourceShortId)
        val target = DocumentIds.getCanonicalDocumentId(targetRootedId)
        for (rawOldId in removedShortIds.distinct()) {
            val oldId =
                runCatching { DocumentIds.getCanonicalDocumentId(rawOldId) }
                    .getOrDefault(rawOldId)
            val newId =
                when {
                    oldId == source -> target
                    oldId.startsWith("$source/") -> target + oldId.removePrefix(source)
                    else -> oldId
                }
            safely { notifier.notifyDocument(DocumentIds.getRootedDocumentId(oldId)) }
            safely { notifier.notifyDocument(DocumentIds.getRootedDocumentId(newId)) }
        }
    }

    private fun sanitizeName(displayName: String): String {
        if (!displayName.contains("/")) {
            return displayName
        }
        val normalized = displayName.toCharArray()
        for (i in normalized.indices) {
            if (normalized[i] == '/') {
                normalized[i] = '_'
            }
        }
        return String(normalized)
    }

    private fun rootedId(documentId: String): String =
        if (documentId == DocumentIds.ROOT_DOC_ID_VALUE) {
            documentId
        } else {
            DocumentIds.getRootedDocumentId(DocumentIds.getShortId(documentId))
        }

    private fun isImmutableSource(rootedDocumentId: String): Boolean =
        rootedDocumentId == DocumentIds.ROOT_DOC_ID_VALUE || isRemoteDocument(rootedDocumentId)

    private fun notFound(cause: Throwable? = null): Nothing {
        val error = FileNotFoundException(cause?.message ?: "Document not found")
        if (cause != null) {
            error.initCause(cause)
        }
        throw error
    }

    private fun failUnsupported(): Nothing = throw UnsupportedOperationException("Document cannot be mutated")

    @Suppress("TooGenericExceptionCaught")
    private inline fun safely(action: () -> Unit) {
        try {
            action()
        } catch (e: Exception) {
            runCatching { FLog.e(TAG, "Provider operation callback failed", e) }
        }
    }

    private fun isRemoteDocument(rootedDocumentId: String): Boolean = DocumentIds.isRemoteDocument(rootedDocumentId)

    companion object {
        const val DEFAULT_RECONCILE_TIMEOUT_MS = 1_000L
        const val DEFAULT_STOP_WAIT_MS = 1_000L
    }
}
