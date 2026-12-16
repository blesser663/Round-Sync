package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal class FakeRcdOpException(
    private val detail: String,
) : RcloneRcd.RcdOpException() {
    override fun getError(): String = detail
}

internal open class FakeProviderRcdClient : ProviderRcdClient {
    var onList: (String, String) -> Array<ListItem>? = { _, _ -> emptyArray() }
    var onMkDir: (String, String) -> Unit = { _, _ -> }
    var onMoveFile: (String, String, String, String, RcloneRcd.JobStatusHandler) -> Unit =
        { _, _, _, _, handler -> handler.handleJobStatus(successStatus()) }
    var onDeleteFile: (String, String, RcloneRcd.JobStatusHandler) -> Unit =
        { _, _, handler -> handler.handleJobStatus(successStatus()) }
    var onPurge: (String, String, RcloneRcd.JobStatusHandler) -> Unit =
        { _, _, handler -> handler.handleJobStatus(successStatus()) }
    var onCopy: (String, String, RcloneRcd.JobStatusHandler) -> Unit =
        { _, _, handler -> handler.handleJobStatus(successStatus()) }
    var onCopyFile: (String, String, String, String, RcloneRcd.JobStatusHandler) -> Unit =
        { _, _, _, _, handler -> handler.handleJobStatus(successStatus()) }
    var onMove: (String, String, RcloneRcd.JobStatusHandler) -> Unit =
        { _, _, handler -> handler.handleJobStatus(successStatus()) }

    override fun list(
        remoteName: String,
        path: String,
    ): Array<ListItem>? = onList(remoteName, path)

    override fun mkDir(
        remoteName: String,
        path: String,
    ) = onMkDir(remoteName, path)

    override fun moveFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: RcloneRcd.JobStatusHandler,
    ) = onMoveFile(srcRemoteName, srcPath, dstRemoteName, dstPath, handler)

    override fun deleteFile(
        remoteName: String,
        path: String,
        handler: RcloneRcd.JobStatusHandler,
    ) = onDeleteFile(remoteName, path, handler)

    override fun purge(
        remoteName: String,
        path: String,
        handler: RcloneRcd.JobStatusHandler,
    ) = onPurge(remoteName, path, handler)

    override fun copy(
        srcFs: String,
        dstFs: String,
        handler: RcloneRcd.JobStatusHandler,
    ) = onCopy(srcFs, dstFs, handler)

    override fun copyFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: RcloneRcd.JobStatusHandler,
    ) = onCopyFile(srcRemoteName, srcPath, dstRemoteName, dstPath, handler)

    override fun move(
        srcFs: String,
        dstFs: String,
        handler: RcloneRcd.JobStatusHandler,
    ) = onMove(srcFs, dstFs, handler)

    companion object {
        fun successStatus(): RcloneRcd.JobStatusResponse =
            RcloneRcd.JobStatusResponse().apply {
                success = true
                finished = true
                endTime = 10L
            }
    }
}

internal class FakeProviderRcdGateway(
    var client: ProviderRcdClient? = FakeProviderRcdClient(),
) : ProviderRcdGateway {
    var acquireCalls = 0
    var notifyUseCalls = 0

    override fun acquire(): ProviderRcdClient? {
        acquireCalls++
        return client
    }

    override fun notifyUseIfReady() {
        notifyUseCalls++
    }
}

@RunWith(RobolectricTestRunner::class)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ProviderDirectoryLoaderTest {
    private fun item(
        path: String,
        name: String = path.substringAfterLast('/'),
        size: Long = 1L,
    ): ListItem =
        ListItem().apply {
            this.path = path
            this.name = name
            mimeType = "text/plain"
            this.size = size
            lastModified = 100L
            isDir = false
        }

    private fun request(
        key: String = "remote:/",
        path: String = "",
        uri: String = "content://test/root",
    ): ProviderDirectoryLoader.Request =
        ProviderDirectoryLoader.Request(
            key = key,
            remoteName = "remote",
            path = path,
            notificationUri = Uri.parse(uri),
        )

    @Test(timeout = 10_000)
    fun cacheMissLoadsOnceInBackgroundAndNotifiesAllWaiters() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val client = FakeProviderRcdClient()
                client.onList = { _, _ -> arrayOf(item("dir/a.txt", size = 5)) }
                val gateway = FakeProviderRcdGateway(client)
                val state = VirtualFileState()
                val updates = ArrayList<ProviderDirectoryLoader.Update>()
                val loader =
                    ProviderDirectoryLoader(gateway, state, scope) { update ->
                        updates.add(update)
                    }

                val first = loader.query(request(uri = "content://test/first"))
                val second = loader.query(request(uri = "content://test/second"))
                assertEquals(ProviderDirectoryLoader.Snapshot.Loading, first)
                assertEquals(ProviderDirectoryLoader.Snapshot.Loading, second)
                assertEquals(0, gateway.acquireCalls)

                advanceUntilIdle()

                assertEquals(1, gateway.acquireCalls)
                assertEquals(1, updates.size)
                val update = updates.single()
                assertTrue(update.changed)
                assertNull(update.error)
                assertFalse(update.hadCachedItems)
                assertEquals(
                    setOf(Uri.parse("content://test/first"), Uri.parse("content://test/second")),
                    update.notificationUris,
                )
                assertEquals(CACHED, state.get("remote:/dir/a.txt").getFlags())
                assertNotNull(state.get("remote:/dir/a.txt").item)
            } finally {
                scope.cancel()
            }
        }

    @Test(timeout = 10_000)
    fun cachedQueryReturnsImmediatelyAndRefreshesOnlyOnContentChange() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val client = FakeProviderRcdClient()
                var items = arrayOf(item("a.txt", size = 1L))
                client.onList = { _, _ -> items }
                val gateway = FakeProviderRcdGateway(client)
                val state = VirtualFileState()
                val updates = ArrayList<ProviderDirectoryLoader.Update>()
                val loader = ProviderDirectoryLoader(gateway, state, scope) { updates.add(it) }

                loader.query(request())
                advanceUntilIdle()
                assertEquals(1, gateway.acquireCalls)
                assertEquals(1, updates.size)

                val cached = loader.query(request(uri = "content://test/cached"))
                assertTrue(cached is ProviderDirectoryLoader.Snapshot.Ready)
                assertEquals("a.txt", (cached as ProviderDirectoryLoader.Snapshot.Ready).items.single().name)
                advanceUntilIdle()

                assertEquals(2, gateway.acquireCalls)
                assertEquals(2, updates.size)
                assertFalse(updates[1].changed)
                assertTrue(updates[1].notificationUris.isEmpty())

                items = arrayOf(item("a.txt", size = 2L))
                loader.query(request(uri = "content://test/changed"))
                advanceUntilIdle()
                assertEquals(3, gateway.acquireCalls)
                assertEquals(3, updates.size)
                assertTrue(updates[2].changed)
                assertEquals(setOf(Uri.parse("content://test/changed")), updates[2].notificationUris)
                assertEquals(2L, state.get("remote:/a.txt").item?.size)
            } finally {
                scope.cancel()
            }
        }

    @Test(timeout = 10_000)
    fun refreshRemovesStaleCacheKeysAndFailureKeepsCachedItems() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val client = FakeProviderRcdClient()
                var items = arrayOf(item("old.txt"), item("keep.txt"))
                client.onList = { _, _ -> items }
                val gateway = FakeProviderRcdGateway(client)
                val state = VirtualFileState()
                val updates = ArrayList<ProviderDirectoryLoader.Update>()
                val loader = ProviderDirectoryLoader(gateway, state, scope) { updates.add(it) }

                loader.query(request())
                advanceUntilIdle()
                assertNotNull(loader.findItem("remote:/old.txt"))

                items = arrayOf(item("keep.txt"), item("new.txt"))
                val cached = loader.query(request(uri = "content://test/refresh"))
                assertTrue(cached is ProviderDirectoryLoader.Snapshot.Ready)
                advanceUntilIdle()
                assertNull(loader.findItem("remote:/old.txt"))
                assertNull(state.get("remote:/old.txt").item)
                assertNotNull(loader.findItem("remote:/new.txt"))

                client.onList = { _, _ -> throw FakeRcdOpException("boom") }
                val stillCached = loader.query(request(uri = "content://test/failure"))
                assertTrue(stillCached is ProviderDirectoryLoader.Snapshot.Ready)
                advanceUntilIdle()
                val failure = updates.last()
                assertTrue(failure.hadCachedItems)
                assertNotNull(failure.error)
                assertTrue(failure.notificationUris.isEmpty())
                assertNotNull(loader.findItem("remote:/new.txt"))
            } finally {
                scope.cancel()
            }
        }

    @Test(timeout = 10_000)
    fun failedInitialLoadReportsErrorOnceThenCanRetry() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val client = FakeProviderRcdClient()
                client.onList = { _, _ -> throw FakeRcdOpException("denied") }
                val gateway = FakeProviderRcdGateway(client)
                val state = VirtualFileState()
                val updates = ArrayList<ProviderDirectoryLoader.Update>()
                val loader = ProviderDirectoryLoader(gateway, state, scope) { updates.add(it) }

                assertEquals(ProviderDirectoryLoader.Snapshot.Loading, loader.query(request()))
                advanceUntilIdle()
                assertEquals(1, updates.size)
                assertTrue(updates[0].error is ProviderDirectoryLoader.LoadError.Rcd)
                assertEquals(setOf(Uri.parse("content://test/root")), updates[0].notificationUris)

                val failed = loader.query(request())
                assertTrue(failed is ProviderDirectoryLoader.Snapshot.Failed)
                assertEquals(1, gateway.acquireCalls)

                assertEquals(ProviderDirectoryLoader.Snapshot.Loading, loader.query(request()))
                advanceUntilIdle()
                assertEquals(2, gateway.acquireCalls)
                assertEquals(2, updates.size)
            } finally {
                scope.cancel()
            }
        }

    @Test(timeout = 10_000)
    fun serviceUnavailableAndNullContentMapToDistinctErrors() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val state = VirtualFileState()
                val gateway = FakeProviderRcdGateway(null)
                val updates = ArrayList<ProviderDirectoryLoader.Update>()
                val loader = ProviderDirectoryLoader(gateway, state, scope) { updates.add(it) }
                loader.query(request())
                advanceUntilIdle()
                assertEquals(ProviderDirectoryLoader.LoadError.ServiceUnavailable, updates[0].error)

                val client = FakeProviderRcdClient()
                client.onList = { _, _ -> null }
                gateway.client = client
                assertTrue(loader.query(request()).let { it is ProviderDirectoryLoader.Snapshot.Failed })
                loader.query(request())
                advanceUntilIdle()
                assertEquals(ProviderDirectoryLoader.LoadError.NullContent, updates.last().error)
            } finally {
                scope.cancel()
            }
        }

    @Test(timeout = 10_000)
    fun removeItemEvictsItemAndDescendantsIncludingReadySlots() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val client = FakeProviderRcdClient()
                val dir = item("dir", name = "dir").apply { isDir = true }
                val child = item("dir/child.txt")
                client.onList = { _, path ->
                    when (path) {
                        "" -> arrayOf(dir)
                        "dir" -> arrayOf(child)
                        else -> emptyArray()
                    }
                }
                val gateway = FakeProviderRcdGateway(client)
                val state = VirtualFileState()
                val loader = ProviderDirectoryLoader(gateway, state, scope) {}
                loader.query(request())
                advanceUntilIdle()
                loader.query(request(key = "remote:/dir", path = "dir"))
                advanceUntilIdle()
                assertNotNull(state.get("remote:/dir/child.txt").item)

                loader.removeItem("remote:/dir")

                assertNull(state.get("remote:/dir").item)
                assertNull(state.get("remote:/dir/child.txt").item)
                val parent = loader.query(request())
                assertTrue(parent is ProviderDirectoryLoader.Snapshot.Ready)
                assertTrue((parent as ProviderDirectoryLoader.Snapshot.Ready).items.none { it.name == "dir" })
                val childQuery = loader.query(request(key = "remote:/dir", path = "dir"))
                assertEquals(ProviderDirectoryLoader.Snapshot.Loading, childQuery)
            } finally {
                scope.cancel()
            }
        }

    @Test(timeout = 10_000)
    fun cancelledLoadDoesNotCommitResultOrNotifyAfterScopeCancellation() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val client = FakeProviderRcdClient()
            var cancelledDuringList = false
            client.onList = { _, _ ->
                if (!cancelledDuringList) {
                    cancelledDuringList = true
                    scope.cancel()
                }
                arrayOf(item("late.txt"))
            }
            val gateway = FakeProviderRcdGateway(client)
            val state = VirtualFileState()
            val updates = ArrayList<ProviderDirectoryLoader.Update>()
            val loader = ProviderDirectoryLoader(gateway, state, scope) { updates.add(it) }
            try {
                assertEquals(ProviderDirectoryLoader.Snapshot.Loading, loader.query(request()))
                advanceUntilIdle()
                assertTrue(cancelledDuringList)
                assertTrue(updates.isEmpty())
                assertNull(state.get("remote:/late.txt").item)
                val afterCancel = loader.query(request())
                assertEquals(
                    ProviderDirectoryLoader.Snapshot.Failed(ProviderDirectoryLoader.LoadError.ServiceUnavailable),
                    afterCancel,
                )
            } finally {
                scope.cancel()
            }
        }

    @Test(timeout = 10_000)
    fun preCancelledScopeDoesNotLeaveSlotLoading() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            scope.cancel()
            try {
                val gateway = FakeProviderRcdGateway(FakeProviderRcdClient())
                val state = VirtualFileState()
                val updates = ArrayList<ProviderDirectoryLoader.Update>()
                val loader = ProviderDirectoryLoader(gateway, state, scope) { updates.add(it) }

                val result = loader.query(request())

                assertEquals(
                    ProviderDirectoryLoader.Snapshot.Failed(ProviderDirectoryLoader.LoadError.ServiceUnavailable),
                    result,
                )
                assertEquals(0, gateway.acquireCalls)
                assertTrue(updates.isEmpty())
            } finally {
                scope.cancel()
            }
        }

    @Test(timeout = 10_000)
    fun findItemFallsBackToReadySlotAndStickySurvivesCacheClear() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val client = FakeProviderRcdClient()
                client.onList = { _, _ -> arrayOf(item("file.txt")) }
                val gateway = FakeProviderRcdGateway(client)
                val state = VirtualFileState()
                val loader = ProviderDirectoryLoader(gateway, state, scope) {}
                loader.query(request())
                advanceUntilIdle()
                state.remove("remote:/file.txt")
                assertNotNull(loader.findItem("remote:/file.txt"))
                assertNotNull(state.get("remote:/file.txt").item)

                val sticky = item("new.txt").also { it.name = "new.txt" }
                loader.putSticky("remote:/new.txt", sticky)
                loader.clearCache()
                assertSame(sticky, loader.findItem("remote:/new.txt"))
                assertNull(loader.findItem("remote:/file.txt"))
            } finally {
                scope.cancel()
            }
        }

    @Test(timeout = 10_000)
    fun resolveWaitsForLoadAndReturnsReadyItems() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val client = FakeProviderRcdClient()
            client.onList = { _, path ->
                if (path == "dir") arrayOf(item("dir/file.txt")) else emptyArray()
            }
            val gateway = FakeProviderRcdGateway(client)
            val state = VirtualFileState()
            val loader = ProviderDirectoryLoader(gateway, state, scope) {}

            val snapshot =
                loader.resolve(
                    request(key = "remote:/dir", path = "dir", uri = "content://test/dir"),
                    timeoutMillis = 3_000L,
                )

            assertTrue(snapshot is ProviderDirectoryLoader.Snapshot.Ready)
            assertEquals(
                "file.txt",
                (snapshot as ProviderDirectoryLoader.Snapshot.Ready).items.single().name,
            )
            assertNotNull(loader.findItem("remote:/dir/file.txt"))
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun resolveReturnsBoundedTimeoutErrorWhenLoadStalls() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val client = FakeProviderRcdClient()
            client.onList = { _, _ ->
                started.countDown()
                release.await(3, TimeUnit.SECONDS)
                arrayOf(item("late.txt"))
            }
            val gateway = FakeProviderRcdGateway(client)
            val state = VirtualFileState()
            val loader = ProviderDirectoryLoader(gateway, state, scope) {}

            val snapshot = loader.resolve(request(), timeoutMillis = 50L)
            assertTrue(started.await(3, TimeUnit.SECONDS))

            assertTrue(snapshot is ProviderDirectoryLoader.Snapshot.Failed)
            val error = (snapshot as ProviderDirectoryLoader.Snapshot.Failed).error
            assertTrue(error is ProviderDirectoryLoader.LoadError.Unexpected)
            val unexpected = error as ProviderDirectoryLoader.LoadError.Unexpected
            assertTrue(unexpected.message!!.contains("Timed out"))
        } finally {
            release.countDown()
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun removeItemDuringInFlightRefreshDoesNotResurrectDeletedCacheEntry() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val updates = CopyOnWriteArrayList<ProviderDirectoryLoader.Update>()
        try {
            val client = FakeProviderRcdClient()
            client.onList = { _, _ ->
                if (calls.incrementAndGet() == 1) {
                    arrayOf(item("keep.txt"), item("gone.txt"))
                } else {
                    started.countDown()
                    release.await(3, TimeUnit.SECONDS)
                    arrayOf(item("keep.txt"), item("gone.txt"))
                }
            }
            val gateway = FakeProviderRcdGateway(client)
            val state = VirtualFileState()
            val loader = ProviderDirectoryLoader(gateway, state, scope) { updates.add(it) }
            loader.query(request(uri = "content://test/initial"))
            advanceUntilState(state, "remote:/gone.txt")
            updates.clear()

            val cached = loader.query(request(uri = "content://test/refresh"))
            assertTrue(cached is ProviderDirectoryLoader.Snapshot.Ready)
            assertTrue(started.await(3, TimeUnit.SECONDS))

            loader.removeItem("remote:/gone.txt")
            assertTrue(
                updates.any {
                    it.notificationUris.contains(Uri.parse("content://test/refresh"))
                },
            )
            release.countDown()
            Thread.sleep(150)

            assertNull(loader.findItem("remote:/gone.txt"))
            assertNull(state.get("remote:/gone.txt").item)
            assertNotNull(loader.findItem("remote:/keep.txt"))
        } finally {
            release.countDown()
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun clearCacheDuringInFlightLoadNotifiesWaitersAndDiscardsStaleResult() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val freshNotified = CountDownLatch(1)
        val calls = AtomicInteger()
        val updates = CopyOnWriteArrayList<ProviderDirectoryLoader.Update>()
        try {
            val client = FakeProviderRcdClient()
            client.onList = { _, _ ->
                if (calls.incrementAndGet() == 1) {
                    started.countDown()
                    release.await(3, TimeUnit.SECONDS)
                    arrayOf(item("stale.txt"))
                } else {
                    arrayOf(item("fresh.txt"))
                }
            }
            val gateway = FakeProviderRcdGateway(client)
            val state = VirtualFileState()
            val freshUri = Uri.parse("content://test/fresh")
            val loader =
                ProviderDirectoryLoader(gateway, state, scope) { update ->
                    updates.add(update)
                    if (update.notificationUris.contains(freshUri)) freshNotified.countDown()
                }
            val pendingUri = Uri.parse("content://test/pending")
            assertEquals(
                ProviderDirectoryLoader.Snapshot.Loading,
                loader.query(request(uri = pendingUri.toString())),
            )
            assertTrue(started.await(3, TimeUnit.SECONDS))

            loader.clearCache()

            assertTrue(updates.any { it.notificationUris.contains(pendingUri) })
            release.countDown()
            Thread.sleep(150)
            assertNull(state.get("remote:/stale.txt").item)

            assertEquals(
                ProviderDirectoryLoader.Snapshot.Loading,
                loader.query(request(uri = freshUri.toString())),
            )
            assertTrue(freshNotified.await(3, TimeUnit.SECONDS))
            assertNull(loader.findItem("remote:/stale.txt"))
            assertNotNull(loader.findItem("remote:/fresh.txt"))
        } finally {
            release.countDown()
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun lruEvictionBoundsDirectorySlotCount() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val client = FakeProviderRcdClient()
                client.onList = { _, path ->
                    when (path) {
                        "d1" -> arrayOf(item("d1/a.txt"))
                        "d2" -> arrayOf(item("d2/b.txt"))
                        "d3" -> arrayOf(item("d3/c.txt"))
                        else -> emptyArray()
                    }
                }
                val state = VirtualFileState()
                val loader =
                    ProviderDirectoryLoader(
                        FakeProviderRcdGateway(client),
                        state,
                        scope,
                        limits = ProviderDirectoryLoader.CacheLimits(maxSlots = 2),
                        onUpdate = {},
                    )

                loader.query(request(key = "remote:/d1", path = "d1"))
                advanceUntilIdle()
                loader.query(request(key = "remote:/d2", path = "d2"))
                advanceUntilIdle()
                loader.query(request(key = "remote:/d3", path = "d3"))
                advanceUntilIdle()

                assertNull(loader.findItem("remote:/d1/a.txt"))
                assertNull(state.get("remote:/d1/a.txt").item)
                assertNotNull(loader.findItem("remote:/d2/b.txt"))
                assertNotNull(loader.findItem("remote:/d3/c.txt"))
                assertEquals(
                    ProviderDirectoryLoader.Snapshot.Loading,
                    loader.query(request(key = "remote:/d1", path = "d1")),
                )
            } finally {
                scope.cancel()
            }
        }

    @Test(timeout = 10_000)
    fun lruEvictionBoundsDirectoryCachedItemCount() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val client = FakeProviderRcdClient()
                client.onList = { _, path ->
                    when (path) {
                        "many" -> arrayOf(item("many/one.txt"), item("many/two.txt"))
                        "single" -> arrayOf(item("single/three.txt"))
                        else -> emptyArray()
                    }
                }
                val state = VirtualFileState()
                val loader =
                    ProviderDirectoryLoader(
                        FakeProviderRcdGateway(client),
                        state,
                        scope,
                        limits = ProviderDirectoryLoader.CacheLimits(maxSlots = 10, maxCachedItems = 2),
                        onUpdate = {},
                    )

                loader.query(request(key = "remote:/many", path = "many"))
                advanceUntilIdle()
                loader.query(request(key = "remote:/single", path = "single"))
                advanceUntilIdle()

                assertNull(loader.findItem("remote:/many/one.txt"))
                assertNotNull(loader.findItem("remote:/single/three.txt"))
            } finally {
                scope.cancel()
            }
        }

    private fun advanceUntilState(
        state: VirtualFileState,
        key: String,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (state.get(key).item == null) {
            if (System.nanoTime() > deadline) {
                throw AssertionError("Timed out waiting for cached item $key")
            }
            Thread.sleep(10)
        }
    }
}
