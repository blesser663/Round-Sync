package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

            val competingTransaction =
                async(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction { }
                }
            val completedWhileReconnectActive =
                withTimeoutOrNull(200) {
                    competingTransaction.join()
                    true
                } == true
            assertFalse(
                "Reconnect must not interleave with another config transaction",
                completedWhileReconnectActive,
            )

            releaseProcess.countDown()
            assertEquals(0, withTimeout(5_000) { reconnectResult.await() })
            withTimeout(5_000) { competingTransaction.await() }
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
            assertEquals(1, withTimeout(5_000) { firstResult.await() })
            assertEquals(2, spawnCount.get())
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
            val job =
                launch(Dispatchers.Default) {
                    rclone.reconnectRemote(RemoteItem("drive", "drive")) { started ->
                        runInterruptible { started.waitFor() }
                    }
                }
            delay(100)
            job.cancelAndJoin()
            releaseTransaction.complete(Unit)
            holder.join()

            assertEquals(0, spawnCount.get())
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
