package ca.pkay.rcloneexplorer

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import androidx.annotation.VisibleForTesting
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.rclone.LocalStorageUnavailableException
import ca.pkay.rcloneexplorer.saf.DocumentCursors
import ca.pkay.rcloneexplorer.saf.DocumentIds
import ca.pkay.rcloneexplorer.saf.DocumentNotifier
import ca.pkay.rcloneexplorer.saf.DocumentPermissionManager
import ca.pkay.rcloneexplorer.saf.DocumentRowFactory
import ca.pkay.rcloneexplorer.saf.DocumentSorting
import ca.pkay.rcloneexplorer.saf.PipeTransfer
import ca.pkay.rcloneexplorer.saf.ProviderDirectoryLoader
import ca.pkay.rcloneexplorer.saf.ProviderDirectoryLoader.LoadError
import ca.pkay.rcloneexplorer.saf.ProviderDirectoryLoader.Snapshot
import ca.pkay.rcloneexplorer.saf.ProviderDocumentCache
import ca.pkay.rcloneexplorer.saf.ProviderDocumentOperations
import ca.pkay.rcloneexplorer.saf.ProviderPermissionEnvironment
import ca.pkay.rcloneexplorer.saf.ProviderRcdGateway
import ca.pkay.rcloneexplorer.saf.ProviderRemoteCatalog
import ca.pkay.rcloneexplorer.saf.RcdSession
import ca.pkay.rcloneexplorer.saf.RcdSessionGateway
import ca.pkay.rcloneexplorer.saf.SafPipeOpener
import ca.pkay.rcloneexplorer.saf.VirtualFileState
import ca.pkay.rcloneexplorer.util.FLog
import io.github.x0b.safdav.provider.SingleRootProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.util.HashSet

private const val TAG = "VirtualContentProvider"
private const val ROOT_ID = DocumentIds.ROOT_ID
private const val ROOT_DOC_ID_VALUE = DocumentIds.ROOT_DOC_ID_VALUE
private const val ROOT_DOC_PREFIX_VALUE = DocumentIds.ROOT_DOC_PREFIX_VALUE

private val DEFAULT_ROOT_PROJECTION =
    arrayOf(
        Root.COLUMN_ROOT_ID,
        Root.COLUMN_ICON,
        Root.COLUMN_TITLE,
        Root.COLUMN_FLAGS,
        Root.COLUMN_DOCUMENT_ID,
    )

internal typealias ProviderOperationsFactory = (
    ProviderRcdGateway,
    ProviderDocumentCache,
    DocumentPermissionManager,
    DocumentNotifier,
) -> ProviderDocumentOperations

@Suppress("LongParameterList")
internal class ProviderTestOverrides(
    val gateway: ProviderRcdGateway? = null,
    val catalog: ProviderRemoteCatalog? = null,
    val state: VirtualFileState? = null,
    val scope: CoroutineScope? = null,
    val download: ((String) -> InputStream)? = null,
    val upload: ((String) -> OutputStream)? = null,
    val operationsFactory: ProviderOperationsFactory? = null,
)

// Beta quality notes
//
// - Most clients don't supply a projection or retrieve the results by column
//   name. This class was largely tested against such clients and may thus not
//   perform to documentation when tested against clients that rely on
//   projection ordering (e.g. TotalCommander)
//
// - The default client has a timeout of <10 seconds. This means that
//   operations taking longer than that (moves, copy, etc.) will be continued
//   in background. There is currently no background killer protection, so if
//   you run on a low ram device, long running operations may fail randomly.
//
// - The content provider relies on the new RCD service, which is much less
//   tested than the previous rclone.
//
// - Some functionality is not yet implemented (web links, recents) or only
//   partially implemented (pretendLocal)
class VirtualContentProvider : SingleRootProvider(ROOT_ID, ROOT_DOC_ID_VALUE) {
    private lateinit var providerScope: CoroutineScope

    @VisibleForTesting
    internal var testOverrides: ProviderTestOverrides? = null

    private lateinit var remoteState: VirtualFileState
    private lateinit var rclone: Rclone
    private lateinit var downloadToPipe: (String) -> InputStream
    private lateinit var uploadFromPipe: (String) -> OutputStream
    private lateinit var preferences: SharedPreferences
    private lateinit var configFile: File
    private lateinit var rcdSession: RcdSession
    private lateinit var rcdGateway: ProviderRcdGateway
    private lateinit var remoteCatalog: ProviderRemoteCatalog
    private lateinit var directoryLoader: ProviderDirectoryLoader
    private lateinit var rowFactory: DocumentRowFactory
    private lateinit var notifier: DocumentNotifier
    private lateinit var permissions: DocumentPermissionManager
    private lateinit var operations: ProviderDocumentOperations
    private lateinit var pipeTransfer: PipeTransfer
    private lateinit var pipeOpener: SafPipeOpener

    private fun background(action: () -> Unit) {
        providerScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FLog.e(TAG, "Provider refresh failed", e)
            }
        }
    }

    override fun shutdown() {
        if (::providerScope.isInitialized) providerScope.cancel()
        if (::rcdSession.isInitialized) rcdSession.shutdown()
        super.shutdown()
    }

    override fun attachInfo(
        context: Context,
        info: ProviderInfo,
    ) {
        super.attachInfo(context, info)
        val overrides = testOverrides
        providerScope =
            overrides?.scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
        rclone = context.appContainer.rclone
        downloadToPipe = overrides?.download ?: { id -> rclone.downloadToPipe(id) }
        uploadFromPipe = overrides?.upload ?: { id -> rclone.uploadFromPipe(id) }
        preferences = PreferenceManager.getDefaultSharedPreferences(context)
        configFile = File(context.filesDir.path + "/rclone.conf")
        remoteState = overrides?.state ?: VirtualFileState()
        rcdSession = RcdSession(context, preferences, providerScope)
        rcdGateway = overrides?.gateway ?: RcdSessionGateway(rcdSession)
        remoteCatalog = overrides?.catalog ?: ProviderRemoteCatalog(configFile) { rclone.remotes }
        notifier = DocumentNotifier { uri -> context.contentResolver.notifyChange(uri, null) }
        permissions = createPermissionManager(context)
        rowFactory = createRowFactory(context)
        directoryLoader = createDirectoryLoader()
        pipeTransfer = PipeTransfer(providerScope)
        pipeOpener = SafPipeOpener(pipeTransfer)
        val documentCache = createDocumentCache()
        operations =
            overrides?.operationsFactory?.invoke(rcdGateway, documentCache, permissions, notifier)
                ?: ProviderDocumentOperations(
                    gateway = rcdGateway,
                    cache = documentCache,
                    permissions = permissions,
                    notifier = notifier,
                )
        background { reloadCatalog() }
    }

    private fun createPermissionManager(context: Context): DocumentPermissionManager =
        DocumentPermissionManager(
            ProviderPermissionEnvironment(
                context = context,
                preferences = preferences,
                grantAllKey = context.getString(R.string.pref_key_vcp_grant_all),
                callingPackageProvider = { getCallingPackage() },
                revokePermission = {
                    this@VirtualContentProvider.revokeDocumentPermission(it)
                },
            ),
        )

    private fun createRowFactory(context: Context): DocumentRowFactory =
        DocumentRowFactory(
            defaultDocumentProjection = DEFAULT_DOCUMENT_PROJECTION,
            renamedRemotes = {
                preferences.getStringSet(
                    context.getString(R.string.pref_key_renamed_remotes),
                    HashSet(),
                ) ?: emptySet()
            },
            renamedDisplayName = { remote ->
                preferences.getString(
                    context.getString(R.string.pref_key_renamed_remote_prefix, remote.name),
                    remote.name,
                )
            },
        )

    private fun createDirectoryLoader(): ProviderDirectoryLoader =
        ProviderDirectoryLoader(
            gateway = rcdGateway,
            state = remoteState,
            scope = providerScope,
        ) { update ->
            if (update.error != null && update.hadCachedItems) {
                FLog.w(TAG, "Directory refresh failed for %s: %s", update.key, update.error)
            }
            for (uri in update.notificationUris) {
                runCatching { notifier.notifyUri(uri) }
            }
        }

    private fun createDocumentCache(): ProviderDocumentCache =
        object : ProviderDocumentCache {
            override fun findItem(shortDocumentId: String): ListItem? = directoryLoader.findItem(shortDocumentId)

            override fun resolveItem(shortDocumentId: String): ListItem? = resolveDocumentItem(shortDocumentId)

            override fun refreshDirectory(directoryDocumentId: String): Boolean =
                refreshDirectoryListing(directoryDocumentId)

            override fun putSticky(
                shortDocumentId: String,
                item: ListItem,
            ) {
                directoryLoader.putSticky(shortDocumentId, item)
            }

            override fun remove(shortDocumentId: String) {
                directoryLoader.removeItem(shortDocumentId)
            }

            override fun removeTree(shortDocumentId: String): List<String> = directoryLoader.removeItem(shortDocumentId)
        }

    override fun onLowMemory() {
        directoryLoader.clearCache()
        val remaining = remoteState.getStickies()
        if (remaining.size > 0) {
            FLog.w(TAG, "Device is running low on memory, losing changes if killed")
        }
    }

    // Required for OPEN_DOCUMENT_TREE
    override fun isChildDocument(
        parentDocumentId: String,
        documentId: String,
    ): Boolean = documentId.startsWith(parentDocumentId.trimEnd('/') + "/")

    // Called when documents-ui is launched
    override fun queryRoots(projection: Array<String>?): Cursor {
        FLog.v(TAG, "queryRoots: root document requested")
        val context = getContext()!!
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val vcpEnabled =
            sharedPreferences.getBoolean(context.getString(R.string.pref_key_enable_vcp), false)
        val pretendLocal =
            sharedPreferences.getBoolean(context.getString(R.string.pref_key_vcp_declare_local), true)
        var flags =
            Root.FLAG_SUPPORTS_IS_CHILD or
                Root.FLAG_SUPPORTS_SEARCH
        if (pretendLocal) {
            flags = flags or Root.FLAG_LOCAL_ONLY
        }
        if (!vcpEnabled) {
            FLog.v(TAG, "queryRoots: VCP disabled")
            return MatrixCursor(DEFAULT_ROOT_PROJECTION)
        }
        rcdGateway.notifyUseIfReady()
        val wasInitialized = remoteCatalog.isInitialized
        background {
            val changed = reloadCatalog()
            if (!wasInitialized || changed) {
                FLog.v(TAG, "queryRoots: notify remote data change")
                notifier.notifyUri(DocumentIds.getRootUri())
            } else {
                FLog.v(TAG, "queryRoots: no remote data change")
            }
        }
        val size = remoteCatalog.remotes().size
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
        return buildRoot(R.mipmap.ic_launcher, R.string.app_name, summary, flags)
    }

    override fun queryDocument(
        documentId: String,
        projection: Array<String>?,
    ): Cursor {
        rcdGateway.notifyUseIfReady()
        permissions.grant(documentId)
        FLog.v(TAG, "queryDocument(): %s", documentId)
        val actualProjection = projection ?: DEFAULT_DOCUMENT_PROJECTION
        val rooted = rootedId(documentId)
        if (rooted == ROOT_DOC_ID) {
            val result = MatrixCursor(actualProjection)
            result.addRow(rowFactory.rootRow(actualProjection))
            return result
        }
        if (DocumentIds.isRemoteDocument(rooted)) {
            operations.reconcileStaleReservationsOnRead()
            val shortId = DocumentIds.getCanonicalDocumentId(rooted)
            val remoteName = DocumentIds.getRemoteName(shortId)
            return getRemotesAsCursor(actualProjection, remoteName)
        }
        val shortId = DocumentIds.getCanonicalDocumentId(rooted)
        if (!isLocalStorageUnavailable(shortId)) {
            operations.reconcileStaleReservationsOnRead()
        }
        val notificationUri = DocumentIds.buildUriFromId(rooted)
        val cached = directoryLoader.findItem(shortId)
        if (cached != null) {
            if (isLocalStorageUnavailable(shortId)) {
                return errorCursor(actualProjection, LoadError.LocalStorageUnavailable, notificationUri)
            }
            return cachedDocumentCursor(cached, shortId, actualProjection, documentId)
        }
        val snapshot = requestMetadataSnapshot(rooted, shortId)
        return when (snapshot) {
            is Snapshot.Ready -> {
                nullContentCursor(actualProjection, notificationUri)
            }

            Snapshot.Loading -> {
                loadingCursor(actualProjection, notificationUri)
            }

            is Snapshot.Failed -> {
                errorCursor(actualProjection, snapshot.error, notificationUri)
            }

            null -> {
                if (!remoteCatalog.isInitialized) {
                    reloadCatalogAsync(notificationUri) {
                        requestMetadataSnapshot(rooted, shortId)
                    }
                    loadingCursor(actualProjection, notificationUri)
                } else {
                    reloadCatalogAsync(notificationUri)
                    nullContentCursor(actualProjection, notificationUri)
                }
            }
        }
    }

    private fun cachedDocumentCursor(
        cached: ListItem,
        shortId: String,
        actualProjection: Array<String>,
        documentId: String,
    ): Cursor {
        val rowItem = withResolvedMimeType(cached)
        FLog.v(
            TAG,
            "queryDocument(%s): %s, %s, %s, %d",
            documentId,
            rowItem.path,
            rowItem.mimeType,
            rowItem.name,
            rowItem.lastModified,
        )
        val cursor = MatrixCursor(actualProjection)
        cursor.addRow(
            rowFactory.fileRow(rowItem, DocumentIds.getRootedDocumentId(shortId), actualProjection),
        )
        return cursor
    }

    private fun withResolvedMimeType(item: ListItem): ListItem {
        val path = item.path
        val mimeType = if (path != null) FileItem.getMimeType(item.mimeType, path) else null
        return if (mimeType == null || mimeType == item.mimeType) {
            item
        } else {
            ListItem().apply {
                this.path = item.path
                name = item.name
                this.mimeType = mimeType
                size = item.size
                lastModified = item.lastModified
                isDir = item.isDir
            }
        }
    }

    override fun querySearchDocuments(
        rootId: String,
        query: String,
        projection: Array<String>?,
    ): Cursor {
        val actualProjection = projection ?: DEFAULT_DOCUMENT_PROJECTION
        val cursor = MatrixCursor(actualProjection)
        val results = remoteState.search(query)
        for ((key, value) in results) {
            val item = value.item ?: continue
            cursor.addRow(rowFactory.fileRow(item, rootedId(key), actualProjection))
        }
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<String>?,
        sortOrder: String?,
    ): Cursor {
        FLog.v(TAG, "queryChildDocuments(): parent=%s", parentDocumentId)
        rcdGateway.notifyUseIfReady()
        if (null != sortOrder && sortOrder != "_display_name ASC") {
            FLog.w(TAG, "Specified sort order not supported, using default")
        }
        val rootedParent = rootedId(parentDocumentId)
        if (ROOT_DOC_ID == rootedParent) {
            operations.reconcileStaleReservationsOnRead()
            val actualProjection =
                if (null == projection) DEFAULT_REMOTE_PROJECTION else projection
            return getRemotesAsCursor(actualProjection, null)
        }
        val actualProjection =
            if (null == projection) DEFAULT_DOCUMENT_PROJECTION else projection
        return queryRemoteChildDocuments(rootedParent, actualProjection, sortOrder)
    }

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
        val remoteItem = remoteCatalog.find(remoteName)
        if (remoteItem == null) {
            reloadCatalogAsync(targetUri)
            if (!remoteCatalog.isInitialized) {
                return loadingCursor(actualProjection, targetUri)
            }
            throw IllegalArgumentException("Remote $remoteName does not exist")
        }
        val logicalDirPath = DocumentIds.getPathAfterColon(shortParentId)
        val request = directoryRequest(shortParentId, remoteItem, logicalDirPath, targetUri)
        return if (request == null) {
            errorCursor(actualProjection, LoadError.LocalStorageUnavailable, targetUri)
        } else {
            operations.reconcileStaleReservationsOnRead()
            when (val snapshot = directoryLoader.query(request)) {
                is Snapshot.Ready -> {
                    directoryCursor(actualProjection, snapshot.items, remoteName, sortOrder, targetUri)
                }

                Snapshot.Loading -> {
                    loadingCursor(actualProjection, targetUri)
                }

                is Snapshot.Failed -> {
                    errorCursor(actualProjection, snapshot.error, targetUri)
                }
            }
        }
    }

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String,
    ): String = operations.createDocument(parentDocumentId, mimeType, displayName)

    override fun renameDocument(
        documentId: String,
        displayName: String,
    ): String = operations.renameDocument(documentId, displayName)

    override fun deleteDocument(documentId: String) {
        operations.deleteDocument(documentId)
    }

    override fun copyDocument(
        rootedSrcDocId: String,
        rootedTargetParentDocId: String,
    ): String = operations.copyDocument(rootedSrcDocId, rootedTargetParentDocId)

    override fun moveDocument(
        rootedSrcDocId: String,
        sourceParentDocumentId: String,
        rootedTargetDocParentId: String,
    ): String = operations.moveDocument(rootedSrcDocId, rootedTargetDocParentId)

    override fun removeDocument(
        documentId: String,
        parentDocumentId: String,
    ) {
        operations.deleteDocument(documentId)
    }

    override fun getDocumentType(documentId: String): String? {
        val shortId =
            try {
                DocumentIds.getCanonicalDocumentId(rootedId(documentId))
            } catch (e: IllegalArgumentException) {
                throw invalidDocumentId(documentId, e)
            }
        val item = findDocumentItem(shortId) ?: throw FileNotFoundException("Document not found: $documentId")
        return item.mimeType
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        if (ROOT_DOC_ID == documentId) {
            throw FileNotFoundException()
        }
        val shortId =
            try {
                DocumentIds.getCanonicalDocumentId(rootedId(documentId))
            } catch (e: IllegalArgumentException) {
                throw invalidDocumentId(documentId, e)
            }
        signal?.throwIfCanceled()
        val document = findDocumentItem(shortId, signal)
        signal?.throwIfCanceled()
        if (document == null || document.isDir) {
            throw FileNotFoundException("Document not found: $documentId")
        }
        val cancellationSignal = signal ?: CancellationSignal()
        return when (mode) {
            "r" -> {
                pipeOpener.openRead(
                    { downloadToPipe(shortId) },
                    cancellationSignal,
                )
            }

            "w",
            "wt",
            -> {
                pipeOpener.openWrite(
                    { uploadFromPipe(shortId) },
                    cancellationSignal,
                )
            }

            else -> {
                throw UnsupportedOperationException()
            }
        }
    }

    override fun onCreate(): Boolean = true

    fun reloadRemotesIfRequired() {
        reloadCatalog()
    }

    @Synchronized
    private fun reloadCatalog(): Boolean {
        val generation = remoteCatalog.generation
        val changed = remoteCatalog.reloadIfRequired()
        val invalidated = remoteCatalog.generation != generation
        if (invalidated) {
            directoryLoader.clearCache()
        }
        return changed || invalidated
    }

    private fun rootedId(documentId: String): String =
        if (documentId == ROOT_DOC_ID_VALUE) {
            documentId
        } else {
            DocumentIds.getRootedDocumentId(DocumentIds.getShortId(documentId))
        }

    private fun directoryRequest(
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

    private fun isLocalStorageUnavailable(shortId: String): Boolean {
        val remoteItem = remoteCatalog.find(DocumentIds.getRemoteName(shortId)) ?: return false
        return RemoteItem.LOCAL == remoteItem.type && localRemotePathPrefixOrNull(remoteItem) == null
    }

    private fun localRemotePathPrefixOrNull(remoteItem: RemoteItem): String? =
        try {
            Rclone.getLocalRemotePathPrefix(remoteItem, getContext()!!)
        } catch (e: LocalStorageUnavailableException) {
            FLog.e(TAG, "Managed local storage unavailable for '${remoteItem.name}'", e)
            null
        }

    private fun requestMetadataSnapshot(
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

    private fun findDocumentItem(
        shortId: String,
        cancellationSignal: CancellationSignal? = null,
    ): ListItem? {
        cancellationSignal?.throwIfCanceled()
        return directoryLoader.findItem(shortId)
            ?: resolveDocumentItem(shortId, cancellationSignal)
    }

    private fun canonicalIdOrNull(documentId: String): String? =
        runCatching { DocumentIds.getCanonicalDocumentId(documentId) }.getOrNull()

    private fun resolveDocumentItem(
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

    private fun refreshDirectoryListing(directoryDocumentId: String): Boolean =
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

    private fun invalidDocumentId(
        documentId: String,
        cause: IllegalArgumentException,
    ): FileNotFoundException =
        FileNotFoundException("Invalid document id: $documentId").apply {
            initCause(cause)
        }

    private fun reloadCatalogAsync(
        notificationUri: Uri?,
        onReloaded: (() -> Unit)? = null,
    ) {
        val wasInitialized = remoteCatalog.isInitialized
        background {
            val changed = reloadCatalog()
            if (!wasInitialized || changed) {
                onReloaded?.invoke()
                notificationUri?.let { notifier.notifyUri(it) }
            }
        }
    }

    private fun directoryCursor(
        columns: Array<String>,
        items: List<ListItem>,
        remoteName: String,
        sortOrder: String?,
        notificationUri: Uri,
    ): Cursor {
        val context = getContext()!!
        val cursor = MatrixCursor(columns)
        cursor.setNotificationUri(context.contentResolver, notificationUri)
        for (item in items.sortedWith(DocumentSorting.comparator(sortOrder))) {
            val path = item.path ?: item.name ?: continue
            val shortId = DocumentIds.getItemDocumentId(remoteName, path)
            cursor.addRow(
                rowFactory.fileRow(item, DocumentIds.getRootedDocumentId(shortId), columns),
            )
        }
        return cursor
    }

    private fun loadingCursor(
        columns: Array<String>,
        notificationUri: Uri?,
    ): Cursor {
        val cursor = DocumentCursors.loading(columns)
        notificationUri?.let {
            cursor.setNotificationUri(getContext()!!.contentResolver, it)
        }
        return cursor
    }

    private fun nullContentCursor(
        columns: Array<String>,
        notificationUri: Uri? = null,
    ): Cursor {
        val context = getContext()!!
        val message = context.getString(R.string.virtual_content_provider_null_content)
        val cursor = DocumentCursors.error(columns, message, message)
        notificationUri?.let {
            cursor.setNotificationUri(context.contentResolver, it)
        }
        return cursor
    }

    private fun errorCursor(
        columns: Array<String>,
        error: LoadError,
        notificationUri: Uri?,
    ): Cursor {
        val context = getContext()!!
        val message =
            when (error) {
                LoadError.ServiceUnavailable -> {
                    context.getString(R.string.virtual_content_provider_service_error)
                }

                LoadError.NullContent -> {
                    context.getString(R.string.virtual_content_provider_null_content)
                }

                LoadError.LocalStorageUnavailable -> {
                    context.getString(R.string.local_storage_unavailable)
                }

                is LoadError.Rcd -> {
                    context.getString(
                        R.string.virtual_content_provider_exception_error,
                        error.message ?: "unknown error",
                    )
                }

                is LoadError.Unexpected -> {
                    context.getString(
                        R.string.virtual_content_provider_exception_error,
                        error.message ?: "unknown error",
                    )
                }

                LoadError.Cancelled -> {
                    context.getString(
                        R.string.virtual_content_provider_exception_error,
                        "cancelled",
                    )
                }
            }
        val info =
            if (error == LoadError.NullContent || error == LoadError.LocalStorageUnavailable) {
                message
            } else {
                context.getString(R.string.virtual_content_provider_exception_advice)
            }
        val cursor = DocumentCursors.error(columns, message, info)
        notificationUri?.let {
            cursor.setNotificationUri(context.contentResolver, it)
        }
        return cursor
    }

    private fun getRemotesAsCursor(
        projection: Array<String>,
        remoteName: String?,
    ): Cursor {
        val context = getContext()!!
        rcdGateway.notifyUseIfReady()
        val notificationUri =
            if (null != remoteName) buildUriFromRemote(remoteName) else buildRemotesUri()
        val wasInitialized = remoteCatalog.isInitialized
        background {
            val changed = reloadCatalog()
            if (!wasInitialized || changed) {
                notifier.notifyUri(notificationUri)
            }
        }
        val remotes = remoteCatalog.remotes()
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
        const val ROOT_DOC_ID = ROOT_DOC_ID_VALUE
        const val ROOT_DOC_PREFIX = ROOT_DOC_PREFIX_VALUE

        @JvmStatic
        @VisibleForTesting
        fun getRemoteName(documentId: String): String = DocumentIds.getRemoteName(documentId)

        @JvmStatic
        fun getChildName(documentId: String): String = DocumentIds.getChildName(documentId)

        @JvmStatic
        @VisibleForTesting
        fun getParent(documentId: String): String = DocumentIds.getParent(documentId)

        @JvmStatic
        @VisibleForTesting
        fun getTargetDocumentId(
            srcDocumentId: String,
            targetParentDocId: String,
        ): String {
            try {
                return DocumentIds.getTargetDocumentId(srcDocumentId, targetParentDocId)
            } catch (e: DocumentIds.DocumentIdException) {
                throw DocumentIdException()
            }
        }

        @JvmStatic
        @VisibleForTesting
        fun getTargetByChild(
            parentDocId: String,
            childName: String,
        ): String = DocumentIds.getTargetByChild(parentDocId, childName)

        @JvmStatic
        @VisibleForTesting
        fun getRclonePath(documentId: String): String = DocumentIds.getRclonePath(documentId)

        @JvmStatic
        @VisibleForTesting
        fun getNoRootId(rootedDocumentId: String): String = DocumentIds.getNoRootId(rootedDocumentId)

        @JvmStatic
        @VisibleForTesting
        fun getRootedDocumentId(unrootedDocumentId: String): String =
            DocumentIds.getRootedDocumentId(unrootedDocumentId)

        @JvmStatic
        @VisibleForTesting
        fun getShortId(documentIdMaybeMalformed: String): String = DocumentIds.getShortId(documentIdMaybeMalformed)

        @JvmStatic
        @VisibleForTesting
        fun isRemoteDocument(rootedDocumentId: String): Boolean = DocumentIds.isRemoteDocument(rootedDocumentId)

        @JvmStatic
        @VisibleForTesting
        fun buildUriFromId(rootedId: String): Uri = DocumentIds.buildUriFromId(rootedId)

        @JvmStatic
        @VisibleForTesting
        fun buildUriFromRemote(remoteName: String): Uri = DocumentIds.buildUriFromRemote(remoteName)

        @JvmStatic
        @VisibleForTesting
        fun buildRemotesUri(): Uri = DocumentIds.buildRemotesUri()

        @JvmStatic
        fun getRootUri(): Uri = DocumentIds.getRootUri()

        @JvmStatic
        @VisibleForTesting
        fun getRelativeItemPath(path: String): String = DocumentIds.getRelativeItemPath(path)
    }

    @VisibleForTesting
    class DocumentIdException : RuntimeException()
}
