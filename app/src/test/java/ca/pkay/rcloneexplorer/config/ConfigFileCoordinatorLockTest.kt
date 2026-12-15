package ca.pkay.rcloneexplorer.config

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ConfigFileCoordinatorLockTest {
    @Test
    fun preferencesLockRemainsIndependentFromFileLockAndTransaction() =
        runBlocking<Unit> {
            val releaseTransaction = CompletableDeferred<Unit>()
            val transactionHeld = CompletableDeferred<Unit>()
            val transactionJob =
                launch(Dispatchers.IO) {
                    ConfigFileCoordinator.withTransaction {
                        transactionHeld.complete(Unit)
                        releaseTransaction.await()
                    }
                }
            withTimeout(5_000) { transactionHeld.await() }

            val fileHeld = CountDownLatch(1)
            val releaseFile = CountDownLatch(1)
            val fileJob =
                async(Dispatchers.IO) {
                    ConfigFileCoordinator.withFileLock {
                        fileHeld.countDown()
                        releaseFile.await(5, TimeUnit.SECONDS)
                    }
                }
            assertTrue(fileHeld.await(5, TimeUnit.SECONDS))
            try {
                val preferenceEntered = CompletableDeferred<Unit>()
                withTimeout(5_000) {
                    ConfigFileCoordinator.withPreferencesLock {
                        preferenceEntered.complete(Unit)
                    }
                }
                assertTrue(preferenceEntered.isCompleted)
            } finally {
                releaseFile.countDown()
                releaseTransaction.complete(Unit)
            }
            withTimeout(5_000) { transactionJob.join() }
            withTimeout(5_000) { fileJob.await() }
        }

    @Test
    fun writerWaitingOnTransactionDoesNotHoldPreferencesLock() =
        runBlocking<Unit> {
            val releaseTransaction = CompletableDeferred<Unit>()
            val transactionHeld = CompletableDeferred<Unit>()
            val transactionJob =
                launch(Dispatchers.IO) {
                    ConfigFileCoordinator.withTransaction {
                        transactionHeld.complete(Unit)
                        releaseTransaction.await()
                    }
                }
            withTimeout(5_000) { transactionHeld.await() }

            val writerWaiting = CompletableDeferred<Unit>()
            val writerEntered = CompletableDeferred<Unit>()
            val writerJob =
                launch(Dispatchers.IO) {
                    ConfigFileCoordinator.withTransaction(
                        onWait = { writerWaiting.complete(Unit) },
                    ) {
                        ConfigFileCoordinator.withPreferencesLock {
                            writerEntered.complete(Unit)
                        }
                    }
                }
            withTimeout(5_000) { writerWaiting.await() }
            assertFalse(writerEntered.isCompleted)

            val preferenceAvailable = CompletableDeferred<Unit>()
            withTimeout(5_000) {
                ConfigFileCoordinator.withPreferencesLock {
                    preferenceAvailable.complete(Unit)
                }
            }
            assertTrue(preferenceAvailable.isCompleted)
            assertFalse(writerEntered.isCompleted)

            releaseTransaction.complete(Unit)
            withTimeout(5_000) { writerEntered.await() }
            transactionJob.join()
            writerJob.join()
            assertTrue(writerEntered.isCompleted)
        }
}
