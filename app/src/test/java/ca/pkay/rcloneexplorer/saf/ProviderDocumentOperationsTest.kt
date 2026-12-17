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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@Suppress("LargeClass")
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

        override fun removeTree(shortDocumentId: String): List<String> {
            val prefix = "$shortDocumentId/"
            val ids = items.keys.filter { it == shortDocumentId || it.startsWith(prefix) }.sorted()
            for (id in ids) {
                removed.add(id)
                items.remove(id)
            }
            if (ids.isEmpty()) removed.add(shortDocumentId)
            return ids.ifEmpty { listOf(shortDocumentId) }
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

    private class Fixture(
        val client: FakeProviderRcdClient = FakeProviderRcdClient(),
        jobLockFactory: () -> RcdJobLock = { RcdJobLock() },
        reconcileTimeoutMillis: Long = ProviderDocumentOperations.DEFAULT_RECONCILE_TIMEOUT_MS,
        stopWaitMillis: Long = ProviderDocumentOperations.DEFAULT_STOP_WAIT_MS,
        reservationTtlMillis: Long = ProviderDocumentOperations.DEFAULT_RESERVATION_TTL_MS,
        reservationClock: () -> Long = System::currentTimeMillis,
    ) {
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
                jobLockFactory = jobLockFactory,
                reconcileTimeoutMillis = reconcileTimeoutMillis,
                stopWaitMillis = stopWaitMillis,
                reservationTtlMillis = reservationTtlMillis,
                reservationClock = reservationClock,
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
    fun renameFileCollisionRefreshesTargetParentAndUsesConflictSuffix() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/old.txt"] = fileItem("dir/old.txt")
        fixture.client.onList = { _, path ->
            if (path == "dir") arrayOf(fileItem("dir/new.txt")) else emptyArray()
        }

        val target =
            fixture.operations.renameDocument(
                "rclone/remotes/remote:/dir/old.txt",
                "new.txt",
            )

        assertEquals("rclone/remotes/remote:/dir/new.txt (2)", target)
        assertEquals(listOf("remote:dir"), fixture.listCalls)
        assertEquals(listOf("remote:/dir"), fixture.cache.refreshCalls)
        assertEquals(
            listOf("moveFile", "remote", "dir/old.txt", "remote", "dir/new.txt (2)"),
            fixture.calls.single(),
        )
        assertEquals(listOf("remote:/dir/old.txt"), fixture.cache.removed)
        assertEquals(
            listOf(
                treeUri("rclone/remotes/remote:/dir/old.txt"),
                treeUri("rclone/remotes/remote:/dir/new.txt (2)"),
            ),
            fixture.notifications,
        )
        assertTrue(fixture.permissionsEnvironment.revoked.isEmpty())
    }

    @Test
    fun renameDirectoryCollisionUsesConflictSuffixAndRevokesOldDescendants() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/old"] = dirItem("dir/old")
        fixture.cache.items["remote:/dir/old/a.txt"] = fileItem("dir/old/a.txt")
        fixture.client.onList = { _, path ->
            if (path == "dir") arrayOf(dirItem("dir/new")) else emptyArray()
        }

        val target =
            fixture.operations.renameDocument(
                "rclone/remotes/remote:/dir/old",
                "new",
            )

        assertEquals("rclone/remotes/remote:/dir/new (2)", target)
        assertEquals(
            listOf(listOf("move", "remote:dir/old", "remote:dir/new (2)")),
            fixture.calls,
        )
        assertEquals(
            setOf("remote:/dir/old", "remote:/dir/old/a.txt"),
            fixture.cache.removed.toSet(),
        )
        assertEquals(
            setOf(
                "rclone/remotes/remote:/dir/old",
                "rclone/remotes/remote:/dir/old/a.txt",
            ),
            fixture.permissionsEnvironment.revoked.toSet(),
        )
        assertEquals(
            setOf(
                treeUri("rclone/remotes/remote:/dir/old"),
                treeUri("rclone/remotes/remote:/dir/old/a.txt"),
                treeUri("rclone/remotes/remote:/dir/new (2)"),
                treeUri("rclone/remotes/remote:/dir/new (2)/a.txt"),
            ),
            fixture.notifications.toSet(),
        )
    }

    @Test
    fun renameAndMoveToSamePathAreNoOpsWithoutRemoteMutation() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")

        val renamed = fixture.operations.renameDocument("rclone/remotes/remote:/dir/file.txt", "file.txt")
        val moved = fixture.operations.moveDocument("rclone/remotes/remote:/dir/file.txt", "rclone/remotes/remote:/dir")

        assertEquals("rclone/remotes/remote:/dir/file.txt", renamed)
        assertEquals("rclone/remotes/remote:/dir/file.txt", moved)
        assertTrue(fixture.calls.isEmpty())
        assertTrue(fixture.cache.putStickies.isEmpty())
        assertTrue(fixture.cache.removed.isEmpty())
        assertTrue(fixture.notifications.isEmpty())
        assertTrue(fixture.cache.items.containsKey("remote:/dir/file.txt"))
    }

    @Test
    fun renameMissingSourceFailsWithoutMutationOrReservation() {
        for (displayName in listOf("missing.txt", "new.txt")) {
            val fixture = Fixture()

            assertThrows(FileNotFoundException::class.java) {
                fixture.operations.renameDocument(
                    "rclone/remotes/remote:/dir/missing.txt",
                    displayName,
                )
            }

            assertTrue(fixture.calls.isEmpty())
            assertTrue(fixture.cache.putStickies.isEmpty())
            assertTrue(fixture.cache.removed.isEmpty())
            assertTrue(fixture.notifications.isEmpty())
        }
    }

    @Test(timeout = 15_000)
    fun concurrentRenamesReserveDistinctTargetsAndPopulateTargetCache() {
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val destinations = CopyOnWriteArrayList<String>()
        val callCount = AtomicInteger()
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/a.txt"] = fileItem("dir/a.txt")
        fixture.cache.items["remote:/dir/b.txt"] = fileItem("dir/b.txt")
        fixture.client.onMoveFile = { _, srcPath, _, dstPath, handler ->
            destinations.add("$srcPath->$dstPath")
            if (callCount.incrementAndGet() == 1) {
                firstStarted.countDown()
                assertTrue(releaseFirst.await(3, TimeUnit.SECONDS))
            }
            handler.handleJobStatus(FakeProviderRcdClient.successStatus())
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val first =
                executor.submit<String> {
                    fixture.operations.renameDocument(
                        "rclone/remotes/remote:/dir/a.txt",
                        "new.txt",
                    )
                }
            assertTrue(firstStarted.await(3, TimeUnit.SECONDS))

            val second =
                fixture.operations.renameDocument(
                    "rclone/remotes/remote:/dir/b.txt",
                    "new.txt",
                )

            assertEquals("rclone/remotes/remote:/dir/new.txt (2)", second)
            assertTrue(fixture.cache.items.containsKey("remote:/dir/new.txt"))
            assertTrue(fixture.cache.items.containsKey("remote:/dir/new.txt (2)"))
            assertEquals("new.txt", fixture.cache.items["remote:/dir/new.txt"]?.name)
            assertEquals("new.txt (2)", fixture.cache.items["remote:/dir/new.txt (2)"]?.name)
            assertTrue(fixture.cache.items.containsKey("remote:/dir/a.txt"))
            assertFalse(fixture.cache.items.containsKey("remote:/dir/b.txt"))

            releaseFirst.countDown()
            assertEquals(
                "rclone/remotes/remote:/dir/new.txt",
                first.get(3, TimeUnit.SECONDS),
            )
            assertFalse(fixture.cache.items.containsKey("remote:/dir/a.txt"))
            assertTrue(fixture.cache.items.containsKey("remote:/dir/new.txt"))
            assertTrue(fixture.cache.items.containsKey("remote:/dir/new.txt (2)"))
            assertEquals(
                setOf("dir/a.txt->dir/new.txt", "dir/b.txt->dir/new.txt (2)"),
                destinations.toSet(),
            )
        } finally {
            releaseFirst.countDown()
            executor.shutdownNow()
        }
    }

    @Test(timeout = 15_000)
    fun pendingRenameReservationBlocksRetryAndLateSuccessReconcilesTargetCache() {
        val handlers = CopyOnWriteArrayList<RcloneRcd.JobStatusHandler>()
        val destinations = CopyOnWriteArrayList<String>()
        val fixture =
            Fixture(
                jobLockFactory = { RcdJobLock(30) },
                reconcileTimeoutMillis = 50,
                stopWaitMillis = 50,
            )
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")
        fixture.client.onMoveFile = { _, _, _, dstPath, handler ->
            destinations.add(dstPath)
            if (handlers.isEmpty()) {
                handlers.add(handler)
            } else {
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
        }

        val pending =
            assertThrows(RcdJobPendingException::class.java) {
                fixture.operations.renameDocument(
                    "rclone/remotes/remote:/dir/file.txt",
                    "new.txt",
                )
            }
        assertFalse(pending.retryable)
        assertTrue(fixture.cache.items.containsKey("remote:/dir/new.txt"))

        val retried =
            fixture.operations.renameDocument(
                "rclone/remotes/remote:/dir/file.txt",
                "new.txt",
            )

        assertEquals("rclone/remotes/remote:/dir/new.txt (2)", retried)
        assertEquals(listOf("dir/new.txt", "dir/new.txt (2)"), destinations)
        assertNull(fixture.cache.items["remote:/dir/file.txt"])
        assertTrue(fixture.cache.items.containsKey("remote:/dir/new.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dir/new.txt (2)"))

        handlers.single().handleJobStatus(FakeProviderRcdClient.successStatus())

        assertFalse(fixture.cache.items.containsKey("remote:/dir/file.txt"))
        assertEquals("new.txt", fixture.cache.items["remote:/dir/new.txt"]?.name)
        assertEquals("new.txt (2)", fixture.cache.items["remote:/dir/new.txt (2)"]?.name)
        assertEquals(
            setOf(
                treeUri("rclone/remotes/remote:/dir/new.txt"),
                treeUri("rclone/remotes/remote:/dir/new.txt (2)"),
            ),
            fixture.notifications
                .filter { it.toString().contains("new.txt") }
                .toSet(),
        )
    }

    @Test(timeout = 15_000)
    fun pendingRenameLateFailureReleasesReservationForRetry() {
        val handlers = CopyOnWriteArrayList<RcloneRcd.JobStatusHandler>()
        val fixture =
            Fixture(
                jobLockFactory = { RcdJobLock(30) },
                reconcileTimeoutMillis = 50,
                stopWaitMillis = 50,
            )
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")
        fixture.client.onMoveFile = { _, _, _, _, handler ->
            if (handlers.isEmpty()) {
                handlers.add(handler)
            } else {
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
        }

        assertThrows(RcdJobPendingException::class.java) {
            fixture.operations.renameDocument(
                "rclone/remotes/remote:/dir/file.txt",
                "new.txt",
            )
        }
        assertTrue(fixture.cache.items.containsKey("remote:/dir/new.txt"))

        handlers.single().handleJobStatus(
            RcloneRcd.JobStatusResponse().apply {
                success = false
                finished = true
                error = "late failure"
            },
        )
        assertFalse(fixture.cache.items.containsKey("remote:/dir/new.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dir/file.txt"))

        val retried =
            fixture.operations.renameDocument(
                "rclone/remotes/remote:/dir/file.txt",
                "new.txt",
            )
        assertEquals("rclone/remotes/remote:/dir/new.txt", retried)
        assertFalse(fixture.cache.items.containsKey("remote:/dir/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dir/new.txt"))
    }

    @Test
    fun failedRenameJobRemovesReservedTargetAndKeepsSource() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")
        fixture.client.onMoveFile = { _, _, _, _, handler ->
            handler.handleJobStatus(
                RcloneRcd.JobStatusResponse().apply {
                    success = false
                    error = "failed"
                    finished = true
                },
            )
        }

        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.renameDocument(
                "rclone/remotes/remote:/dir/file.txt",
                "new.txt",
            )
        }

        assertEquals(listOf("remote:/dir/new.txt"), fixture.cache.removed)
        assertTrue(fixture.cache.items.containsKey("remote:/dir/file.txt"))
        assertFalse(fixture.cache.items.containsKey("remote:/dir/new.txt"))
        assertTrue(fixture.cache.putStickies.any { it.first == "remote:/dir/new.txt" })
        assertTrue(fixture.notifications.isEmpty())
    }

    @Test
    fun renameSubmitFailureRemovesReservedTargetAndKeepsSource() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")
        fixture.client.onMoveFile = { _, _, _, _, _ ->
            throw FakeRcdOpException("denied")
        }

        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.renameDocument(
                "rclone/remotes/remote:/dir/file.txt",
                "new.txt",
            )
        }

        assertEquals(listOf("remote:/dir/new.txt"), fixture.cache.removed)
        assertTrue(fixture.cache.items.containsKey("remote:/dir/file.txt"))
        assertFalse(fixture.cache.items.containsKey("remote:/dir/new.txt"))
        assertTrue(fixture.cache.putStickies.any { it.first == "remote:/dir/new.txt" })
        assertTrue(fixture.notifications.isEmpty())
    }

    @Test
    fun moveSubmitFailureRemovesReservedTargetAndKeepsSource() {
        val fixture = Fixture()
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")
        fixture.client.onMoveFile = { _, _, _, _, _ ->
            throw FakeRcdOpException("denied")
        }

        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        }

        assertEquals(listOf("remote:/dest/file.txt"), fixture.cache.removed)
        assertTrue(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertFalse(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertTrue(fixture.cache.putStickies.any { it.first == "remote:/dest/file.txt" })
        assertTrue(fixture.permissionsEnvironment.revoked.isEmpty())
        assertTrue(fixture.notifications.isEmpty())
    }

    @Test
    fun copySubmitFailureRemovesReservedTargetAndKeepsSource() {
        val fixture = Fixture()
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")
        fixture.client.onCopyFile = { _, _, _, _, _ ->
            throw FakeRcdOpException("denied")
        }

        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.copyDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        }

        assertEquals(listOf("remote:/dest/file.txt"), fixture.cache.removed)
        assertTrue(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertFalse(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertTrue(fixture.cache.putStickies.any { it.first == "remote:/dest/file.txt" })
        assertTrue(fixture.notifications.isEmpty())
    }

    @Test(timeout = 15_000)
    fun pendingCopyReservationBlocksRetryAndLateFailureReleasesTarget() {
        val handlers = CopyOnWriteArrayList<RcloneRcd.JobStatusHandler>()
        val destinations = CopyOnWriteArrayList<String>()
        val fixture =
            Fixture(
                jobLockFactory = { RcdJobLock(30) },
                reconcileTimeoutMillis = 50,
                stopWaitMillis = 50,
            )
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")
        fixture.client.onCopyFile = { _, _, _, dstPath, handler ->
            destinations.add(dstPath)
            if (handlers.isEmpty()) {
                handlers.add(handler)
            } else {
                handler.handleJobStatus(FakeProviderRcdClient.successStatus())
            }
        }

        assertThrows(RcdJobPendingException::class.java) {
            fixture.operations.copyDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        }
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))

        val retried =
            fixture.operations.copyDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        assertEquals("rclone/remotes/remote:/dest/file.txt (2)", retried)
        assertEquals(listOf("dest/file.txt", "dest/file.txt (2)"), destinations)
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt (2)"))

        handlers.single().handleJobStatus(
            RcloneRcd.JobStatusResponse().apply {
                success = false
                finished = true
                error = "late failure"
            },
        )
        assertFalse(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt (2)"))
        assertTrue(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertTrue(fixture.notifications.none { it.toString().endsWith("/dest/file.txt") })
    }

    @Test(timeout = 15_000)
    fun pendingMoveLateSuccessRetainsReservedTargetAndNotifies() {
        val handlers = CopyOnWriteArrayList<RcloneRcd.JobStatusHandler>()
        val fixture =
            Fixture(
                jobLockFactory = { RcdJobLock(30) },
                reconcileTimeoutMillis = 50,
                stopWaitMillis = 50,
            )
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")
        fixture.client.onMoveFile = { _, _, _, _, handler ->
            handlers.add(handler)
        }

        assertThrows(RcdJobPendingException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        }
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertTrue(fixture.notifications.isEmpty())

        handlers.single().handleJobStatus(FakeProviderRcdClient.successStatus())

        assertFalse(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertEquals(listOf("rclone/remotes/remote:/src/file.txt"), fixture.permissionsEnvironment.revoked)
        assertEquals(
            listOf(
                treeUri("rclone/remotes/remote:/src/file.txt"),
                treeUri("rclone/remotes/remote:/dest/file.txt"),
            ),
            fixture.notifications,
        )
    }

    @Test
    fun moveFileCollisionUsesConflictSuffix() {
        val fixture = Fixture()
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")
        fixture.client.onList = { _, path ->
            if (path == "dest") arrayOf(fileItem("dest/file.txt")) else emptyArray()
        }
        val movedFile =
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        assertEquals("rclone/remotes/remote:/dest/file.txt (2)", movedFile)
        assertEquals(listOf("remote:dest"), fixture.listCalls)
        assertEquals(
            listOf("moveFile", "remote", "src/file.txt", "remote", "dest/file.txt (2)"),
            fixture.calls.single(),
        )
        assertEquals(listOf("remote:/src/file.txt"), fixture.cache.removed)
        assertEquals(
            listOf("rclone/remotes/remote:/src/file.txt"),
            fixture.permissionsEnvironment.revoked,
        )
        assertEquals(
            listOf(
                treeUri("rclone/remotes/remote:/src/file.txt"),
                treeUri("rclone/remotes/remote:/dest/file.txt (2)"),
            ),
            fixture.notifications,
        )
    }

    @Test
    fun moveDirectoryCollisionUsesConflictSuffix() {
        val fixture = Fixture()
        fixture.cache.items["remote:/src/dir"] = dirItem("src/dir")
        fixture.cache.items["remote:/src/dir/a.txt"] = fileItem("src/dir/a.txt")
        fixture.client.onList = { _, path ->
            if (path == "dest") arrayOf(dirItem("dest/dir")) else emptyArray()
        }
        val movedDir =
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/dir",
                "rclone/remotes/remote:/dest",
            )
        assertEquals("rclone/remotes/remote:/dest/dir (2)", movedDir)
        assertEquals(listOf("remote:dest"), fixture.listCalls)
        assertEquals(
            listOf(listOf("move", "remote:src/dir", "remote:dest/dir (2)")),
            fixture.calls,
        )
        assertEquals(
            setOf("remote:/src/dir", "remote:/src/dir/a.txt"),
            fixture.cache.removed.toSet(),
        )
        assertEquals(
            setOf(
                "rclone/remotes/remote:/src/dir",
                "rclone/remotes/remote:/src/dir/a.txt",
            ),
            fixture.permissionsEnvironment.revoked.toSet(),
        )
        assertEquals(
            setOf(
                treeUri("rclone/remotes/remote:/src/dir"),
                treeUri("rclone/remotes/remote:/src/dir/a.txt"),
                treeUri("rclone/remotes/remote:/dest/dir (2)"),
                treeUri("rclone/remotes/remote:/dest/dir (2)/a.txt"),
            ),
            fixture.notifications.toSet(),
        )
    }

    @Test
    fun copyFileAndDirectoryCollisionsUseConflictSuffixAndNotifyFinalTarget() {
        val fileFixture = Fixture()
        fileFixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")
        fileFixture.client.onList = { _, path ->
            if (path == "dest") arrayOf(fileItem("dest/file.txt")) else emptyArray()
        }
        val copiedFile =
            fileFixture.operations.copyDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        assertEquals("rclone/remotes/remote:/dest/file.txt (2)", copiedFile)
        assertEquals(listOf("remote:dest"), fileFixture.listCalls)
        assertEquals(
            listOf("copyFile", "remote", "src/file.txt", "remote", "dest/file.txt (2)"),
            fileFixture.calls.single(),
        )
        assertTrue(fileFixture.cache.removed.isEmpty())
        assertEquals(
            listOf(treeUri("rclone/remotes/remote:/dest/file.txt (2)")),
            fileFixture.notifications,
        )

        val dirFixture = Fixture()
        dirFixture.cache.items["remote:/src/dir"] = dirItem("src/dir")
        dirFixture.client.onList = { _, path ->
            if (path == "dest") arrayOf(dirItem("dest/dir")) else emptyArray()
        }
        val copiedDir =
            dirFixture.operations.copyDocument(
                "rclone/remotes/remote:/src/dir",
                "rclone/remotes/remote:/dest",
            )
        assertEquals("rclone/remotes/remote:/dest/dir (2)", copiedDir)
        assertEquals(listOf("remote:dest"), dirFixture.listCalls)
        assertEquals(
            listOf(listOf("copy", "remote:src/dir", "remote:dest/dir (2)")),
            dirFixture.calls,
        )
        assertEquals(
            listOf(treeUri("rclone/remotes/remote:/dest/dir (2)")),
            dirFixture.notifications,
        )
    }

    @Test
    fun copyFileIntoSourceParentUsesConflictSuffix() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")

        val copied =
            fixture.operations.copyDocument(
                "rclone/remotes/remote:/dir/file.txt",
                "rclone/remotes/remote:/dir",
            )

        assertEquals("rclone/remotes/remote:/dir/file.txt (2)", copied)
        assertEquals(
            listOf("copyFile", "remote", "dir/file.txt", "remote", "dir/file.txt (2)"),
            fixture.calls.single(),
        )
        assertEquals(
            listOf(treeUri("rclone/remotes/remote:/dir/file.txt (2)")),
            fixture.notifications,
        )
    }

    private fun assertFailsClosedWhenTargetParentRefreshFails(
        sourceShortId: String,
        targetParentShortId: String,
        action: (ProviderDocumentOperations) -> String,
    ) {
        val fixture = Fixture()
        val path = DocumentIds.getPathAfterColon(sourceShortId)
        fixture.cache.items[sourceShortId] =
            if (path.endsWith("/dir")) dirItem(path) else fileItem(path)
        fixture.cache.directoryRefresher = { false }

        assertThrows(FileNotFoundException::class.java) { action(fixture.operations) }

        assertEquals(listOf(targetParentShortId), fixture.cache.refreshCalls)
        assertTrue(fixture.calls.isEmpty())
        assertTrue(fixture.cache.removed.isEmpty())
        assertTrue(fixture.notifications.isEmpty())
        assertTrue(fixture.permissionsEnvironment.revoked.isEmpty())
        assertTrue(fixture.cache.items.containsKey(sourceShortId))
    }

    @Test
    fun renameMoveAndCopyFailClosedWhenTargetParentRefreshFails() {
        val cases =
            listOf(
                Triple("remote:/src/file.txt", "remote:/src") { operations: ProviderDocumentOperations ->
                    operations.renameDocument("rclone/remotes/remote:/src/file.txt", "new.txt")
                },
                Triple("remote:/src/dir", "remote:/src") { operations: ProviderDocumentOperations ->
                    operations.renameDocument("rclone/remotes/remote:/src/dir", "new")
                },
                Triple("remote:/src/file.txt", "remote:/dest") { operations: ProviderDocumentOperations ->
                    operations.moveDocument(
                        "rclone/remotes/remote:/src/file.txt",
                        "rclone/remotes/remote:/dest",
                    )
                },
                Triple("remote:/src/dir", "remote:/dest") { operations: ProviderDocumentOperations ->
                    operations.moveDocument(
                        "rclone/remotes/remote:/src/dir",
                        "rclone/remotes/remote:/dest",
                    )
                },
                Triple("remote:/src/file.txt", "remote:/dest") { operations: ProviderDocumentOperations ->
                    operations.copyDocument(
                        "rclone/remotes/remote:/src/file.txt",
                        "rclone/remotes/remote:/dest",
                    )
                },
                Triple("remote:/src/dir", "remote:/dest") { operations: ProviderDocumentOperations ->
                    operations.copyDocument(
                        "rclone/remotes/remote:/src/dir",
                        "rclone/remotes/remote:/dest",
                    )
                },
            )

        for ((sourceId, parentId, action) in cases) {
            assertFailsClosedWhenTargetParentRefreshFails(sourceId, parentId, action)
        }
    }

    @Test
    fun renameDocumentMovesFileRemovesSourceCacheAndNotifiesBothIds() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/old.txt"] = fileItem("dir/old.txt")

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
    fun renameDocumentMovesPopulatedDirectoryInvalidatesChildrenAndNotifiesAllIds() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir/old"] = dirItem("dir/old")
        fixture.cache.items["remote:/dir/old/a.txt"] = fileItem("dir/old/a.txt")
        fixture.cache.items["remote:/dir/old/sub"] = dirItem("dir/old/sub")
        fixture.cache.items["remote:/dir/old/sub/b.txt"] = fileItem("dir/old/sub/b.txt")

        val target =
            fixture.operations.renameDocument(
                "rclone/remotes/remote:/dir/old",
                "new",
            )

        assertEquals("rclone/remotes/remote:/dir/new", target)
        assertEquals(
            listOf(listOf("move", "remote:dir/old", "remote:dir/new")),
            fixture.calls,
        )
        assertEquals(
            setOf(
                "remote:/dir/old",
                "remote:/dir/old/a.txt",
                "remote:/dir/old/sub",
                "remote:/dir/old/sub/b.txt",
            ),
            fixture.cache.removed.toSet(),
        )
        assertEquals(
            setOf(
                treeUri("rclone/remotes/remote:/dir/old"),
                treeUri("rclone/remotes/remote:/dir/old/a.txt"),
                treeUri("rclone/remotes/remote:/dir/old/sub"),
                treeUri("rclone/remotes/remote:/dir/old/sub/b.txt"),
                treeUri("rclone/remotes/remote:/dir/new"),
                treeUri("rclone/remotes/remote:/dir/new/a.txt"),
                treeUri("rclone/remotes/remote:/dir/new/sub"),
                treeUri("rclone/remotes/remote:/dir/new/sub/b.txt"),
            ),
            fixture.notifications.toSet(),
        )
        assertEquals(
            setOf(
                "rclone/remotes/remote:/dir/old",
                "rclone/remotes/remote:/dir/old/a.txt",
                "rclone/remotes/remote:/dir/old/sub",
                "rclone/remotes/remote:/dir/old/sub/b.txt",
            ),
            fixture.permissionsEnvironment.revoked.toSet(),
        )
    }

    @Test(timeout = 15_000)
    fun lateSuccessJustPastTimeoutIsReconciledAsSuccess() {
        val executor = Executors.newSingleThreadScheduledExecutor()
        try {
            val fixture = Fixture(jobLockFactory = { RcdJobLock(50) })
            fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")
            fixture.client.onMoveFile = { _, _, _, _, handler ->
                fixture.calls.add(listOf("moveFile", "remote", "dir/file.txt", "remote", "dir/new.txt"))
                executor.schedule(
                    { handler.handleJobStatus(FakeProviderRcdClient.successStatus()) },
                    80,
                    TimeUnit.MILLISECONDS,
                )
            }

            val target =
                fixture.operations.renameDocument(
                    "rclone/remotes/remote:/dir/file.txt",
                    "new.txt",
                )

            assertEquals("rclone/remotes/remote:/dir/new.txt", target)
            assertEquals(listOf("remote:/dir/file.txt"), fixture.cache.removed)
            assertEquals(
                listOf(
                    treeUri("rclone/remotes/remote:/dir/file.txt"),
                    treeUri("rclone/remotes/remote:/dir/new.txt"),
                ),
                fixture.notifications,
            )
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun lateFailureJustPastTimeoutSurfacesJobErrorWithoutCleanup() {
        val executor = Executors.newSingleThreadScheduledExecutor()
        try {
            val fixture = Fixture(jobLockFactory = { RcdJobLock(50) })
            fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")
            fixture.client.onDeleteFile = { _, _, handler ->
                fixture.calls.add(listOf("deleteFile", "remote", "dir/file.txt"))
                executor.schedule(
                    {
                        handler.handleJobStatus(
                            RcloneRcd.JobStatusResponse().apply {
                                success = false
                                finished = true
                                error = "late failure"
                            },
                        )
                    },
                    80,
                    TimeUnit.MILLISECONDS,
                )
            }

            val failure =
                assertThrows(FileNotFoundException::class.java) {
                    fixture.operations.deleteDocument("rclone/remotes/remote:/dir/file.txt")
                }

            assertEquals("late failure", failure.message)
            assertTrue(fixture.cache.removed.isEmpty())
            assertTrue(fixture.permissionsEnvironment.revoked.isEmpty())
            assertTrue(fixture.notifications.isEmpty())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test(timeout = 15_000)
    fun jobStillRunningAfterReconciliationThrowsNonRetryableAndLateSuccessStillCleansUp() {
        val pendingHandler = AtomicReference<RcloneRcd.JobStatusHandler>()
        val fixture =
            Fixture(
                jobLockFactory = { RcdJobLock(30) },
                reconcileTimeoutMillis = 50,
                stopWaitMillis = 50,
            )
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")
        fixture.client.onMoveFile = { _, _, _, _, handler ->
            fixture.calls.add(listOf("moveFile", "remote", "dir/file.txt", "remote", "dir/new.txt"))
            pendingHandler.set(handler)
        }

        val failure =
            assertThrows(RcdJobPendingException::class.java) {
                fixture.operations.renameDocument("rclone/remotes/remote:/dir/file.txt", "new.txt")
            }

        assertFalse(failure.retryable)
        assertTrue(failure.mayStillComplete)
        assertNull(failure.jobId)
        assertFalse(failure.stopRequested)
        assertTrue(fixture.cache.removed.isEmpty())
        assertTrue(fixture.notifications.isEmpty())

        pendingHandler.get().handleJobStatus(FakeProviderRcdClient.successStatus())
        pendingHandler.get().handleJobStatus(FakeProviderRcdClient.successStatus())

        assertEquals(listOf("remote:/dir/file.txt"), fixture.cache.removed)
        assertEquals(
            listOf(
                treeUri("rclone/remotes/remote:/dir/file.txt"),
                treeUri("rclone/remotes/remote:/dir/new.txt"),
            ),
            fixture.notifications,
        )
    }

    @Test(timeout = 15_000)
    fun trackedJobStatusPollReconcilesLateSuccessWithoutMonitorCallback() {
        val handlerRef = AtomicReference<RcloneRcd.JobStatusHandler>()
        val statusCalls = AtomicInteger()
        val client =
            object : FakeProviderRcdClient() {
                override fun submitMoveFile(
                    srcRemoteName: String,
                    srcPath: String,
                    dstRemoteName: String,
                    dstPath: String,
                    handler: RcloneRcd.JobStatusHandler,
                ): Int {
                    handlerRef.set(handler)
                    return 42
                }

                override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse {
                    statusCalls.incrementAndGet()
                    assertEquals(42, jobId)
                    return FakeProviderRcdClient.successStatus()
                }
            }
        val fixture =
            Fixture(
                client = client,
                jobLockFactory = { RcdJobLock(30) },
                reconcileTimeoutMillis = 500,
            )
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")

        val target =
            fixture.operations.renameDocument(
                "rclone/remotes/remote:/dir/file.txt",
                "new.txt",
            )

        assertEquals("rclone/remotes/remote:/dir/new.txt", target)
        assertTrue(statusCalls.get() > 0)
        assertTrue(handlerRef.get() != null)
        assertEquals(listOf("remote:/dir/file.txt"), fixture.cache.removed)
        assertEquals(
            listOf(
                treeUri("rclone/remotes/remote:/dir/file.txt"),
                treeUri("rclone/remotes/remote:/dir/new.txt"),
            ),
            fixture.notifications,
        )
    }

    @Test(timeout = 15_000)
    fun trackedRunningJobIsStoppedWhenReconciliationWindowExpires() {
        val handlerRef = AtomicReference<RcloneRcd.JobStatusHandler>()
        val stoppedJobs = ArrayList<Int>()
        val client =
            object : FakeProviderRcdClient() {
                override fun submitDeleteFile(
                    remoteName: String,
                    path: String,
                    handler: RcloneRcd.JobStatusHandler,
                ): Int {
                    handlerRef.set(handler)
                    return 77
                }

                override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse =
                    RcloneRcd.JobStatusResponse().apply {
                        id = jobId
                        finished = false
                    }

                override fun stopJob(jobId: Int): Boolean {
                    stoppedJobs.add(jobId)
                    handlerRef.get().handleJobStatus(
                        RcloneRcd.JobStatusResponse().apply {
                            id = jobId
                            finished = true
                            success = false
                            error = "stopped"
                        },
                    )
                    return true
                }
            }
        val fixture =
            Fixture(
                client = client,
                jobLockFactory = { RcdJobLock(30) },
                reconcileTimeoutMillis = 50,
                stopWaitMillis = 500,
            )
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")

        val failure =
            assertThrows(FileNotFoundException::class.java) {
                fixture.operations.deleteDocument("rclone/remotes/remote:/dir/file.txt")
            }

        assertEquals(listOf(77), stoppedJobs)
        assertEquals("stopped", failure.message)
        assertTrue(fixture.cache.removed.isEmpty())
    }

    @Test(timeout = 15_000)
    fun interruptedWaitStopsTrackedJobAndLateCompletionStillReconcilesCache() {
        val handlerRef = AtomicReference<RcloneRcd.JobStatusHandler>()
        val submitted = CountDownLatch(1)
        val stoppedJobs = ArrayList<Int>()
        val client =
            object : FakeProviderRcdClient() {
                override fun submitMoveFile(
                    srcRemoteName: String,
                    srcPath: String,
                    dstRemoteName: String,
                    dstPath: String,
                    handler: RcloneRcd.JobStatusHandler,
                ): Int {
                    handlerRef.set(handler)
                    submitted.countDown()
                    return 88
                }

                override fun stopJob(jobId: Int): Boolean {
                    stoppedJobs.add(jobId)
                    return true
                }
            }
        val fixture =
            Fixture(
                client = client,
                jobLockFactory = { RcdJobLock(5_000) },
                reconcileTimeoutMillis = 50,
                stopWaitMillis = 50,
            )
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")
        val threadRef = AtomicReference<Thread>()
        val failureRef = AtomicReference<Throwable>()
        val executor =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable).also { threadRef.set(it) }
            }
        try {
            executor.submit {
                try {
                    fixture.operations.renameDocument(
                        "rclone/remotes/remote:/dir/file.txt",
                        "new.txt",
                    )
                } catch (t: Throwable) {
                    failureRef.set(t)
                }
            }
            assertTrue(submitted.await(3, TimeUnit.SECONDS))
            threadRef.get().interrupt()
            executor.shutdown()
            assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS))

            assertTrue(failureRef.get() is IllegalStateException)
            assertEquals(listOf(88), stoppedJobs)
            assertTrue(fixture.cache.removed.isEmpty())
            assertTrue(fixture.cache.items.containsKey("remote:/dir/new.txt"))

            handlerRef.get().handleJobStatus(FakeProviderRcdClient.successStatus())
            assertEquals(listOf("remote:/dir/file.txt"), fixture.cache.removed)
            assertFalse(fixture.cache.items.containsKey("remote:/dir/file.txt"))
            assertTrue(fixture.cache.items.containsKey("remote:/dir/new.txt"))
            assertEquals(
                listOf(
                    treeUri("rclone/remotes/remote:/dir/file.txt"),
                    treeUri("rclone/remotes/remote:/dir/new.txt"),
                ),
                fixture.notifications,
            )
        } finally {
            executor.shutdownNow()
        }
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
    fun deleteDirectoryPurgesTreeInvalidatesRevokesAndNotifiesEveryDescendant() {
        val fixture = Fixture()
        fixture.cache.items["remote:/dir"] = dirItem("dir")
        fixture.cache.items["remote:/dir/a.txt"] = fileItem("dir/a.txt")
        fixture.cache.items["remote:/dir/sub"] = dirItem("dir/sub")
        fixture.cache.items["remote:/dir/sub/b.txt"] = fileItem("dir/sub/b.txt")

        fixture.operations.deleteDocument("rclone/remotes/remote:/dir")

        assertEquals(listOf("purge", "remote", "dir"), fixture.calls.single())
        assertEquals(
            setOf(
                "remote:/dir",
                "remote:/dir/a.txt",
                "remote:/dir/sub",
                "remote:/dir/sub/b.txt",
            ),
            fixture.cache.removed.toSet(),
        )
        assertEquals(
            setOf(
                "rclone/remotes/remote:/dir",
                "rclone/remotes/remote:/dir/a.txt",
                "rclone/remotes/remote:/dir/sub",
                "rclone/remotes/remote:/dir/sub/b.txt",
            ),
            fixture.permissionsEnvironment.revoked.toSet(),
        )
        assertEquals(
            setOf(
                treeUri("rclone/remotes/remote:/dir"),
                treeUri("rclone/remotes/remote:/dir/a.txt"),
                treeUri("rclone/remotes/remote:/dir/sub"),
                treeUri("rclone/remotes/remote:/dir/sub/b.txt"),
            ),
            fixture.notifications.toSet(),
        )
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
        assertEquals(listOf("remote:src", "remote:dest"), fixture.listCalls)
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
        assertEquals(listOf("remote:src", "remote:dest"), cold.listCalls)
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

    @Suppress("LongMethod")
    @Test
    fun rootAndRemoteRootProtectionsRejectMutationsWithoutRcdCalls() {
        val fixture = Fixture()
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")

        assertThrows(UnsupportedOperationException::class.java) {
            fixture.operations.createDocument("rclone/remotes", "text/plain", "x.txt")
        }
        assertThrows(UnsupportedOperationException::class.java) {
            fixture.operations.createDocument(
                "rclone/remotes",
                DocumentsContract.Document.MIME_TYPE_DIR,
                "dir",
            )
        }
        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.renameDocument("rclone/remotes", "x")
        }
        assertThrows(UnsupportedOperationException::class.java) {
            fixture.operations.deleteDocument("rclone/remotes")
        }
        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.copyDocument("rclone/remotes", "rclone/remotes/remote:/dest")
        }
        assertThrows(FileNotFoundException::class.java) {
            fixture.operations.moveDocument("rclone/remotes", "rclone/remotes/remote:/dest")
        }
        assertThrows(UnsupportedOperationException::class.java) {
            fixture.operations.copyDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes",
            )
        }
        assertThrows(UnsupportedOperationException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes",
            )
        }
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
        assertTrue(fixture.calls.isEmpty())
        assertTrue(fixture.cache.putStickies.isEmpty())
        assertTrue(fixture.cache.removed.isEmpty())
        assertTrue(fixture.notifications.isEmpty())
    }

    @Test
    fun directoryCopyAndMoveIntoSelfOrDescendantAreRejectedBeforeReservationOrRcd() {
        val cases: List<Pair<String, (Fixture) -> String>> =
            listOf(
                "move directory into itself" to { fixture ->
                    fixture.operations.moveDocument(
                        "rclone/remotes/remote:/src/dir",
                        "rclone/remotes/remote:/src/dir",
                    )
                },
                "move directory into child" to { fixture ->
                    fixture.operations.moveDocument(
                        "rclone/remotes/remote:/src/dir",
                        "rclone/remotes/remote:/src/dir/sub",
                    )
                },
                "copy directory into itself" to { fixture ->
                    fixture.operations.copyDocument(
                        "rclone/remotes/remote:/src/dir",
                        "rclone/remotes/remote:/src/dir",
                    )
                },
                "copy directory into child" to { fixture ->
                    fixture.operations.copyDocument(
                        "rclone/remotes/remote:/src/dir",
                        "rclone/remotes/remote:/src/dir/sub",
                    )
                },
            )
        for ((label, action) in cases) {
            val fixture = Fixture()
            fixture.cache.items["remote:/src/dir"] = dirItem("src/dir")
            fixture.cache.items["remote:/src/dir/sub"] = dirItem("src/dir/sub")

            assertThrows(
                "$label should be rejected",
                IllegalArgumentException::class.java,
            ) { action(fixture) }

            assertTrue("$label must not call rcd", fixture.calls.isEmpty())
            assertTrue("$label must not list", fixture.listCalls.isEmpty())
            assertTrue("$label must not refresh parent", fixture.cache.refreshCalls.isEmpty())
            assertTrue("$label must not reserve", fixture.cache.putStickies.isEmpty())
            assertTrue("$label must not remove", fixture.cache.removed.isEmpty())
            assertTrue("$label must not notify", fixture.notifications.isEmpty())
            assertTrue("$label must not revoke", fixture.permissionsEnvironment.revoked.isEmpty())
            assertTrue(fixture.cache.items.containsKey("remote:/src/dir"))
            assertTrue(fixture.cache.items.containsKey("remote:/src/dir/sub"))
        }
    }

    @Test(timeout = 15_000)
    fun terminalJobIsStillReconciledWhenStopFailsAndReleasesReservation() {
        val handlerRef = AtomicReference<RcloneRcd.JobStatusHandler>()
        val stopCalls = ArrayList<Int>()
        var terminal = false
        val client =
            object : FakeProviderRcdClient() {
                override fun submitMoveFile(
                    srcRemoteName: String,
                    srcPath: String,
                    dstRemoteName: String,
                    dstPath: String,
                    handler: RcloneRcd.JobStatusHandler,
                ): Int {
                    handlerRef.set(handler)
                    return 123
                }

                override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse =
                    RcloneRcd.JobStatusResponse().apply {
                        id = jobId
                        finished = terminal
                        success = false
                        error = "finished failure"
                    }

                override fun stopJob(jobId: Int): Boolean {
                    stopCalls.add(jobId)
                    terminal = true
                    return false
                }
            }
        val fixture =
            Fixture(
                client = client,
                jobLockFactory = { RcdJobLock(30) },
                reconcileTimeoutMillis = 50,
                stopWaitMillis = 500,
            )
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")

        val failure =
            assertThrows(FileNotFoundException::class.java) {
                fixture.operations.renameDocument(
                    "rclone/remotes/remote:/dir/file.txt",
                    "new.txt",
                )
            }

        assertEquals("finished failure", failure.message)
        assertEquals(listOf(123), stopCalls)
        assertTrue(handlerRef.get() != null)
        assertEquals(listOf("remote:/dir/new.txt"), fixture.cache.removed)
        assertFalse(fixture.cache.items.containsKey("remote:/dir/new.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dir/file.txt"))
        assertTrue(fixture.notifications.isEmpty())
        assertTrue(fixture.permissionsEnvironment.revoked.isEmpty())
    }

    @Test(timeout = 15_000)
    fun lateDeleteSuccessDoesNotRemoveReplacementCreatedAtSamePath() {
        val deleteHandlers = CopyOnWriteArrayList<RcloneRcd.JobStatusHandler>()
        val fixture =
            Fixture(
                jobLockFactory = { RcdJobLock(30) },
                reconcileTimeoutMillis = 50,
                stopWaitMillis = 50,
            )
        fixture.cache.items["remote:/dir/file.txt"] = fileItem("dir/file.txt")
        fixture.client.onDeleteFile = { _, _, handler ->
            deleteHandlers.add(handler)
        }

        assertThrows(RcdJobPendingException::class.java) {
            fixture.operations.deleteDocument("rclone/remotes/remote:/dir/file.txt")
        }
        assertTrue(fixture.cache.items.containsKey("remote:/dir/file.txt"))
        // Simulate LRU eviction/refresh while the delete job is still pending.
        fixture.cache.items.remove("remote:/dir/file.txt")

        val replacement =
            fixture.operations.createDocument(
                "rclone/remotes/remote:/dir",
                "text/plain",
                "file.txt",
            )

        assertEquals("rclone/remotes/remote:/dir/file.txt", replacement)
        deleteHandlers.single().handleJobStatus(FakeProviderRcdClient.successStatus())

        assertTrue(fixture.cache.items.containsKey("remote:/dir/file.txt"))
        assertEquals("file.txt", fixture.cache.items["remote:/dir/file.txt"]?.name)
        assertTrue(fixture.permissionsEnvironment.revoked.isEmpty())
        assertEquals(listOf(treeUri("rclone/remotes/remote:/dir/file.txt")), fixture.notifications)
    }

    @Test(timeout = 15_000)
    fun orphanedPendingReservationReconcilesFinishedJobOnNextOperation() {
        var status = "running"
        val statusCalls = AtomicInteger()
        val client =
            object : FakeProviderRcdClient() {
                override fun submitMoveFile(
                    srcRemoteName: String,
                    srcPath: String,
                    dstRemoteName: String,
                    dstPath: String,
                    handler: RcloneRcd.JobStatusHandler,
                ): Int = 501

                override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse {
                    statusCalls.incrementAndGet()
                    return RcloneRcd.JobStatusResponse().apply {
                        id = jobId
                        if (status == "running") {
                            finished = false
                        } else {
                            finished = true
                            success = true
                        }
                    }
                }

                override fun stopJob(jobId: Int): Boolean = false
            }
        val fixture =
            Fixture(
                client = client,
                jobLockFactory = { RcdJobLock(20) },
                reconcileTimeoutMillis = 20,
                stopWaitMillis = 20,
            )
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")

        assertThrows(RcdJobPendingException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        }
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/src/file.txt"))

        status = "finished"
        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "other.txt")

        assertFalse(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertEquals(listOf("rclone/remotes/remote:/src/file.txt"), fixture.permissionsEnvironment.revoked)
        assertTrue(fixture.notifications.contains(treeUri("rclone/remotes/remote:/dest/file.txt")))
        val callsAfterReconcile = statusCalls.get()
        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "third.txt")
        assertEquals(callsAfterReconcile, statusCalls.get())
    }

    @Test(timeout = 15_000)
    fun orphanedPendingReservationReconcilesFinishedFailureAndReleasesTarget() {
        var finished = false
        val client =
            object : FakeProviderRcdClient() {
                override fun submitMoveFile(
                    srcRemoteName: String,
                    srcPath: String,
                    dstRemoteName: String,
                    dstPath: String,
                    handler: RcloneRcd.JobStatusHandler,
                ): Int = 502

                override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse =
                    RcloneRcd.JobStatusResponse().apply {
                        id = jobId
                        this.finished = finished
                        success = false
                        error = "orphaned failure"
                    }

                override fun stopJob(jobId: Int): Boolean = false
            }
        val fixture =
            Fixture(
                client = client,
                jobLockFactory = { RcdJobLock(20) },
                reconcileTimeoutMillis = 20,
                stopWaitMillis = 20,
            )
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")

        assertThrows(RcdJobPendingException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        }
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))

        finished = true
        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "other.txt")

        assertFalse(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dest/other.txt"))
        assertEquals(listOf("remote:/dest/file.txt"), fixture.cache.removed)
        assertTrue(fixture.notifications.none { it.toString().endsWith("/dest/file.txt") })
    }

    @Test(timeout = 15_000)
    fun pendingReservationForRunningJobIsNotReleasedAfterTtl() {
        val now = AtomicReference(0L)
        val stopCalls = AtomicInteger()
        val client =
            object : FakeProviderRcdClient() {
                override fun submitMoveFile(
                    srcRemoteName: String,
                    srcPath: String,
                    dstRemoteName: String,
                    dstPath: String,
                    handler: RcloneRcd.JobStatusHandler,
                ): Int = 503

                override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse =
                    RcloneRcd.JobStatusResponse().apply {
                        id = jobId
                        finished = false
                    }

                override fun stopJob(jobId: Int): Boolean {
                    stopCalls.incrementAndGet()
                    return false
                }
            }
        val fixture =
            Fixture(
                client = client,
                jobLockFactory = { RcdJobLock(20) },
                reconcileTimeoutMillis = 20,
                stopWaitMillis = 20,
                reservationTtlMillis = 100,
                reservationClock = { now.get() },
            )
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")

        assertThrows(RcdJobPendingException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        }

        now.set(1_000L)
        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "other.txt")

        assertTrue(stopCalls.get() >= 1)
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertFalse(fixture.cache.removed.contains("remote:/dest/file.txt"))
        assertTrue(fixture.notifications.none { it.toString().endsWith("/dest/file.txt") })
        assertTrue(fixture.cache.items.containsKey("remote:/dest/other.txt"))
    }

    @Test
    fun copyDocumentRootTargetIsRejectedBeforeSourceResolutionOnColdCache() {
        val fixture = Fixture()

        assertThrows(UnsupportedOperationException::class.java) {
            fixture.operations.copyDocument("rclone/remotes/remote:/missing/file.txt", "rclone/remotes")
        }

        assertTrue(fixture.listCalls.isEmpty())
        assertTrue(fixture.cache.resolveCalls.isEmpty())
        assertTrue(fixture.cache.refreshCalls.isEmpty())
        assertTrue(fixture.cache.putStickies.isEmpty())
        assertTrue(fixture.calls.isEmpty())
    }

    @Test(timeout = 15_000)
    fun orphanedPendingReservationWithMissingJobStatusPreservesReplacementIdentity() {
        var status = "running"
        val client =
            object : FakeProviderRcdClient() {
                override fun submitMoveFile(
                    srcRemoteName: String,
                    srcPath: String,
                    dstRemoteName: String,
                    dstPath: String,
                    handler: RcloneRcd.JobStatusHandler,
                ): Int = 601

                override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse? =
                    if (status == "running") {
                        RcloneRcd.JobStatusResponse().apply {
                            id = jobId
                            finished = false
                            success = false
                        }
                    } else {
                        null
                    }

                override fun stopJob(jobId: Int): Boolean = false
            }
        val fixture =
            Fixture(
                client = client,
                jobLockFactory = { RcdJobLock(20) },
                reconcileTimeoutMillis = 20,
                stopWaitMillis = 20,
                reservationTtlMillis = 100,
            )
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")

        assertThrows(RcdJobPendingException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        }
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))

        fixture.cache.items.remove("remote:/dest/file.txt")
        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "file.txt")
        val replacement = fixture.cache.items.getValue("remote:/dest/file.txt")
        val replacementNotifications = fixture.notifications.size

        status = "missing"
        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "other.txt")

        assertSame(replacement, fixture.cache.items["remote:/dest/file.txt"])
        assertTrue(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dest/other.txt"))
        assertFalse(fixture.cache.removed.contains("remote:/dest/file.txt"))
        assertTrue(
            fixture.notifications
                .drop(replacementNotifications)
                .none { it.toString().endsWith("/dest/file.txt") },
        )
    }

    @Test(timeout = 15_000)
    fun orphanedPendingReservationWithJobNotFoundErrorReleasesTarget() {
        var jobExists = true
        val client =
            object : FakeProviderRcdClient() {
                override fun submitMoveFile(
                    srcRemoteName: String,
                    srcPath: String,
                    dstRemoteName: String,
                    dstPath: String,
                    handler: RcloneRcd.JobStatusHandler,
                ): Int = 602

                override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse {
                    if (!jobExists) throw FakeRcdOpException("job not found")
                    return RcloneRcd.JobStatusResponse().apply {
                        id = jobId
                        finished = false
                    }
                }

                override fun stopJob(jobId: Int): Boolean = false
            }
        val fixture =
            Fixture(
                client = client,
                jobLockFactory = { RcdJobLock(20) },
                reconcileTimeoutMillis = 20,
                stopWaitMillis = 20,
                reservationTtlMillis = 100,
            )
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")

        assertThrows(RcdJobPendingException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        }
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))

        jobExists = false
        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "other.txt")

        assertFalse(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dest/other.txt"))
        assertTrue(fixture.cache.removed.contains("remote:/dest/file.txt"))
        assertTrue(fixture.notifications.none { it.toString().endsWith("/dest/file.txt") })
    }

    @Test(timeout = 15_000)
    fun stopJobTransientFailuresRetryOnLaterMutationsWithoutDuplicateStop() {
        val now = AtomicLong(0L)
        val stopCalls = AtomicInteger()
        val armed = AtomicBoolean(false)
        var jobFinished = false
        val client =
            object : FakeProviderRcdClient() {
                override fun submitMoveFile(
                    srcRemoteName: String,
                    srcPath: String,
                    dstRemoteName: String,
                    dstPath: String,
                    handler: RcloneRcd.JobStatusHandler,
                ): Int = 611

                override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse =
                    RcloneRcd.JobStatusResponse().apply {
                        id = jobId
                        finished = jobFinished
                        success = false
                        error = "failed"
                    }

                override fun stopJob(jobId: Int): Boolean {
                    if (!armed.get()) return false
                    return when (stopCalls.incrementAndGet()) {
                        1 -> error("transient stop failure")
                        2 -> false
                        else -> true
                    }
                }
            }
        val fixture =
            Fixture(
                client = client,
                jobLockFactory = { RcdJobLock(20) },
                reconcileTimeoutMillis = 20,
                stopWaitMillis = 20,
                reservationTtlMillis = 100,
                reservationClock = { now.get() },
            )
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")

        assertThrows(RcdJobPendingException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        }
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))

        now.set(1_000L)
        armed.set(true)
        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "other0.txt")
        assertEquals(1, stopCalls.get())
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))

        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "other1.txt")
        assertEquals(2, stopCalls.get())
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))

        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "other2.txt")
        assertEquals(3, stopCalls.get())
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))

        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "other3.txt")
        assertEquals(3, stopCalls.get())
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))

        jobFinished = true
        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "other4.txt")
        assertEquals(3, stopCalls.get())
        assertFalse(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dest/other4.txt"))
    }

    @Suppress("LongMethod")
    @Test(timeout = 15_000)
    fun concurrentReconciliationStopsPendingJobAtMostOnce() {
        val now = AtomicLong(0L)
        val stopCalls = AtomicInteger()
        val blockStop = AtomicBoolean(false)
        val stopEntered = CountDownLatch(1)
        val releaseStop = CountDownLatch(1)
        val client =
            object : FakeProviderRcdClient() {
                override fun submitMoveFile(
                    srcRemoteName: String,
                    srcPath: String,
                    dstRemoteName: String,
                    dstPath: String,
                    handler: RcloneRcd.JobStatusHandler,
                ): Int = 701

                override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse =
                    RcloneRcd.JobStatusResponse().apply {
                        id = jobId
                        finished = false
                    }

                override fun stopJob(jobId: Int): Boolean {
                    if (!blockStop.get()) return false
                    stopCalls.incrementAndGet()
                    stopEntered.countDown()
                    assertTrue(releaseStop.await(3, TimeUnit.SECONDS))
                    return false
                }
            }
        val fixture =
            Fixture(
                client = client,
                jobLockFactory = { RcdJobLock(20) },
                reconcileTimeoutMillis = 20,
                stopWaitMillis = 20,
                reservationTtlMillis = 100,
                reservationClock = { now.get() },
            )
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")

        assertThrows(RcdJobPendingException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        }
        now.set(1_000L)
        blockStop.set(true)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first =
                executor.submit<String> {
                    fixture.operations.createDocument(
                        "rclone/remotes/remote:/dest",
                        "text/plain",
                        "other1.txt",
                    )
                }
            assertTrue(stopEntered.await(3, TimeUnit.SECONDS))
            val second =
                executor.submit<String> {
                    fixture.operations.createDocument(
                        "rclone/remotes/remote:/dest",
                        "text/plain",
                        "other2.txt",
                    )
                }
            assertEquals(
                "rclone/remotes/remote:/dest/other2.txt",
                second.get(2, TimeUnit.SECONDS),
            )
            assertEquals(1, stopCalls.get())
            releaseStop.countDown()
            assertEquals(
                "rclone/remotes/remote:/dest/other1.txt",
                first.get(3, TimeUnit.SECONDS),
            )
            assertEquals(1, stopCalls.get())
            assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        } finally {
            releaseStop.countDown()
            executor.shutdownNow()
        }
    }

    @Test(timeout = 15_000)
    fun generationChangeRetiresReservationWithoutTouchingReusedJobIdInNewProcess() {
        val now = AtomicLong(0L)
        val handlerRef = AtomicReference<RcloneRcd.JobStatusHandler>()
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
                ): Int {
                    handlerRef.set(handler)
                    return 777
                }

                override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse {
                    statusCalls.incrementAndGet()
                    return RcloneRcd.JobStatusResponse().apply {
                        id = jobId
                        finished = jobFinished
                        success = jobFinished
                    }
                }

                override fun stopJob(jobId: Int): Boolean {
                    stopCalls.incrementAndGet()
                    return false
                }
            }
        val fixture =
            Fixture(
                client = client,
                jobLockFactory = { RcdJobLock(20) },
                reconcileTimeoutMillis = 20,
                stopWaitMillis = 20,
                reservationTtlMillis = 100,
                reservationClock = { now.get() },
            )
        fixture.cache.items["remote:/src/file.txt"] = fileItem("src/file.txt")

        assertThrows(RcdJobPendingException::class.java) {
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/file.txt",
                "rclone/remotes/remote:/dest",
            )
        }
        assertTrue(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        val acquireCalls = fixture.gateway.acquireCalls
        val statusCallsBefore = statusCalls.get()
        val stopCallsBefore = stopCalls.get()

        now.set(1_000L)
        jobFinished = true
        fixture.gateway.generation = 2L
        fixture.operations.createDocument("rclone/remotes/remote:/dest", "text/plain", "other.txt")

        assertEquals(statusCallsBefore, statusCalls.get())
        assertEquals(stopCallsBefore, stopCalls.get())
        assertEquals(acquireCalls, fixture.gateway.acquireCalls)
        assertFalse(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dest/other.txt"))
        assertTrue(fixture.notifications.none { it.toString().endsWith("/dest/file.txt") })

        handlerRef.get().handleJobStatus(FakeProviderRcdClient.successStatus())

        assertFalse(fixture.cache.items.containsKey("remote:/dest/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/src/file.txt"))
        assertTrue(fixture.cache.items.containsKey("remote:/dest/other.txt"))
        assertTrue(fixture.permissionsEnvironment.revoked.isEmpty())
        assertTrue(fixture.notifications.none { it.toString().endsWith("/dest/file.txt") })
    }

    @Test
    fun movePopulatedDirectoryInvalidatesChildrenRevokesAndNotifiesAllIds() {
        val fixture = Fixture()
        fixture.cache.items["remote:/src/dir"] = dirItem("src/dir")
        fixture.cache.items["remote:/src/dir/a.txt"] = fileItem("src/dir/a.txt")
        fixture.cache.items["remote:/src/dir/sub/b.txt"] = fileItem("src/dir/sub/b.txt")

        val target =
            fixture.operations.moveDocument(
                "rclone/remotes/remote:/src/dir",
                "rclone/remotes/remote:/dest",
            )

        assertEquals("rclone/remotes/remote:/dest/dir", target)
        assertEquals(
            listOf(listOf("move", "remote:src/dir", "remote:dest/dir")),
            fixture.calls,
        )
        assertEquals(
            setOf(
                "remote:/src/dir",
                "remote:/src/dir/a.txt",
                "remote:/src/dir/sub/b.txt",
            ),
            fixture.cache.removed.toSet(),
        )
        assertEquals(
            setOf(
                "rclone/remotes/remote:/src/dir",
                "rclone/remotes/remote:/src/dir/a.txt",
                "rclone/remotes/remote:/src/dir/sub/b.txt",
            ),
            fixture.permissionsEnvironment.revoked.toSet(),
        )
        assertEquals(
            setOf(
                treeUri("rclone/remotes/remote:/src/dir"),
                treeUri("rclone/remotes/remote:/src/dir/a.txt"),
                treeUri("rclone/remotes/remote:/src/dir/sub/b.txt"),
                treeUri("rclone/remotes/remote:/dest/dir"),
                treeUri("rclone/remotes/remote:/dest/dir/a.txt"),
                treeUri("rclone/remotes/remote:/dest/dir/sub/b.txt"),
            ),
            fixture.notifications.toSet(),
        )
    }
}
