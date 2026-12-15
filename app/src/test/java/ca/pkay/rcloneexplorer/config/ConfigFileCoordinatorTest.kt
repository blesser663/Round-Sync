package ca.pkay.rcloneexplorer.config

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ConfigFileCoordinatorTest {
    @Test
    fun nestedTransactionsInSameCoroutineReuseActiveTransaction() =
        runBlocking {
            val result =
                ConfigFileCoordinator.withTransaction {
                    ConfigFileCoordinator.withTransaction {
                        withContext(NonCancellable) {
                            ConfigFileCoordinator.withTransaction { "ok" }
                        }
                    }
                }

            assertEquals("ok", result)
        }

    @Test
    fun cancelledWaiterNeverRunsTransactionBlock() =
        runBlocking {
            val holderEntered = CompletableDeferred<Unit>()
            val releaseHolder = CompletableDeferred<Unit>()
            val holder =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction {
                        holderEntered.complete(Unit)
                        releaseHolder.await()
                    }
                }
            holderEntered.await()

            val waiting = CountDownLatch(1)
            val ran = AtomicBoolean(false)
            val waiter =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction(onWait = { waiting.countDown() }) {
                        ran.set(true)
                    }
                }
            assertTrue(waiting.await(2, TimeUnit.SECONDS))
            waiter.cancelAndJoin()
            releaseHolder.complete(Unit)
            holder.join()

            assertFalse(ran.get())
            assertTrue(ConfigFileCoordinator.withTransaction { true })
        }
}
