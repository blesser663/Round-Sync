package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import android.os.CancellationSignal
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class ProviderDirectoryLoaderCancellationTest {
    private fun item(path: String): ListItem =
        ListItem().apply {
            this.path = path
            name = path.substringAfterLast('/')
            mimeType = "text/plain"
            size = 1L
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

    private fun assertCancelled(snapshot: ProviderDirectoryLoader.Snapshot) {
        assertTrue(snapshot is ProviderDirectoryLoader.Snapshot.Failed)
        assertEquals(
            ProviderDirectoryLoader.LoadError.Cancelled,
            (snapshot as ProviderDirectoryLoader.Snapshot.Failed).error,
        )
    }

    private fun assertReadyItemName(
        snapshot: ProviderDirectoryLoader.Snapshot,
        expected: String,
    ) {
        assertTrue(snapshot is ProviderDirectoryLoader.Snapshot.Ready)
        assertEquals(
            expected,
            (snapshot as ProviderDirectoryLoader.Snapshot.Ready).items.single().name,
        )
    }

    private class UpdateRecorder(
        vararg expected: String,
    ) {
        val expectedUris: Set<Uri> = expected.map { Uri.parse("content://test/$it") }.toSet()
        val updates = CopyOnWriteArrayList<ProviderDirectoryLoader.Update>()
        val delivered = CountDownLatch(1)

        fun onUpdate(update: ProviderDirectoryLoader.Update) {
            updates.add(update)
            if (update.notificationUris.containsAll(expectedUris)) {
                delivered.countDown()
            }
        }
    }

    @Test(timeout = 10_000)
    fun preCancelledSignalReturnsCancelledWithoutStartingLoad() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val client = FakeProviderRcdClient()
            client.onList = { _, _ -> arrayOf(item("file.txt")) }
            val gateway = FakeProviderRcdGateway(client)
            val updates = CopyOnWriteArrayList<ProviderDirectoryLoader.Update>()
            val loader =
                ProviderDirectoryLoader(gateway, VirtualFileState(), scope) {
                    updates.add(it)
                }
            val signal = CancellationSignal().apply { cancel() }

            assertCancelled(
                loader.resolve(request(), timeoutMillis = 3_000L, cancellationSignal = signal),
            )

            assertEquals(0, gateway.acquireCalls)
            assertTrue(updates.isEmpty())
            val recovered = loader.resolve(request(), timeoutMillis = 3_000L)
            assertTrue(recovered is ProviderDirectoryLoader.Snapshot.Ready)
            assertEquals(1, gateway.acquireCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun cancellationBeforeLaunchSkipsRcdLoadAndAllowsRecovery() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val client = FakeProviderRcdClient()
            client.onList = { _, _ -> arrayOf(item("file.txt")) }
            val gateway = FakeProviderRcdGateway(client)
            val updates = CopyOnWriteArrayList<ProviderDirectoryLoader.Update>()
            val loader =
                ProviderDirectoryLoader(gateway, VirtualFileState(), scope) {
                    updates.add(it)
                }
            val signal = CancellationSignal()
            loader.onResolveBeforeLaunch = { signal.cancel() }

            assertCancelled(
                loader.resolve(request(), timeoutMillis = 3_000L, cancellationSignal = signal),
            )

            assertEquals(0, gateway.acquireCalls)
            assertTrue(updates.isEmpty())
            loader.onResolveBeforeLaunch = null
            val recovered = loader.resolve(request(), timeoutMillis = 3_000L)
            assertTrue(recovered is ProviderDirectoryLoader.Snapshot.Ready)
            assertEquals(1, gateway.acquireCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 15_000)
    fun cancellationCleansSlotStateAndRecoversWithFreshLoad() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val discarded = CountDownLatch(1)
        val calls = AtomicInteger()
        val updates = CopyOnWriteArrayList<ProviderDirectoryLoader.Update>()
        val signal = CancellationSignal()
        val executor = Executors.newSingleThreadExecutor()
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
            val loader =
                ProviderDirectoryLoader(FakeProviderRcdGateway(client), state, scope) {
                    updates.add(it)
                }
            loader.onLoadDiscarded = { key -> if (key == "remote:/") discarded.countDown() }
            val cancelUri = "content://test/cancel"
            val pending =
                executor.submit<ProviderDirectoryLoader.Snapshot> {
                    loader.resolve(
                        request(uri = cancelUri),
                        timeoutMillis = 5_000L,
                        cancellationSignal = signal,
                    )
                }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            signal.cancel()

            assertCancelled(pending.get(2, TimeUnit.SECONDS))
            assertTrue(updates.isEmpty())

            val recovered = loader.resolve(request(uri = "content://test/fresh"), timeoutMillis = 3_000L)
            assertTrue(recovered is ProviderDirectoryLoader.Snapshot.Ready)
            assertEquals(
                "fresh.txt",
                (recovered as ProviderDirectoryLoader.Snapshot.Ready).items.single().name,
            )
            assertEquals(2, calls.get())

            release.countDown()
            assertTrue(discarded.await(3, TimeUnit.SECONDS))
            assertNull(loader.findItem("remote:/stale.txt"))
            assertNull(state.get("remote:/stale.txt").item)
            assertTrue(updates.none { it.notificationUris.contains(Uri.parse(cancelUri)) })
        } finally {
            release.countDown()
            executor.shutdownNow()
            scope.cancel()
        }
    }

    @Test(timeout = 15_000)
    fun cancellingCreatorBeforeLaunchHandsOffLoadToSurvivingWaiter() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val executor = Executors.newFixedThreadPool(2)
        val recorder = UpdateRecorder("b")
        val signalA = CancellationSignal()
        val aAtHook = CountDownLatch(1)
        val bAtHook = CountDownLatch(1)
        val releaseA = CountDownLatch(1)
        val hookCalls = AtomicInteger()
        try {
            val client = FakeProviderRcdClient()
            client.onList = { _, _ -> arrayOf(item("file.txt")) }
            val gateway = FakeProviderRcdGateway(client)
            val loader = ProviderDirectoryLoader(gateway, VirtualFileState(), scope, onUpdate = recorder::onUpdate)
            loader.onResolveBeforeLaunch = {
                if (hookCalls.incrementAndGet() == 1) {
                    aAtHook.countDown()
                    assertTrue(bAtHook.await(3, TimeUnit.SECONDS))
                    assertTrue(releaseA.await(3, TimeUnit.SECONDS))
                } else {
                    bAtHook.countDown()
                }
            }
            val futureA =
                executor.submit<ProviderDirectoryLoader.Snapshot> {
                    loader.resolve(request(uri = "content://test/a"), 3_000L, signalA)
                }
            assertTrue(aAtHook.await(3, TimeUnit.SECONDS))
            val futureB =
                executor.submit<ProviderDirectoryLoader.Snapshot> {
                    loader.resolve(request(uri = "content://test/b"), 3_000L)
                }
            assertTrue(bAtHook.await(3, TimeUnit.SECONDS))
            signalA.cancel()
            releaseA.countDown()

            assertCancelled(futureA.get(2, TimeUnit.SECONDS))
            assertReadyItemName(futureB.get(2, TimeUnit.SECONDS), "file.txt")
            assertEquals(1, gateway.acquireCalls)
            assertTrue(recorder.delivered.await(3, TimeUnit.SECONDS))
            val notified = recorder.updates.flatMap { it.notificationUris }.toSet()
            assertFalse(notified.contains(Uri.parse("content://test/a")))
            assertTrue(notified.contains(Uri.parse("content://test/b")))
        } finally {
            releaseA.countDown()
            executor.shutdownNow()
            scope.cancel()
        }
    }

    @Test(timeout = 15_000)
    fun cancellingWaiterDuringLoadPreservesSurvivingBlockingAndQueryWaiters() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val executor = Executors.newFixedThreadPool(2)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val bAtHook = CountDownLatch(1)
        val hookCalls = AtomicInteger()
        val recorder = UpdateRecorder("cancel", "query", "survivor")
        val signalA = CancellationSignal()
        try {
            val client = FakeProviderRcdClient()
            client.onList = { _, _ ->
                started.countDown()
                release.await(3, TimeUnit.SECONDS)
                arrayOf(item("file.txt"))
            }
            val gateway = FakeProviderRcdGateway(client)
            val loader = ProviderDirectoryLoader(gateway, VirtualFileState(), scope, onUpdate = recorder::onUpdate)
            loader.onResolveBeforeLaunch = {
                if (hookCalls.incrementAndGet() > 1) bAtHook.countDown()
            }
            val futureA =
                executor.submit<ProviderDirectoryLoader.Snapshot> {
                    loader.resolve(request(uri = "content://test/cancel"), 3_000L, signalA)
                }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            assertEquals(
                ProviderDirectoryLoader.Snapshot.Loading,
                loader.query(request(uri = "content://test/cancel")),
            )
            assertEquals(
                ProviderDirectoryLoader.Snapshot.Loading,
                loader.query(request(uri = "content://test/query")),
            )
            val futureB =
                executor.submit<ProviderDirectoryLoader.Snapshot> {
                    loader.resolve(request(uri = "content://test/survivor"), 3_000L)
                }
            assertTrue(bAtHook.await(3, TimeUnit.SECONDS))
            signalA.cancel()
            assertCancelled(futureA.get(2, TimeUnit.SECONDS))
            release.countDown()

            assertReadyItemName(futureB.get(2, TimeUnit.SECONDS), "file.txt")
            assertEquals(1, gateway.acquireCalls)
            assertTrue(recorder.delivered.await(3, TimeUnit.SECONDS))
            val notified = recorder.updates.flatMap { it.notificationUris }.toSet()
            assertEquals(recorder.expectedUris, notified)
        } finally {
            release.countDown()
            executor.shutdownNow()
            scope.cancel()
        }
    }

    @Test(timeout = 15_000)
    fun cancelledRefreshResetsLoadingSoCachedQueryRefreshes() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val secondStarted = CountDownLatch(1)
        val releaseSecond = CountDownLatch(1)
        val thirdStarted = CountDownLatch(1)
        val discarded = CountDownLatch(1)
        val calls = AtomicInteger()
        val signal = CancellationSignal()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val client = FakeProviderRcdClient()
            client.onList = { _, _ ->
                when (calls.incrementAndGet()) {
                    1 -> {
                        arrayOf(item("file.txt"))
                    }

                    2 -> {
                        secondStarted.countDown()
                        releaseSecond.await(3, TimeUnit.SECONDS)
                        arrayOf(item("stale.txt"))
                    }

                    else -> {
                        thirdStarted.countDown()
                        arrayOf(item("file.txt"))
                    }
                }
            }
            val state = VirtualFileState()
            val loader =
                ProviderDirectoryLoader(FakeProviderRcdGateway(client), state, scope) {}
            loader.onLoadDiscarded = { key -> if (key == "remote:/") discarded.countDown() }
            assertTrue(loader.resolve(request(), timeoutMillis = 3_000L) is ProviderDirectoryLoader.Snapshot.Ready)
            val cancelUri = "content://test/cancel"
            val pending =
                executor.submit<ProviderDirectoryLoader.Snapshot> {
                    loader.resolve(
                        request(uri = cancelUri),
                        timeoutMillis = 5_000L,
                        cancellationSignal = signal,
                    )
                }
            assertTrue(secondStarted.await(3, TimeUnit.SECONDS))
            signal.cancel()
            assertCancelled(pending.get(2, TimeUnit.SECONDS))

            val cached = loader.query(request(uri = "content://test/query"))
            assertReadyItemName(cached, "file.txt")
            assertTrue(thirdStarted.await(3, TimeUnit.SECONDS))

            releaseSecond.countDown()
            assertTrue(discarded.await(3, TimeUnit.SECONDS))
            assertNull(loader.findItem("remote:/stale.txt"))
            assertNull(state.get("remote:/stale.txt").item)
        } finally {
            releaseSecond.countDown()
            executor.shutdownNow()
            scope.cancel()
        }
    }
}
