package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
class RcloneRemoteReconnectTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun reconnectHoldsConfigTransactionForProcessLifetime() =
        runBlocking {
            val releaseProcess = CountDownLatch(1)
            val process =
                TestProcess {
                    if (releaseProcess.await(5, TimeUnit.SECONDS)) 0 else 1
                }
            val commands = mutableListOf<List<String>>()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { args, _ ->
                        commands += args.toList()
                        process
                    },
                )
            val remote = RemoteItem("drive", "drive")
            val reconnectResult =
                async(Dispatchers.Default) {
                    rclone.reconnectRemote(remote) { started ->
                        runInterruptible { started.waitFor() }
                    }
                }
            assertTrue(process.waitStarted.await(5, TimeUnit.SECONDS))

            val competingWaiting = CountDownLatch(1)
            val competingEntered = AtomicBoolean(false)
            val competingTransaction =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction(onWait = { competingWaiting.countDown() }) {
                        competingEntered.set(true)
                    }
                }
            assertTrue(competingWaiting.await(5, TimeUnit.SECONDS))
            assertFalse(
                "Reconnect must not interleave with another config transaction",
                competingEntered.get(),
            )

            releaseProcess.countDown()
            assertEquals(0, withTimeout(5_000) { reconnectResult.await() })
            competingTransaction.join()
            assertTrue(competingEntered.get())
            assertEquals(listOf("config", "reconnect", "drive:"), commands.single().takeLast(3))
        }

    @Test
    fun cancellingReconnectDestroysProcessAndReleasesConfigTransaction() =
        runBlocking {
            val process =
                TestProcess {
                    Thread.sleep(60_000)
                    0
                }
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ -> process },
                )
            val remote = RemoteItem("drive", "drive")
            val outcome = CompletableDeferred<Throwable?>()
            val job =
                launch(Dispatchers.Default) {
                    try {
                        rclone.reconnectRemote(remote) { started ->
                            runInterruptible { started.waitFor() }
                        }
                        outcome.complete(null)
                    } catch (throwable: Throwable) {
                        outcome.complete(throwable)
                    }
                }
            assertTrue(process.waitStarted.await(5, TimeUnit.SECONDS))
            withTimeout(5_000) { job.cancelAndJoin() }

            assertTrue(withTimeout(5_000) { outcome.await() } is CancellationException)
            assertTrue(process.destroyed.get())
            val lockAvailable =
                withTimeoutOrNull(1_000) {
                    ConfigFileCoordinator.withTransaction { "available" }
                }
            assertEquals("available", lockAvailable)
        }

    @Test
    fun overlappingReconnectStopsPreviousProcessAndReleasesConfigTransaction() =
        runBlocking {
            val firstProcess =
                TestProcess { process ->
                    while (!process.destroyed.get()) {
                        Thread.sleep(10)
                    }
                    1
                }
            val secondProcess = TestProcess { 0 }
            val spawnCount = AtomicInteger()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ ->
                        if (spawnCount.getAndIncrement() == 0) firstProcess else secondProcess
                    },
                )
            val remote = RemoteItem("drive", "drive")
            val firstResult =
                async(Dispatchers.Default) {
                    rclone.reconnectRemote(remote) { started ->
                        runInterruptible { started.waitFor() }
                    }
                }
            assertTrue(firstProcess.waitStarted.await(5, TimeUnit.SECONDS))

            val secondResult =
                withTimeout(5_000) {
                    rclone.reconnectRemote(remote) { started ->
                        runInterruptible { started.waitFor() }
                    }
                }

            assertEquals(0, secondResult)
            assertTrue(firstProcess.destroyed.get())
            assertNull(withTimeout(5_000) { firstResult.await() })
            assertEquals(2, spawnCount.get())
        }

    @Test
    fun cancelledReplacementDoesNotDestroyActiveProcess() =
        runBlocking {
            val firstProcess =
                TestProcess { process ->
                    while (!process.destroyed.get()) {
                        Thread.sleep(10)
                    }
                    1
                }
            val spawnCount = AtomicInteger()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ ->
                        spawnCount.incrementAndGet()
                        firstProcess
                    },
                )
            val remote = RemoteItem("drive", "drive")
            val firstResult =
                async(Dispatchers.Default) {
                    rclone.reconnectRemote(remote) { started ->
                        runInterruptible { started.waitFor() }
                    }
                }
            assertTrue(firstProcess.waitStarted.await(5, TimeUnit.SECONDS))

            val dispatcher = QueueDispatcher()
            val replacementScope = CoroutineScope(SupervisorJob() + dispatcher)
            val replacementBodyStarted = AtomicBoolean(false)
            val replacement =
                replacementScope.launch(start = CoroutineStart.ATOMIC) {
                    replacementBodyStarted.set(true)
                    rclone.remoteCatalog.reconnectRemote(remote) { started ->
                        runInterruptible { started.waitFor() }
                    }
                }
            replacement.cancel()
            dispatcher.runNext()
            withTimeout(5_000) { replacement.join() }

            assertTrue(replacementBodyStarted.get())
            assertFalse(firstProcess.destroyed.get())
            assertEquals(1, spawnCount.get())

            firstResult.cancelAndJoin()
            assertTrue(firstProcess.destroyed.get())
            val lockAvailable =
                withTimeoutOrNull(1_000) {
                    ConfigFileCoordinator.withTransaction { "available" }
                }
            assertEquals("available", lockAvailable)
        }

    @Test
    fun cancellationWhileWaitingForTransactionDoesNotStartProcess() =
        runBlocking {
            val transactionEntered = CompletableDeferred<Unit>()
            val releaseTransaction = CompletableDeferred<Unit>()
            val holder =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction {
                        transactionEntered.complete(Unit)
                        releaseTransaction.await()
                    }
                }
            transactionEntered.await()
            val spawnCount = AtomicInteger()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ ->
                        spawnCount.incrementAndGet()
                        TestProcess { 0 }
                    },
                )
            val lockWaitEntered = CountDownLatch(1)
            val job =
                launch(Dispatchers.Default) {
                    rclone.remoteCatalog.reconnectRemote(
                        RemoteItem("drive", "drive"),
                        onTransactionWait = { lockWaitEntered.countDown() },
                    ) { started ->
                        runInterruptible { started.waitFor() }
                    }
                }
            assertTrue(lockWaitEntered.await(5, TimeUnit.SECONDS))
            assertEquals(0, spawnCount.get())
            job.cancelAndJoin()
            releaseTransaction.complete(Unit)
            holder.join()

            assertEquals(0, spawnCount.get())
        }

    @Test
    fun supersededAttemptWaitingForTransactionSkipsStartAndBlock() =
        runBlocking {
            val transactionEntered = CompletableDeferred<Unit>()
            val releaseTransaction = CompletableDeferred<Unit>()
            val holder =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction {
                        transactionEntered.complete(Unit)
                        releaseTransaction.await()
                    }
                }
            transactionEntered.await()
            val spawnCount = AtomicInteger()
            val blockInvocations = AtomicInteger()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ ->
                        spawnCount.incrementAndGet()
                        TestProcess { 0 }
                    },
                )
            val remote = RemoteItem("drive", "drive")
            val firstWait = CountDownLatch(1)
            val firstResult =
                async(Dispatchers.Default) {
                    rclone.remoteCatalog.reconnectRemote(
                        remote,
                        onTransactionWait = { firstWait.countDown() },
                    ) { started ->
                        blockInvocations.incrementAndGet()
                        runInterruptible { started.waitFor() }
                    }
                }
            assertTrue(firstWait.await(5, TimeUnit.SECONDS))

            val secondWait = CountDownLatch(1)
            val secondResult =
                async(Dispatchers.Default) {
                    rclone.remoteCatalog.reconnectRemote(
                        remote,
                        onTransactionWait = { secondWait.countDown() },
                    ) { started ->
                        blockInvocations.incrementAndGet()
                        runInterruptible { started.waitFor() }
                    }
                }
            assertTrue(secondWait.await(5, TimeUnit.SECONDS))

            releaseTransaction.complete(Unit)
            holder.join()
            assertNull(withTimeout(5_000) { firstResult.await() })
            assertEquals(0, withTimeout(5_000) { secondResult.await() })
            assertEquals(1, spawnCount.get())
            assertEquals(1, blockInvocations.get())
        }

    @Test
    fun supersededAttemptDuringProcessStartSkipsBlock() =
        runBlocking {
            val firstSpawnEntered = CountDownLatch(1)
            val releaseFirstSpawn = CountDownLatch(1)
            val firstProcess = TestProcess { 0 }
            val secondProcess = TestProcess { 0 }
            val spawnCount = AtomicInteger()
            val firstBlockInvoked = AtomicBoolean(false)
            val secondBlockInvoked = AtomicBoolean(false)
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ ->
                        if (spawnCount.getAndIncrement() == 0) {
                            firstSpawnEntered.countDown()
                            releaseFirstSpawn.await(5, TimeUnit.SECONDS)
                            firstProcess
                        } else {
                            secondProcess
                        }
                    },
                )
            val remote = RemoteItem("drive", "drive")
            val firstResult =
                async(Dispatchers.Default) {
                    rclone.remoteCatalog.reconnectRemote(remote) { started ->
                        firstBlockInvoked.set(true)
                        runInterruptible { started.waitFor() }
                    }
                }
            assertTrue(firstSpawnEntered.await(5, TimeUnit.SECONDS))

            val secondWait = CountDownLatch(1)
            val secondResult =
                async(Dispatchers.Default) {
                    rclone.remoteCatalog.reconnectRemote(
                        remote,
                        onTransactionWait = { secondWait.countDown() },
                    ) { started ->
                        secondBlockInvoked.set(true)
                        runInterruptible { started.waitFor() }
                    }
                }
            assertTrue(secondWait.await(5, TimeUnit.SECONDS))

            releaseFirstSpawn.countDown()
            assertNull(withTimeout(5_000) { firstResult.await() })
            assertEquals(0, withTimeout(5_000) { secondResult.await() })
            assertFalse(firstBlockInvoked.get())
            assertTrue(secondBlockInvoked.get())
            assertTrue(firstProcess.destroyed.get())
            assertEquals(2, spawnCount.get())
        }

    @Test
    fun blockExceptionDestroysProcessAndReleasesConfigTransaction() =
        runBlocking {
            val firstProcess = TestProcess { 0 }
            val secondProcess = TestProcess { 0 }
            val spawnCount = AtomicInteger()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ ->
                        if (spawnCount.getAndIncrement() == 0) firstProcess else secondProcess
                    },
                )
            val remote = RemoteItem("drive", "drive")

            val failure =
                runCatching {
                    rclone.reconnectRemote(remote) {
                        throw IllegalStateException("recipe failed")
                    }
                }.exceptionOrNull()

            assertTrue(failure is IllegalStateException)
            assertTrue(firstProcess.destroyed.get())
            val lockAvailable =
                withTimeoutOrNull(1_000) {
                    ConfigFileCoordinator.withTransaction { "available" }
                }
            assertEquals("available", lockAvailable)

            val retryResult =
                rclone.reconnectRemote(remote) { started ->
                    runInterruptible { started.waitFor() }
                }
            assertEquals(0, retryResult)
            assertTrue(secondProcess.waitStarted.await(5, TimeUnit.SECONDS))
            assertTrue(secondProcess.destroyed.get())
        }

    @Test
    fun cancellingAttemptDuringProcessStartDestroysStartedProcessSkipsBlockAndReleasesTransaction() =
        runBlocking {
            val firstSpawnEntered = CountDownLatch(1)
            val releaseFirstSpawn = CountDownLatch(1)
            val process = TestProcess { 0 }
            val blockInvocations = AtomicInteger()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ ->
                        firstSpawnEntered.countDown()
                        releaseFirstSpawn.await(5, TimeUnit.SECONDS)
                        process
                    },
                )
            val outcome = CompletableDeferred<Throwable?>()
            val job =
                launch(Dispatchers.Default) {
                    try {
                        rclone.reconnectRemote(RemoteItem("drive", "drive")) { started ->
                            blockInvocations.incrementAndGet()
                            runInterruptible { started.waitFor() }
                        }
                        outcome.complete(null)
                    } catch (throwable: Throwable) {
                        outcome.complete(throwable)
                    }
                }
            assertTrue(firstSpawnEntered.await(5, TimeUnit.SECONDS))

            withTimeout(5_000) { job.cancel() }
            releaseFirstSpawn.countDown()
            withTimeout(5_000) { job.join() }

            assertTrue(job.isCancelled)
            assertTrue(withTimeout(5_000) { outcome.await() } is CancellationException)
            assertEquals(0, blockInvocations.get())
            assertEquals(1L, process.waitStarted.count)
            assertTrue(process.destroyed.get())
            val lockAvailable =
                withTimeoutOrNull(1_000) {
                    ConfigFileCoordinator.withTransaction { "available" }
                }
            assertEquals("available", lockAvailable)
        }

    private class QueueDispatcher : CoroutineDispatcher() {
        private val tasks = mutableListOf<Runnable>()

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            synchronized(tasks) { tasks += block }
        }

        fun runNext() {
            val task = synchronized(tasks) { tasks.removeAt(0) }
            task.run()
        }
    }

    private class TestProcess(
        private val waitAction: (TestProcess) -> Int = { 0 },
    ) : Process() {
        val waitStarted = CountDownLatch(1)
        val destroyed = AtomicBoolean(false)

        override fun waitFor(): Int {
            waitStarted.countDown()
            return waitAction(this)
        }

        override fun destroy() {
            destroyed.set(true)
        }

        override fun exitValue(): Int = 0

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    }
}
