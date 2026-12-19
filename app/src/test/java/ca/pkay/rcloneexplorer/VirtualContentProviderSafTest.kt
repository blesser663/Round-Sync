package ca.pkay.rcloneexplorer

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ProviderInfo
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.setEnableVcp
import ca.pkay.rcloneexplorer.preferences.setVcpDeclareLocal
import ca.pkay.rcloneexplorer.saf.CACHED
import ca.pkay.rcloneexplorer.saf.DocumentIds
import ca.pkay.rcloneexplorer.saf.FakeProviderRcdClient
import ca.pkay.rcloneexplorer.saf.FakeProviderRcdGateway
import ca.pkay.rcloneexplorer.saf.ProviderDocumentOperations
import ca.pkay.rcloneexplorer.saf.ProviderRemoteCatalog
import ca.pkay.rcloneexplorer.saf.RcdJobLock
import ca.pkay.rcloneexplorer.saf.RcdJobPendingException
import ca.pkay.rcloneexplorer.saf.STICKY
import ca.pkay.rcloneexplorer.saf.VirtualFileState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@Suppress("LargeClass")
@RunWith(RobolectricTestRunner::class)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class VirtualContentProviderSafTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val providers = ArrayList<VirtualContentProvider>()
    private val tempFiles = ArrayList<File>()

    @After
    fun tearDown() {
        for (provider in providers) {
            runCatching { provider.shutdown() }
        }
        for (file in tempFiles) {
            runCatching { file.delete() }
        }
    }

    private inner class CatalogFixture(
        initialRemotes: List<RemoteItem> = listOf(remote()),
    ) {
        val file: File =
            File.createTempFile("vcp-provider-test", ".conf").also {
                tempFiles.add(it)
                assertTrue(it.setLastModified(1_000_000L))
            }
        var remotes: List<RemoteItem> = initialRemotes
        val catalog = ProviderRemoteCatalog(file) { remotes }
    }

    private fun remote(name: String = "remote"): RemoteItem = RemoteItem(name, "drive")

    private fun fileItem(
        path: String,
        name: String = path.substringAfterLast('/'),
        mimeType: String = "text/plain",
    ): ListItem =
        ListItem().apply {
            this.path = path
            this.name = name
            this.mimeType = mimeType
            size = 5L
            lastModified = 100L
            isDir = false
        }

    private fun dirItem(path: String): ListItem =
        ListItem().apply {
            this.path = path
            name = path.substringAfterLast('/')
            mimeType = Document.MIME_TYPE_DIR
            lastModified = 100L
            isDir = true
        }

    private data class ProviderOptions(
        val state: VirtualFileState = VirtualFileState(),
        val scope: CoroutineScope? = null,
        val download: ((String) -> InputStream)? = null,
        val upload: ((String) -> OutputStream)? = null,
        val operationsFactory: ProviderOperationsFactory? = null,
    )

    private class MissingExternalStorageContext(
        base: Context,
    ) : ContextWrapper(base) {
        override fun getExternalFilesDir(type: String?): File? = null
    }

    private fun provider(
        gateway: FakeProviderRcdGateway,
        catalog: ProviderRemoteCatalog,
        options: ProviderOptions = ProviderOptions(),
        providerContext: Context = context,
    ): VirtualContentProvider {
        val provider = VirtualContentProvider()
        provider.testOverrides =
            ProviderTestOverrides(
                gateway = gateway,
                catalog = catalog,
                state = options.state,
                scope = options.scope,
                download = options.download,
                upload = options.upload,
                operationsFactory = options.operationsFactory,
            )
        val info =
            ProviderInfo().apply {
                authority = BuildConfig.VCP_AUTHORITY
                packageName = context.packageName
                exported = true
                grantUriPermissions = true
                readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
                writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
            }
        provider.attachInfo(providerContext, info)
        providers.add(provider)
        return provider
    }

    @Test(timeout = 15_000)
    fun getDocumentTypeAndOpenDocumentResolveColdCacheThroughFakeRcd() {
        val fixture = CatalogFixture()
        assertTrue(fixture.catalog.reloadIfRequired())
        val client = FakeProviderRcdClient()
        val listCalls = CopyOnWriteArrayList<String>()
        client.onList = { _, path ->
            listCalls.add(path)
            if (path == "dir") arrayOf(fileItem("dir/file.txt")) else emptyArray()
        }
        val downloadIds = CopyOnWriteArrayList<String>()
        val downloadWritten = CountDownLatch(1)
        val download: (String) -> InputStream = { id ->
            downloadIds.add(id)
            object : ByteArrayInputStream("payload".toByteArray()) {
                override fun close() {
                    super.close()
                    downloadWritten.countDown()
                }
            }
        }
        val state = VirtualFileState()
        val provider =
            provider(
                FakeProviderRcdGateway(client),
                fixture.catalog,
                ProviderOptions(state = state, download = download),
            )

        assertEquals("text/plain", provider.getDocumentType("rclone/remotes/remote:/dir/file.txt"))
        assertEquals(listOf("dir"), listCalls)
        assertNotNull(state.get("remote:/dir/file.txt").item)

        val openState = VirtualFileState()
        val openProvider =
            provider(
                FakeProviderRcdGateway(client),
                fixture.catalog,
                ProviderOptions(state = openState, download = download),
            )
        val descriptor = openProvider.openDocument("rclone/remotes/remote:/dir/file.txt", "r", null)
        assertTrue(downloadWritten.await(3, TimeUnit.SECONDS))
        ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
            assertEquals("payload", input.readBytes().toString(Charsets.UTF_8))
        }
        assertEquals(listOf("remote:/dir/file.txt"), downloadIds)
        assertNotNull(openState.get("remote:/dir/file.txt").item)
    }

    @Suppress("LongMethod", "ThrowsCount")
    @Test(timeout = 15_000)
    fun providerRootAndRemoteRootFlagsMatchRejectedMutations() {
        val fixture = CatalogFixture()
        assertTrue(fixture.catalog.reloadIfRequired())
        val client = FakeProviderRcdClient()
        val calls = CopyOnWriteArrayList<String>()
        client.onList = { _, path ->
            calls.add("list:$path")
            emptyArray()
        }
        client.onMkDir = { remote, path -> calls.add("mkdir:$remote:$path") }
        client.onDeleteFile = { remote, path, _ ->
            calls.add("delete:$remote:$path")
            throw AssertionError("root delete should not reach rcd")
        }
        client.onMoveFile = { _, _, _, _, _ -> throw AssertionError("root rename should not reach rcd") }
        client.onMove = { _, _, _ -> throw AssertionError("root move should not reach rcd") }
        client.onCopy = { _, _, _ -> throw AssertionError("root copy should not reach rcd") }
        val provider =
            provider(
                FakeProviderRcdGateway(client),
                fixture.catalog,
                ProviderOptions(state = VirtualFileState()),
            )

        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .putBoolean(context.getString(R.string.pref_key_enable_vcp), true)
            .commit()
        provider.queryRoots(null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            val flags =
                cursor.getInt(cursor.getColumnIndexOrThrow(DocumentsContract.Root.COLUMN_FLAGS))
            assertEquals(0, flags and DocumentsContract.Root.FLAG_SUPPORTS_CREATE)
        }
        provider.queryDocument("rclone/remotes", arrayOf(Document.COLUMN_FLAGS)).use { cursor ->
            assertTrue(cursor.moveToFirst())
            val flags = cursor.getInt(0)
            assertTrue((flags and Document.FLAG_SUPPORTS_SETTINGS) != 0)
            assertEquals(0, flags and Document.FLAG_DIR_SUPPORTS_CREATE)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_COPY)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_DELETE)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_MOVE)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_RENAME)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_WRITE)
        }
        provider.queryDocument("rclone/remotes/remote:", arrayOf(Document.COLUMN_FLAGS)).use { cursor ->
            assertTrue(cursor.moveToFirst())
            val flags = cursor.getInt(0)
            assertTrue((flags and Document.FLAG_SUPPORTS_SETTINGS) != 0)
            assertTrue((flags and Document.FLAG_DIR_SUPPORTS_CREATE) != 0)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_COPY)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_DELETE)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_MOVE)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_RENAME)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_WRITE)
        }

        assertThrows(UnsupportedOperationException::class.java) {
            provider.createDocument("rclone/remotes", "text/plain", "file.txt")
        }
        assertThrows(UnsupportedOperationException::class.java) {
            provider.deleteDocument("rclone/remotes")
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.renameDocument("rclone/remotes", "renamed")
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.copyDocument("rclone/remotes", "rclone/remotes/remote:/dest")
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.moveDocument("rclone/remotes/remote:", "rclone/remotes", "rclone/remotes")
        }
        assertThrows(UnsupportedOperationException::class.java) {
            provider.deleteDocument("rclone/remotes/remote:")
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.renameDocument("rclone/remotes/remote:", "renamed")
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.copyDocument("rclone/remotes/remote:", "rclone/remotes/remote:/dest")
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.moveDocument("rclone/remotes/remote:", "rclone/remotes", "rclone/remotes/remote:/dest")
        }
        assertTrue(calls.isEmpty())

        assertEquals(
            "rclone/remotes/remote:/file.txt",
            provider.createDocument("rclone/remotes/remote:/", "text/plain", "file.txt"),
        )
        assertEquals(
            "rclone/remotes/remote:/dir",
            provider.createDocument(
                "rclone/remotes/remote:/",
                Document.MIME_TYPE_DIR,
                "dir",
            ),
        )
        assertTrue(calls.contains("mkdir:remote:dir"))
    }

    @Test(timeout = 15_000)
    fun providerRenameDirectoryUsesDirectoryMoveAndInvalidatesCachedChildren() {
        val fixture = CatalogFixture()
        assertTrue(fixture.catalog.reloadIfRequired())
        val client = FakeProviderRcdClient()
        val calls = CopyOnWriteArrayList<String>()
        client.onMove = { src, dst, handler ->
            calls.add("move:$src:$dst")
            handler.handleJobStatus(FakeProviderRcdClient.successStatus())
        }
        val state = VirtualFileState()
        state.put("remote:/dir", dirItem("dir"), CACHED)
        state.put("remote:/dir/a.txt", fileItem("dir/a.txt"), CACHED)
        val provider = provider(FakeProviderRcdGateway(client), fixture.catalog, ProviderOptions(state = state))

        val target = provider.renameDocument("rclone/remotes/remote:/dir", "renamed")

        assertEquals("rclone/remotes/remote:/renamed", target)
        assertEquals(listOf("move:remote:dir:remote:renamed"), calls)
        assertNull(state.get("remote:/dir").item)
        assertNull(state.get("remote:/dir/a.txt").item)
    }

    @Test(timeout = 15_000)
    fun providerRenameFileSuffixesCollidingSiblingFromRefreshedListing() {
        val fixture = CatalogFixture()
        assertTrue(fixture.catalog.reloadIfRequired())
        val client = FakeProviderRcdClient()
        val listCalls = CopyOnWriteArrayList<String>()
        val calls = CopyOnWriteArrayList<String>()
        client.onList = { _, path ->
            listCalls.add(path)
            if (path == "") arrayOf(fileItem("new.txt")) else emptyArray()
        }
        client.onMoveFile = { srcRemote, srcPath, dstRemote, dstPath, handler ->
            calls.add("moveFile:$srcRemote:$srcPath:$dstRemote:$dstPath")
            handler.handleJobStatus(FakeProviderRcdClient.successStatus())
        }
        val state = VirtualFileState()
        state.put("remote:/old.txt", fileItem("old.txt"), CACHED)
        val provider = provider(FakeProviderRcdGateway(client), fixture.catalog, ProviderOptions(state = state))
        shadowOf(context.contentResolver).notifiedUris.clear()

        val target = provider.renameDocument("rclone/remotes/remote:/old.txt", "new.txt")

        assertEquals("rclone/remotes/remote:/new.txt (2)", target)
        assertEquals(listOf(""), listCalls)
        assertEquals(listOf("moveFile:remote:old.txt:remote:new.txt (2)"), calls)
        assertNull(state.get("remote:/old.txt").item)
        assertNotNull(state.get("remote:/new.txt").item)
        val notified = shadowOf(context.contentResolver).notifiedUris.map { it.uri }
        assertTrue(
            notified.contains(
                DocumentsContract.buildTreeDocumentUri(
                    BuildConfig.VCP_AUTHORITY,
                    "rclone/remotes/remote:/old.txt",
                ),
            ),
        )
        assertTrue(
            notified.contains(
                DocumentsContract.buildTreeDocumentUri(
                    BuildConfig.VCP_AUTHORITY,
                    "rclone/remotes/remote:/new.txt (2)",
                ),
            ),
        )
    }

    @Test(timeout = 15_000)
    fun coldCacheDeleteResolvesExistingDocumentThroughFakeRcd() {
        val fixture = CatalogFixture()
        assertTrue(fixture.catalog.reloadIfRequired())
        val client = FakeProviderRcdClient()
        val calls = CopyOnWriteArrayList<String>()
        client.onList = { _, path ->
            calls.add("list:$path")
            if (path == "dir") arrayOf(fileItem("dir/file.txt")) else emptyArray()
        }
        client.onDeleteFile = { remote, path, handler ->
            calls.add("delete:$remote:$path")
            handler.handleJobStatus(FakeProviderRcdClient.successStatus())
        }
        val state = VirtualFileState()
        val provider = provider(FakeProviderRcdGateway(client), fixture.catalog, ProviderOptions(state = state))

        provider.deleteDocument("rclone/remotes/remote:/dir/file.txt")

        assertEquals(listOf("list:dir", "delete:remote:dir/file.txt"), calls)
        assertNull(state.get("remote:/dir/file.txt").item)
    }

    @Test(timeout = 15_000)
    fun createDocumentRefreshesEmptyCacheAndSuffixesExistingRemoteSibling() {
        val fixture = CatalogFixture()
        assertTrue(fixture.catalog.reloadIfRequired())
        val client = FakeProviderRcdClient()
        val listCalls = CopyOnWriteArrayList<String>()
        client.onList = { _, path ->
            listCalls.add(path)
            if (path == "dir") arrayOf(fileItem("dir/file.txt")) else emptyArray()
        }
        val state = VirtualFileState()
        val provider = provider(FakeProviderRcdGateway(client), fixture.catalog, ProviderOptions(state = state))

        val created =
            provider.createDocument(
                "rclone/remotes/remote:/dir",
                "text/plain",
                "file.txt",
            )

        assertEquals("rclone/remotes/remote:/dir/file.txt (2)", created)
        assertEquals(listOf("dir"), listCalls)
        assertEquals("file.txt (2)", state.get("remote:/dir/file.txt (2)").item?.name)
    }

    @Test(timeout = 15_000)
    fun createDocumentAppearsInFirstParentListingQuery() {
        val fixture = CatalogFixture()
        assertTrue(fixture.catalog.reloadIfRequired())
        val client = FakeProviderRcdClient()
        client.onList = { _, path ->
            if (path == "dir") arrayOf(fileItem("dir/existing.txt")) else emptyArray()
        }
        val provider =
            provider(
                FakeProviderRcdGateway(client),
                fixture.catalog,
                ProviderOptions(state = VirtualFileState()),
            )

        val created =
            provider.createDocument(
                "rclone/remotes/remote:/dir",
                "text/plain",
                "new.txt",
            )

        assertEquals("rclone/remotes/remote:/dir/new.txt", created)
        provider.queryChildDocuments("rclone/remotes/remote:/dir", null, null as String?).use { cursor ->
            val names = HashSet<String>()
            val nameColumn = cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                names.add(cursor.getString(nameColumn))
            }
            assertTrue(names.contains("existing.txt"))
            assertTrue(names.contains("new.txt"))
        }
    }

    @Suppress("LongMethod")
    @Test(timeout = 15_000)
    fun readOnlyQueryReconcilesTimedOutReservationOnlyAfterTtl() {
        val fixture = CatalogFixture()
        assertTrue(fixture.catalog.reloadIfRequired())
        val now = AtomicLong(0L)
        val statusCalls = AtomicInteger()
        val stopCalls = AtomicInteger()
        var jobFinished = false
        val client =
            object : FakeProviderRcdClient() {
                override fun submitMoveFile(
                    srcRemoteName: String,
                    srcPath: String,
                    dstRemoteName: String,
                    dstPath: String,
                    handler: RcloneRcd.JobStatusHandler,
                ): Int = 900

                override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse {
                    statusCalls.incrementAndGet()
                    return RcloneRcd.JobStatusResponse().apply {
                        id = jobId
                        finished = jobFinished
                        success = false
                        error = "failed"
                    }
                }

                override fun stopJob(jobId: Int): Boolean {
                    stopCalls.incrementAndGet()
                    return false
                }
            }
        val state = VirtualFileState()
        state.put("remote:/src/file.txt", fileItem("src/file.txt"), STICKY)
        val gateway = FakeProviderRcdGateway(client)
        val provider =
            provider(
                gateway,
                fixture.catalog,
                ProviderOptions(
                    state = state,
                    operationsFactory = { gatewayArg, cache, permissions, notifier ->
                        ProviderDocumentOperations(
                            gateway = gatewayArg,
                            cache = cache,
                            permissions = permissions,
                            notifier = notifier,
                            jobLockFactory = { RcdJobLock(20) },
                            reconcileTimeoutMillis = 20,
                            stopWaitMillis = 20,
                            reservationTtlMillis = 100,
                            reservationClock = { now.get() },
                        )
                    },
                ),
            )

        assertThrows(RcdJobPendingException::class.java) {
            provider.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/src",
                "rclone/remotes/remote:/dest",
            )
        }
        assertNotNull(state.get("remote:/dest/file.txt").item)
        val acquireCalls = gateway.acquireCalls
        val statusCallsBefore = statusCalls.get()
        val stopCallsBefore = stopCalls.get()

        provider.queryDocument("rclone/remotes/remote:/src/file.txt", null).use { cursor ->
            assertTrue(cursor.moveToFirst())
        }
        assertEquals(acquireCalls, gateway.acquireCalls)
        assertEquals(statusCallsBefore, statusCalls.get())
        assertEquals(stopCallsBefore, stopCalls.get())
        assertNotNull(state.get("remote:/dest/file.txt").item)

        now.set(1_000L)
        jobFinished = true
        provider.queryChildDocuments("rclone/remotes/remote:/", null, null as String?).close()

        assertNull(state.get("remote:/dest/file.txt").item)
        assertNotNull(state.get("remote:/src/file.txt").item)
        assertTrue(statusCalls.get() > statusCallsBefore)
        assertEquals(stopCallsBefore, stopCalls.get())
    }

    @Test(timeout = 15_000)
    fun queryDocumentColdCacheRemainsCacheFirstAndLoadsInBackground() =
        runTest {
            val fixture = CatalogFixture()
            assertTrue(fixture.catalog.reloadIfRequired())
            val client = FakeProviderRcdClient()
            client.onList = { _, path ->
                if (path == "") arrayOf(fileItem("file.txt")) else emptyArray()
            }
            val gateway = FakeProviderRcdGateway(client)
            val state = VirtualFileState()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val provider = provider(gateway, fixture.catalog, ProviderOptions(state = state, scope = scope))

            val loading =
                provider.queryDocument(
                    "rclone/remotes/remote:/file.txt",
                    arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE),
                )
            try {
                assertTrue(loading.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
                assertEquals(0, gateway.acquireCalls)
            } finally {
                loading.close()
            }

            advanceUntilIdle()
            assertNotNull(state.get("remote:/file.txt").item)
            val resolved =
                provider.queryDocument(
                    "rclone/remotes/remote:/file.txt",
                    arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE),
                )
            resolved.use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("text/plain", cursor.getString(1))
            }
        }

    @Test(timeout = 15_000)
    fun uninitializedCatalogNotifiesLoadingCursorAfterEarlyInitialization() =
        runTest {
            val fixture = CatalogFixture()
            val client = FakeProviderRcdClient()
            client.onList = { _, _ -> arrayOf(fileItem("file.txt")) }
            val gateway = FakeProviderRcdGateway(client)
            val state = VirtualFileState()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val provider = provider(gateway, fixture.catalog, ProviderOptions(state = state, scope = scope))
            val documentId = "rclone/remotes/remote:/file.txt"
            val expectedUri = DocumentIds.buildUriFromId(documentId)

            val loading = provider.queryDocument(documentId, null)
            assertTrue(loading.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            assertTrue(fixture.catalog.reloadIfRequired())
            shadowOf(context.contentResolver).notifiedUris.clear()

            advanceUntilIdle()

            val notified = shadowOf(context.contentResolver).notifiedUris.map { it.uri }
            assertTrue(notified.contains(expectedUri))
            loading.close()
        }

    @Test(timeout = 15_000)
    fun catalogReloadInvalidatesDirectorySlotsAndCachedState() =
        runTest {
            val fixture = CatalogFixture()
            assertTrue(fixture.catalog.reloadIfRequired())
            val client = FakeProviderRcdClient()
            client.onList = { _, path ->
                if (path == "") arrayOf(fileItem("file.txt")) else emptyArray()
            }
            val state = VirtualFileState()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val provider =
                provider(
                    FakeProviderRcdGateway(client),
                    fixture.catalog,
                    ProviderOptions(state = state, scope = scope),
                )
            val rootId = "rclone/remotes/remote:/"

            provider.queryChildDocuments(rootId, null, null as String?).use { initial ->
                assertTrue(initial.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            }
            advanceUntilIdle()
            assertNotNull(state.get("remote:/file.txt").item)

            assertTrue(fixture.file.setLastModified(2_000_000L))
            provider.reloadRemotesIfRequired()

            assertNull(state.get("remote:/file.txt").item)
            provider.queryChildDocuments(rootId, null, null as String?).use { afterReload ->
                assertTrue(afterReload.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            }
            advanceUntilIdle()
            assertNotNull(state.get("remote:/file.txt").item)
        }

    @Test(timeout = 15_000)
    fun sameKeyCatalogReloadClearsCacheAndNotifiesRootCursor() =
        runTest {
            val fixture = CatalogFixture()
            assertTrue(fixture.catalog.reloadIfRequired())
            val client = FakeProviderRcdClient()
            client.onList = { _, path ->
                if (path == "") arrayOf(fileItem("file.txt")) else emptyArray()
            }
            val state = VirtualFileState()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val provider =
                provider(
                    FakeProviderRcdGateway(client),
                    fixture.catalog,
                    ProviderOptions(state = state, scope = scope),
                )
            provider.queryChildDocuments("rclone/remotes/remote:/", null, null as String?).close()
            advanceUntilIdle()
            assertNotNull(state.get("remote:/file.txt").item)

            val preferences = PreferenceManager.getDefaultSharedPreferences(context)
            val enabledKey = context.getString(R.string.pref_key_enable_vcp)
            val previousEnabled = preferences.getBoolean(enabledKey, false)
            preferences.edit().putBoolean(enabledKey, true).commit()
            try {
                shadowOf(context.contentResolver).notifiedUris.clear()
                assertTrue(fixture.file.setLastModified(2_000_000L))
                provider.queryRoots(null).close()
                advanceUntilIdle()

                assertNull(state.get("remote:/file.txt").item)
                val notified = shadowOf(context.contentResolver).notifiedUris.map { it.uri }
                assertTrue(notified.contains(DocumentIds.getRootUri()))
            } finally {
                preferences.edit().putBoolean(enabledKey, previousEnabled).commit()
            }
        }

    @Test(timeout = 15_000)
    fun openDocumentCancellationInterruptsColdCacheResolutionPromptly() {
        val fixture = CatalogFixture()
        assertTrue(fixture.catalog.reloadIfRequired())
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val client = FakeProviderRcdClient()
        client.onList = { _, _ ->
            started.countDown()
            release.await(3, TimeUnit.SECONDS)
            arrayOf(fileItem("dir/file.txt"))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val provider =
            provider(
                FakeProviderRcdGateway(client),
                fixture.catalog,
                ProviderOptions(state = VirtualFileState(), scope = scope),
            )
        val signal = CancellationSignal()
        val failure = AtomicReference<Throwable?>()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val pending =
                executor.submit {
                    try {
                        val descriptor =
                            provider.openDocument(
                                "rclone/remotes/remote:/dir/file.txt",
                                "r",
                                signal,
                            )
                        descriptor?.close()
                    } catch (t: Throwable) {
                        failure.set(t)
                    }
                }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            val cancelledAt = System.nanoTime()
            signal.cancel()
            pending.get(2, TimeUnit.SECONDS)
            val cancelMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - cancelledAt)
            assertTrue("Expected prompt cancellation but took $cancelMillis ms", cancelMillis < 1_500L)
            assertTrue(failure.get() is OperationCanceledException)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test(timeout = 15_000)
    @Config(sdk = [34])
    fun unavailableManagedLocalStorageReturnsErrorForRootNestedAndCachedDocumentsWithoutRcd() =
        runTest {
            val local = RemoteItem("local", "drive")
            val fixture = CatalogFixture(listOf(local))
            assertTrue(fixture.catalog.reloadIfRequired())
            local.setType("local")
            val client = FakeProviderRcdClient()
            val gateway = FakeProviderRcdGateway(client)
            val state = VirtualFileState()
            state.put("local:/folder/cached.txt", fileItem("folder/cached.txt", "cached.txt"), STICKY)
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val provider =
                provider(
                    gateway,
                    fixture.catalog,
                    ProviderOptions(state = state, scope = scope),
                    providerContext = MissingExternalStorageContext(context),
                )
            val expectedError = context.getString(R.string.local_storage_unavailable)

            val directoryIds =
                listOf(
                    "rclone/remotes/local:/",
                    "rclone/remotes/local:/folder",
                )
            for (directoryId in directoryIds) {
                provider.queryChildDocuments(directoryId, null, null as String?).use { cursor ->
                    assertEquals(expectedError, cursor.extras.getString(DocumentsContract.EXTRA_ERROR))
                    assertEquals(expectedError, cursor.extras.getString(DocumentsContract.EXTRA_INFO))
                }
            }
            val documentIds =
                listOf(
                    "rclone/remotes/local:/folder/cached.txt",
                    "rclone/remotes/local:/folder/file.txt",
                )
            for (documentId in documentIds) {
                provider.queryDocument(documentId, null).use { cursor ->
                    assertEquals(expectedError, cursor.extras.getString(DocumentsContract.EXTRA_ERROR))
                    assertEquals(expectedError, cursor.extras.getString(DocumentsContract.EXTRA_INFO))
                }
            }
            advanceUntilIdle()

            assertEquals(0, gateway.acquireCalls)
        }

    @Test(timeout = 15_000)
    fun queryDocumentDoesNotMutateCachedMimeTypeOrNotifyOnUnchangedRefresh() =
        runTest {
            shadowOf(MimeTypeMap.getSingleton()).addExtensionMimeTypeMapping("txt", "text/plain")
            val fixture = CatalogFixture()
            assertTrue(fixture.catalog.reloadIfRequired())
            val client = FakeProviderRcdClient()
            client.onList = { _, path ->
                if (path == "") {
                    arrayOf(fileItem("file.txt", mimeType = "application/octet-stream"))
                } else {
                    emptyArray()
                }
            }
            val state = VirtualFileState()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val provider =
                provider(
                    FakeProviderRcdGateway(client),
                    fixture.catalog,
                    ProviderOptions(state = state, scope = scope),
                )
            val rootId = "rclone/remotes/remote:/"

            provider.queryChildDocuments(rootId, null, null as String?).close()
            advanceUntilIdle()
            assertEquals("application/octet-stream", state.get("remote:/file.txt").item?.mimeType)

            val cursor =
                provider.queryDocument(
                    "rclone/remotes/remote:/file.txt",
                    arrayOf(Document.COLUMN_MIME_TYPE),
                )
            cursor.use { documentCursor ->
                assertTrue(documentCursor.moveToFirst())
                assertEquals("text/plain", documentCursor.getString(0))
            }
            assertEquals("application/octet-stream", state.get("remote:/file.txt").item?.mimeType)
            shadowOf(context.contentResolver).notifiedUris.clear()

            provider.queryChildDocuments(rootId, null, null as String?).close()
            advanceUntilIdle()

            assertTrue(shadowOf(context.contentResolver).notifiedUris.isEmpty())
            assertEquals("application/octet-stream", state.get("remote:/file.txt").item?.mimeType)
        }

    @Test(timeout = 15_000)
    fun queryRootsReadsVcpSettingsFromSettingsStore() =
        runBlocking {
            val fixture = CatalogFixture()
            assertTrue(fixture.catalog.reloadIfRequired())
            val provider =
                provider(
                    FakeProviderRcdGateway(FakeProviderRcdClient()),
                    fixture.catalog,
                )
            val store = SettingsStore(context)
            store.setEnableVcp(false)
            store.setVcpDeclareLocal(true)
            try {
                provider.queryRoots(null).use { cursor -> assertEquals(0, cursor.count) }

                store.setEnableVcp(true)
                provider.queryRoots(null).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    val flags =
                        cursor.getInt(
                            cursor.getColumnIndexOrThrow(DocumentsContract.Root.COLUMN_FLAGS),
                        )
                    assertTrue((flags and DocumentsContract.Root.FLAG_LOCAL_ONLY) != 0)
                }

                store.setVcpDeclareLocal(false)
                provider.queryRoots(null).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    val flags =
                        cursor.getInt(
                            cursor.getColumnIndexOrThrow(DocumentsContract.Root.COLUMN_FLAGS),
                        )
                    assertEquals(0, flags and DocumentsContract.Root.FLAG_LOCAL_ONLY)
                }
            } finally {
                store.setEnableVcp(false)
                store.setVcpDeclareLocal(true)
            }
        }
}
