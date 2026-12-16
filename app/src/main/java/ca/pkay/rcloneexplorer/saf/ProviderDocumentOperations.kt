package ca.pkay.rcloneexplorer.saf

import android.provider.DocumentsContract.Document
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.util.FLog
import java.io.FileNotFoundException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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

private data class ReservedDocument(
    val shortId: String,
    val childName: String,
    val item: ListItem,
)

private data class SourceDocument(
    val rooted: String,
    val shortId: String,
    val item: ListItem,
) {
    val isDirectory: Boolean get() = item.isDir
}

private class MutationTarget(
    private val cache: ProviderDocumentCache,
    private val permissions: DocumentPermissionManager,
    private val notifier: DocumentNotifier,
    private val reserved: ReservedDocument,
) {
    fun finishDirectory(
        sourceShortId: String,
        targetRooted: String,
    ) {
        var removed = listOf(sourceShortId)
        safely { removed = cache.removeTree(sourceShortId) }
        safely { retainTarget(cache, reserved) }
        for (oldShortId in removed) {
            safely { permissions.revoke(DocumentIds.getRootedDocumentId(oldShortId)) }
        }
        notifyMovedTree(notifier, removed, sourceShortId, targetRooted)
    }

    fun finishFile(
        sourceShortId: String,
        sourceRooted: String,
        targetRooted: String,
        revokeSource: Boolean,
    ) {
        safely { cache.remove(sourceShortId) }
        safely { retainTarget(cache, reserved) }
        if (revokeSource) {
            safely { permissions.revoke(sourceRooted) }
        }
        safely { notifier.notifyDocument(sourceRooted) }
        safely { notifier.notifyDocument(targetRooted) }
    }

    fun retainAndNotify(targetRooted: String) {
        safely { retainTarget(cache, reserved) }
        safely { notifier.notifyDocument(targetRooted) }
    }
}

private fun chooseUniqueChild(
    cache: ProviderDocumentCache,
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

private fun reserveUniqueTargetLocked(
    cache: ProviderDocumentCache,
    rootedParent: String,
    safeName: String,
    sourceItem: ListItem?,
    excludeShortId: String? = null,
): ReservedDocument? {
    val (childName, shortId) = chooseUniqueChild(cache, rootedParent, safeName, excludeShortId)
    if (shortId == excludeShortId) {
        return null
    }
    val item =
        ListItem().apply {
            path = DocumentIds.getRclonePath(shortId)
            name = childName
            lastModified = sourceItem?.lastModified ?: System.currentTimeMillis()
            mimeType = sourceItem?.mimeType
            size = sourceItem?.size ?: 0L
            isDir = sourceItem?.isDir == true
        }
    cache.putSticky(shortId, item)
    return ReservedDocument(shortId, childName, item)
}

private fun releaseReservation(
    cache: ProviderDocumentCache,
    reserved: ReservedDocument,
    released: AtomicBoolean,
) {
    if (released.compareAndSet(false, true)) {
        cache.remove(reserved.shortId)
    }
}

private fun retainTarget(
    cache: ProviderDocumentCache,
    reserved: ReservedDocument,
) {
    cache.putSticky(reserved.shortId, reserved.item)
}

private fun notifyMovedTree(
    notifier: DocumentNotifier,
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

@Suppress("TooGenericExceptionCaught")
private inline fun safely(action: () -> Unit) {
    try {
        action()
    } catch (e: Exception) {
        runCatching { FLog.e(TAG, "Provider operation callback failed", e) }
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
        val (childName, shortId) = chooseUniqueChild(cache, rootedParent, safeName)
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

    fun renameDocument(
        documentId: String,
        displayName: String,
    ): String {
        val source = resolveSource(documentId)
        val targetParentShortId =
            DocumentIds.getCanonicalDocumentId(DocumentIds.getParent(source.rooted))
        val targetParentRooted = refreshTargetParent(targetParentShortId)
        val reserved =
            synchronized(createLock) {
                reserveUniqueTargetLocked(
                    cache = cache,
                    rootedParent = targetParentRooted,
                    safeName = sanitizeName(displayName),
                    sourceItem = source.item,
                    excludeShortId = source.shortId,
                )
            }
        if (reserved == null) {
            return source.rooted
        }
        val targetDocId = DocumentIds.getRootedDocumentId(reserved.shortId)
        val target = MutationTarget(cache, permissions, notifier, reserved)
        val srcPath = DocumentIds.getRclonePath(source.shortId)
        val dstPath = DocumentIds.getRclonePath(reserved.shortId)
        runReservedJob(
            reserved = reserved,
            operation = "renameDocument",
            submit = { client, listener -> submitMove(client, source, reserved.shortId, listener) },
            onSuccess = {
                if (source.isDirectory) {
                    target.finishDirectory(source.shortId, targetDocId)
                } else {
                    target.finishFile(source.shortId, source.rooted, targetDocId, revokeSource = false)
                }
            },
            onFailure = { status ->
                FLog.w(TAG, "renameDocument: failed to rename %s to %s: %s", srcPath, dstPath, status.error)
            },
        )
        return targetDocId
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
        val reserved =
            synchronized(createLock) {
                reserveUniqueTargetLocked(
                    cache = cache,
                    rootedParent = targetParentRooted,
                    safeName = sourceChildName,
                    sourceItem = document,
                )
            } ?: notFound()
        val targetShortId = reserved.shortId
        val targetRooted = DocumentIds.getRootedDocumentId(targetShortId)
        val dstFullPath = DocumentIds.getRcloneFullPath(targetShortId)
        val dstPath = DocumentIds.getRclonePath(targetShortId)
        val dstRemoteName = DocumentIds.getRemoteName(targetShortId)
        runReservedJob(
            reserved = reserved,
            operation = "copyDocument",
            submit = { client, listener ->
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
            },
            onSuccess = {
                MutationTarget(cache, permissions, notifier, reserved).retainAndNotify(targetRooted)
            },
            onFailure = { status ->
                FLog.w(TAG, "copyDocument failed: %s", status.error)
            },
        )
        return targetRooted
    }

    fun moveDocument(
        rootedSrcDocId: String,
        rootedTargetDocParentId: String,
    ): String {
        val source = resolveSource(rootedSrcDocId)
        val targetParentInput = rootedId(rootedTargetDocParentId)
        if (targetParentInput == DocumentIds.ROOT_DOC_ID_VALUE) {
            failUnsupported()
        }
        val targetParentShortId = DocumentIds.getCanonicalDocumentId(targetParentInput)
        val targetParentRooted = refreshTargetParent(targetParentShortId)
        val reserved =
            synchronized(createLock) {
                reserveUniqueTargetLocked(
                    cache = cache,
                    rootedParent = targetParentRooted,
                    safeName = DocumentIds.getChildName(source.shortId),
                    sourceItem = source.item,
                    excludeShortId = source.shortId,
                )
            }
        if (reserved == null) {
            return source.rooted
        }
        val targetRooted = DocumentIds.getRootedDocumentId(reserved.shortId)
        val target = MutationTarget(cache, permissions, notifier, reserved)
        runReservedJob(
            reserved = reserved,
            operation = "moveDocument",
            submit = { client, listener -> submitMove(client, source, reserved.shortId, listener) },
            onSuccess = {
                if (source.isDirectory) {
                    target.finishDirectory(source.shortId, targetRooted)
                } else {
                    target.finishFile(source.shortId, source.rooted, targetRooted, revokeSource = true)
                }
            },
            onFailure = { status -> FLog.w(TAG, "moveDocument failed: %s", status.error) },
        )
        return targetRooted
    }

    private fun resolveSource(rawDocumentId: String): SourceDocument {
        val rooted = rootedId(rawDocumentId)
        if (isImmutableSource(rooted)) {
            notFound()
        }
        val shortId = DocumentIds.getCanonicalDocumentId(rooted)
        val item = cache.findItem(shortId) ?: cache.resolveItem(shortId) ?: notFound()
        return SourceDocument(DocumentIds.getRootedDocumentId(shortId), shortId, item)
    }

    private fun submitMove(
        client: ProviderRcdClient,
        source: SourceDocument,
        targetShortId: String,
        listener: RcloneRcd.JobStatusHandler,
    ): Int? =
        if (source.isDirectory) {
            client.submitMove(
                DocumentIds.getRcloneFullPath(source.shortId),
                DocumentIds.getRcloneFullPath(targetShortId),
                listener,
            )
        } else {
            client.submitMoveFile(
                DocumentIds.getRemoteName(source.shortId),
                DocumentIds.getRclonePath(source.shortId),
                DocumentIds.getRemoteName(targetShortId),
                DocumentIds.getRclonePath(targetShortId),
                listener,
            )
        }

    private fun runReservedJob(
        reserved: ReservedDocument,
        operation: String,
        submit: (ProviderRcdClient, RcloneRcd.JobStatusHandler) -> Int?,
        onSuccess: () -> Unit,
        onFailure: (RcloneRcd.JobStatusResponse) -> Unit,
    ) {
        val released = AtomicBoolean(false)
        var jobSubmitted = false
        try {
            val client = gateway.acquire() ?: notFound()
            val lock = jobLockFactory()
            val listener =
                lock.listener { status ->
                    safely { FLog.v(TAG, "%s finished with: %s at %d", operation, status.success, status.endTime) }
                    if (status.success) {
                        safely(onSuccess)
                    } else {
                        safely { releaseReservation(cache, reserved, released) }
                        safely { onFailure(status) }
                    }
                }
            val jobId = submit(client, listener)
            jobSubmitted = true
            awaitJob(lock, client, jobId, listener, operation)
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "%s failed", operation, e)
            notFound(e)
        } finally {
            if (!jobSubmitted) {
                releaseReservation(cache, reserved, released)
            }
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

    private fun isRemoteDocument(rootedDocumentId: String): Boolean = DocumentIds.isRemoteDocument(rootedDocumentId)

    companion object {
        const val DEFAULT_RECONCILE_TIMEOUT_MS = 1_000L
        const val DEFAULT_STOP_WAIT_MS = 1_000L
    }
}
