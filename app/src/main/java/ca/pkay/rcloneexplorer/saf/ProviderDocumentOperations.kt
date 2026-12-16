package ca.pkay.rcloneexplorer.saf

import android.provider.DocumentsContract.Document
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.util.FLog
import java.io.FileNotFoundException

private const val TAG = "VirtualContentProvider"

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
}

/** Implements SAF mutations using cached metadata and asynchronous rcd jobs. */
@Suppress("TooManyFunctions")
internal class ProviderDocumentOperations(
    private val gateway: ProviderRcdGateway,
    private val cache: ProviderDocumentCache,
    private val permissions: DocumentPermissionManager,
    private val notifier: DocumentNotifier,
    private val jobLockFactory: () -> RcdJobLock = { RcdJobLock() },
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
        val parentShortId = DocumentIds.getCanonicalDocumentId(parentDocumentId)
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
        var childName = safeName
        var documentId = DocumentIds.getTargetByChild(rootedParent, childName)
        var existing = cache.findItem(DocumentIds.getCanonicalDocumentId(documentId))
        var noConflictId = 2
        while (existing != null) {
            childName = "$safeName (${noConflictId++})"
            documentId = DocumentIds.getTargetByChild(rootedParent, childName)
            existing = cache.findItem(DocumentIds.getCanonicalDocumentId(documentId))
        }
        val shortId = DocumentIds.getCanonicalDocumentId(documentId)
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
        val rooted = rootedId(documentId)
        if (isRemoteDocument(rooted)) {
            notFound()
        }
        val shortId = DocumentIds.getCanonicalDocumentId(rooted)
        val remoteName = DocumentIds.getRemoteName(shortId)
        val srcPath = DocumentIds.getRclonePath(shortId)
        val targetDocId = DocumentIds.getTargetByChild(DocumentIds.getParent(rooted), displayName)
        val dstPath = DocumentIds.getRclonePath(targetDocId)
        val client = gateway.acquire() ?: notFound()
        val lock = jobLockFactory()
        val listener =
            lock.listener { status ->
                safely {
                    FLog.v(TAG, "rename finished with: %s at %d", status.success, status.endTime)
                }
                if (status.success) {
                    safely { cache.remove(shortId) }
                    safely { notifier.notifyDocument(rooted) }
                    safely { notifier.notifyDocument(targetDocId) }
                } else {
                    safely {
                        FLog.w(TAG, "renameDocument: failed to rename %s to %s", srcPath, dstPath)
                    }
                }
            }
        try {
            client.moveFile(remoteName, srcPath, remoteName, dstPath, listener)
            lock.awaitOrThrow("renameDocument")
            return targetDocId
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "RCD move failure", e)
            notFound(e)
        }
    }

    fun deleteDocument(rawDocumentId: String) {
        val rooted = rootedId(rawDocumentId)
        if (isRemoteDocument(rooted)) {
            FLog.e(TAG, "deleteDocument: deleting remotes not supported")
            failUnsupported()
        }
        val shortId = DocumentIds.getCanonicalDocumentId(rooted)
        val remoteName = DocumentIds.getRemoteName(shortId)
        val document = cache.findItem(shortId) ?: cache.resolveItem(shortId) ?: notFound()
        val client = gateway.acquire() ?: notFound()
        val lock = jobLockFactory()
        val listener =
            lock.listener { status ->
                safely { FLog.v(TAG, "deleteDocument/onFinish(): success=%s", status.success) }
                if (status.success) {
                    safely { cache.remove(shortId) }
                    safely { permissions.revoke(rooted) }
                    safely { notifier.notifyDocument(rooted) }
                } else {
                    safely { FLog.w(TAG, "deleteDocument failed: %s", status.error) }
                }
            }
        try {
            val path = document.path ?: notFound()
            if (document.isDir) {
                client.purge(remoteName, path, listener)
            } else {
                client.deleteFile(remoteName, path, listener)
            }
            lock.awaitOrThrow("deleteDocument")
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
        if (isRemoteDocument(srcRooted)) {
            notFound()
        }
        val sourceShortId = DocumentIds.getCanonicalDocumentId(srcRooted)
        val targetParentShortId = DocumentIds.getCanonicalDocumentId(rootedTargetParentDocId)
        val document = cache.findItem(sourceShortId) ?: cache.resolveItem(sourceShortId) ?: notFound()
        val srcPath = DocumentIds.getRcloneFullPath(sourceShortId)
        val srcRemoteName = DocumentIds.getRemoteName(sourceShortId)
        val targetDocumentId =
            DocumentIds.getTargetDocumentId(sourceShortId, targetParentShortId)
        val dstFullPath = DocumentIds.getRcloneFullPath(targetDocumentId)
        val dstPath = DocumentIds.getRclonePath(targetDocumentId)
        val dstRemoteName = DocumentIds.getRemoteName(targetDocumentId)
        val client = gateway.acquire() ?: notFound()
        val lock = jobLockFactory()
        val listener =
            lock.listener { status ->
                safely { FLog.v(TAG, "copyDocument/onFinish(): success=%s", status.success) }
                if (status.success) {
                    safely { notifier.notifyDocument(targetDocumentId) }
                } else {
                    safely { FLog.w(TAG, "copyDocument failed: %s", status.error) }
                }
            }
        try {
            if (document.isDir) {
                client.copy(srcPath, dstFullPath, listener)
            } else {
                client.copyFile(
                    srcRemoteName,
                    document.path ?: notFound(),
                    dstRemoteName,
                    dstPath,
                    listener,
                )
            }
            lock.awaitOrThrow("copyDocument")
            return DocumentIds.getRootedDocumentId(targetDocumentId)
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "copyDocument() failed", e)
            notFound(e)
        }
    }

    fun moveDocument(
        rootedSrcDocId: String,
        rootedTargetDocParentId: String,
    ): String {
        val srcRooted = rootedId(rootedSrcDocId)
        if (isRemoteDocument(srcRooted)) {
            notFound()
        }
        val sourceShortId = DocumentIds.getCanonicalDocumentId(srcRooted)
        val targetParentShortId = DocumentIds.getCanonicalDocumentId(rootedTargetDocParentId)
        val document = cache.findItem(sourceShortId) ?: cache.resolveItem(sourceShortId) ?: notFound()
        val targetDocumentId =
            DocumentIds.getTargetDocumentId(sourceShortId, targetParentShortId)
        val client = gateway.acquire() ?: notFound()
        val lock = jobLockFactory()
        val listener =
            lock.listener { status ->
                safely {
                    FLog.v(TAG, "move finished with: %s at %d", status.success, status.endTime)
                }
                if (status.success) {
                    safely { cache.remove(sourceShortId) }
                    safely { permissions.revoke(srcRooted) }
                    safely { notifier.notifyDocument(srcRooted) }
                    safely { notifier.notifyDocument(targetDocumentId) }
                } else {
                    safely { FLog.w(TAG, "moveDocument failed: %s", status.error) }
                }
            }
        try {
            if (document.isDir) {
                val srcFs = DocumentIds.getRcloneFullPath(sourceShortId)
                val dstFs = DocumentIds.getRcloneFullPath(targetDocumentId)
                client.move(srcFs, dstFs, listener)
            } else {
                client.moveFile(
                    DocumentIds.getRemoteName(sourceShortId),
                    DocumentIds.getRclonePath(sourceShortId),
                    DocumentIds.getRemoteName(targetDocumentId),
                    DocumentIds.getRclonePath(targetDocumentId),
                    listener,
                )
            }
            lock.awaitOrThrow("moveDocument")
            return DocumentIds.getRootedDocumentId(targetDocumentId)
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "moveDocument() failed", e)
            notFound(e)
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

    private fun notFound(cause: Throwable? = null): Nothing {
        val error = FileNotFoundException(cause?.message ?: "Document not found")
        if (cause != null) {
            error.initCause(cause)
        }
        throw error
    }

    private fun failUnsupported(): Nothing = throw UnsupportedOperationException("Remote documents cannot be mutated")

    @Suppress("TooGenericExceptionCaught")
    private inline fun safely(action: () -> Unit) {
        try {
            action()
        } catch (e: Exception) {
            runCatching { FLog.e(TAG, "Provider operation callback failed", e) }
        }
    }

    private fun isRemoteDocument(rootedDocumentId: String): Boolean = DocumentIds.isRemoteDocument(rootedDocumentId)
}
