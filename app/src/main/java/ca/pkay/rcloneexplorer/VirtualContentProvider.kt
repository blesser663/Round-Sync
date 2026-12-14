package ca.pkay.rcloneexplorer

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.UriPermission
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.system.ErrnoException
import android.system.OsConstants
import android.util.LruCache
import androidx.annotation.IntDef
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.Services.RcdService
import ca.pkay.rcloneexplorer.util.FLog
import io.github.x0b.safdav.provider.SingleRootProvider
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.ArrayList
import java.util.Arrays
import java.util.Collections
import java.util.Comparator
import java.util.HashMap
import java.util.HashSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java9.util.concurrent.CompletableFuture

private const val TAG = "VirtualContentProvider"
private const val ROOT_ID = "rclone"
private const val ROOT_DOC_ID_VALUE = "$ROOT_ID/remotes"
private const val ROOT_DOC_PREFIX_VALUE = "$ROOT_DOC_ID_VALUE/"

private const val STICKY = 1
private const val CACHED = 1 shl 1
private const val SOURCE_ITEM = 1 shl 2
private const val DESTINATION_ITEM = 1 shl 3
private const val LOCAL_WRITING = 1 shl 4

private val DEFAULT_ROOT_PROJECTION = arrayOf(
    Root.COLUMN_ROOT_ID,
    Root.COLUMN_ICON,
    Root.COLUMN_TITLE,
    Root.COLUMN_FLAGS,
    Root.COLUMN_DOCUMENT_ID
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

    @Volatile
    private var remotes: ConcurrentHashMap<String, RemoteItem>? = null

    @Volatile
    lateinit var asyncExc: Executor

    @Volatile
    private lateinit var fsCache: FsCache

    @Volatile
    private var configModifiedTimestamp = 0L

    private lateinit var remoteState: FsState
    private lateinit var rclone: Rclone
    private lateinit var preferences: SharedPreferences
    private lateinit var configFile: File
    private var rcd: RcloneRcd? = null
    private var rcdService: RcdService? = null

    @Volatile
    private var rcdAvailable = false

    private val connection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            FLog.d(TAG, "onServiceConnected: service connected")
            val binder = service as RcdService.RcdBinder
            val serviceInstance = binder.getService()
            rcdService = serviceInstance
            rcd = serviceInstance.getLocalRcd()
            rcdAvailable = true
            CompletableFuture.runAsync({ reloadRemotesIfRequired() }, asyncExc)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            FLog.d(TAG, "onServiceDisconnected: service disconnected")
            rcdAvailable = false
        }
    }

    @Synchronized
    private fun acquireRcd(): Boolean {
        val context = getContext()
        if (null == context) {
            return false
        }
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        if (!preferences.getBoolean(context.getString(R.string.pref_key_enable_vcp), false)) {
            return false
        }
        val rcd = rcd
        if (rcdAvailable && rcd!!.isAlive()) {
            return true
        }
        FLog.d(TAG, "acquireRcdService: connecting to RcdService")
        val appCtx = context.applicationContext
        val rcdService = rcdService
        if (rcdService != null && rcdService.isShutdown()) {
            FLog.d(TAG, "Removing old binding")
            appCtx.unbindService(connection)
        }
        startBindService(context)
        awaitRcdService()
        if (null != this.rcdService) {
            FLog.w(TAG, "acquireRcd: rcd not ready in time")
            return true
        }
        return false
    }

    private fun startBindService(context: Context) {
        val appCtx = context.applicationContext
        val startIntent = Intent(context, RcdService::class.java)
        appCtx.bindService(
            startIntent,
            connection,
            Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appCtx.startForegroundService(startIntent)
        } else {
            appCtx.startService(startIntent)
        }
    }

    private fun awaitRcdService() {
        var waitTime = 500L
        while (waitTime > 0 && null != rcdService) {
            FLog.d(TAG, "acquireRcd: waiting for service")
            val waitStart = System.nanoTime()
            try {
                Thread.sleep(100)
            } catch (ignored: InterruptedException) {
            }
            val actualWait = (System.nanoTime() - waitStart) / 1000000
            waitTime -= actualWait
        }
    }

    private fun initAsyncPool() {
        asyncExc = Executors.newFixedThreadPool(4)
    }

    override fun attachInfo(context: Context, info: ProviderInfo) {
        super.attachInfo(context, info)
        this.rclone = Rclone(context)
        this.preferences = PreferenceManager.getDefaultSharedPreferences(context)
        this.configFile = File(context.filesDir.path + "/rclone.conf")
        this.remotes = ConcurrentHashMap()
        this.remoteState = FsState()
        this.fsCache = FsCache(400000)
        initAsyncPool()
        CompletableFuture.runAsync({ reloadRemotesIfRequired() }, asyncExc)
    }

    override fun onLowMemory() {
        remoteState.clearCache()
        // todo: persist stickies to disk in case the provider is killed before
        //       they could be uploaded.
        val remaining = remoteState.getStickies()
        if (remaining.size > 0) {
            FLog.w(TAG, "Device is running low on memory, losing changes if killed")
        }
    }

    // Required for OPEN_DOCUMENT_TREE
    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        return documentId.startsWith(parentDocumentId)
    }

    override fun queryRecentDocuments(rootId: String, projection: Array<String>?): Cursor {
        // TODO: Track recents (DB required)
        return super.queryRecentDocuments(rootId, projection)
    }

    override fun createWebLinkIntent(documentId: String, options: Bundle?): IntentSender? {
        // TODO: rclone link adapter
        return super.createWebLinkIntent(documentId, options)
    }

    // Called when documents-ui is launched
    override fun queryRoots(projection: Array<String>?): Cursor {
        FLog.v(TAG, "queryRoots: root document requested")
        val context = getContext()!!
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val vcpEnabled =
            sharedPreferences.getBoolean(context.getString(R.string.pref_key_enable_vcp), false)
        val pretendLocal =
            sharedPreferences.getBoolean(context.getString(R.string.pref_key_vcp_declare_local), true)
        var flags = Root.FLAG_SUPPORTS_CREATE or
                Root.FLAG_SUPPORTS_IS_CHILD or
                Root.FLAG_SUPPORTS_SEARCH

        // Why would rclone declare itself to be a  strictly 'local'
        // in contrast to https://developer.android.com/reference/android/provider/DocumentsContract.Root.html#FLAG_LOCAL_ONLY ?
        // Because otherwise, we'll be filtered from apps such as google docs
        // without a good reason - in fact, google docs does not support any
        // other cloud storage for opening except google drive. This is not
        // just anti-competitive behavior, but outright user-hostile.
        // There is no technical reason for this - it works just fine when we
        // fake this. It will download the document, allow you to make edits,
        // and upload it afterwards without any problem.
        if (pretendLocal) {
            flags = flags or Root.FLAG_LOCAL_ONLY
        }
        val remotes = this.remotes
        if (!vcpEnabled) {
            FLog.v(TAG, "queryRoots: VCP disabled")
            return MatrixCursor(DEFAULT_ROOT_PROJECTION)
        } else if (null != remotes) {
            FLog.v(TAG, "queryRoots: VCP ready")
            val oldRemotes = HashSet(remotes.keys)
            CompletableFuture.runAsync({ acquireRcd() }, asyncExc).thenRunAsync({
                // Only notify if the data has actually changed, otherwise the
                // client(s) can get into loops.
                if (oldRemotes != remotes.keys) {
                    FLog.v(TAG, "queryRoots: notify remote data change")
                    context.contentResolver.notifyChange(getRootUri(), null)
                } else {
                    FLog.v(TAG, "queryRoots: no remote data change")
                }
            }, asyncExc)
            val size = remotes.size
            val summary = context.resources.getQuantityString(
                R.plurals.virtual_content_provider_summary, size, size
            )
            return buildRoot(R.mipmap.ic_launcher, R.string.app_name, summary, flags)
        } else {
            FLog.v(TAG, "queryRoots: VCP loading")
            CompletableFuture.runAsync({ acquireRcd() }, asyncExc).thenRunAsync({
                context.contentResolver.notifyChange(getRootUri(), null)
            }, asyncExc)
            val loading = context.getString(R.string.loading)
            return buildRoot(R.mipmap.ic_launcher, R.string.app_name, loading, flags)
        }
    }

    @SuppressLint("InlinedApi")
    private fun addRootDocProjectedRow(cursor: MatrixCursor) {
        val projection = cursor.columnNames
        val row = arrayOfNulls<Any>(projection.size)
        for (i in projection.indices) {
            val column = projection[i]
            row[i] = when (column) {
                Document.COLUMN_FLAGS ->
                    Document.FLAG_DIR_SUPPORTS_CREATE or Document.FLAG_SUPPORTS_DELETE or
                            Document.FLAG_SUPPORTS_COPY or Document.FLAG_SUPPORTS_MOVE or
                            Document.FLAG_SUPPORTS_RENAME or Document.FLAG_SUPPORTS_SETTINGS
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME -> ROOT_DOC_ID
                Document.COLUMN_MIME_TYPE -> Document.MIME_TYPE_DIR
                else -> null
            }
        }
        cursor.addRow(row)
    }

    override fun queryDocument(documentId: String, projection: Array<String>?): Cursor {
        val rcdService = rcdService
        if (rcdAvailable && rcdService != null) {
            rcdService.onNotifyUse()
        }
        grantPermission(documentId)
        FLog.v(TAG, "queryDocument(): %s", documentId)
        val actualProjection = projection ?: DEFAULT_DOCUMENT_PROJECTION
        // Return the current topmost level, e.g. rclone/remotes
        if (ROOT_DOC_ID == documentId) {
            return MatrixCursor(actualProjection).use { result ->
                addRootDocProjectedRow(result)
                result
            }
            // Return the level below, e.g. rclone/remotes/gdrive:
        } else if (isRemoteDocument(documentId)) {
            val remoteName = getRemoteName(getShortId(documentId))
            return getRemotesAsCursor(actualProjection, remoteName)
            // Return another level below, e.g. rclone/remotes/gdrive:/brochure.pdf
        } else {
            val cached = getFileItem(getShortId(documentId))
            val cursor: Cursor
            if (null != cached) {
                cached.mimeType = FileItem.getMimeType(cached.mimeType, cached.path!!)
                FLog.v(
                    TAG, "queryDocument(%s): %s, %s, %s, %d",
                    documentId, cached.path, cached.mimeType, cached.name, cached.lastModified
                )
                cursor = MatrixCursor(actualProjection)
                cursor.addRow(
                    getForProjection(cached, getRootedDocumentId(documentId), actualProjection)
                )
            } else {
                val bundle = Bundle()
                val context = getContext()!!
                bundle.putString(
                    DocumentsContract.EXTRA_ERROR,
                    context.getString(R.string.virtual_content_provider_null_content)
                )
                bundle.putString(
                    DocumentsContract.EXTRA_INFO,
                    context.getString(R.string.virtual_content_provider_null_content)
                )
                cursor = ExtrasMatrixCursor(actualProjection, bundle)
            }
            return cursor
        }
    }

    // Helper function to generate the root
    private fun addFileItemRow(cursor: MatrixCursor, documentId: String, item: ListItem) {
        val columnValues = arrayOf<Any?>(
            ROOT_DOC_ID + "/" + documentId,
            item.name,
            if (item.isDir) Document.MIME_TYPE_DIR else item.mimeType,
            getFlags(item),
            item.size,
            item.lastModified
        )
        val columnNames = cursor.columnNames
        if (Arrays.equals(DEFAULT_DOCUMENT_PROJECTION, columnNames)) {
            cursor.addRow(columnValues)
        } else {
            cursor.newRow()
                .add(Document.COLUMN_DOCUMENT_ID, columnValues[0])
                .add(Document.COLUMN_DISPLAY_NAME, columnValues[1])
                .add(Document.COLUMN_MIME_TYPE, columnValues[2])
                .add(Document.COLUMN_FLAGS, columnValues[3])
                .add(Document.COLUMN_SIZE, columnValues[4])
                .add(Document.COLUMN_LAST_MODIFIED, columnValues[5])
        }
    }

    /**
     * Note: Usually, DocumentIds are strictly hierarchical, e.g. the folder
     * structure is mapped onto the documentId. However, for some reason,
     * DocumentsUI will prepend the id of the documentIds returned by this
     * function to the documentIds passed to openDocument(...) and others.
     * @param rootId the root id to query (ignored)
     * @param query user search term(s)
     * @param projection required answer columns and their order
     * @return a list of results, if any
     * @throws FileNotFoundException shouldn't be thrown at all?
     */
    override fun querySearchDocuments(
        rootId: String,
        query: String,
        projection: Array<String>?
    ): Cursor {
        val cursor = MatrixCursor(
            if (null != projection) projection else DEFAULT_DOCUMENT_PROJECTION
        )
        val res = remoteState.search(query)
        for ((key, value) in res) {
            addFileItemRow(cursor, getRootedDocumentId(key), value.item!!)
        }
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<String>?,
        sortOrder: String?
    ): Cursor {
        FLog.v(TAG, "queryChildDocuments(): parent=%s", parentDocumentId)
        if (null != sortOrder && sortOrder != "_display_name ASC") {
            FLog.w(TAG, "Specified sort order not supported, using default")
        }
        if (ROOT_DOC_ID == parentDocumentId) {
            val actualProjection =
                if (null == projection) DEFAULT_REMOTE_PROJECTION else projection
            return getRemotesAsCursor(actualProjection, null)
        } else {
            val actualProjection =
                if (null == projection) DEFAULT_DOCUMENT_PROJECTION else projection
            val originalParentDocId = parentDocumentId
            val shortParentDocumentId = parentDocumentId.substring(ROOT_DOC_ID.length + 1)
            val remoteName = getRemoteName(getShortId(originalParentDocId))
            // TODO: missing guard if remote name is garbage => IllegalArgumentException
            val remoteItem = getRemoteItem(remoteName)
            val idx = shortParentDocumentId.indexOf("/")
            var dirPath = if (-1 != idx) shortParentDocumentId.substring(idx + 1) else ""

            // TODO: relies on legacyExternalStorage
            // Adjust remote-specific behaviors
            if (RemoteItem.LOCAL == remoteItem.type && "" == dirPath) {
                dirPath = Rclone.getLocalRemotePathPrefix(remoteItem, getContext()!!)
            }
            return MatrixCursor(actualProjection).use { result ->
                var directFiles: Array<ListItem>? = null
                var extraInfo: String? = "unknown error"
                val bundle = Bundle()
                try {
                    if (acquireRcd()) {
                        directFiles = rcd!!.list(remoteItem.name, dirPath)
                    } else {
                        val contentResolver = getContext()!!.contentResolver
                        val targetUri =
                            buildUriFromId(getRootedDocumentId(getShortId(originalParentDocId)))
                        result.setNotificationUri(contentResolver, targetUri)
                        bundle.putBoolean(DocumentsContract.EXTRA_LOADING, true)
                        CompletableFuture.runAsync({
                            FLog.d(TAG, "queryChildDocuments: notifying %s", targetUri)
                            contentResolver.notifyChange(targetUri, null)
                        }, asyncExc)
                    }
                } catch (e: RcloneRcd.RcdOpException) {
                    extraInfo = e.getError()
                }
                if (null == directFiles) {
                    val context = getContext()!!
                    extraInfo = if (null == extraInfo) {
                        context.getString(R.string.virtual_content_provider_null_content)
                    } else {
                        context.getString(
                            R.string.virtual_content_provider_exception_error, extraInfo
                        )
                    }
                    bundle.putString(DocumentsContract.EXTRA_ERROR, extraInfo)
                    bundle.putString(
                        DocumentsContract.EXTRA_INFO,
                        context.getString(R.string.virtual_content_provider_exception_advice)
                    )
                    return@use ExtrasMatrixCursor(DEFAULT_DOCUMENT_PROJECTION, bundle)
                }
                val files = directFiles
                Arrays.sort(files, decodeSorting(sortOrder))
                for (item in files) {
                    val shortId = remoteName + ":" + getRelativeItemPath(item.path!!)
                    fsCache.put(shortId, item)
                    remoteState.put(shortId, item, CACHED)
                    val resultValues =
                        getForProjection(item, getRootedDocumentId(shortId), actualProjection)
                    result.addRow(resultValues)
                }
                result
            }
        }
    }

    // Only supports ASC, DESC of a single level
    // example: _display_name ASC
    private fun decodeSorting(sortOrder: String?): Comparator<ListItem> {
        var sortOrder = sortOrder
        val comparator = Comparator<ListItem> { _, _ -> 0 }
        if (sortOrder == null) {
            return comparator
        }

        if (sortOrder.contains(",")) {
            sortOrder = sortOrder.substring(0, sortOrder.indexOf(","))
        }
        val column = sortOrder.substring(0, sortOrder.lastIndexOf(" "))
        val asc = if (sortOrder.endsWith(" ASC")) -1 else 1

        return when (column) {
            Document.COLUMN_DISPLAY_NAME -> Comparator { a, b ->
                if (a.name != null && b.name != null) {
                    asc * a.name!!.compareTo(b.name!!)
                } else {
                    0
                }
            }
            Document.COLUMN_LAST_MODIFIED -> Comparator { a, b ->
                if (a.lastModified > 0 && b.lastModified >= 0) {
                    (asc * (a.lastModified - b.lastModified)).toInt()
                } else {
                    0
                }
            }
            Document.COLUMN_SIZE -> Comparator { a, b ->
                if (a.size > 0 && b.size >= 0) {
                    (asc * (a.size - b.size)).toInt()
                } else {
                    0
                }
            }
            else -> comparator
        }
    }

    // see https://rclone.org/overview/#optional-features
    @SuppressLint("InlinedApi")
    private fun getFlags(item: ListItem): Int {
        // There are actually some file managers (e.g. com.github.axet.filemanager)
        // that will openOutputStream() on a folder if it has FLAG_SUPPORTS_WRITE
        // set, so these two flags are exclusive.
        val dirFlags =
            if (item.isDir) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE
        return Document.FLAG_SUPPORTS_COPY or
                Document.FLAG_SUPPORTS_DELETE or
                Document.FLAG_SUPPORTS_MOVE or
                Document.FLAG_SUPPORTS_RENAME or
                dirFlags
    }

    @SuppressLint("InlinedApi")
    private fun getFlags(item: RemoteItem): Int {
        return Document.FLAG_SUPPORTS_COPY or
                Document.FLAG_SUPPORTS_DELETE or
                Document.FLAG_SUPPORTS_MOVE or
                Document.FLAG_SUPPORTS_WRITE or
                Document.FLAG_SUPPORTS_RENAME or
                Document.FLAG_DIR_SUPPORTS_CREATE
    }

    // This is surprisingly just as fast as hardcoded projections because of VM optimisations
    private fun getForProjection(
        item: ListItem,
        path: String,
        columns: Array<String>
    ): Array<Any?> {
        if (columns === DEFAULT_DOCUMENT_PROJECTION) {
            return arrayOf<Any?>(
                path, item.name, if (item.isDir) Document.MIME_TYPE_DIR else item.mimeType,
                getFlags(item), item.size, item.lastModified
            )
        }
        val result = arrayOfNulls<Any?>(columns.size)
        for (i in columns.indices) {
            val column = columns[i]
            when (column) {
                Document.COLUMN_DOCUMENT_ID -> result[i] = path
                Document.COLUMN_DISPLAY_NAME -> result[i] = item.name
                Document.COLUMN_FLAGS -> result[i] = getFlags(item)
                Document.COLUMN_MIME_TYPE ->
                    result[i] = if (item.isDir) Document.MIME_TYPE_DIR else item.mimeType
                Document.COLUMN_LAST_MODIFIED -> result[i] = item.lastModified
                Document.COLUMN_SIZE -> result[i] = item.size
                Document.COLUMN_ICON -> result[i] = null
                Document.COLUMN_SUMMARY -> result[i] = null
            }
        }
        return result
    }

    @SuppressLint("InlinedApi")
    private fun getForProjection(item: RemoteItem, columns: Array<String>): Array<Any?> {
        val documentId = ROOT_DOC_ID + "/" + item.name + ":"
        if (columns === DEFAULT_DOCUMENT_PROJECTION) {
            return arrayOf<Any?>(
                documentId, item.displayName, Document.MIME_TYPE_DIR,
                getFlags(item), null, null
            )
        }
        val pref = PreferenceManager.getDefaultSharedPreferences(getContext()!!)
        val renamedRemotes = pref.getStringSet(
            getContext()!!.getString(R.string.pref_key_renamed_remotes), HashSet()
        )!!

        val result = arrayOfNulls<Any?>(columns.size)
        for (i in columns.indices) {
            val column = columns[i]
            when (column) {
                Document.COLUMN_DOCUMENT_ID -> result[i] = documentId
                Document.COLUMN_DISPLAY_NAME -> {
                    var documentName: String? = item.name
                    if (renamedRemotes.contains(item.name)) {
                        documentName = pref.getString(
                            getContext()!!.getString(
                                R.string.pref_key_renamed_remote_prefix, item.name
                            ),
                            item.name
                        )
                    }
                    result[i] = documentName
                }
                Document.COLUMN_FLAGS -> result[i] = Document.FLAG_SUPPORTS_SETTINGS or getFlags(item)
                Document.COLUMN_MIME_TYPE -> result[i] = Document.MIME_TYPE_DIR
                Document.COLUMN_ICON -> result[i] = item.getRemoteIcon()
            }
        }
        return result
    }

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String
    ): String {
        var displayName = displayName
        if (displayName.contains("/")) {
            val normalized = displayName.toCharArray()
            for (i in normalized.indices) {
                if (normalized[i] == '/') {
                    normalized[i] = '_'
                }
            }
            displayName = String(normalized)
        }

        var documentId = parentDocumentId + "/" + displayName
        var existingItem = getFileItem(getNoRootId(documentId))
        var noConflictId = 2
        while (existingItem != null) {
            documentId = "$parentDocumentId/$displayName (${noConflictId++})"
            existingItem = getFileItem(getNoRootId(documentId))
        }

        FLog.v(TAG, "createDocument: %s", documentId)

        val cacheId = getNoRootId(documentId)
        val rclonePath = getRclonePath(documentId)

        val item = ListItem()
        item.path = rclonePath
        item.name = displayName
        item.lastModified = System.currentTimeMillis()
        item.mimeType = mimeType
        item.isDir = Document.MIME_TYPE_DIR == mimeType

        // Directories are lightweight enough to directly pass the change to
        // the underlying cloud storage. We don't create placeholders for
        // normal files since they might be sync'ed by a different client.
        if (item.isDir) {
            try {
                val remoteName = getRemoteName(getNoRootId(documentId))
                val path = getRclonePath(documentId)
                if (acquireRcd()) {
                    rcd!!.mkDir(remoteName, path)
                } else {
                    throw FileNotFoundException()
                }
            } catch (e: RcloneRcd.RcdIOException) {
                throw FileNotFoundException(e.getError())
            } catch (e: RcloneRcd.RcdOpException) {
                FLog.e(TAG, "Unexpected RCD error", e)
                throw FileNotFoundException(e.getError())
            }
        } else {
            // However, we need to add this to the cache to capture the subsequent queryDocument call
            fsCache.put(cacheId, item)
            remoteState.put(cacheId, item, STICKY)
        }

        notifyChange(documentId)
        FLog.v(
            TAG, "createDocument: created %s, %s, %s, %s",
            documentId, mimeType, displayName, item.lastModified
        )
        return documentId
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        FLog.v(TAG, "renameDocument: %s -> %s", documentId, displayName)
        if (isRemoteDocument(documentId)) {
            // todo: evaluate if this should be supported from the DocumentsProvider
            FLog.e(TAG, "renameDocument: renaming remotes not (yet) supported")
            throw FileNotFoundException()
        }
        val remoteName = getRemoteName(getNoRootId(documentId))
        val srcPath = getRclonePath(documentId)
        val targetDocId = getTargetByChild(getParent(documentId), displayName)
        val dstPath = getRclonePath(targetDocId)
        FLog.v(
            TAG, "remoteName: %s, srcPath: %s, targetDocId: %s, dstPath: %s",
            remoteName, srcPath, targetDocId, dstPath
        )
        if (!acquireRcd()) {
            throw FileNotFoundException()
        }
        val lock = MaxWait(5000)
        val listener = object : OnJobFinishListener(lock) {
            override fun onFinish(status: RcloneRcd.JobStatusResponse) {
                FLog.v(TAG, "rename finished with: %s at %d", status.success, status.endTime)
                lock.release()
                if (!status.success) {
                    FLog.w(TAG, "renameDocument: failed to rename %s to %s", srcPath, dstPath)
                } else {
                    val cacheId = getNoRootId(documentId)
                    fsCache.remove(cacheId)
                    remoteState.remove(cacheId)
                    notifyChange(documentId)
                    notifyChange(targetDocId)
                }
            }
        }
        try {
            rcd!!.moveFile(remoteName, srcPath, remoteName, dstPath, listener)
            lock.await()
            return targetDocId
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "RCD move failure", e)
            throw FileNotFoundException()
        }
    }

    /**
     * Finish listener that will notify() on the lock object on completion
     */
    private open class OnJobFinishListener(private val lock: Any?) : RcloneRcd.JobStatusHandler {

        final override fun handleJobStatus(jobStatusResponse: RcloneRcd.JobStatusResponse) {
            if (null != lock) {
                synchronized(lock) {
                    (lock as java.lang.Object).notify()
                }
            }
            onFinish(jobStatusResponse)
        }

        open fun onFinish(jobStatusResponse: RcloneRcd.JobStatusResponse) {
        }
    }

    /**
     * An inefficient but simple lock to increase compatibility with clients
     * that don't understand change notifications.
     */
    private class MaxWait(private val timeout: Long) {

        private val lock = Any()

        /**
         * Await release of
         */
        fun await() {
            synchronized(lock) {
                try {
                    (lock as java.lang.Object).wait(timeout)
                } catch (e: InterruptedException) {
                    throw RuntimeException(e)
                }
            }
        }

        fun release() {
            if (Thread.holdsLock(lock)) {
                (lock as java.lang.Object).notify()
            }
        }
    }

    override fun deleteDocument(rawDocumentId: String) {
        FLog.v(TAG, "deleteDocument: %s", rawDocumentId)

        // TODO: bug: remotes/remotes/... instead of remotes/...
        val rootedDocumentId: String
        if (getNoRootId(rawDocumentId).startsWith(ROOT_DOC_PREFIX)) {
            rootedDocumentId = getNoRootId(rawDocumentId)
        } else {
            rootedDocumentId = rawDocumentId
        }

        if (isRemoteDocument(rootedDocumentId)) {
            FLog.e(TAG, "deleteDocument: deleting remotes not supported")
            throw UnsupportedOperationException()
        }
        val documentId = getNoRootId(rootedDocumentId)
        val remoteName = getRemoteName(documentId)
        val document = getFileItem(documentId)
        if (null == document) {
            throw FileNotFoundException()
        }

        val lock = MaxWait(5000)
        val listener = object : OnJobFinishListener(lock) {
            override fun onFinish(jobStatusResponse: RcloneRcd.JobStatusResponse) {
                FLog.v(
                    TAG, "deleteDocument/onFinish(): success=%s", jobStatusResponse.success
                )
                fsCache.remove(documentId)
                remoteState.remove(documentId)
                revokeDocumentPermission(rootedDocumentId)
                lock.release()
                notifyChange(rootedDocumentId)
            }
        }

        // Service guard
        if (!acquireRcd()) {
            throw FileNotFoundException()
        }

        try {
            if (document.isDir) {
                rcd!!.purge(remoteName, document.path!!, listener)
            } else {
                rcd!!.deleteFile(remoteName, document.path!!, listener)
            }
            lock.await()
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "deleteDocument() failed", e)
        }
    }

    override fun copyDocument(
        rootedSrcDocId: String,
        rootedTargetParentDocId: String
    ): String {
        FLog.v(TAG, "copyDocument: %s -> %s", rootedSrcDocId, rootedTargetParentDocId)
        if (isRemoteDocument(rootedSrcDocId)) {
            FLog.e(TAG, "copyDocument: copying remotes not supported")
            throw FileNotFoundException()
        }
        val sourceDocumentId = getNoRootId(rootedSrcDocId)
        val targetParentDocumentId = getNoRootId(rootedTargetParentDocId)
        val document = getFileItem(sourceDocumentId)
        if (null == document) {
            throw FileNotFoundException()
        }
        val srcPath = getRcloneFullPath(sourceDocumentId)
        val srcRemoteName = getRemoteName(sourceDocumentId)
        val targetDocumentId = getTargetDocumentId(sourceDocumentId, targetParentDocumentId)
        val dstFullPath = getRcloneFullPath(targetDocumentId)
        val dstPath = getRclonePath(targetDocumentId)
        val dstRemoteName = getRemoteName(targetDocumentId)

        val lock = MaxWait(5000)
        val listener = object : OnJobFinishListener(lock) {
            override fun onFinish(jobStatusResponse: RcloneRcd.JobStatusResponse) {
                FLog.v(TAG, "copyDocument/onFinish(): success=%s", jobStatusResponse.success)
                lock.release()
                notifyChange(targetDocumentId)
            }
        }

        // Service guard
        if (!acquireRcd()) {
            throw FileNotFoundException()
        }

        try {
            if (document.isDir) {
                rcd!!.copy(srcPath, dstFullPath, listener)
            } else {
                rcd!!.copyFile(srcRemoteName, document.path!!, dstRemoteName, dstPath, listener)
            }
            lock.await()
            return getRootedDocumentId(targetDocumentId)
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "copyDocument() failed", e)
            throw FileNotFoundException()
        }
    }

    override fun moveDocument(
        rootedSrcDocId: String,
        sourceParentDocumentId: String,
        rootedTargetDocParentId: String
    ): String {
        FLog.d(TAG, "moveDocument: %s -> %s", rootedSrcDocId, rootedTargetDocParentId)
        if (isRemoteDocument(rootedSrcDocId)) {
            FLog.e(TAG, "moveDocument: moving remotes not supported")
            throw FileNotFoundException()
        }
        val sourceDocumentId = getNoRootId(rootedSrcDocId)
        val targetParentDocumentId = getNoRootId(rootedTargetDocParentId)

        val document = getFileItem(sourceDocumentId)
        if (null == document) {
            throw FileNotFoundException()
        }

        val targetDocumentId = getTargetDocumentId(sourceDocumentId, targetParentDocumentId)
        val lock = MaxWait(5000)
        val listener = object : OnJobFinishListener(lock) {
            override fun onFinish(status: RcloneRcd.JobStatusResponse) {
                FLog.v(TAG, "move finished with: %s at %d", status.success, status.endTime)
                fsCache.remove(getNoRootId(sourceDocumentId))
                remoteState.remove(getNoRootId(sourceDocumentId))
                revokeDocumentPermission(rootedSrcDocId)
                lock.release()
                notifyChange(rootedSrcDocId)
                notifyChange(targetDocumentId)
            }
        }

        // Service guard
        if (!acquireRcd()) {
            throw FileNotFoundException()
        }

        try {
            if (document.isDir) {
                val srcFs = getRcloneFullPath(sourceDocumentId)
                val dstFs = getRcloneFullPath(targetDocumentId)
                rcd!!.move(srcFs, dstFs, listener)
            } else {
                val srcRemote = getRemoteName(sourceDocumentId)
                val srcPath = getRclonePath(sourceDocumentId)
                val dstRemote = getRemoteName(targetDocumentId)
                val dstPath = getRclonePath(targetDocumentId)
                rcd!!.moveFile(srcRemote, srcPath, dstRemote, dstPath, listener)
            }

            lock.await()
            return getRootedDocumentId(targetDocumentId)
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.e(TAG, "moveDocument() failed", e)
            throw FileNotFoundException()
        }
    }

    override fun removeDocument(documentId: String, parentDocumentId: String) {
        deleteDocument(documentId)
    }

    override fun getDocumentType(documentId: String): String? {
        // TODO: NetworkOnMainThreadException in case of cache miss, e.g. when the directory
        //          not browsed previously
        val item = getFileItem(getNoRootId(documentId))
        if (null == item) {
            throw FileNotFoundException()
        }
        return item.mimeType
    }

    private fun notifyChange(documentId: String) {
        val context = getContext()
        if (null == context) return
        val cr = context.contentResolver
        val rootedDocumentId = getRootedDocumentId(documentId)
        val documentUri =
            DocumentsContract.buildTreeDocumentUri(BuildConfig.VCP_AUTHORITY, rootedDocumentId)
        cr.notifyChange(documentUri, null)
    }

    /**
     * Get item from cache, otherwise re-read the parent-directory.
     * @param documentId a short documentId
     * @return Item or null if not found
     */
    private fun getFileItem(documentId: String): ListItem? {
        var documentId = documentId
        val sep = documentId.indexOf(':') + 1
        if (documentId.length == sep) {
            FLog.w(TAG, "getFileItem: naked root! Your SAF client may be buggy.")
            documentId += '/'
        }
        if ("/" != documentId.substring(sep, sep + 1)) {
            documentId = documentId.substring(0, sep) + "/" + documentId.substring(sep)
        }
        var cachedItem = remoteState.get(documentId).item
        if (null == cachedItem) {
            FLog.v(TAG, "getFileItem: refresh meta for %s", documentId)
            val remote = documentId.split(":")
            // TODO: missing guard if remote name is garbage => IllegalArgumentException
            getRemoteItem(remote[0])
            // retrieve parent dir path or root
            val idx = documentId.indexOf("/")
            val ldx = documentId.lastIndexOf("/")
            val dirPath =
                if (-1 != idx && ldx > idx) documentId.substring(idx + 1, ldx) else ""
            val name = documentId.substring(ldx + 1)
            // retrieve parent content
            val items = try {
                rcd!!.list(remote[0], dirPath)!!
            } catch (e: RcloneRcd.RcdOpException) {
                return null
            }
            for (newItem in items) {
                val id = remote[0] + ":/" + newItem.path
                remoteState.put(id, newItem, CACHED)
                if (newItem.name!!.equals(name)) {
                    cachedItem = newItem
                }
            }
        } else {
            FLog.v(TAG, "getFileItem: using cached for %s", documentId)
        }
        return cachedItem
    }

    private fun getRemotesAsCursor(
        projection: Array<String>,
        remoteName: String?
    ): Cursor {
        val context = getContext()!!
        if (!acquireRcd()) {
            val extras = Bundle(1)
            extras.putString(
                DocumentsContract.EXTRA_ERROR,
                context.getString(R.string.virtual_content_provider_service_error)
            )
            return ExtrasMatrixCursor(projection, extras)
        }
        return try {
            MatrixCursor(projection).use { cursor ->
                val notificationUri =
                    if (null != remoteName) buildUriFromRemote(remoteName) else buildRemotesUri()
                cursor.setNotificationUri(getContext()!!.contentResolver, notificationUri)

                CompletableFuture.runAsync({ reloadRemotesIfRequired() }, asyncExc).thenRun {
                    getContext()!!.contentResolver.notifyChange(notificationUri, null)
                }

                // Todo: don't call this on main thread. Instead, use cached + update strategy.
                //Set<Map.Entry<String, RcloneRcd.ConfigDumpRemote>> entries = rcd.configDump().entrySet();
                val remotes = this.remotes
                if (null == remotes || remotes.isEmpty()) {
                    val extras = Bundle(1)
                    extras.putString(
                        DocumentsContract.EXTRA_INFO,
                        context.getString(R.string.virtual_content_provider_no_remotes)
                    )
                    FLog.d(TAG, "getRemotesAsCursor: No remotes, returning empty cursor")
                    return@use ExtrasMatrixCursor(projection, extras)
                }
                for (item in remotes.values) {
                    // Exclude from results - no need to loop back
                    if (null != remoteName && remoteName == item.name) {
                        if (remoteName == item.name) {
                            cursor.addRow(getForProjection(item, projection))
                            break
                        }
                    } else {
                        cursor.addRow(getForProjection(item, projection))
                    }
                }
                FLog.d(TAG, "getRemotesAsCursor: Returning cursor with remotes")
                cursor
            }
        } catch (e: RcloneRcd.RcdOpException) {
            val extras = Bundle(1)
            extras.putString(
                DocumentsContract.EXTRA_ERROR,
                context.getString(R.string.virtual_content_provider_exception_error, e.getError())
            )
            ExtrasMatrixCursor(projection, extras)
        }
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?
    ): ParcelFileDescriptor {
        FLog.d(
            TAG, "openDocument: %s, mode=%s, package=%s",
            documentId, mode, getCallingPackage()
        )
        // Bug in Android File Manager (gitlab.com/axet/android-file-manager)
        if (ROOT_DOC_ID == documentId) {
            throw FileNotFoundException()
        }
        var documentId = getNoRootId(documentId)
        // TODO: unknown bug - DocumentsUI sometimes supplies documentId with additional prepended root
        if (documentId.startsWith(ROOT_DOC_PREFIX)) {
            documentId = getNoRootId(documentId)
        }
        // Note 2020-06-07: Unclear why the remoteItem was retrieved here, commented out
        // String remoteName = getRemoteName(documentId);
        // TODO: missing guard if remote name is garbage => IllegalArgumentException
        // RemoteItem remoteItem = getRemoteItem(remoteName);
        val document = getFileItem(documentId)
        // Some misbehaved client apps just don't understand that openDocument() does not work on directories
        if (document == null || document.isDir) {
            throw FileNotFoundException()
        }
        var signal = signal
        if (null == signal) {
            signal = CancellationSignal()
        }

        val len = document.size
        if ("r" == mode) {
            try {
                val descriptors = ParcelFileDescriptor.createReliablePipe()
                val consumer = descriptors[0]
                val producer = descriptors[1]
                val pipeTransfer = PipeTransferThread(
                    rclone.downloadToPipe(documentId),
                    ParcelFileDescriptor.AutoCloseOutputStream(producer), signal!!, len
                )
                pipeTransfer.start()
                return consumer
            } catch (e: IOException) {
                throw IllegalArgumentException()
            }
        } else if ("w" == mode || "wt" == mode) {
            try {
                val descriptors = ParcelFileDescriptor.createReliablePipe()
                val consumer = descriptors[0]
                val producer = descriptors[1]
                val pipeTransfer = PipeTransferThread(
                    ParcelFileDescriptor.AutoCloseInputStream(consumer),
                    rclone.uploadFromPipe(documentId), signal!!, len
                )
                pipeTransfer.start()
                return producer
            } catch (e: IOException) {
                throw IllegalArgumentException()
            }
        }
        throw UnsupportedOperationException()
    }

    private fun grantPermission(documentId: String) {
        val context = getContext()!!
        val isEnabled = preferences.getBoolean(
            context.getString(R.string.pref_key_vcp_grant_all), false
        )
        if (!isEnabled) {
            return
        }
        val uri = DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, documentId)

        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (PackageManager.PERMISSION_GRANTED == context.checkCallingUriPermission(uri, flags)) {
            return
        }

        val contentResolver = context.contentResolver
        val permissions: List<UriPermission> = contentResolver.outgoingPersistedUriPermissions
        for (permission in permissions) {
            if (permission.uri == uri) {
                FLog.v(
                    TAG,
                    "Client already has persisted permission, not granting additional permissions"
                )
                return
            }
        }
        val callingPackage = getCallingPackage()
        FLog.d(TAG, "granting permisssions to client %s", callingPackage)
        context.grantUriPermission(callingPackage!!, uri, flags)
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    private fun revokePermission(documentId: String) {
        val context = getContext()!!
        val uri = DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, documentId)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.revokeUriPermission(getCallingPackage()!!, uri, flags)
    }

    override fun onCreate(): Boolean {
        val context = getContext()!!
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        if (preferences.getBoolean(context.getString(R.string.pref_key_enable_vcp), false)) {
            val intent = Intent(context, RcdService::class.java)
            FLog.d(TAG, "onCreate: initiating service connection")
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }
        return true
    }

    private fun getRemoteItem(name: String): RemoteItem {
        val remotes = remotes!!
        var item = remotes[name]
        if (null == item) {
            reloadRemotesIfRequired()
            item = remotes[name]
            if (null == item) {
                throw IllegalArgumentException("Remote $name does not exist")
            }
        }
        return item
    }

    /**
     * Checks if the config file was changed and then reloads it
     */
    @Synchronized
    fun reloadRemotesIfRequired() {
        val configFile = configFile
        synchronized(configFile) {
            val lastModified = configFile.lastModified()
            if (lastModified > configModifiedTimestamp) {
                configModifiedTimestamp = lastModified
                FLog.d(TAG, "reloadRemotesIfRequired(): requesting new remote config data")
                val newRemotes = ArrayList<String>()
                for (remoteItem in rclone.remotes) {
                    if (RemoteItem.SAFW == remoteItem.type || RemoteItem.LOCAL == remoteItem.type) {
                        continue
                    }
                    remotes!!.put(remoteItem.name, remoteItem)
                    newRemotes.add(remoteItem.name)
                }
                // Remove remotes that no longer exist. If instead
                // remotes.clear() were to be used, 'remotes' would need to be
                // locked for all access while it is being updated.
                for (remote in remotes!!.keys) {
                    if (!newRemotes.contains(remote)) {
                        remotes!!.remove(remote)
                    }
                }
                FLog.v(TAG, "reloadRemotesIfRequired(): remote config data updated")
            }
        }
    }

    private class FsCache(maxSize: Int) : LruCache<String, ListItem>(maxSize) {

        /**
         * Returns a size value determined by averaging memory usage over 10K
         * fs entries. The goal here is not to be exactly right, rather than
         * achieving stable memory usage while being about right.
         *
         *
         * The exact value heavily depends on path depth (and to a lesser
         * extend, file name and mime type length)
         * @param key does not matter
         * @param value does not matter
         * @return 384
         */
        override fun sizeOf(key: String, value: ListItem): Int {
            return 384
        }

        /**
         * Search the cached items. Uses a *very* simple search matching algorithm
         * @param search search term(s)
         * @return a tuple of (List(results), List(documentIds))
         */
        fun search(search: String, remote: String): Array<List<*>> {
            val results = ArrayList<ListItem>()
            val documentIds = ArrayList<String>()
            val map = snapshot()
            val paths = map.keys
            val terms = search.toLowerCase().split(" ")
            for (path in paths) {
                // filter by remote
                if (!path.startsWith(remote)) {
                    continue
                }
                // filter by terms
                for (i in terms.indices) {
                    // a path must contain all terms in the path, the order does not matter
                    if (path.toLowerCase().contains(terms[i])) {
                        if (terms.size - 1 == i) {
                            results.add(map[path]!!)
                            documentIds.add(path)
                            break
                        }
                        continue
                    }
                    break
                }
            }
            return arrayOf<List<*>>(results, documentIds)
        }
    }

    /**
     * A simple caching map like structure that caches temporary items and
     * stores sticky items. Temporary items may be evicted from cache, sticky
     * items are always kept in memory.
     */
    private class FsState {
        private val stickyMap = HashMap<String, FsStateNode>()
        private val fsCache = FsCache(500 * 1024)

        fun put(noRootId: String, item: ListItem, flags: Int) {
            if ((flags and STICKY) == 1) {
                FLog.v(TAG, "storing sticky: %s", noRootId)
                val node = FsStateNode(item, flags)
                stickyMap[noRootId] = node
            } else {
                FLog.v(TAG, "storing cached: %s", noRootId)
                fsCache.put(noRootId, item)
            }
        }

        fun get(noRootId: String): FsStateNode {
            FLog.v(TAG, "retrieving node: %s", noRootId)
            var node = stickyMap[noRootId]
            if (null == node) {
                val item = fsCache[noRootId]
                node = FsStateNode(item, CACHED)
            }
            return node
        }

        fun remove(noRootId: String) {
            FLog.v(TAG, "removing node: %s", noRootId)
            val node = stickyMap.remove(noRootId)
            if (null == node) {
                fsCache.remove(noRootId)
            }
        }

        fun search(searchTerm: String): Map<String, FsStateNode> {
            FLog.v(TAG, "searching: %s", searchTerm)
            val normalizedSearch = searchTerm.toLowerCase().trim()
            val results = HashMap<String, FsStateNode>()
            for ((key, value) in stickyMap) {
                if (value.item!!.name!!.contains(normalizedSearch)) {
                    results[key] = value
                }
            }
            for ((key, value) in fsCache.snapshot()) {
                if (value.name!!.contains(normalizedSearch)) {
                    results[key] = FsStateNode(value, CACHED)
                }
            }
            return results
        }

        fun getStickies(): Map<String, FsStateNode> {
            return Collections.unmodifiableMap(stickyMap)
        }

        fun clearCache() {
            fsCache.evictAll()
        }
    }

    private class FsStateNode {

        @IntDef(SOURCE_ITEM, DESTINATION_ITEM, STICKY, CACHED, flag = true)
        @Retention(AnnotationRetention.SOURCE)
        annotation class StateFlag

        /**
         * A node that should be retained. This is usually a marker that there
         * is a difference between remote and locally virtualized remote
         * content, e.g. a createfile marker, or for items involved in
         * transfers.
         */
        // STICKY

        /**
         * A node that is retrieved from a cached view and may no longer be accurate.
         */
        // CACHED

        /**
         * A node which is the source location of a copy/move/rename operation.
         * Items (and the complete child hierarchy, if this is a directory)
         * are write-protected.
         */
        // SOURCE_ITEM

        /**
         * A node which is the target location of a copy/move/rename operation.
         * Items (and the complete child hierarchy, if this is a directory)
         * are write-protected.
         */
        // DESTINATION_ITEM

        /**
         * A local copy is currently open for writing.
         */
        // LOCAL_WRITING

        var item: ListItem? = null

        private var flags = 0

        constructor(item: ListItem?) {
            this.item = item
        }

        constructor(item: ListItem?, flags: Int) {
            this.item = item
            this.flags = flags
        }

        fun getFlags(): Int {
            return flags
        }

        fun setFlags(flags: Int) {
            this.flags = flags
        }
    }

    private class PipeTransferThread : Thread {
        private val src: InputStream
        private val dst: OutputStream
        private val cancellationSignal: CancellationSignal

        private var checkOverrun = false
        private var streamLength: Long

        constructor(
            srcIs: InputStream,
            dstOs: OutputStream,
            signal: CancellationSignal,
            streamLength: Long
        ) {
            this.src = srcIs
            this.dst = dstOs
            this.cancellationSignal = signal
            this.streamLength = streamLength
        }

        constructor(
            srcIs: InputStream,
            dstOs: OutputStream,
            cancellationSignal: CancellationSignal,
            checkOverrun: Boolean,
            streamLength: Long
        ) {
            this.src = srcIs
            this.dst = dstOs
            this.cancellationSignal = cancellationSignal
            this.checkOverrun = checkOverrun
            this.streamLength = streamLength
        }

        override fun run() {
            val buf = ByteArray(4096)
            var len = 0
            var lengthBarrier = this.streamLength
            try {
                FLog.v(TAG, "Running Pipe Transfer...")
                while (true) {
                    len = src.read(buf)
                    if (len <= 0) {
                        break
                    }
                    lengthBarrier -= len
                    dst.write(buf, 0, len)
                    if (checkOverrun && lengthBarrier < 0) {
                        FLog.d(TAG, "run: stopping transfer, end of stream")
                        break
                    }
                    if (cancellationSignal.isCanceled()) {
                        FLog.d(TAG, "run: stopping transfer, cancelled")
                        break
                    }
                }
                FLog.v(
                    TAG,
                    "Stopping Pipe Transfer, cancelled=" + cancellationSignal.isCanceled()
                )
                src.close()
                dst.flush()
                dst.close()
            } catch (e: IOException) {
                val cause = e.cause
                if (cause is ErrnoException && cause.errno == OsConstants.EPIPE) {
                    FLog.v(TAG, "Pipe closed unexpectedly, Pipe Transfer stopped")
                } else {
                    FLog.e(
                        TAG,
                        "PipeTransferThread, cancelled=%s",
                        cancellationSignal.isCanceled(),
                        e
                    )
                }
            }
        }
    }

    // TODO: Remove when target api >= 23, MatrixCursor.setExtras(...)
    private class ExtrasMatrixCursor(
        columnNames: Array<String>,
        private val extras: Bundle
    ) : MatrixCursor(columnNames) {

        override fun getExtras(): Bundle {
            return extras
        }
    }

    companion object {
        const val ROOT_DOC_ID = ROOT_DOC_ID_VALUE
        const val ROOT_DOC_PREFIX = ROOT_DOC_PREFIX_VALUE

        private val ROOT_ITEM = ListItem().apply {
            name = "remotes"
        }

        /**
         * Example Ids: `remotes/dropbox:/sheet.xls`, `dropbox:/sheet.xls`
         * @param documentId a documentId
         * @return remote name without ':'
         */
        @JvmStatic
        @VisibleForTesting
        fun getRemoteName(documentId: String): String {
            val nameEnd = documentId.indexOf(':')
            // 0 if there is no path separator, or the index of the first path name character
            var nameStart = documentId.lastIndexOf('/') + 1
            if (nameStart > nameEnd) {
                nameStart = 0
            }
            return documentId.substring(nameStart, nameEnd)
        }

        /**
         * Get a full path that can be passed to rclone without any further modification.
         * `remotes/dropbox:/sheet.xls` -> `dropbox:sheet.xls`
         * @param documentId a short documentId
         * @return a rclone style remote path identifier
         */
        @JvmStatic
        private fun getRcloneFullPath(documentId: String): String {
            val remoteName = getRemoteName(documentId)
            var path = ""
            var pathStart = documentId.indexOf(':') + 1
            if (pathStart < documentId.length) {
                if ('/' == documentId[pathStart]) {
                    pathStart++
                }
                path = documentId.substring(pathStart)
            }
            return "$remoteName:$path"
        }

        // should handle
        // remote:/     => remote:
        // remote:      => remote:
        // remote:str   => str
        // remote:str/  => str
        // remote:/str  => str
        // remote:/str/ => str
        // remote:/str/b => b
        @JvmStatic
        fun getChildName(documentId: String): String {
            var lastSlash = documentId.lastIndexOf('/')
            val endsWithSlash = documentId.length - 1 == lastSlash
            if (endsWithSlash) {
                lastSlash = documentId.lastIndexOf('/', lastSlash - 1)
            }
            val colon = documentId.indexOf(':')
            val firstSlash = documentId.indexOf('/', colon)

            if (lastSlash > colon) {
                if (!endsWithSlash) {
                    return documentId.substring(lastSlash + 1)
                } else if (firstSlash > colon && firstSlash <= lastSlash) {
                    return documentId.substring(lastSlash + 1, documentId.length - 1)
                } else {
                    return documentId
                }
            }
            return if (documentId.length - 1 <= colon) {
                documentId
            } else {
                documentId.substring(colon + 1)
            }
        }

        @JvmStatic
        @VisibleForTesting
        fun getParent(documentId: String): String {
            var lastSlash = documentId.lastIndexOf('/')
            val endsWithSlash = documentId.length - 1 == lastSlash
            if (endsWithSlash) {
                lastSlash = documentId.lastIndexOf('/', lastSlash - 1)
            }
            val colon = documentId.indexOf(':')
            val firstSlash = documentId.indexOf('/', colon)

            if (lastSlash > colon) {
                if (!endsWithSlash) {
                    return documentId.substring(0, lastSlash)
                } else if (firstSlash > colon && firstSlash <= lastSlash) {
                    return documentId.substring(0, lastSlash)
                } else {
                    return documentId
                }
            }
            return if (documentId.length - 1 <= colon) {
                documentId
            } else {
                documentId.substring(0, colon + 1)
            }
        }

        /**
         * Composes a DocumentID for a new document
         * @param srcDocumentId a short source documentId
         * @param targetParentDocId a short documentId of the target's parent
         * @return a short documentId of the target document
         */
        @JvmStatic
        @VisibleForTesting
        fun getTargetDocumentId(srcDocumentId: String, targetParentDocId: String): String {
            throwOnRootId(srcDocumentId)
            throwOnRootId(targetParentDocId)
            val childName = getChildName(srcDocumentId)
            return if ('/' == targetParentDocId[targetParentDocId.length - 1]) {
                targetParentDocId + childName
            } else {
                targetParentDocId + '/' + childName
            }
        }

        @JvmStatic
        @VisibleForTesting
        fun getTargetByChild(parentDocId: String, childName: String): String {
            return if ('/' == parentDocId[parentDocId.length - 1]) {
                parentDocId + childName
            } else {
                parentDocId + '/' + childName
            }
        }

        // Extract the path within the remote, e.g.
        // remotes/remote:bucket/item => bucket/item
        @JvmStatic
        @VisibleForTesting
        fun getRclonePath(documentId: String): String {
            var idx = documentId.indexOf(':')
            if ('/' == documentId[idx + 1]) {
                idx++
            }
            return documentId.substring(idx + 1)
        }

        /**
         * Remove the root document as it is used only for the icon. Does not
         * remove extranous roots, see [.getShortId] for that.
         * @param rootedDocumentId a root-prefixed documentId
         * @return a short document id
         */
        @JvmStatic
        @VisibleForTesting
        fun getNoRootId(rootedDocumentId: String): String {
            if (rootedDocumentId.length < ROOT_DOC_ID.length + 1) {
                throw IllegalArgumentException("Invalid document id")
            }
            return rootedDocumentId.substring(ROOT_DOC_ID.length + 1)
        }

        @JvmStatic
        @VisibleForTesting
        fun getRootedDocumentId(unrootedDocumentId: String): String {
            return if (unrootedDocumentId.startsWith(ROOT_DOC_PREFIX)) {
                unrootedDocumentId
            } else {
                ROOT_DOC_PREFIX + unrootedDocumentId
            }
        }

        @JvmStatic
        @VisibleForTesting
        fun getShortId(documentIdMaybeMalformed: String): String {
            var documentIdMaybeMalformed = documentIdMaybeMalformed
            var extraneousRoots = -1
            // malformed case 1: multiply prepended root id
            while (documentIdMaybeMalformed.startsWith(ROOT_DOC_PREFIX)) {
                documentIdMaybeMalformed = getNoRootId(documentIdMaybeMalformed)
                extraneousRoots++
            }
            if (extraneousRoots > 0) {
                FLog.w(
                    TAG,
                    "getNormalRootId: documentId malformed, multiple root doc id: %d",
                    extraneousRoots
                )
            }
            return documentIdMaybeMalformed
        }

        /**
         * Check if the document id is for a remote
         * @return true if the id is a remote, otherwise false
         */
        @JvmStatic
        @VisibleForTesting
        fun isRemoteDocument(rootedDocumentId: String): Boolean {
            return rootedDocumentId.startsWith(ROOT_DOC_PREFIX) &&
                    rootedDocumentId.indexOf(':') == rootedDocumentId.length - 1 &&
                    rootedDocumentId.lastIndexOf('/') == ROOT_DOC_PREFIX.length - 1
        }

        @JvmStatic
        @VisibleForTesting
        fun buildUriFromId(rootedId: String): Uri {
            val documentId = getRootedDocumentId(rootedId)
            return DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, documentId)
        }

        @JvmStatic
        @VisibleForTesting
        fun buildUriFromRemote(remoteName: String): Uri {
            val documentId = getRootedDocumentId(remoteName + ":")
            return DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, documentId)
        }

        @JvmStatic
        @VisibleForTesting
        fun buildRemotesUri(): Uri {
            return DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, ROOT_DOC_ID)
        }

        @JvmStatic
        private fun throwOnRootId(documentId: String) {
            if (documentId.startsWith(ROOT_DOC_ID + "/")) {
                throw DocumentIdException()
            }
        }

        @JvmStatic
        fun getRootUri(): Uri {
            return DocumentsContract.buildRootsUri(BuildConfig.VCP_AUTHORITY)
        }

        @JvmStatic
        @VisibleForTesting
        fun getRelativeItemPath(path: String): String {
            var path = path
            if (0 != path.indexOf("/")) {
                path = "/$path"
            }
            return path
        }
    }

    @VisibleForTesting
    class DocumentIdException : RuntimeException()
}
