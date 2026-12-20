package ca.pkay.rcloneexplorer.saf

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract.Root
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.saf.ProviderDirectoryLoader.LoadError
import ca.pkay.rcloneexplorer.saf.ProviderDirectoryLoader.Snapshot
import ca.pkay.rcloneexplorer.util.FLog

/** Owns SAF query routing, cursor construction and remote catalog refresh coordination. */
@Suppress("LongParameterList")
internal class ProviderQueryCoordinator(
    private val context: Context,
    private val gateway: ProviderRcdGateway,
    private val catalog: ProviderRemoteCatalog,
    private val catalogRefresher: ProviderCatalogRefresher,
    private val metadata: ProviderDocumentMetadata,
    private val directoryLoader: ProviderDirectoryLoader,
    private val permissions: DocumentPermissionManager,
    private val cursorFactory: ProviderCursorFactory,
    private val rowFactory: DocumentRowFactory,
    private val state: VirtualFileState,
    private val settings: () -> SettingsSnapshot,
    private val reconcileReservations: () -> Unit,
    private val buildRootCursor: (String, Int) -> Cursor,
) {
    fun queryRoots(): Cursor {
        FLog.v(TAG, "queryRoots: root document requested")
        val vcpSettings = settings()
        var flags =
            Root.FLAG_SUPPORTS_IS_CHILD or
                Root.FLAG_SUPPORTS_SEARCH
        if (vcpSettings.vcpDeclareLocal) {
            flags = flags or Root.FLAG_LOCAL_ONLY
        }
        if (!vcpSettings.enableVcp) {
            FLog.v(TAG, "queryRoots: VCP disabled")
            return MatrixCursor(ProviderProjections.ROOT)
        }
        gateway.notifyUseIfReady()
        val wasInitialized = catalogRefresher.refreshRoots(DocumentIds.getRootUri())
        val size = catalog.remotes().size
        val summary =
            if (wasInitialized) {
                context.resources.getQuantityString(
                    R.plurals.virtual_content_provider_summary,
                    size,
                    size,
                )
            } else {
                context.getString(R.string.loading)
            }
        return buildRootCursor(summary, flags)
    }

    @Suppress("ReturnCount")
    fun queryDocument(
        documentId: String,
        projection: Array<String>?,
    ): Cursor {
        gateway.notifyUseIfReady()
        permissions.grant(documentId)
        FLog.v(TAG, "queryDocument(): %s", documentId)
        val actualProjection = projection ?: ProviderProjections.DOCUMENT
        val rooted = metadata.rootedId(documentId)
        if (rooted == DocumentIds.ROOT_DOC_ID_VALUE) {
            val result = MatrixCursor(actualProjection)
            result.addRow(rowFactory.rootRow(actualProjection))
            return result
        }
        if (DocumentIds.isRemoteDocument(rooted)) {
            reconcileReservations()
            val shortId = DocumentIds.getCanonicalDocumentId(rooted)
            return getRemotesAsCursor(actualProjection, DocumentIds.getRemoteName(shortId))
        }
        val shortId = DocumentIds.getCanonicalDocumentId(rooted)
        if (!metadata.isLocalStorageUnavailable(shortId)) {
            reconcileReservations()
        }
        val notificationUri = DocumentIds.buildUriFromId(rooted)
        val cached = directoryLoader.findItem(shortId)
        if (cached != null) {
            return if (metadata.isLocalStorageUnavailable(shortId)) {
                cursorFactory.errorCursor(
                    actualProjection,
                    LoadError.LocalStorageUnavailable,
                    notificationUri,
                )
            } else {
                cursorFactory.cachedDocumentCursor(cached, shortId, actualProjection, documentId)
            }
        }
        return unresolvedDocumentCursor(rooted, shortId, actualProjection, notificationUri)
    }

    private fun unresolvedDocumentCursor(
        rooted: String,
        shortId: String,
        actualProjection: Array<String>,
        notificationUri: Uri,
    ): Cursor =
        when (val snapshot = metadata.requestMetadataSnapshot(rooted, shortId)) {
            is Snapshot.Ready -> {
                cursorFactory.nullContentCursor(actualProjection, notificationUri)
            }

            Snapshot.Loading -> {
                cursorFactory.loadingCursor(actualProjection, notificationUri)
            }

            is Snapshot.Failed -> {
                cursorFactory.errorCursor(actualProjection, snapshot.error, notificationUri)
            }

            null -> {
                unresolvedMissingRemoteCursor(rooted, shortId, actualProjection, notificationUri)
            }
        }

    private fun unresolvedMissingRemoteCursor(
        rooted: String,
        shortId: String,
        actualProjection: Array<String>,
        notificationUri: Uri,
    ): Cursor {
        if (!catalog.isInitialized) {
            catalogRefresher.refreshAsync(notificationUri) {
                metadata.requestMetadataSnapshot(rooted, shortId)
            }
            return cursorFactory.loadingCursor(actualProjection, notificationUri)
        }
        catalogRefresher.refreshAsync(notificationUri)
        return cursorFactory.nullContentCursor(actualProjection, notificationUri)
    }

    fun querySearchDocuments(
        query: String,
        projection: Array<String>?,
    ): Cursor {
        val actualProjection = projection ?: ProviderProjections.DOCUMENT
        val cursor = MatrixCursor(actualProjection)
        val results = state.search(query)
        for ((key, value) in results) {
            val item = value.item ?: continue
            cursor.addRow(rowFactory.fileRow(item, metadata.rootedId(key), actualProjection))
        }
        return cursor
    }

    fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<String>?,
        sortOrder: String?,
    ): Cursor {
        FLog.v(TAG, "queryChildDocuments(): parent=%s", parentDocumentId)
        gateway.notifyUseIfReady()
        if (null != sortOrder && sortOrder != "_display_name ASC") {
            FLog.w(TAG, "Specified sort order not supported, using default")
        }
        val rootedParent = metadata.rootedId(parentDocumentId)
        if (DocumentIds.ROOT_DOC_ID_VALUE == rootedParent) {
            reconcileReservations()
            val actualProjection =
                if (null == projection) ProviderProjections.REMOTE else projection
            return getRemotesAsCursor(actualProjection, null)
        }
        val actualProjection =
            if (null == projection) ProviderProjections.DOCUMENT else projection
        return queryRemoteChildDocuments(rootedParent, actualProjection, sortOrder)
    }

    @Suppress("UseRequire")
    private fun queryRemoteChildDocuments(
        rootedParent: String,
        actualProjection: Array<String>,
        sortOrder: String?,
    ): Cursor {
        val shortParentId =
            try {
                DocumentIds.getCanonicalDocumentId(rootedParent)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("Invalid parent document id", e)
            }
        val remoteName = DocumentIds.getRemoteName(shortParentId)
        val targetUri = DocumentIds.buildUriFromId(rootedParent)
        val remoteItem = catalog.find(remoteName)
        if (remoteItem == null) {
            catalogRefresher.refreshAsync(targetUri)
            if (!catalog.isInitialized) {
                return cursorFactory.loadingCursor(actualProjection, targetUri)
            }
            throw IllegalArgumentException("Remote $remoteName does not exist")
        }
        val logicalDirPath = DocumentIds.getPathAfterColon(shortParentId)
        val request = metadata.directoryRequest(shortParentId, remoteItem, logicalDirPath, targetUri)
        return if (request == null) {
            cursorFactory.errorCursor(
                actualProjection,
                LoadError.LocalStorageUnavailable,
                targetUri,
            )
        } else {
            reconcileReservations()
            when (val snapshot = directoryLoader.query(request)) {
                is Snapshot.Ready -> {
                    cursorFactory.directoryCursor(
                        actualProjection,
                        snapshot.items,
                        remoteName,
                        sortOrder,
                        targetUri,
                    )
                }

                Snapshot.Loading -> {
                    cursorFactory.loadingCursor(actualProjection, targetUri)
                }

                is Snapshot.Failed -> {
                    cursorFactory.errorCursor(actualProjection, snapshot.error, targetUri)
                }
            }
        }
    }

    private fun getRemotesAsCursor(
        projection: Array<String>,
        remoteName: String?,
    ): Cursor {
        gateway.notifyUseIfReady()
        val notificationUri =
            if (null != remoteName) {
                DocumentIds.buildUriFromRemote(remoteName)
            } else {
                DocumentIds.buildRemotesUri()
            }
        catalogRefresher.refreshAsync(notificationUri)
        val remotes = catalog.remotes()
        if (remotes.isEmpty()) {
            FLog.d(TAG, "getRemotesAsCursor: No remotes, returning empty cursor")
            val cursor =
                DocumentCursors.info(
                    projection,
                    context.getString(R.string.virtual_content_provider_no_remotes),
                )
            cursor.setNotificationUri(context.contentResolver, notificationUri)
            return cursor
        }
        val cursor = MatrixCursor(projection)
        var cursorReturned = false
        try {
            cursor.setNotificationUri(context.contentResolver, notificationUri)
            rowFactory.addRemoteRows(cursor, projection, remotes.values, remoteName)
            FLog.d(TAG, "getRemotesAsCursor: Returning cursor with remotes")
            cursorReturned = true
            return cursor
        } finally {
            if (!cursorReturned) cursor.close()
        }
    }

    companion object {
        private const val TAG = "VirtualContentProvider"
    }
}
