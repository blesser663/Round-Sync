package ca.pkay.rcloneexplorer

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import androidx.annotation.VisibleForTesting
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.saf.DocumentIds
import ca.pkay.rcloneexplorer.saf.DocumentNotifier
import ca.pkay.rcloneexplorer.saf.DocumentPermissionManager
import ca.pkay.rcloneexplorer.saf.DocumentRowFactory
import ca.pkay.rcloneexplorer.saf.PipeTransfer
import ca.pkay.rcloneexplorer.saf.ProviderCatalogRefresher
import ca.pkay.rcloneexplorer.saf.ProviderCursorFactory
import ca.pkay.rcloneexplorer.saf.ProviderDirectoryLoader
import ca.pkay.rcloneexplorer.saf.ProviderDocumentCache
import ca.pkay.rcloneexplorer.saf.ProviderDocumentMetadata
import ca.pkay.rcloneexplorer.saf.ProviderDocumentOperations
import ca.pkay.rcloneexplorer.saf.ProviderPermissionEnvironment
import ca.pkay.rcloneexplorer.saf.ProviderProjections
import ca.pkay.rcloneexplorer.saf.ProviderQueryCoordinator
import ca.pkay.rcloneexplorer.saf.ProviderRcdGateway
import ca.pkay.rcloneexplorer.saf.ProviderRemoteCatalog
import ca.pkay.rcloneexplorer.saf.RcdSession
import ca.pkay.rcloneexplorer.saf.RcdSessionGateway
import ca.pkay.rcloneexplorer.saf.SafPipeOpener
import ca.pkay.rcloneexplorer.saf.VirtualFileState
import ca.pkay.rcloneexplorer.saf.invalidDocumentId
import ca.pkay.rcloneexplorer.util.FLog
import io.github.x0b.safdav.provider.SingleRootProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.util.HashSet

private const val TAG = "VirtualContentProvider"
private const val ROOT_ID = DocumentIds.ROOT_ID
private const val ROOT_DOC_ID_VALUE = DocumentIds.ROOT_DOC_ID_VALUE
private const val ROOT_DOC_PREFIX_VALUE = DocumentIds.ROOT_DOC_PREFIX_VALUE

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
    private lateinit var settingsStore: SettingsStore
    private lateinit var configFile: File
    private lateinit var rcdSession: RcdSession
    private lateinit var rcdGateway: ProviderRcdGateway
    private lateinit var remoteCatalog: ProviderRemoteCatalog
    private lateinit var directoryLoader: ProviderDirectoryLoader
    private lateinit var metadata: ProviderDocumentMetadata
    private lateinit var notifier: DocumentNotifier
    private lateinit var permissions: DocumentPermissionManager
    private lateinit var operations: ProviderDocumentOperations
    private lateinit var pipeTransfer: PipeTransfer
    private lateinit var pipeOpener: SafPipeOpener
    private lateinit var catalogRefresher: ProviderCatalogRefresher
    private lateinit var queryCoordinator: ProviderQueryCoordinator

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
        settingsStore = context.appContainer.settingsStore
        configFile = File(context.filesDir.path + "/rclone.conf")
        remoteState = overrides?.state ?: VirtualFileState()
        rcdSession = RcdSession(context, settingsStore, providerScope)
        rcdGateway = overrides?.gateway ?: RcdSessionGateway(rcdSession)
        remoteCatalog = overrides?.catalog ?: ProviderRemoteCatalog(configFile) { rclone.remotes }
        notifier = DocumentNotifier { uri -> context.contentResolver.notifyChange(uri, null) }
        permissions = createPermissionManager(context)
        val rowFactory = createRowFactory(context)
        val cursorFactory = ProviderCursorFactory(context, context.contentResolver, rowFactory)
        directoryLoader = createDirectoryLoader()
        catalogRefresher =
            ProviderCatalogRefresher(
                remoteCatalog = remoteCatalog,
                scope = providerScope,
                clearDirectoryCache = { directoryLoader.clearCache() },
                notifyUri = { uri -> notifier.notifyUri(uri) },
                onError = { error -> FLog.e(TAG, "Provider refresh failed", error) },
            )
        metadata =
            ProviderDocumentMetadata(
                context = context,
                remoteCatalog = remoteCatalog,
                directoryLoader = directoryLoader,
                reloadCatalog = { catalogRefresher.reload() },
            )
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
        queryCoordinator = createQueryCoordinator(context, cursorFactory, rowFactory)
        catalogRefresher.reloadOnBackground()
    }

    private fun createQueryCoordinator(
        context: Context,
        cursorFactory: ProviderCursorFactory,
        rowFactory: DocumentRowFactory,
    ): ProviderQueryCoordinator =
        ProviderQueryCoordinator(
            context = context,
            gateway = rcdGateway,
            catalog = remoteCatalog,
            catalogRefresher = catalogRefresher,
            metadata = metadata,
            directoryLoader = directoryLoader,
            permissions = permissions,
            cursorFactory = cursorFactory,
            rowFactory = rowFactory,
            state = remoteState,
            settings = { settingsStore.current() },
            reconcileReservations = { operations.reconcileStaleReservationsOnRead() },
            buildRootCursor = { summary, flags ->
                buildRoot(R.mipmap.ic_launcher, R.string.app_name, summary, flags)
            },
        )

    private fun createPermissionManager(context: Context): DocumentPermissionManager =
        DocumentPermissionManager(
            ProviderPermissionEnvironment(
                context = context,
                settingsStore = settingsStore,
                callingPackageProvider = { getCallingPackage() },
                revokePermission = {
                    this@VirtualContentProvider.revokeDocumentPermission(it)
                },
            ),
        )

    private fun createRowFactory(context: Context): DocumentRowFactory =
        DocumentRowFactory(
            defaultDocumentProjection = ProviderProjections.DOCUMENT,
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

            override fun resolveItem(shortDocumentId: String): ListItem? = metadata.resolveDocumentItem(shortDocumentId)

            override fun refreshDirectory(directoryDocumentId: String): Boolean =
                metadata.refreshDirectoryListing(directoryDocumentId)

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
    override fun queryRoots(projection: Array<String>?): Cursor = queryCoordinator.queryRoots()

    override fun queryDocument(
        documentId: String,
        projection: Array<String>?,
    ): Cursor = queryCoordinator.queryDocument(documentId, projection)

    override fun querySearchDocuments(
        rootId: String,
        query: String,
        projection: Array<String>?,
    ): Cursor = queryCoordinator.querySearchDocuments(query, projection)

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<String>?,
        sortOrder: String?,
    ): Cursor = queryCoordinator.queryChildDocuments(parentDocumentId, projection, sortOrder)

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
                DocumentIds.getCanonicalDocumentId(metadata.rootedId(documentId))
            } catch (e: IllegalArgumentException) {
                throw invalidDocumentId(documentId, e)
            }
        val item = metadata.findDocumentItem(shortId) ?: throw FileNotFoundException("Document not found: $documentId")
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
                DocumentIds.getCanonicalDocumentId(metadata.rootedId(documentId))
            } catch (e: IllegalArgumentException) {
                throw invalidDocumentId(documentId, e)
            }
        signal?.throwIfCanceled()
        val document = metadata.findDocumentItem(shortId, signal)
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
        catalogRefresher.reload()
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
