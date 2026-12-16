package ca.pkay.rcloneexplorer.saf

import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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

@RunWith(RobolectricTestRunner::class)
class ProviderDocumentOperationsTest {
    private class FakeCache : ProviderDocumentCache {
        val items = HashMap<String, ListItem>()
        val putStickies = ArrayList<Pair<String, ListItem>>()
        val removed = ArrayList<String>()
        val resolveCalls = ArrayList<String>()
        val refreshCalls = ArrayList<String>()
        var itemResolver: (String) -> ListItem? = { null }
        var directoryRefresher: (String) -> Boolean = { true }

        override fun findItem(shortDocumentId: String): ListItem? = items[shortDocumentId]

        override fun resolveItem(shortDocumentId: String): ListItem? {
            resolveCalls.add(shortDocumentId)
            val resolved = itemResolver(shortDocumentId)
            if (resolved != null) items[shortDocumentId] = resolved
            return resolved
        }

        override fun refreshDirectory(directoryDocumentId: String): Boolean {
            refreshCalls.add(directoryDocumentId)
            return directoryRefresher(directoryDocumentId)
        }

        override fun putSticky(
            shortDocumentId: String,
            item: ListItem,
        ) {
            items[shortDocumentId] = item
            putStickies.add(shortDocumentId to item)
        }

        override fun remove(shortDocumentId: String) {
            removed.add(shortDocumentId)
            items.remove(shortDocumentId)
        }
    }

    private class FakePermissions : PermissionEnvironment {
        val revoked = ArrayList<String>()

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
            revoked.add(documentId)
        }
    }

    private class Fixture {
        val client = FakeProviderRcdClient()
        val gateway = FakeProviderRcdGateway(client)
        val cache = FakeCache()
        val permissionsEnvironment = FakePermissions()
        val notifications = ArrayList<Uri>()
        val notifier = DocumentNotifier { notifications.add(it) }
        val operations =
            ProviderDocumentOperations(
                gateway = gateway,
                cache = cache,
                permissions = DocumentPermissionManager(permissionsEnvironment),
                notifier = notifier,
            )
        val calls = ArrayList<Any>()
        val listCalls = ArrayList<String>()

        init {
            cache.directoryRefresher = { directoryId ->
                val canonical = DocumentIds.getCanonicalDocumentId(directoryId)
                val remoteName = DocumentIds.getRemoteName(canonical)
                val path = DocumentIds.getPathAfterColon(canonical)
                val items = client.onList(remoteName, path)?.toList()
                if (items == null) {
                    false
                } else {
                    listCalls.add("$remoteName:$path")
                    cacheRemoteItems(remoteName, items)
                    true
                }
            }
            cache.itemResolver = { documentId ->
                val canonical = DocumentIds.getCanonicalDocumentId(documentId)
                val parent = DocumentIds.getCanonicalDocumentId(DocumentIds.getParent(canonical))
                val remoteName = DocumentIds.getRemoteName(canonical)
                val path = DocumentIds.getPathAfterColon(parent)
                val items = client.onList(remoteName, path)?.toList()
                if (items == null) {
                    null
                } else {
                    listCalls.add("$remoteName:$path")
                    cacheRemoteItems(remoteName, items)
                    items.firstOrNull {
                        remoteKey(remoteName, it) == canonical
                    }
                }
            }
            client.onMkDir = { remote, path -> calls.add(listOf("mkdir", remote, path)) }
            client.onMoveFile = { srcRemote, srcPath, dstRemote, dstPath, handler ->
                calls.add(listOf("moveFile", srcRemote, srcPath, dstRemote, dstPath))
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
            client.onDeleteFile = { remote, path, handler ->
                calls.add(listOf("deleteFile", remote, path))
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
            client.onPurge = { remote, path, handler ->
                calls.add(listOf("purge", remote, path))
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
            client.onCopy = { srcFs, dstFs, handler ->
                calls.add(listOf("copy", srcFs, dstFs))
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
            client.onCopyFile = { srcRemote, srcPath, dstRemote, dstPath, handler ->
                calls.add(listOf("copyFile", srcRemote, srcPath, dstRemote, dstPath))
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
            client.onMove = { srcFs, dstFs, handler ->
                calls.add(listOf("move", srcFs, dstFs))
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
        }

        private fun cacheRemoteItems(
            remoteName: String,
            items: List<ListItem>,
        ) {
            for (item in items) {
                val key = remoteKey(remoteName, item) ?: continue
                cache.items[key] = item
            }
        }

        private fun remoteKey(
            remoteName: String,
            item: ListItem,
        ): String? {
            val path = item.path ?: item.name ?: return null
            return DocumentIds.getItemDocumentId(remoteName, path)
        }
    }

    private fun fileItem(
        path: String,
        name: String = path.substringAfterLast('/'),
    ): ListItem =
        ListItem().apply {
            this.path = path
            this.name = name
            mimeType = "text/plain"
            isDir = false
        }

    private fun dirItem(path: String): ListItem =
        fileItem(path, path.substringAfterLast('/')).apply {
            mimeType = DocumentsContract.Document.MIME_TYPE_DIR
            isDir = true
        }

    private fun treeUri(rooted: String): Uri = DocumentsContract.buildTreeDocumentUri(BuildConfig.VCP_AUTHORITY, rooted)

    @Test
    fun createDocumentUsesConflictSuffixForItemNameAndNormalizesParent() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt", "file.txt")

        val created =
            fixture.operations.createDocument(
                "rclone/remotes/remote:/dir",
                "text/plain",
                "file.txt",
            )

        assertEquals("rclone/remotes/remote:/dir/file.txt (2)", created)
        assertEquals(listOf("remote:/dir"), fixture.cache.refreshCalls)
        val (cacheId, item) = fixture.cache.putStickies.single()
        assertEquals("remote:/dir/file.txt (2)", cacheId)
        assertEquals("file.txt (2)", item.name)
        assertEquals("dir/file.txt (2)", item.path)
        assertEquals(listOf(treeUri("rclone/remotes/remote:/dir/file.txt (2)")), fixture.notifications)
    }

    @Test
    fun createDocumentRefreshesParentOnEmptyCacheAndSuffixesExistingRemoteSibling() {
        val fixture = Fixture()
        fixture.client.onList = { _, path ->
            if (path == "dir") arrayOf(fileItem("dir/file.txt")) else emptyArray()
        }

        val created =
            fixture.operations.createDocument(
                "rclone/remotes/remote:/dir",
                "text/plain",
                "file.txt",
            )

        assertEquals("rclone/remotes/remote:/dir/file.txt (2)", created)
        assertEquals(listOf("remote:dir"), fixture.listCalls)
        assertEquals(listOf("remote:/dir"), fixture.cache.refreshCalls)
        val (cacheId, _) = fixture.cache.putStickies.single()
        assertEquals("remote:/dir/file.txt (2)", cacheId)
        assertTrue(fixture.calls.isEmpty())
    }

    @Test
    fun createDocumentRefreshesStaleParentBeforeChoosingConflictSuffix() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/other.txt"] = fileItem("dir/other.txt")
        fixture.client.onList = { _, path ->
            if (path == "dir") arrayOf(fileItem("dir/file.txt")) else emptyArray()
        }

        val created =
            fixture.operations.createDocument(
                "rclone/remotes/remote:/dir",
                "text/plain",
                "file.txt",
            )

        assertEquals("rclone/remotes/remote:/dir/file.txt (2)", created)
        assertEquals(listOf("remote:dir"), fixture.listCalls)
        val (cacheId, _) = fixture.cache.putStickies.single()
        assertTrue(cacheId.endsWith("file.txt (2)"))
    }

    @Test(timeout = 15_000)
    fun concurrentCreatesRefreshOutsideLockAndGetUniqueSuffixes() {
        val fixture = Fixture()
        val refreshStarted = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        val refreshCalls = AtomicInteger()
        fixture.cache.directoryRefresher = { _ ->
            if (refreshCalls.incrementAndGet() == 1) {
                refreshStarted.countDown()
                assertTrue(releaseRefresh.await(3, TimeUnit.SECONDS))
            }
            true
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first =
                executor.submit<String> {
                    fixture.operations.createDocument(
                        "rclone/remotes/remote:/dir",
                        "text/plain",
                        "file.txt",
                    )
                }
            assertTrue(refreshStarted.await(3, TimeUnit.SECONDS))
            val second =
                executor.submit<String> {
                    fixture.operations.createDocument(
                        "rclone/remotes/remote:/dir",
                        "text/plain",
                        "file.txt",
                    )
                }
            val firstCompleted = second.get(2, TimeUnit.SECONDS)
            assertEquals("rclone/remotes/remote:/dir/file.txt", firstCompleted)
            assertFalse(first.isDone)
            releaseRefresh.countDown()
            val secondCompleted = first.get(3, TimeUnit.SECONDS)
            assertEquals("rclone/remotes/remote:/dir/file.txt (2)", secondCompleted)
            val reservedIds = fixture.cache.putStickies.map { it.first }
            assertEquals(
                setOf("remote:/dir/file.txt", "remote:/dir/file.txt (2)"),
                reservedIds.toSet(),
            )
            assertEquals(2, fixture.cache.putStickies.size)
            assertTrue(fixture.calls.isEmpty())
        } finally {
            releaseRefresh.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun createDocumentFailsWithoutWritingWhenParentRefreshFails() {
        val fixture = Fixture()
        fixture.cache.directoryRefresher = { false }

        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.createDocument(
                "rclone/remotes/remote:/dir",
                "text/plain",
                "file.txt",
            )
        }

        assertTrue(fixture.cache.putStickies.isEmpty())
        assertTrue(fixture.notifications.isEmpty())
        assertTrue(fixture.calls.isEmpty())
    }

    @Test
    fun createDocumentSanitizesSlashesAndCreatesDirectoriesThroughRcd() {
        val fixture = Fixture()

        val fileId =
            fixture.operations.createDocument(
                "rclone/remotes/remote:/",
                "text/plain",
                "a/b.txt",
            )
        assertEquals("rclone/remotes/remote:/a_b.txt", fileId)
        assertEquals(
            "a_b.txt",
            fixture.cache.putStickies
                .single()
                .second.name,
        )

        val dirId =
            fixture.operations.createDocument(
                "rclone/remotes/remote:/dir",
                DocumentsContract.Document.MIME_TYPE_DIR,
                "sub",
            )
        assertEquals("rclone/remotes/remote:/dir/sub", dirId)
        assertEquals(listOf("mkdir", "remote", "dir/sub"), fixture.calls.single())
        assertEquals(2, fixture.cache.putStickies.size)
        val (dirCacheId, dirItem) = fixture.cache.putStickies.last()
        assertEquals("remote:/dir/sub", dirCacheId)
        assertTrue(dirItem.isDir)
        assertEquals("sub", dirItem.name)
        assertEquals("dir/sub", dirItem.path)

        val notificationsBeforeFailure = fixture.notifications.toList()
        fixture.client.onMkDir = { _, _ -> throw FakeRcdOpException("read-only") }
        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.createDocument(
                "rclone/remotes/remote:/dir",
                DocumentsContract.Document.MIME_TYPE_DIR,
                "other",
            )
        }
        val lastSticky = fixture.cache.putStickies.last()
        assertEquals("remote:/dir/other", lastSticky.first)
        assertEquals(listOf("remote:/dir/other"), fixture.cache.removed)
        assertFalse(fixture.cache.items.containsKey("remote:/dir/other"))
        assertTrue(fixture.cache.items.containsKey("remote:/dir/sub"))
        assertEquals(notificationsBeforeFailure, fixture.notifications)
    }

    @Test(timeout = 15_000)
    fun concurrentDirectoryCreateFailureRemovesOnlyFailedReservation() {
        val fixture = Fixture()
        val firstMkDirStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val mkDirCalls = AtomicInteger()
        val mkDirPaths = CopyOnWriteArrayList<String>()
        fixture.client.onMkDir = { _, path ->
            mkDirPaths.add(path)
            if (mkDirCalls.incrementAndGet() == 1) {
                firstMkDirStarted.countDown()
                assertTrue(releaseFirst.await(3, TimeUnit.SECONDS))
                throw FakeRcdOpException("read-only")
            }
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val failing =
                executor.submit<String> {
                    fixture.operations.createDocument(
                        "rclone/remotes/remote:/dir",
                        DocumentsContract.Document.MIME_TYPE_DIR,
                        "sub",
                    )
                }
            assertTrue(firstMkDirStarted.await(3, TimeUnit.SECONDS))
            val succeeding =
                executor.submit<String> {
                    fixture.operations.createDocument(
                        "rclone/remotes/remote:/dir",
                        DocumentsContract.Document.MIME_TYPE_DIR,
                        "sub",
                    )
                }
            assertEquals(
                "rclone/remotes/remote:/dir/sub (2)",
                succeeding.get(2, TimeUnit.SECONDS),
            )
            releaseFirst.countDown()
            val firstError =
                assertThrows(ExecutionException::class.java) {
                    failing.get(3, TimeUnit.SECONDS)
                }
            assertTrue(firstError.cause is FileNotFoundException)
            assertEquals(setOf("dir/sub", "dir/sub (2)"), mkDirPaths.toSet())
            assertEquals(listOf("remote:/dir/sub"), fixture.cache.removed)
            assertFalse(fixture.cache.items.containsKey("remote:/dir/sub"))
            assertTrue(fixture.cache.items.containsKey("remote:/dir/sub (2)"))
            assertEquals(
                listOf(treeUri("rclone/remotes/remote:/dir/sub (2)")),
                fixture.notifications,
            )
        } finally {
            releaseFirst.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun renameDocumentMovesFileRemovesSourceCacheAndNotifiesBothIds() {
        val fixture = Fixture()

        val target =
            fixture.operations.renameDocument(
                "rclone/remotes/remote:/dir/old.txt",
                "new.txt",
            )

        assertEquals("rclone/remotes/remote:/dir/new.txt", target)
        assertEquals(
            listOf("moveFile", "remote", "dir/old.txt", "remote", "dir/new.txt"),
            fixture.calls.single(),
        )
        assertEquals(listOf("remote:/dir/old.txt"), fixture.cache.removed)
        assertEquals(
            listOf(
                treeUri("rclone/remotes/remote:/dir/old.txt"),
                treeUri("rclone/remotes/remote:/dir/new.txt"),
            ),
            fixture.notifications,
        )
        assertTrue(fixture.permissionsEnvironment.revoked.isEmpty())
    }

    @Test
    fun deleteDocumentUsesCacheOnlyAndRevokesPermissionOnSuccess() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")

        fixture.operations.deleteDocument("rclone/remotes/remote:/dir/file.txt")

        assertEquals(listOf("deleteFile", "remote", "dir/file.txt"), fixture.calls.single())
        assertEquals(listOf("remote:/dir/file.txt"), fixture.cache.removed)
        assertEquals(listOf("rclone/remotes/remote:/dir/file.txt"), fixture.permissionsEnvironment.revoked)
        assertEquals(listOf(treeUri("rclone/remotes/remote:/dir/file.txt")), fixture.notifications)
    }

    @Test
    fun deleteDirectoryUsesPurge() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir"] = dirItem("dir")
        fixture.operations.deleteDocument("rclone/remotes/remote:/dir")
        assertEquals(listOf("purge", "remote", "dir"), fixture.calls.single())
    }

    @Test
    fun deleteDocumentResolvesColdCacheThroughRcdAndDeletesExistingFile() {
        val fixture = Fixture()
        fixture.client.onList = { _, path ->
            if (path == "dir") arrayOf(fileItem("dir/file.txt")) else emptyArray()
        }

        fixture.operations.deleteDocument("rclone/remotes/remote:/dir/file.txt")

        assertEquals(listOf("remote:dir"), fixture.listCalls)
        assertEquals(listOf("deleteFile", "remote", "dir/file.txt"), fixture.calls.single())
        assertEquals(listOf("remote:/dir/file.txt"), fixture.cache.removed)
        assertEquals(listOf("rclone/remotes/remote:/dir/file.txt"), fixture.permissionsEnvironment.revoked)
        assertEquals(listOf(treeUri("rclone/remotes/remote:/dir/file.txt")), fixture.notifications)
    }

    @Test
    fun missingColdCacheDocumentFailsAfterResolvingParent() {
        val fixture = Fixture()
        fixture.client.onList = { _, path ->
            if (path == "dir") arrayOf(fileItem("dir/other.txt")) else emptyArray()
        }

        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.deleteDocument("rclone/remotes/remote:/dir/missing.txt")
        }

        assertEquals(listOf("remote:dir"), fixture.listCalls)
        assertTrue(fixture.calls.isEmpty())
        assertTrue(fixture.cache.removed.isEmpty())
    }

    @Test
    fun movingFileAndDirectoryCleansUpSourceCacheAndRevokesPermission() {
        val fixture = Fixture()
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")
        val target =
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        assertEquals("rclone/remotes/remote:/dest/file.txt", target)
        assertEquals(
            listOf("moveFile", "remote", "src/file.txt", "remote", "dest/file.txt"),
            fixture.calls.single(),
        )
        assertEquals(listOf("remote:/src/file.txt"), fixture.cache.removed)
        assertEquals(listOf("rclone/remotes/remote:/src/file.txt"), fixture.permissionsEnvironment.revoked)
        assertEquals(
            listOf(
                treeUri("rclone/remotes/remote:/src/file.txt"),
                treeUri("rclone/remotes/remote:/dest/file.txt"),
            ),
            fixture.notifications,
        )

        val directoryFixture = Fixture()
        directoryFixture.cache.items["remote:/src/dir"] = dirItem("src/dir")
        directoryFixture.operations.moveDocument(
            "rclone/remotes/remote:/src/dir",
            "rclone/remotes/remote:/dest",
        )
        assertEquals(listOf("move", "remote:src/dir", "remote:dest/dir"), directoryFixture.calls.single())
    }

    @Test
    fun moveResolvesColdCacheThroughRcd() {
        val fixture = Fixture()
        fixture.client.onList = { _, path ->
            if (path == "src") arrayOf(fileItem("src/file.txt")) else emptyArray()
        }

        val target =
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )

        assertEquals("rclone/remotes/remote:/dest/file.txt", target)
        assertEquals(listOf("remote:src"), fixture.listCalls)
        assertEquals(
            listOf("moveFile", "remote", "src/file.txt", "remote", "dest/file.txt"),
            fixture.calls.single(),
        )
    }

    @Test
    fun copyResolvesColdCacheThroughRcdAndUsesFileAndDirectoryOperations() {
        val cold = Fixture()
        cold.client.onList = { _, path ->
            if (path == "src") arrayOf(fileItem("src/file.txt")) else emptyArray()
        }
        val coldTarget =
            cold.operations.copyDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        assertEquals("rclone/remotes/remote:/dest/file.txt", coldTarget)
        assertEquals(listOf("remote:src"), cold.listCalls)
        assertEquals(
            listOf("copyFile", "remote", "src/file.txt", "remote", "dest/file.txt"),
            cold.calls.single(),
        )
        assertEquals(listOf(treeUri("rclone/remotes/remote:/dest/file.txt")), cold.notifications)

        val missing = Fixture()
        missing.client.onList = { _, _ -> emptyArray() }
        assertThrows(FileNotFoundException::class.java) {
            missing.operations.copyDocument(
                "rclone/remotes/remote:/missing.txt",
                "rclone/remotes/remote:/dest",
            )
        }
        assertEquals(listOf("remote:"), missing.listCalls)
        assertTrue(missing.calls.isEmpty())

        val fixture = Fixture()
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")
        val target =
            fixture.operations.copyDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        assertEquals("rclone/remotes/remote:/dest/file.txt", target)
        assertEquals(
            listOf("copyFile", "remote", "src/file.txt", "remote", "dest/file.txt"),
            fixture.calls.single(),
        )
        assertEquals(listOf(treeUri("rclone/remotes/remote:/dest/file.txt")), fixture.notifications)

        val directoryFixture = Fixture()
        directoryFixture.cache.items["remote:/src/dir"] = dirItem("src/dir")
        directoryFixture.operations.copyDocument(
            "rclone/remotes/remote:/src/dir",
            "rclone/remotes/remote:/dest",
        )
        assertEquals(listOf("copy", "remote:src/dir", "remote:dest/dir"), directoryFixture.calls.single())
    }

    @Test
    fun failedJobLeavesCacheAndPermissionsUntouched() {
        val fixture = Fixture()
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")
        fixture.client.onDeleteFile = { _, _, handler ->
            handler.handleJobStatus(
                RcloneRcd.JobStatusResponse().apply {
                    success = false
                    error = "failed"
                    finished = true
                },
            )
        }

        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.deleteDocument("rclone/remotes/remote:/src/file.txt")
        }
        assertTrue(fixture.cache.removed.isEmpty())
        assertTrue(fixture.permissionsEnvironment.revoked.isEmpty())
        assertTrue(fixture.notifications.isEmpty())
        assertSame(fixture.cache.items["remote:/src/file.txt"], fixture.cache.items["remote:/src/file.txt"])
    }

    @Test
    fun listenerSideEffectFailuresDoNotEscapeOrSkipRemainingCleanup() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")
        val throwingNotifier = DocumentNotifier { throw IllegalStateException("notify failed") }
        val throwingPermissions =
            DocumentPermissionManager(
                object : PermissionEnvironment by fixture.permissionsEnvironment {
                    override fun revokeDocumentPermission(documentId: String): Unit =
                        throw IllegalArgumentException("revoke failed")
                },
            )
        val operations =
            ProviderDocumentOperations(
                gateway = fixture.gateway,
                cache = fixture.cache,
                permissions = throwingPermissions,
                notifier = throwingNotifier,
            )

        operations.deleteDocument("rclone/remotes/remote:/dir/file.txt")

        assertEquals(listOf("remote:/dir/file.txt"), fixture.cache.removed)
        assertEquals(listOf("deleteFile", "remote", "dir/file.txt"), fixture.calls.single())
    }

    @Test
    fun remoteDocumentMutationsAreRejected() {
        val fixture = Fixture()
        assertThrows(UnsupportedOperationException::class.java) {
            fixture.operations.deleteDocument("rclone/remotes/remote:")
        }
        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.renameDocument("rclone/remotes/remote:", "x")
        }
        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.copyDocument(
                "rclone/remotes/remote:",
                "rclone/remotes/remote:/dest",
            )
        }
        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:",
                "rclone/remotes/remote:/dest",
            )
        }
        assertNull(fixture.cache.putStickies.firstOrNull())
    }
}
