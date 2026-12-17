package ca.pkay.rcloneexplorer.saf

import android.provider.DocumentsContract.Document
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.util.FLog
import java.io.FileNotFoundException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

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
    val mutationToken: Long = 0L,
)

private data class SourceDocument(
    val rooted: String,
    val shortId: String,
    val item: ListItem,
) {
    val isDirectory: Boolean get() = item.isDir
}

private sealed interface JobStatusLookup {
    data class Status(
        val status: RcloneRcd.JobStatusResponse,
    ) : JobStatusLookup

    data class TerminalFailure(
        val status: RcloneRcd.JobStatusResponse,
    ) : JobStatusLookup

    data object TransientFailure : JobStatusLookup
}

@Suppress("LongParameterList")
private class PendingReservation(
    val handle: Long,
    val shortId: String,
    val operation: String,
    val jobId: Int?,
    val sessionGeneration: Long,
    val startedMillis: Long,
    val listener: RcloneRcd.JobStatusHandler,
    val retire: () -> Unit,
) {
    private var stopInFlight = false
    private var stopSucceeded = false

    @Synchronized
    fun beginStop(): Boolean {
        if (stopSucceeded || stopInFlight) return false
        stopInFlight = true
        return true
    }

    @Synchronized
    fun finishStop(succeeded: Boolean) {
        stopInFlight = false
        if (succeeded) stopSucceeded = true
    }
}

private fun rejectDirectoryDescendantTarget(
    sourceShortId: String,
    isDirectory: Boolean,
    targetParentShortId: String,
) {
    if (!isDirectory) return
    require(targetParentShortId != sourceShortId && !targetParentShortId.startsWith("$sourceShortId/")) {
        "Cannot move or copy a directory into itself or a descendant"
    }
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
@Suppress("LargeClass", "LongParameterList", "TooManyFunctions")
internal class ProviderDocumentOperations(
    private val gateway: ProviderRcdGateway,
    private val cache: ProviderDocumentCache,
    private val permissions: DocumentPermissionManager,
    private val notifier: DocumentNotifier,
    private val jobLockFactory: () -> RcdJobLock = { RcdJobLock() },
    private val reconcileTimeoutMillis: Long = DEFAULT_RECONCILE_TIMEOUT_MS,
    private val stopWaitMillis: Long = DEFAULT_STOP_WAIT_MS,
    private val reservationTtlMillis: Long = DEFAULT_RESERVATION_TTL_MS,
    private val reservationClock: () -> Long = System::currentTimeMillis,
) {
    private val createLock = Any()
    private val pendingLock = Any()
    private val pendingReservations = HashMap<Long, PendingReservation>()
    private var nextReservationHandle = 0L
    private val mutationTokens = HashMap<String, Long>()
    private var nextMutationToken = 0L

    fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String,
    ): String {
        reconcilePendingReservations()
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
                reserveDocumentLocked(rootedParent, safeName, mimeType).let {
                    it.copy(mutationToken = noteMutationLocked(it.shortId))
                }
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
                synchronized(createLock) {
                    if (mutationTokens[reserved.shortId] == reserved.mutationToken) {
                        cache.remove(reserved.shortId)
                    }
                }
            }
        }
    }

    fun renameDocument(
        documentId: String,
        displayName: String,
    ): String {
        reconcilePendingReservations()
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
                )?.let { it.copy(mutationToken = noteMutationLocked(it.shortId)) }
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
        reconcilePendingReservations()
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
        val deleteTokens = synchronized(createLock) { mutationTokensForTreeLocked(shortId) }
        val client = gateway.acquire() ?: notFound()
        val lock = jobLockFactory()
        val listener =
            lock.listener { status ->
                safely { FLog.v(TAG, "deleteDocument/onFinish(): success=%s", status.success) }
                if (status.success) {
                    safely { cleanupDeletedDocument(shortId, rooted, isDirectory, deleteTokens) }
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
        val targetParentInput = rootedId(rootedTargetParentDocId)
        rejectRootTarget(targetParentInput, rootedSrcDocId)
        reconcilePendingReservations()
        val source = resolveSource(rootedSrcDocId)
        val targetParentShortId = DocumentIds.getCanonicalDocumentId(targetParentInput)
        rejectDirectoryDescendantTarget(source.shortId, source.isDirectory, targetParentShortId)
        val srcPath = DocumentIds.getRcloneFullPath(source.shortId)
        val srcRemoteName = DocumentIds.getRemoteName(source.shortId)
        val targetParentRooted = refreshTargetParent(targetParentShortId)
        val sourceChildName = DocumentIds.getChildName(source.shortId)
        val reserved =
            synchronized(createLock) {
                reserveUniqueTargetLocked(
                    cache = cache,
                    rootedParent = targetParentRooted,
                    safeName = sourceChildName,
                    sourceItem = source.item,
                )?.let { it.copy(mutationToken = noteMutationLocked(it.shortId)) }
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
                if (source.isDirectory) {
                    client.submitCopy(srcPath, dstFullPath, listener)
                } else {
                    client.submitCopyFile(
                        srcRemoteName,
                        source.item.path ?: notFound(),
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
        val targetParentInput = rootedId(rootedTargetDocParentId)
        rejectRootTarget(targetParentInput, rootedSrcDocId)
        reconcilePendingReservations()
        val source = resolveSource(rootedSrcDocId)
        val targetParentShortId = DocumentIds.getCanonicalDocumentId(targetParentInput)
        rejectDirectoryDescendantTarget(source.shortId, source.isDirectory, targetParentShortId)
        val targetParentRooted = refreshTargetParent(targetParentShortId)
        val reserved =
            synchronized(createLock) {
                reserveUniqueTargetLocked(
                    cache = cache,
                    rootedParent = targetParentRooted,
                    safeName = DocumentIds.getChildName(source.shortId),
                    sourceItem = source.item,
                    excludeShortId = source.shortId,
                )?.let { it.copy(mutationToken = noteMutationLocked(it.shortId)) }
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

    private fun rejectRootTarget(
        rootedTargetParent: String,
        rootedSrcDocId: String,
    ) {
        if (rootedTargetParent != DocumentIds.ROOT_DOC_ID_VALUE) return
        // Preserve the source-rejection precedence for immutable roots without touching rclone.
        if (isImmutableSource(rootedId(rootedSrcDocId))) {
            notFound()
        }
        failUnsupported()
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

    @Suppress("TooGenericExceptionCaught", "LongMethod")
    private fun runReservedJob(
        reserved: ReservedDocument,
        operation: String,
        submit: (ProviderRcdClient, RcloneRcd.JobStatusHandler) -> Int?,
        onSuccess: () -> Unit,
        onFailure: (RcloneRcd.JobStatusResponse) -> Unit,
    ) {
        val released = AtomicBoolean(false)
        val retired = AtomicBoolean(false)
        val completed = AtomicBoolean(false)
        val pendingRef = AtomicReference<PendingReservation?>(null)
        var jobSubmitted = false
        var jobId: Int? = null
        var listener: RcloneRcd.JobStatusHandler? = null
        var sessionGeneration: Long? = null
        try {
            val acquisition = gateway.acquireSession() ?: notFound()
            sessionGeneration = acquisition.generation
            val client = acquisition.client
            val lock = jobLockFactory()
            val jobListener =
                lock.listener { status ->
                    completed.set(true)
                    pendingRef.getAndSet(null)?.let { removePendingReservation(it.handle) }
                    safely { FLog.v(TAG, "%s finished with: %s at %d", operation, status.success, status.endTime) }
                    if (retired.get() || gateway.generation != sessionGeneration) {
                        safely { releaseReservation(reserved, released) }
                    } else if (status.success) {
                        safely(onSuccess)
                    } else {
                        safely { releaseReservation(reserved, released) }
                        safely { onFailure(status) }
                    }
                }
            listener = jobListener
            jobId = submit(client, jobListener)
            jobSubmitted = true
            awaitJob(lock, client, jobId, jobListener, operation)
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "%s failed", operation, e)
            notFound(e)
        } finally {
            val pendingListener = listener
            val generation = sessionGeneration
            when {
                !jobSubmitted -> {
                    releaseReservation(reserved, released)
                }

                !completed.get() && pendingListener != null && generation != null -> {
                    val pending =
                        registerPendingReservation(
                            reserved = reserved,
                            operation = operation,
                            jobId = jobId,
                            sessionGeneration = generation,
                            listener = pendingListener,
                            retire = {
                                retired.set(true)
                                releaseReservation(reserved, released)
                            },
                        )
                    pendingRef.set(pending)
                    if (completed.get()) {
                        removePendingReservation(pending.handle)
                    }
                }
            }
        }
    }

    private fun releaseReservation(
        reserved: ReservedDocument,
        released: AtomicBoolean,
    ) {
        synchronized(createLock) {
            if (!released.compareAndSet(false, true)) return
            if (mutationTokens[reserved.shortId] == reserved.mutationToken) {
                cache.remove(reserved.shortId)
            } else {
                FLog.w(TAG, "Skipping stale reservation cleanup for %s", reserved.shortId)
            }
        }
    }

    private fun registerPendingReservation(
        reserved: ReservedDocument,
        operation: String,
        jobId: Int?,
        sessionGeneration: Long,
        listener: RcloneRcd.JobStatusHandler,
        retire: () -> Unit,
    ): PendingReservation {
        val now = reservationClock()
        synchronized(pendingLock) {
            val pending =
                PendingReservation(
                    handle = ++nextReservationHandle,
                    shortId = reserved.shortId,
                    operation = operation,
                    jobId = jobId,
                    sessionGeneration = sessionGeneration,
                    startedMillis = now,
                    listener = listener,
                    retire = retire,
                )
            pendingReservations[pending.handle] = pending
            return pending
        }
    }

    private fun removePendingReservation(handle: Long): Boolean =
        synchronized(pendingLock) {
            pendingReservations.remove(handle) != null
        }

    /**
     * Reconciles reservations left behind by jobs whose completion callback never arrived.
     * Reservations are only released after a terminal status (including a missing job) is
     * delivered to the original listener, or when the rcd session generation changes and
     * the reservation must be retired without touching the replacement rcd process.
     * Jobs that are still running without a confirmed terminal state keep their reservation:
     * releasing it could allow a colliding mutation while the original job may still write.
     */
    private fun reconcilePendingReservations() {
        reconcilePendingReservations(staleOnly = false)
    }

    /**
     * Bounded read-path trigger: only inspects reservations that are past their TTL or bound
     * to an older rcd generation, so ordinary reads do not acquire or call rclone.
     */
    @Suppress("TooGenericExceptionCaught")
    fun reconcileStaleReservationsOnRead() {
        try {
            reconcilePendingReservations(staleOnly = true)
        } catch (e: Exception) {
            FLog.w(TAG, "Read-path reservation reconciliation failed: %s", e.message)
        }
    }

    private fun reconcilePendingReservations(staleOnly: Boolean) {
        val snapshot = pendingReservationSnapshot() ?: return
        val now = reservationClock()
        val active = collectReservationsToReconcile(snapshot, staleOnly, now)
        if (active.isNotEmpty()) {
            reconcileActiveReservations(active, now)
        }
    }

    private fun collectReservationsToReconcile(
        snapshot: List<PendingReservation>,
        staleOnly: Boolean,
        now: Long,
    ): List<PendingReservation> {
        val currentGeneration = gateway.generation
        val active = ArrayList<PendingReservation>()
        for (pending in snapshot) {
            if (pending.sessionGeneration != currentGeneration) {
                retirePendingReservation(pending)
            } else if (!staleOnly || isPastTtl(pending, now)) {
                active.add(pending)
            }
        }
        return active
    }

    private fun reconcileActiveReservations(
        active: List<PendingReservation>,
        now: Long,
    ) {
        var acquired: AcquiredRcdClient? = null
        for (pending in active) {
            val jobId = pending.jobId
            when {
                pending.sessionGeneration != gateway.generation -> {
                    retirePendingReservation(pending)
                }

                jobId == null -> {
                    reconcilePendingWithoutJobId(pending, now)
                }

                else -> {
                    val session =
                        acquired ?: gateway.acquireSession()?.also { acquired = it } ?: return
                    reconcileWithSession(session, pending, jobId, now)
                }
            }
        }
    }

    private fun reconcileWithSession(
        session: AcquiredRcdClient,
        pending: PendingReservation,
        jobId: Int,
        now: Long,
    ) {
        if (session.generation != pending.sessionGeneration ||
            pending.sessionGeneration != gateway.generation
        ) {
            retirePendingReservation(pending)
        } else {
            reconcilePendingReservation(session.client, pending, jobId, now)
        }
    }

    private fun reconcilePendingWithoutJobId(
        pending: PendingReservation,
        now: Long,
    ) {
        if (isPastTtl(pending, now)) {
            dispatchTerminalPending(pending, missingJobStatus(null, null))
        } else {
            logUnreconcilablePending(pending, now)
        }
    }

    private fun pendingReservationSnapshot(): List<PendingReservation>? =
        synchronized(pendingLock) {
            if (pendingReservations.isEmpty()) {
                null
            } else {
                pendingReservations.values.toList()
            }
        }

    private fun retirePendingReservation(pending: PendingReservation) {
        if (!removePendingReservation(pending.handle)) return
        runCatching { pending.retire() }
            .onFailure {
                FLog.w(
                    TAG,
                    "Retiring pending reservation failed for %s: %s",
                    pending.operation,
                    it.message,
                )
            }
    }

    private fun reconcilePendingReservation(
        client: ProviderRcdClient,
        pending: PendingReservation,
        jobId: Int,
        now: Long,
    ) {
        when (val lookup = lookupJobStatus(client, jobId)) {
            is JobStatusLookup.Status -> {
                if (pending.sessionGeneration != gateway.generation) {
                    retirePendingReservation(pending)
                } else if (lookup.status.finished) {
                    dispatchTerminalPending(pending, lookup.status)
                } else {
                    handlePendingPastTtl(client, pending, jobId, now)
                }
            }

            is JobStatusLookup.TerminalFailure -> {
                if (pending.sessionGeneration != gateway.generation) {
                    retirePendingReservation(pending)
                } else {
                    dispatchTerminalPending(pending, lookup.status)
                }
            }

            JobStatusLookup.TransientFailure -> {
                handlePendingPastTtl(client, pending, jobId, now)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun lookupJobStatus(
        client: ProviderRcdClient,
        jobId: Int,
    ): JobStatusLookup =
        try {
            val status = client.jobStatus(jobId)
            if (status == null) {
                JobStatusLookup.TerminalFailure(missingJobStatus(jobId, null))
            } else {
                JobStatusLookup.Status(status)
            }
        } catch (e: RcloneRcd.RcdOpException) {
            if (e.getError() == "job not found") {
                JobStatusLookup.TerminalFailure(missingJobStatus(jobId, e))
            } else {
                FLog.w(TAG, "jobStatus failed for job %d: %s", jobId, e.getError())
                JobStatusLookup.TransientFailure
            }
        } catch (e: Exception) {
            FLog.e(TAG, "jobStatus failed for job %d", jobId, e)
            JobStatusLookup.TerminalFailure(missingJobStatus(jobId, e))
        }

    private fun missingJobStatus(
        jobId: Int?,
        cause: Throwable?,
    ): RcloneRcd.JobStatusResponse =
        RcloneRcd.JobStatusResponse().apply {
            id = jobId ?: -1
            finished = true
            success = false
            error =
                when (cause) {
                    is RcloneRcd.RcdOpException -> cause.getError() ?: "job not found"
                    null -> "job not found"
                    else -> cause.message ?: cause.javaClass.simpleName
                }
            endTime = reservationClock()
        }

    private fun dispatchTerminalPending(
        pending: PendingReservation,
        status: RcloneRcd.JobStatusResponse,
    ) {
        if (!removePendingReservation(pending.handle)) return
        runCatching { pending.listener.handleJobStatus(status) }
            .onFailure {
                FLog.w(
                    TAG,
                    "Pending reconciliation listener failed for %s: %s",
                    pending.operation,
                    it.message,
                )
            }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun handlePendingPastTtl(
        client: ProviderRcdClient,
        pending: PendingReservation,
        jobId: Int,
        now: Long,
    ) {
        if (!isPastTtl(pending, now)) return
        if (pending.beginStop()) {
            val stopped =
                try {
                    client.stopJob(jobId)
                } catch (e: Exception) {
                    FLog.w(TAG, "stopJob failed for pending %s: %s", pending.operation, e.message)
                    false
                }
            pending.finishStop(stopped)
            if (stopped && pending.sessionGeneration == gateway.generation) {
                dispatchTerminalIfFinished(client, pending, jobId)
            }
        }
        logUnreconcilablePending(pending, now)
    }

    private fun dispatchTerminalIfFinished(
        client: ProviderRcdClient,
        pending: PendingReservation,
        jobId: Int,
    ) {
        val stillTracked = synchronized(pendingLock) { pendingReservations[pending.handle] === pending }
        if (!stillTracked) return
        when (val lookup = lookupJobStatus(client, jobId)) {
            is JobStatusLookup.Status -> {
                if (lookup.status.finished && pending.sessionGeneration == gateway.generation) {
                    dispatchTerminalPending(pending, lookup.status)
                }
            }

            is JobStatusLookup.TerminalFailure -> {
                if (pending.sessionGeneration == gateway.generation) {
                    dispatchTerminalPending(pending, lookup.status)
                }
            }

            JobStatusLookup.TransientFailure -> {
                Unit
            }
        }
    }

    private fun isPastTtl(
        pending: PendingReservation,
        now: Long,
    ): Boolean = now - pending.startedMillis >= reservationTtlMillis

    private fun logUnreconcilablePending(
        pending: PendingReservation,
        now: Long,
    ) {
        if (!isPastTtl(pending, now)) return
        FLog.w(
            TAG,
            "Retaining reservation %s for %s (jobId=%s) after TTL: terminal status not confirmed",
            pending.shortId,
            pending.operation,
            pending.jobId,
        )
    }

    private fun noteMutationLocked(shortId: String): Long {
        val token = ++nextMutationToken
        mutationTokens[shortId] = token
        return token
    }

    private fun mutationTokensForTreeLocked(shortId: String): Map<String, Long> {
        val prefix = "$shortId/"
        return mutationTokens.filterKeys { it == shortId || it.startsWith(prefix) }.toMap()
    }

    private fun cleanupDeletedDocument(
        shortId: String,
        rooted: String,
        isDirectory: Boolean,
        deleteTokens: Map<String, Long>,
    ) {
        var removedIds: List<String> = emptyList()
        val stale =
            synchronized(createLock) {
                if (mutationTokensForTreeLocked(shortId) != deleteTokens) {
                    true
                } else {
                    if (isDirectory) {
                        var removed = listOf(shortId)
                        safely { removed = cache.removeTree(shortId) }
                        removedIds = removed.ifEmpty { listOf(shortId) }
                    } else {
                        safely { cache.remove(shortId) }
                        removedIds = listOf(shortId)
                    }
                    for (oldShortId in removedIds) {
                        val oldRooted =
                            runCatching { DocumentIds.getRootedDocumentId(oldShortId) }
                                .getOrDefault(rooted)
                        safely { permissions.revoke(oldRooted) }
                    }
                    mutationTokens.keys.removeIf { it == shortId || it.startsWith("$shortId/") }
                    false
                }
            }
        if (stale) {
            FLog.w(TAG, "deleteDocument: skipping stale cleanup for %s", rooted)
            return
        }
        for (oldShortId in removedIds) {
            val oldRooted =
                runCatching { DocumentIds.getRootedDocumentId(oldShortId) }
                    .getOrDefault(rooted)
            safely { notifier.notifyDocument(oldRooted) }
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
            if (reconcileTerminal(lock, client, jobId, handler, stopWaitMillis)) {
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
            if (statusSubmitted) return lock.await(0)
            if (jobId != null) {
                val terminalStatus =
                    when (val lookup = lookupJobStatus(client, jobId)) {
                        is JobStatusLookup.Status -> lookup.status.takeIf { it.finished }
                        is JobStatusLookup.TerminalFailure -> lookup.status
                        JobStatusLookup.TransientFailure -> null
                    }
                if (terminalStatus != null) {
                    statusSubmitted = true
                    handler.handleJobStatus(terminalStatus)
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
        const val DEFAULT_RESERVATION_TTL_MS = 5 * 60 * 1_000L
    }
}
