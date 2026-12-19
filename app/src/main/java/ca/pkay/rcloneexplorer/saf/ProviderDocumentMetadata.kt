package ca.pkay.rcloneexplorer.saf

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.rclone.LocalStorageUnavailableException
import ca.pkay.rcloneexplorer.saf.ProviderDirectoryLoader.LoadError
import ca.pkay.rcloneexplorer.saf.ProviderDirectoryLoader.Snapshot
import ca.pkay.rcloneexplorer.util.FLog
import java.io.FileNotFoundException

private const val TAG = "VirtualContentProvider"

/** Resolves provider document ids and metadata through the remote catalog and directory loader. */
internal class ProviderDocumentMetadata(
    private val context: Context,
    private val remoteCatalog: ProviderRemoteCatalog,
    private val directoryLoader: ProviderDirectoryLoader,
    private val reloadCatalog: () -> Boolean,
) {
    fun rootedId(documentId: String): String =
        if (documentId == DocumentIds.ROOT_DOC_ID_VALUE) {
            documentId
        } else {
            DocumentIds.getRootedDocumentId(DocumentIds.getShortId(documentId))
        }

    fun directoryRequest(
        key: String,
        remoteItem: RemoteItem,
        logicalDirPath: String,
        notificationUri: Uri,
    ): ProviderDirectoryLoader.Request? {
        val listPath =
            if (RemoteItem.LOCAL == remoteItem.type) {
                val prefix = localRemotePathPrefixOrNull(remoteItem) ?: return null
                if (logicalDirPath.isEmpty()) prefix else logicalDirPath
            } else {
                logicalDirPath
            }
        return ProviderDirectoryLoader.Request(
            key = key,
            remoteName = remoteItem.name,
            path = listPath,
            notificationUri = notificationUri,
        )
    }

    fun isLocalStorageUnavailable(shortId: String): Boolean {
        val remoteItem = remoteCatalog.find(DocumentIds.getRemoteName(shortId)) ?: return false
        return RemoteItem.LOCAL == remoteItem.type && localRemotePathPrefixOrNull(remoteItem) == null
    }

    private fun localRemotePathPrefixOrNull(remoteItem: RemoteItem): String? =
        try {
            Rclone.getLocalRemotePathPrefix(remoteItem, context)
        } catch (e: LocalStorageUnavailableException) {
            FLog.e(TAG, "Managed local storage unavailable for '${remoteItem.name}'", e)
            null
        }

    fun requestMetadataSnapshot(
        rooted: String,
        shortId: String,
    ): Snapshot? {
        val remoteName = DocumentIds.getRemoteName(shortId)
        val remoteItem = remoteCatalog.find(remoteName) ?: return null
        val parentShort = DocumentIds.getCanonicalDocumentId(DocumentIds.getParent(shortId))
        val logicalDirPath = DocumentIds.getPathAfterColon(parentShort)
        val request =
            directoryRequest(
                parentShort,
                remoteItem,
                logicalDirPath,
                DocumentIds.buildUriFromId(rooted),
            )
        return if (request == null) {
            Snapshot.Failed(LoadError.LocalStorageUnavailable)
        } else {
            directoryLoader.query(request)
        }
    }

    fun findDocumentItem(
        shortId: String,
        cancellationSignal: CancellationSignal? = null,
    ): ListItem? {
        cancellationSignal?.throwIfCanceled()
        return directoryLoader.findItem(shortId)
            ?: resolveDocumentItem(shortId, cancellationSignal)
    }

    fun resolveDocumentItem(
        shortId: String,
        cancellationSignal: CancellationSignal? = null,
    ): ListItem? =
        canonicalIdOrNull(shortId)?.let { canonical ->
            cancellationSignal?.throwIfCanceled()
            metadataRequestForParent(canonical)?.let { request ->
                val snapshot =
                    directoryLoader.resolve(
                        request = request,
                        cancellationSignal = cancellationSignal,
                    )
                cancellationSignal?.throwIfCanceled()
                when (snapshot) {
                    is Snapshot.Ready -> {
                        directoryLoader.findItem(canonical)
                    }

                    else -> {
                        null
                    }
                }
            }
        }

    private fun metadataRequestForParent(canonical: String): ProviderDirectoryLoader.Request? {
        val remoteName = DocumentIds.getRemoteName(canonical)
        val remoteItem = findOrReloadRemote(remoteName)
        val parentShort = canonicalIdOrNull(DocumentIds.getParent(canonical))
        return if (remoteItem != null && parentShort != null) {
            directoryRequest(
                parentShort,
                remoteItem,
                DocumentIds.getPathAfterColon(parentShort),
                DocumentIds.buildUriFromId(DocumentIds.getRootedDocumentId(canonical)),
            )
        } else {
            null
        }
    }

    fun refreshDirectoryListing(directoryDocumentId: String): Boolean =
        canonicalIdOrNull(directoryDocumentId)?.let { canonical ->
            val remoteName = DocumentIds.getRemoteName(canonical)
            val remoteItem = findOrReloadRemote(remoteName)
            if (remoteItem == null) {
                false
            } else {
                val request =
                    directoryRequest(
                        canonical,
                        remoteItem,
                        DocumentIds.getPathAfterColon(canonical),
                        DocumentIds.buildUriFromId(DocumentIds.getRootedDocumentId(canonical)),
                    ) ?: return@let false
                directoryLoader.resolve(request) is Snapshot.Ready
            }
        } ?: false

    private fun findOrReloadRemote(remoteName: String): RemoteItem? {
        remoteCatalog.find(remoteName)?.let { return it }
        reloadCatalog()
        return remoteCatalog.find(remoteName)
    }
}

private fun canonicalIdOrNull(documentId: String): String? =
    runCatching { DocumentIds.getCanonicalDocumentId(documentId) }.getOrNull()

internal fun invalidDocumentId(
    documentId: String,
    cause: IllegalArgumentException,
): FileNotFoundException =
    FileNotFoundException("Invalid document id: $documentId").apply {
        initCause(cause)
    }
