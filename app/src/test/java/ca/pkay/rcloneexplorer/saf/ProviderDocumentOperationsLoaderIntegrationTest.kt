package ca.pkay.rcloneexplorer.saf

import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.FileNotFoundException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private class LoaderDocumentCache(
    private val loader: ProviderDirectoryLoader,
) : ProviderDocumentCache {
    override fun findItem(shortDocumentId: String): ListItem? = loader.findItem(shortDocumentId)

    override fun resolveItem(shortDocumentId: String): ListItem? = loader.findItem(shortDocumentId)

    override fun refreshDirectory(directoryDocumentId: String): Boolean {
        val canonical = DocumentIds.getCanonicalDocumentId(directoryDocumentId)
        val request =
            ProviderDirectoryLoader.Request(
                key = canonical,
                remoteName = DocumentIds.getRemoteName(canonical),
                path = DocumentIds.getPathAfterColon(canonical),
                notificationUri = Uri.parse("content://test/$canonical"),
            )
        return loader.resolve(request, timeoutMillis = 3_000L) is ProviderDirectoryLoader.Snapshot.Ready
    }

    override fun putSticky(
        shortDocumentId: String,
        item: ListItem,
    ) = loader.putSticky(shortDocumentId, item)

    override fun remove(shortDocumentId: String) {
        loader.removeItem(shortDocumentId)
    }

    override fun removeTree(shortDocumentId: String): List<String> = loader.removeItem(shortDocumentId)
}

@RunWith(RobolectricTestRunner::class)
class ProviderDocumentOperationsLoaderIntegrationTest {
    private class PermissionStub(
        private val revoked: MutableList<String>? = null,
    ) : PermissionEnvironment {
        override fun isGrantAllEnabled(): Boolean = false

        override fun callingPackage(): String? = null

        override fun checkCallingUriPermission(
            uri: Uri,
            modeFlags: Int,
        ): Int = PackageManager.PERMISSION_DENIED

        override fun checkCallingPermission(permission: String): Int = PackageManager.PERMISSION_DENIED

        override fun outgoingPersistedUriPermissions(): List<Uri> = emptyList()

        override fun grantUriPermission(
            packageName: String,
            uri: Uri,
            modeFlags: Int,
        ) = Unit

        override fun revokeDocumentPermission(documentId: String) {
            revoked?.add(documentId)
        }
    }

    private fun dirItem(path: String): ListItem =
        ListItem().apply {
            this.path = path
            name = path.substringAfterLast('/')
            mimeType = DocumentsContract.Document.MIME_TYPE_DIR
            isDir = true
        }

    private val parentRequest =
        ProviderDirectoryLoader.Request(
            key = "remote:/dir",
            remoteName = "remote",
            path = "dir",
            notificationUri = Uri.parse("content://test/parent"),
        )

    private fun treeUri(rooted: String): Uri = DocumentsContract.buildTreeDocumentUri(BuildConfig.VCP_AUTHORITY, rooted)

    private fun operationsFor(
        client: FakeProviderRcdClient,
        loader: ProviderDirectoryLoader,
        notifications: MutableList<Uri>,
    ): ProviderDocumentOperations =
        ProviderDocumentOperations(
            gateway = FakeProviderRcdGateway(client),
            cache = LoaderDocumentCache(loader),
            permissions = DocumentPermissionManager(PermissionStub()),
            notifier = DocumentNotifier { notifications.add(it) },
        )

    @Test(timeout = 15_000)
    fun concurrentDirectoryCreateFailurePreservesSuffixedSiblingInRealLoader() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val client = FakeProviderRcdClient()
        val parentItems = CopyOnWriteArrayList<ListItem>()
        client.onList = { _, path -> if (path == "dir") parentItems.toTypedArray() else emptyArray() }
        val mkDirPaths = CopyOnWriteArrayList<String>()
        val mkDirCalls = AtomicInteger()
        val firstMkDirStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        client.onMkDir = { _, path ->
            mkDirPaths.add(path)
            if (mkDirCalls.incrementAndGet() == 1) {
                firstMkDirStarted.countDown()
                assertTrue(releaseFirst.await(3, TimeUnit.SECONDS))
                throw FakeRcdOpException("read-only")
            }
        }
        val state = VirtualFileState()
        val loader = ProviderDirectoryLoader(FakeProviderRcdGateway(client), state, scope) {}
        val notifications = CopyOnWriteArrayList<Uri>()
        val operations = operationsFor(client, loader, notifications)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val failing =
                executor.submit<String> { createDir(operations, "sub") }
            assertTrue(firstMkDirStarted.await(3, TimeUnit.SECONDS))
            val succeeding =
                executor.submit<String> { createDir(operations, "sub") }
            assertEquals("rclone/remotes/remote:/dir/sub (2)", succeeding.get(3, TimeUnit.SECONDS))
            parentItems.add(dirItem("dir/sub"))
            parentItems.add(dirItem("dir/sub (2)"))
            assertTrue(loader.resolve(parentRequest, timeoutMillis = 3_000L) is ProviderDirectoryLoader.Snapshot.Ready)
            releaseFirst.countDown()

            val firstError =
                assertThrows(ExecutionException::class.java) { failing.get(3, TimeUnit.SECONDS) }
            assertTrue(firstError.cause is FileNotFoundException)
            assertEquals(setOf("dir/sub", "dir/sub (2)"), mkDirPaths.toSet())
            assertNull(loader.findItem("remote:/dir/sub"))
            assertNull(state.get("remote:/dir/sub").item)
            assertEquals("sub (2)", loader.findItem("remote:/dir/sub (2)")?.name)
            assertEquals(STICKY, state.get("remote:/dir/sub (2)").getFlags())
            val parentSnapshot = loader.query(parentRequest)
            assertTrue(parentSnapshot is ProviderDirectoryLoader.Snapshot.Ready)
            val parentNames =
                (parentSnapshot as ProviderDirectoryLoader.Snapshot.Ready).items.map { it.name }.toSet()
            assertTrue(parentNames.contains("sub (2)"))
            assertFalse(parentNames.contains("sub"))
            assertEquals(listOf(treeUri("rclone/remotes/remote:/dir/sub (2)")), notifications)
        } finally {
            releaseFirst.countDown()
            executor.shutdownNow()
            scope.cancel()
        }
    }

    @Test(timeout = 15_000)
    fun deleteDirectoryRevokesAndNotifiesReadySlotChildEvictedFromState() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val client = FakeProviderRcdClient()
        val dir = dirItem("dir")
        val child =
            ListItem().apply {
                path = "dir/child.txt"
                name = "child.txt"
                mimeType = "text/plain"
                isDir = false
            }
        client.onList = { _, path ->
            when (path) {
                "" -> arrayOf(dir)
                "dir" -> arrayOf(child)
                else -> emptyArray()
            }
        }
        val state = VirtualFileState()
        val loader = ProviderDirectoryLoader(FakeProviderRcdGateway(client), state, scope) {}
        val rootRequest =
            ProviderDirectoryLoader.Request(
                key = "remote:/",
                remoteName = "remote",
                path = "",
                notificationUri = Uri.parse("content://test/root"),
            )
        val revoked = CopyOnWriteArrayList<String>()
        val notifications = CopyOnWriteArrayList<Uri>()
        val operations =
            ProviderDocumentOperations(
                gateway = FakeProviderRcdGateway(client),
                cache = LoaderDocumentCache(loader),
                permissions = DocumentPermissionManager(PermissionStub(revoked)),
                notifier = DocumentNotifier { notifications.add(it) },
            )
        try {
            assertTrue(loader.resolve(rootRequest, timeoutMillis = 3_000L) is ProviderDirectoryLoader.Snapshot.Ready)
            assertTrue(loader.resolve(parentRequest, timeoutMillis = 3_000L) is ProviderDirectoryLoader.Snapshot.Ready)
            state.removeCached("remote:/dir/child.txt")
            assertNull(state.get("remote:/dir/child.txt").item)

            operations.deleteDocument("rclone/remotes/remote:/dir")

            assertTrue(revoked.contains("rclone/remotes/remote:/dir"))
            assertTrue(revoked.contains("rclone/remotes/remote:/dir/child.txt"))
            assertTrue(notifications.contains(treeUri("rclone/remotes/remote:/dir")))
            assertTrue(notifications.contains(treeUri("rclone/remotes/remote:/dir/child.txt")))
        } finally {
            scope.cancel()
        }
    }

    private fun createDir(
        operations: ProviderDocumentOperations,
        name: String,
    ): String =
        operations.createDocument(
            "rclone/remotes/remote:/dir",
            DocumentsContract.Document.MIME_TYPE_DIR,
            name,
        )
}
