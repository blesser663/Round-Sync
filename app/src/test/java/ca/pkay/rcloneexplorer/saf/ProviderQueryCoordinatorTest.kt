package ca.pkay.rcloneexplorer.saf

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@Suppress("LargeClass")
@RunWith(RobolectricTestRunner::class)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ProviderQueryCoordinatorTest {
    private val tempFiles = ArrayList<File>()
    private val scopes = ArrayList<CoroutineScope>()

    @After
    fun tearDown() {
        for (scope in scopes) {
            runCatching { scope.cancel() }
        }
        for (file in tempFiles) {
            runCatching { file.delete() }
        }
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

    private fun TestScope.newScope(): CoroutineScope {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        scopes.add(scope)
        return scope
    }

    private class RecordingPermissionEnvironment : PermissionEnvironment {
        var grantAll = false
        val granted = ArrayList<Triple<String, Uri, Int>>()

        override fun isGrantAllEnabled(): Boolean = grantAll

        override fun callingPackage(): String = "client.package"

        override fun checkCallingUriPermission(
            uri: Uri,
            modeFlags: Int,
        ): Int = PackageManager.PERMISSION_DENIED

        override fun checkCallingPermission(permission: String): Int =
            PackageManager.PERMISSION_GRANTED

        override fun outgoingPersistedUriPermissions(): List<Uri> = emptyList()

        override fun grantUriPermission(
            packageName: String,
            uri: Uri,
            modeFlags: Int,
        ) {
            granted.add(Triple(packageName, uri, modeFlags))
        }

        override fun revokeDocumentPermission(documentId: String) = Unit
    }

    private class MissingExternalStorageContext(
        base: Context,
    ) : ContextWrapper(base) {
        override fun getExternalFilesDir(type: String?): File? = null
    }

    private inner class Harness(
        val context: Context,
        val scope: CoroutineScope,
        val client: ProviderRcdClient?,
        initialRemotes: List<RemoteItem>,
        val state: VirtualFileState,
    ) {
        val file: File =
            File.createTempFile("vcp-query-test", ".conf").also {
                tempFiles.add(it)
                assertTrue(it.setLastModified(1_000_000L))
            }
        var remotes: List<RemoteItem> = initialRemotes
        val catalog = ProviderRemoteCatalog(file) { remotes }
        val gateway = FakeProviderRcdGateway(client)
        val permissionEnvironment = RecordingPermissionEnvironment()
        val permissions = DocumentPermissionManager(permissionEnvironment)
        val rowFactory =
            DocumentRowFactory(
                defaultDocumentProjection = ProviderProjections.DOCUMENT,
                renamedRemotes = { emptySet() },
                renamedDisplayName = { it.name },
            )
        val cursorFactory = ProviderCursorFactory(context, context.contentResolver, rowFactory)
        val directoryLoader = ProviderDirectoryLoader(gateway, state, scope) { }
        val notifications = ArrayList<Uri>()
        val cleared = AtomicInteger()
        val errors = ArrayList<Throwable>()
        var settingsSnapshot = SettingsSnapshot(enableVcp = true, vcpDeclareLocal = false)
        var reconcileCalls = 0
        var rootSummary: String? = null
        var rootFlags: Int? = null
        val refresher =
            ProviderCatalogRefresher(
                remoteCatalog = catalog,
                scope = scope,
                clearDirectoryCache = {
                    directoryLoader.clearCache()
                    cleared.incrementAndGet()
                },
                notifyUri = { notifications.add(it) },
                onError = { errors.add(it) },
            )
        val metadata =
            ProviderDocumentMetadata(
                context = context,
                remoteCatalog = catalog,
                directoryLoader = directoryLoader,
                reloadCatalog = { refresher.reload() },
            )
        val coordinator =
            ProviderQueryCoordinator(
                context = context,
                gateway = gateway,
                catalog = catalog,
                catalogRefresher = refresher,
                metadata = metadata,
                directoryLoader = directoryLoader,
                permissions = permissions,
                cursorFactory = cursorFactory,
                rowFactory = rowFactory,
                state = state,
                settings = { settingsSnapshot },
                reconcileReservations = { reconcileCalls++ },
                buildRootCursor = { summary, flags ->
                    rootSummary = summary
                    rootFlags = flags
                    MatrixCursor(ROOT_COLUMNS).apply {
                        addRow(
                            arrayOf<Any?>(
                                DocumentIds.ROOT_ID,
                                0,
                                "title",
                                flags,
                                DocumentIds.ROOT_DOC_ID_VALUE,
                                summary,
                            ),
                        )
                    }
                },
            )
    }

    private fun harness(
        scope: CoroutineScope,
        context: Context = ApplicationProvider.getApplicationContext(),
        client: ProviderRcdClient? = FakeProviderRcdClient(),
        initialRemotes: List<RemoteItem> = listOf(RemoteItem("remote", "drive")),
        state: VirtualFileState = VirtualFileState(),
    ): Harness = Harness(context, scope, client, initialRemotes, state)

    @Test
    fun queryRootsDisabledReturnsEmptyRootProjection() =
        runTest {
            val harness = harness(newScope())
            harness.settingsSnapshot = SettingsSnapshot(enableVcp = false, vcpDeclareLocal = true)

            harness.coordinator.queryRoots().use { cursor ->
                assertEquals(0, cursor.count)
                assertEquals(ProviderProjections.ROOT.toList(), cursor.columnNames.toList())
            }
            advanceUntilIdle()

            assertEquals(0, harness.gateway.notifyUseCalls)
            assertTrue(harness.notifications.isEmpty())
            assertTrue(harness.errors.isEmpty())
        }

    @Test
    fun queryRootsSchedulesRefreshAndReportsLoadingUntilInitialized() =
        runTest {
            val harness = harness(newScope())
            harness.settingsSnapshot = SettingsSnapshot(enableVcp = true, vcpDeclareLocal = true)

            harness.coordinator.queryRoots().use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(harness.context.getString(R.string.loading), harness.rootSummary)
                val flags = harness.rootFlags!!
                assertTrue((flags and Root.FLAG_SUPPORTS_IS_CHILD) != 0)
                assertTrue((flags and Root.FLAG_SUPPORTS_SEARCH) != 0)
                assertTrue((flags and Root.FLAG_LOCAL_ONLY) != 0)
                val summaryIndex = cursor.getColumnIndexOrThrow(Root.COLUMN_SUMMARY)
                assertEquals(harness.context.getString(R.string.loading), cursor.getString(summaryIndex))
                assertEquals(flags, cursor.getInt(cursor.getColumnIndexOrThrow(Root.COLUMN_FLAGS)))
            }
            assertEquals(1, harness.gateway.notifyUseCalls)
            advanceUntilIdle()

            assertTrue(harness.catalog.isInitialized)
            assertEquals(listOf(DocumentIds.getRootUri()), harness.notifications)
            assertEquals(1, harness.cleared.get())
            assertTrue(harness.errors.isEmpty())
        }

    @Test
    fun queryRootsEnabledReportsRemoteCountWhenInitialized() =
        runTest {
            val harness =
                harness(
                    newScope(),
                    initialRemotes = listOf(remote("drive"), remote("photos")),
                )
            assertTrue(harness.catalog.reloadIfRequired())
            harness.settingsSnapshot = SettingsSnapshot(enableVcp = true, vcpDeclareLocal = false)

            harness.coordinator.queryRoots().use { cursor ->
                assertTrue(cursor.moveToFirst())
                val expected =
                    harness.context.resources.getQuantityString(
                        R.plurals.virtual_content_provider_summary,
                        2,
                        2,
                    )
                assertEquals(expected, harness.rootSummary)
                val flags = harness.rootFlags!!
                assertEquals(0, flags and Root.FLAG_LOCAL_ONLY)
                assertTrue((flags and Root.FLAG_SUPPORTS_IS_CHILD) != 0)
                assertTrue((flags and Root.FLAG_SUPPORTS_SEARCH) != 0)
            }
            advanceUntilIdle()

            assertTrue(harness.notifications.isEmpty())
            assertEquals(0, harness.cleared.get())
            assertTrue(harness.errors.isEmpty())
        }

    @Test
    fun queryDocumentRootRouteGrantsPermissionAndDoesNotReconcile() =
        runTest {
            val harness = harness(newScope())
            harness.permissionEnvironment.grantAll = true
            val documentId = "rclone/remotes"

            harness.coordinator
                .queryDocument(
                    documentId,
                    arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_FLAGS),
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(documentId, cursor.getString(0))
                    val flags = cursor.getInt(1)
                    assertTrue((flags and Document.FLAG_SUPPORTS_SETTINGS) != 0)
                    assertEquals(0, flags and Document.FLAG_DIR_SUPPORTS_CREATE)
                }

            assertEquals(0, harness.reconcileCalls)
            assertEquals(1, harness.permissionEnvironment.granted.size)
            val grant = harness.permissionEnvironment.granted[0]
            assertEquals("client.package", grant.first)
            assertEquals(
                DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, documentId),
                grant.second,
            )
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, grant.third)
            assertTrue(harness.notifications.isEmpty())
        }

    @Test
    fun queryDocumentDisabledVcpStillGrantsPermissionAndNotifiesGateway() =
        runTest {
            val harness = harness(newScope())
            harness.permissionEnvironment.grantAll = true
            harness.settingsSnapshot = SettingsSnapshot(enableVcp = false, vcpDeclareLocal = true)
            val documentId = "rclone/remotes"

            harness.coordinator
                .queryDocument(
                    documentId,
                    arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_FLAGS),
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(documentId, cursor.getString(0))
                    val flags = cursor.getInt(1)
                    assertTrue((flags and Document.FLAG_SUPPORTS_SETTINGS) != 0)
                }

            assertEquals(1, harness.gateway.notifyUseCalls)
            assertEquals(0, harness.reconcileCalls)
            assertEquals(1, harness.permissionEnvironment.granted.size)
            val grant = harness.permissionEnvironment.granted[0]
            assertEquals("client.package", grant.first)
            assertEquals(
                DocumentsContract.buildDocumentUri(BuildConfig.VCP_AUTHORITY, documentId),
                grant.second,
            )
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, grant.third)
            assertTrue(harness.notifications.isEmpty())
            assertTrue(harness.errors.isEmpty())
        }

    @Test
    fun queryDocumentRemoteRouteReconcilesAndListsOnlyRequestedRemote() =
        runTest {
            val harness =
                harness(
                    newScope(),
                    initialRemotes = listOf(remote("remote"), remote("other")),
                )
            assertTrue(harness.catalog.reloadIfRequired())
            val documentId = "rclone/remotes/remote:"

            harness.coordinator
                .queryDocument(documentId, ProviderProjections.REMOTE)
                .use { cursor ->
                    assertEquals(1, cursor.count)
                    assertTrue(cursor.moveToFirst())
                    assertEquals(
                        documentId,
                        cursor.getString(cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)),
                    )
                    assertEquals(
                        "remote",
                        cursor.getString(cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)),
                    )
                }

            assertEquals(1, harness.reconcileCalls)
            assertEquals(2, harness.gateway.notifyUseCalls)
            advanceUntilIdle()
            assertTrue(harness.notifications.isEmpty())
            assertTrue(harness.errors.isEmpty())
        }

    @Test
    fun queryDocumentCachedRouteReturnsCachedItemWithoutLoading() =
        runTest {
            val harness = harness(newScope())
            assertTrue(harness.catalog.reloadIfRequired())
            val shortId = "remote:/dir/file.txt"
            harness.state.put(shortId, fileItem("dir/file.txt"), STICKY)

            harness.coordinator
                .queryDocument(
                    "rclone/remotes/$shortId",
                    arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE),
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("rclone/remotes/$shortId", cursor.getString(0))
                    assertEquals("text/plain", cursor.getString(1))
                }

            assertEquals(1, harness.reconcileCalls)
            assertEquals(0, harness.gateway.acquireCalls)
        }

    @Test
    fun queryDocumentCachedLocalDocumentReturnsLocalStorageUnavailable() =
        runTest {
            val local = remote("local")
            val harness =
                harness(
                    newScope(),
                    context = MissingExternalStorageContext(ApplicationProvider.getApplicationContext()),
                    initialRemotes = listOf(local),
                )
            assertTrue(harness.catalog.reloadIfRequired())
            local.setType("local")
            val shortId = "local:/folder/cached.txt"
            harness.state.put(shortId, fileItem("folder/cached.txt"), STICKY)

            harness.coordinator.queryDocument("rclone/remotes/$shortId", null).use { cursor ->
                val expected = harness.context.getString(R.string.local_storage_unavailable)
                assertEquals(expected, cursor.extras.getString(DocumentsContract.EXTRA_ERROR))
                assertEquals(expected, cursor.extras.getString(DocumentsContract.EXTRA_INFO))
            }

            assertEquals(0, harness.reconcileCalls)
            assertEquals(0, harness.gateway.acquireCalls)
            advanceUntilIdle()
            assertEquals(0, harness.gateway.acquireCalls)
        }

    @Test
    fun queryDocumentColdCacheReturnsLoadingThenReady() =
        runTest {
            val client =
                FakeProviderRcdClient().apply {
                    onList = { _, path ->
                        if (path == "dir") arrayOf(fileItem("dir/file.txt")) else emptyArray()
                    }
                }
            val state = VirtualFileState()
            val harness = harness(newScope(), client = client, state = state)
            assertTrue(harness.catalog.reloadIfRequired())
            val documentId = "rclone/remotes/remote:/dir/file.txt"

            harness.coordinator
                .queryDocument(
                    documentId,
                    arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE),
                ).use { loading ->
                    assertTrue(loading.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
                }
            assertEquals(1, harness.reconcileCalls)
            advanceUntilIdle()
            assertNotNull(state.get("remote:/dir/file.txt").item)

            harness.coordinator
                .queryDocument(
                    documentId,
                    arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE),
                ).use { ready ->
                    assertTrue(ready.moveToFirst())
                    assertEquals(documentId, ready.getString(0))
                    assertEquals("text/plain", ready.getString(1))
                }
            assertEquals(2, harness.reconcileCalls)
            assertTrue(harness.errors.isEmpty())
        }

    @Test
    fun queryDocumentReadySnapshotWithoutMatchingItemReturnsNullContent() =
        runTest {
            val client =
                FakeProviderRcdClient().apply {
                    onList = { _, path ->
                        if (path == "dir") arrayOf(fileItem("dir/other.txt")) else emptyArray()
                    }
                }
            val harness = harness(newScope(), client = client)
            assertTrue(harness.catalog.reloadIfRequired())
            val documentId = "rclone/remotes/remote:/dir/missing.txt"

            harness.coordinator.queryDocument(documentId, null).use { loading ->
                assertTrue(loading.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            }
            advanceUntilIdle()

            harness.coordinator.queryDocument(documentId, null).use { cursor ->
                val expected = harness.context.getString(R.string.virtual_content_provider_null_content)
                assertEquals(expected, cursor.extras.getString(DocumentsContract.EXTRA_ERROR))
                assertEquals(expected, cursor.extras.getString(DocumentsContract.EXTRA_INFO))
            }
        }

    @Test
    fun queryDocumentFailedSnapshotReturnsErrorCursor() =
        runTest {
            val harness = harness(newScope(), client = null)
            assertTrue(harness.catalog.reloadIfRequired())
            val documentId = "rclone/remotes/remote:/dir/file.txt"

            harness.coordinator.queryDocument(documentId, null).use { loading ->
                assertTrue(loading.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            }
            advanceUntilIdle()

            harness.coordinator.queryDocument(documentId, null).use { cursor ->
                assertEquals(
                    harness.context.getString(R.string.virtual_content_provider_service_error),
                    cursor.extras.getString(DocumentsContract.EXTRA_ERROR),
                )
                assertEquals(
                    harness.context.getString(R.string.virtual_content_provider_exception_advice),
                    cursor.extras.getString(DocumentsContract.EXTRA_INFO),
                )
            }
        }

    @Test
    fun queryDocumentUnderMissingInitializedRemoteReturnsNullContent() =
        runTest {
            val harness = harness(newScope())
            assertTrue(harness.catalog.reloadIfRequired())
            val documentId = "rclone/remotes/missing:/file.txt"

            harness.coordinator.queryDocument(documentId, null).use { cursor ->
                val expected = harness.context.getString(R.string.virtual_content_provider_null_content)
                assertEquals(expected, cursor.extras.getString(DocumentsContract.EXTRA_ERROR))
            }

            assertEquals(1, harness.reconcileCalls)
            advanceUntilIdle()
            assertTrue(harness.notifications.isEmpty())
            assertTrue(harness.errors.isEmpty())
        }

    @Test
    fun queryDocumentUnderMissingUninitializedRemoteReturnsLoadingAndNotifies() =
        runTest {
            val harness = harness(newScope())
            val documentId = "rclone/remotes/missing:/file.txt"

            harness.coordinator.queryDocument(documentId, null).use { cursor ->
                assertTrue(cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            }
            advanceUntilIdle()

            assertTrue(harness.catalog.isInitialized)
            assertEquals(listOf(DocumentIds.buildUriFromId(documentId)), harness.notifications)
            assertTrue(harness.errors.isEmpty())
        }

    @Test
    fun queryChildDocumentsMissingRemoteInitializedThrows() =
        runTest {
            val harness = harness(newScope())
            assertTrue(harness.catalog.reloadIfRequired())
            val parentId = "rclone/remotes/missing:/"

            val error =
                assertThrows(IllegalArgumentException::class.java) {
                    harness.coordinator.queryChildDocuments(parentId, null, null)
                }
            assertEquals("Remote missing does not exist", error.message)
            assertEquals(1, harness.gateway.notifyUseCalls)
            advanceUntilIdle()

            assertTrue(harness.notifications.isEmpty())
            assertTrue(harness.errors.isEmpty())
        }

    @Test
    fun queryChildDocumentsMissingRemoteUninitializedReturnsLoadingAndNotifies() =
        runTest {
            val harness = harness(newScope())
            val parentId = "rclone/remotes/missing:/"

            harness.coordinator.queryChildDocuments(parentId, null, null).use { cursor ->
                assertTrue(cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            }
            advanceUntilIdle()

            assertTrue(harness.catalog.isInitialized)
            assertEquals(listOf(DocumentIds.buildUriFromId(parentId)), harness.notifications)
            assertTrue(harness.errors.isEmpty())
        }

    @Test
    fun queryChildDocumentsInvalidParentIdThrowsWithCause() =
        runTest {
            val harness = harness(newScope())

            val error =
                assertThrows(IllegalArgumentException::class.java) {
                    harness.coordinator.queryChildDocuments(
                        "rclone/remotes/not-a-remote",
                        null,
                        null,
                    )
                }

            assertEquals("Invalid parent document id", error.message)
            assertTrue(error.cause is IllegalArgumentException)
            assertEquals(0, harness.reconcileCalls)
        }

    @Test
    fun queryChildDocumentsRootListsRemotesAndReconciles() =
        runTest {
            val harness =
                harness(
                    newScope(),
                    initialRemotes = listOf(remote("remote"), remote("other")),
                )
            assertTrue(harness.catalog.reloadIfRequired())

            harness.coordinator.queryChildDocuments("rclone/remotes", null, null).use { cursor ->
                assertEquals(ProviderProjections.REMOTE.toList(), cursor.columnNames.toList())
                assertEquals(2, cursor.count)
                val names = HashSet<String>()
                val nameIndex = cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    names.add(cursor.getString(nameIndex))
                }
                assertEquals(setOf("remote", "other"), names)
            }

            assertEquals(1, harness.reconcileCalls)
            advanceUntilIdle()
            assertTrue(harness.notifications.isEmpty())
        }

    @Test
    fun queryChildDocumentsDirectoryLoadingThenReady() =
        runTest {
            val client =
                FakeProviderRcdClient().apply {
                    onList = { _, path ->
                        if (path == "dir") arrayOf(fileItem("dir/file.txt")) else emptyArray()
                    }
                }
            val harness = harness(newScope(), client = client)
            assertTrue(harness.catalog.reloadIfRequired())
            val parentId = "rclone/remotes/remote:/dir"

            harness.coordinator.queryChildDocuments(parentId, null, null).use { cursor ->
                assertTrue(cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            }
            assertEquals(1, harness.reconcileCalls)
            advanceUntilIdle()

            harness.coordinator.queryChildDocuments(parentId, null, null).use { cursor ->
                assertFalse(cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
                assertTrue(cursor.moveToFirst())
                assertEquals(
                    "rclone/remotes/remote:/dir/file.txt",
                    cursor.getString(cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)),
                )
                assertEquals(
                    "file.txt",
                    cursor.getString(cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)),
                )
            }
            assertEquals(2, harness.reconcileCalls)
            assertTrue(harness.errors.isEmpty())
        }

    @Test
    fun querySearchDocumentsReturnsMatchingCachedStateRows() =
        runTest {
            val harness = harness(newScope())
            harness.state.put("remote:/docs/report.txt", fileItem("docs/report.txt"), STICKY)

            harness.coordinator
                .querySearchDocuments(
                    "report",
                    arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME),
                ).use { cursor ->
                    assertEquals(1, cursor.count)
                    assertTrue(cursor.moveToFirst())
                    assertEquals(
                        "rclone/remotes/remote:/docs/report.txt",
                        cursor.getString(0),
                    )
                    assertEquals("report.txt", cursor.getString(1))
                }

            assertEquals(0, harness.gateway.notifyUseCalls)
            assertEquals(0, harness.reconcileCalls)
        }

    companion object {
        private val ROOT_COLUMNS =
            arrayOf(
                Root.COLUMN_ROOT_ID,
                Root.COLUMN_ICON,
                Root.COLUMN_TITLE,
                Root.COLUMN_FLAGS,
                Root.COLUMN_DOCUMENT_ID,
                Root.COLUMN_SUMMARY,
            )
    }
}
