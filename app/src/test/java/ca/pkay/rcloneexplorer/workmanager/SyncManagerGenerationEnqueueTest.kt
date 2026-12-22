package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import androidx.work.WorkRequest
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.config.ConfigurationImportWorkCoordinator
import ca.pkay.rcloneexplorer.preferences.setWifiOnlyTransfers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class SyncManagerGenerationEnqueueTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        ConfigurationGeneration.resetForTest(context)
    }

    @After
    fun tearDown() {
        ConfigurationGeneration.resetForTest(context)
    }

    private class RecordingSyncManager(
        context: Context,
    ) {
        val active = mutableListOf<WorkRequest>()
        var cancelCalls = 0
        val manager =
            SyncManager(context).apply {
                workEnqueuer = { request ->
                    synchronized(active) { active += request }
                    null
                }
                cancelAllWork = {
                    synchronized(active) {
                        cancelCalls++
                        active.clear()
                    }
                }
            }

        fun activeCopies(): List<WorkRequest> = synchronized(active) { active.toList() }

        fun cancelCallsSnapshot(): Int = synchronized(active) { cancelCalls }
    }

    @Test
    fun freshPostImportEnqueueWaitsForAtomicCommitAndCancelAndIsNotCancelled() =
        runBlocking {
            val recording = RecordingSyncManager(context)
            val commitEntered = CountDownLatch(1)
            val releaseCommit = CountDownLatch(1)
            val finalizer =
                launch(Dispatchers.IO) {
                    ConfigurationImportWorkCoordinator.completeImportAndCancelSyncWork(
                        context = context,
                        completeGeneration = {
                            val generation = ConfigurationGeneration.advance(context)
                            commitEntered.countDown()
                            releaseCommit.await()
                            generation
                        },
                        cancelSyncWork = { recording.manager.cancel() },
                    )
                }
            assertTrue(commitEntered.await(5, TimeUnit.SECONDS))

            val enqueueDone = CountDownLatch(1)
            val enqueueThread =
                Thread {
                    recording.manager.queue(42L)
                    enqueueDone.countDown()
                }
            enqueueThread.start()

            val enqueueDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (enqueueThread.state != Thread.State.BLOCKED && System.nanoTime() < enqueueDeadline) {
                Thread.yield()
            }
            assertEquals(Thread.State.BLOCKED, enqueueThread.state)
            assertEquals(
                "Fresh enqueue must wait for import generation commit and cancel",
                1L,
                enqueueDone.count,
            )

            releaseCommit.countDown()
            assertTrue(enqueueDone.await(5, TimeUnit.SECONDS))
            enqueueThread.join(5_000)
            finalizer.join()

            val requests = recording.activeCopies()
            assertEquals(1, recording.cancelCallsSnapshot())
            assertEquals(1, requests.size)
            val input = requests.single().workSpec.input
            assertEquals(42L, input.getLong(SyncWorker.TASK_ID, -1L))
            assertEquals(1L, input.getLong(SyncWorker.CONFIG_GENERATION, -1L))
        }

    @Test
    fun oldGenerationEnqueueThatWinsLockIsCancelledBeforeFreshRequestEnqueues() =
        runBlocking {
            val recording = RecordingSyncManager(context)
            val enqueueStarted = CountDownLatch(1)
            val releaseEnqueue = CountDownLatch(1)
            var capturedGeneration: Long? = null
            recording.manager.beforeEnqueueForTest = { generation ->
                capturedGeneration = generation
                enqueueStarted.countDown()
                releaseEnqueue.await()
            }

            val oldEnqueueThread =
                Thread {
                    recording.manager.queue(7L)
                }
            oldEnqueueThread.start()
            assertTrue(enqueueStarted.await(5, TimeUnit.SECONDS))

            val cancelObserved = AtomicBoolean(false)
            val finalizerWaiting = CountDownLatch(1)
            val finalizerThread = AtomicReference<Thread>()
            val finalizer =
                launch(Dispatchers.IO) {
                    ConfigurationImportWorkCoordinator.completeImportAndCancelSyncWork(
                        context = context,
                        completeGeneration = { ConfigurationGeneration.advance(context) },
                        cancelSyncWork = {
                            recording.manager.cancel()
                            cancelObserved.set(true)
                        },
                        beforeLock = {
                            finalizerThread.set(Thread.currentThread())
                            finalizerWaiting.countDown()
                        },
                    )
                }
            assertTrue(finalizerWaiting.await(5, TimeUnit.SECONDS))
            val lockDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (finalizerThread.get()?.state != Thread.State.BLOCKED && System.nanoTime() < lockDeadline) {
                Thread.yield()
            }
            assertEquals(Thread.State.BLOCKED, finalizerThread.get()?.state)
            assertFalse(
                "Import finalization must wait for an in-flight old-generation enqueue",
                cancelObserved.get(),
            )

            releaseEnqueue.countDown()
            oldEnqueueThread.join(5_000)
            finalizer.join()
            recording.manager.beforeEnqueueForTest = null

            assertEquals(0L, capturedGeneration)
            assertEquals(1L, ConfigurationGeneration.current(context))
            assertEquals(1, recording.cancelCallsSnapshot())
            assertTrue("Old-generation request must be cancelled", recording.activeCopies().isEmpty())

            recording.manager.queue(8L)

            val requests = recording.activeCopies()
            assertEquals(1, requests.size)
            val input = requests.single().workSpec.input
            assertEquals(8L, input.getLong(SyncWorker.TASK_ID, -1L))
            assertEquals(1L, input.getLong(SyncWorker.CONFIG_GENERATION, -1L))
        }

    private fun networkTask(remoteType: Int): Task =
        Task(91L).apply {
            title = "Scheduled task"
            remoteId = "drive"
            this.remoteType = remoteType
            remotePath = "//drive"
            localPath = "/local"
            direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
        }

    @Test
    fun scheduledTaskUsesUnmeteredConstraintWhenGlobalWifiOnlyIsEnabled() =
        runBlocking {
            val store = context.appContainer.settingsStore
            store.setWifiOnlyTransfers(true)
            try {
                val recording = RecordingSyncManager(context)
                recording.manager.queueScheduled(networkTask(RemoteItem.GOOGLE_DRIVE))

                val request = recording.activeCopies().single()
                assertEquals(
                    NetworkType.UNMETERED,
                    request.workSpec.constraints.requiredNetworkType,
                )
            } finally {
                store.setWifiOnlyTransfers(false)
            }
        }

    @Test
    fun scheduledLocalOnlyTaskHasNoNetworkConstraintEvenWhenWifiOnlyIsEnabled() =
        runBlocking {
            val store = context.appContainer.settingsStore
            store.setWifiOnlyTransfers(true)
            try {
                val recording = RecordingSyncManager(context)
                recording.manager.queueScheduled(networkTask(RemoteItem.LOCAL))

                val request = recording.activeCopies().single()
                assertEquals(
                    NetworkType.NOT_REQUIRED,
                    request.workSpec.constraints.requiredNetworkType,
                )
            } finally {
                store.setWifiOnlyTransfers(false)
            }
        }
}
