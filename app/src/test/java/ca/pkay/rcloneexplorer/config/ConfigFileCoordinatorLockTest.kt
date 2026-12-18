package ca.pkay.rcloneexplorer.config

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.resetSettingsLockForApplicationStart
import ca.pkay.rcloneexplorer.preferences.setLogs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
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

    @Test
    fun applicationStartResetUnblocksStaleTransactionAndSettingsWriters() =
        runBlocking<Unit> {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val staleDataStore =
                object : DataStore<Preferences> {
                    override val data: Flow<Preferences> = flowOf(emptyPreferences())

                    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                        entered.complete(Unit)
                        release.await()
                        return transform(emptyPreferences())
                    }
                }
            val staleStore = SettingsStore(staleDataStore, legacy = null)
            val staleWrite =
                launch(Dispatchers.IO) {
                    staleStore.setLogs(true)
                }
            try {
                withTimeout(5_000) { entered.await() }

                resetSettingsLockForApplicationStart()
                ConfigFileCoordinator.resetLocksForApplicationStart()

                val freshDataStore =
                    object : DataStore<Preferences> {
                        override val data: Flow<Preferences> = flowOf(emptyPreferences())

                        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                            transform(emptyPreferences())
                    }
                val freshStore = SettingsStore(freshDataStore, legacy = null)
                withTimeout(5_000) { freshStore.setLogs(true) }
                withTimeout(5_000) { ConfigFileCoordinator.withTransaction { "available" } }
            } finally {
                release.complete(Unit)
                withTimeout(5_000) { staleWrite.join() }
                resetSettingsLockForApplicationStart()
                ConfigFileCoordinator.resetLocksForApplicationStart()
            }
        }
}
