package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ProviderDirectoryLoaderConcurrencyTest {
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
    fun resolveTimeoutRecoversWithFreshLoadAndDiscardsStaleResult() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val discarded = CountDownLatch(1)
        val calls = AtomicInteger()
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
            val state = VirtualFileState()
            val loader = ProviderDirectoryLoader(FakeProviderRcdGateway(client), state, scope) {}
            loader.onLoadDiscarded = { key -> if (key == "remote:/") discarded.countDown() }

            val timedOut = loader.resolve(request(), timeoutMillis = 50L)
            assertTrue(started.await(3, TimeUnit.SECONDS))
            assertTrue(timedOut is ProviderDirectoryLoader.Snapshot.Failed)

            val recovered = loader.resolve(request(), timeoutMillis = 3_000L)
            assertTrue(recovered is ProviderDirectoryLoader.Snapshot.Ready)
            assertEquals(
                "fresh.txt",
                (recovered as ProviderDirectoryLoader.Snapshot.Ready).items.single().name,
            )
            assertNotNull(loader.findItem("remote:/fresh.txt"))

            release.countDown()
            assertTrue(discarded.await(3, TimeUnit.SECONDS))
            assertNull(loader.findItem("remote:/stale.txt"))
            assertNull(state.get("remote:/stale.txt").item)
        } finally {
            release.countDown()
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun findItemDoesNotReinsertAfterConcurrentRemove() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val client = FakeProviderRcdClient()
            client.onList = { _, _ -> arrayOf(item("file.txt")) }
            val state = VirtualFileState()
            val loader = ProviderDirectoryLoader(FakeProviderRcdGateway(client), state, scope) {}
            assertTrue(loader.resolve(request(), timeoutMillis = 3_000L) is ProviderDirectoryLoader.Snapshot.Ready)
            state.removeCached("remote:/file.txt")

            assertFindBlocksConcurrentMutation(loader, state, "remote:/file.txt") {
                loader.removeItem("remote:/file.txt")
            }
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun findItemDoesNotReinsertAfterConcurrentClearCache() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val client = FakeProviderRcdClient()
            client.onList = { _, _ -> arrayOf(item("file.txt")) }
            val state = VirtualFileState()
            val loader = ProviderDirectoryLoader(FakeProviderRcdGateway(client), state, scope) {}
            assertTrue(loader.resolve(request(), timeoutMillis = 3_000L) is ProviderDirectoryLoader.Snapshot.Ready)
            state.removeCached("remote:/file.txt")

            assertFindBlocksConcurrentMutation(loader, state, "remote:/file.txt") {
                loader.clearCache()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun findItemDoesNotReinsertAfterConcurrentLruEviction() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val client = FakeProviderRcdClient()
            client.onList = { _, path ->
                if (path == "d1") arrayOf(item("d1/a.txt"), item("d1/b.txt")) else emptyArray()
            }
            val state = VirtualFileState()
            val loader =
                ProviderDirectoryLoader(
                    FakeProviderRcdGateway(client),
                    state,
                    scope,
                    limits = ProviderDirectoryLoader.CacheLimits(maxSlots = 1),
                    onUpdate = {},
                )
            val first =
                loader.resolve(
                    request(key = "remote:/d1", path = "d1"),
                    timeoutMillis = 3_000L,
                )
            assertTrue(first is ProviderDirectoryLoader.Snapshot.Ready)
            state.removeCached("remote:/d1/a.txt")

            assertFindBlocksConcurrentMutation(loader, state, "remote:/d1/a.txt") {
                loader.query(
                    request(
                        key = "remote:/d2",
                        path = "d2",
                        uri = "content://test/d2",
                    ),
                )
            }
            assertNull(loader.findItem("remote:/d1/b.txt"))
        } finally {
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
            val discarded = CountDownLatch(1)
            val initialNotified = CountDownLatch(1)
            val initialUri = Uri.parse("content://test/initial")
            val gateway = FakeProviderRcdGateway(client)
            val state = VirtualFileState()
            val loader =
                ProviderDirectoryLoader(gateway, state, scope) { update ->
                    updates.add(update)
                    if (update.notificationUris.contains(initialUri)) initialNotified.countDown()
                }
            loader.onLoadDiscarded = { key -> if (key == "remote:/") discarded.countDown() }
            loader.query(request(uri = initialUri.toString()))
            assertTrue(initialNotified.await(3, TimeUnit.SECONDS))
            assertNotNull(state.get("remote:/gone.txt").item)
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
            assertTrue(discarded.await(3, TimeUnit.SECONDS))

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
            val discarded = CountDownLatch(1)
            val state = VirtualFileState()
            val freshUri = Uri.parse("content://test/fresh")
            val loader =
                ProviderDirectoryLoader(gateway, state, scope) { update ->
                    updates.add(update)
                    if (update.notificationUris.contains(freshUri)) freshNotified.countDown()
                }
            loader.onLoadDiscarded = { key -> if (key == "remote:/") discarded.countDown() }
            val pendingUri = Uri.parse("content://test/pending")
            assertEquals(
                ProviderDirectoryLoader.Snapshot.Loading,
                loader.query(request(uri = pendingUri.toString())),
            )
            assertTrue(started.await(3, TimeUnit.SECONDS))

            loader.clearCache()

            assertTrue(updates.any { it.notificationUris.contains(pendingUri) })
            release.countDown()
            assertTrue(discarded.await(3, TimeUnit.SECONDS))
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

    @Test(timeout = 10_000)
    fun lruEvictionPreservesStickyItemMetadata() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val client = FakeProviderRcdClient()
                client.onList = { _, path ->
                    when (path) {
                        "d1" -> arrayOf(item("d1/a.txt"), item("d1/b.txt"))
                        else -> emptyArray()
                    }
                }
                val state = VirtualFileState()
                val loader =
                    ProviderDirectoryLoader(
                        FakeProviderRcdGateway(client),
                        state,
                        scope,
                        limits = ProviderDirectoryLoader.CacheLimits(maxSlots = 1),
                        onUpdate = {},
                    )
                loader.query(request(key = "remote:/d1", path = "d1"))
                advanceUntilIdle()
                val sticky =
                    item("d1/a.txt", name = "renamed.txt", size = 99L).also {
                        it.mimeType = "application/custom"
                    }
                loader.putSticky("remote:/d1/a.txt", sticky)

                loader.query(request(key = "remote:/d2", path = "d2"))
                advanceUntilIdle()

                assertNull(loader.findItem("remote:/d1/b.txt"))
                assertNull(state.get("remote:/d1/b.txt").item)
                assertSame(sticky, state.get("remote:/d1/a.txt").item)
                assertEquals(STICKY, state.get("remote:/d1/a.txt").getFlags())
                assertSame(sticky, loader.findItem("remote:/d1/a.txt"))
                assertEquals("application/custom", loader.findItem("remote:/d1/a.txt")?.mimeType)
            } finally {
                scope.cancel()
            }
        }

    @Test(timeout = 10_000)
    fun putStickyAndRemoveItemAreSerialized() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val state = VirtualFileState()
        val loader =
            ProviderDirectoryLoader(
                FakeProviderRcdGateway(FakeProviderRcdClient()),
                state,
                scope,
            ) {}
        val sticky = item("sticky.txt")
        val paused = CountDownLatch(1)
        val release = CountDownLatch(1)
        loader.onPutStickyBeforeStatePut = {
            paused.countDown()
            assertTrue(release.await(3, TimeUnit.SECONDS))
        }
        val putter = Executors.newSingleThreadExecutor()
        try {
            val putFuture = putter.submit { loader.putSticky("remote:/sticky.txt", sticky) }
            assertTrue(paused.await(3, TimeUnit.SECONDS))
            val removeDone = CountDownLatch(1)
            val removeFailure = AtomicReference<Throwable?>()
            val remover =
                Thread(
                    {
                        try {
                            loader.removeItem("remote:/sticky.txt")
                        } catch (t: Throwable) {
                            removeFailure.set(t)
                        } finally {
                            removeDone.countDown()
                        }
                    },
                    "saf-sticky-race-remove",
                )
            remover.start()
            assertTrue(waitUntilBlocked(remover))
            release.countDown()
            putFuture.get(3, TimeUnit.SECONDS)
            assertTrue(removeDone.await(3, TimeUnit.SECONDS))
            assertNull(removeFailure.get())
            assertNull(state.get("remote:/sticky.txt").item)
            assertNull(loader.findItem("remote:/sticky.txt"))
        } finally {
            release.countDown()
            loader.onPutStickyBeforeStatePut = null
            putter.shutdownNow()
            scope.cancel()
        }
    }

    private fun assertFindBlocksConcurrentMutation(
        loader: ProviderDirectoryLoader,
        state: VirtualFileState,
        key: String,
        trigger: () -> Unit,
    ) {
        val paused = CountDownLatch(1)
        val release = CountDownLatch(1)
        loader.onFindInReadySlotBeforeStatePut = {
            paused.countDown()
            assertTrue(release.await(3, TimeUnit.SECONDS))
        }
        val finder = Executors.newSingleThreadExecutor()
        try {
            val findFuture = finder.submit<ListItem?> { loader.findItem(key) }
            assertTrue(paused.await(3, TimeUnit.SECONDS))
            val mutationDone = CountDownLatch(1)
            val mutationFailure = AtomicReference<Throwable?>()
            val mutation =
                Thread(
                    {
                        try {
                            trigger()
                        } catch (t: Throwable) {
                            mutationFailure.set(t)
                        } finally {
                            mutationDone.countDown()
                        }
                    },
                    "saf-find-race-mutation",
                )
            mutation.start()
            assertTrue(waitUntilBlocked(mutation))
            release.countDown()
            assertNotNull(findFuture.get(3, TimeUnit.SECONDS))
            assertTrue(mutationDone.await(3, TimeUnit.SECONDS))
            assertNull(mutationFailure.get())
            assertNull(state.get(key).item)
        } finally {
            release.countDown()
            loader.onFindInReadySlotBeforeStatePut = null
            finder.shutdownNow()
        }
    }

    private fun waitUntilBlocked(thread: Thread): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (
            System.nanoTime() < deadline &&
            thread.isAlive &&
            thread.state != Thread.State.BLOCKED
        ) {
            Thread.yield()
        }
        return thread.state == Thread.State.BLOCKED
    }
}
