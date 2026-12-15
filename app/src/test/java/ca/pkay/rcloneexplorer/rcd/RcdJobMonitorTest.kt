package ca.pkay.rcloneexplorer.rcd

import android.util.SparseArray
import ca.pkay.rcloneexplorer.RcloneRcd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class RcdJobMonitorTest {
    private fun response(
        id: Int,
        finished: Boolean,
        success: Boolean = false,
    ) = RcloneRcd.JobStatusResponse().apply {
        this.id = id
        this.finished = finished
        this.success = success
        endTime = 123L
    }

    @Test
    fun finishedJobDispatchesHandlerAndStatusUpdate() =
        runBlocking {
            val dispatched = ArrayList<Runnable>()
            val updates = ArrayList<SparseArray<RcloneRcd.JobStatusResponse>>()
            val handled = ArrayList<RcloneRcd.JobStatusResponse>()
            val monitor =
                RcdJobMonitor(
                    fetchStatus = { id -> response(id, finished = true, success = true) },
                    jobsUpdateHandler =
                        RcloneRcd.JobsUpdateHandler { statuses -> updates.add(statuses) },
                    dispatch = { dispatched.add(it) },
                )
            monitor.register(7, RcloneRcd.JobStatusHandler { handled.add(it) })

            assertTrue(monitor.hasPendingJobs())
            monitor.monitorPendingJobs()
            dispatched.forEach { it.run() }

            assertFalse(monitor.hasPendingJobs())
            assertEquals(1, handled.size)
            assertEquals(7, handled[0].id)
            assertTrue(handled[0].success)
            assertEquals(1, updates.size)
            assertEquals(true, updates[0].get(7).success)
        }

    @Test
    fun unfinishedJobIsRequeuedUntilCompletion() =
        runBlocking {
            val dispatched = ArrayList<Runnable>()
            val handled = ArrayList<RcloneRcd.JobStatusResponse>()
            var polls = 0
            val monitor =
                RcdJobMonitor(
                    fetchStatus = { id ->
                        polls++
                        response(id, finished = polls > 1, success = true)
                    },
                    jobsUpdateHandler = null,
                    dispatch = { dispatched.add(it) },
                )
            monitor.register(3, RcloneRcd.JobStatusHandler { handled.add(it) })

            monitor.monitorPendingJobs()
            dispatched.forEach { it.run() }
            assertTrue(monitor.hasPendingJobs())
            assertTrue(handled.isEmpty())

            monitor.monitorPendingJobs()
            dispatched.forEach { it.run() }
            assertFalse(monitor.hasPendingJobs())
            assertEquals(1, handled.size)
            assertEquals(3, handled[0].id)
        }

    @Test
    fun transientStatusErrorRequeuesJobForRetry() =
        runBlocking {
            val dispatched = ArrayList<Runnable>()
            val handled = ArrayList<RcloneRcd.JobStatusResponse>()
            var polls = 0
            val monitor =
                RcdJobMonitor(
                    fetchStatus = { id ->
                        polls++
                        if (polls == 1) {
                            val error =
                                RcloneRcd.ErrorResponse().apply {
                                    operation = "job/status"
                                    this.error = "connection refused"
                                }
                            throw RcloneRcd.RcdOpException(error)
                        }
                        response(id, finished = true, success = true)
                    },
                    jobsUpdateHandler = null,
                    dispatch = { dispatched.add(it) },
                )
            monitor.register(5, RcloneRcd.JobStatusHandler { handled.add(it) })

            monitor.monitorPendingJobs()
            dispatched.forEach { it.run() }
            assertTrue(monitor.hasPendingJobs())
            assertTrue(handled.isEmpty())

            monitor.monitorPendingJobs()
            dispatched.forEach { it.run() }
            assertFalse(monitor.hasPendingJobs())
            assertEquals(1, handled.size)
            assertEquals(5, handled[0].id)
        }

    @Test
    fun missingJobDispatchesFailureAndDropsJob() =
        runBlocking {
            val dispatched = ArrayList<Runnable>()
            val handled = ArrayList<RcloneRcd.JobStatusResponse>()
            val updates = ArrayList<SparseArray<RcloneRcd.JobStatusResponse>>()
            val monitor =
                RcdJobMonitor(
                    fetchStatus = {
                        val error =
                            RcloneRcd.ErrorResponse().apply {
                                operation = "job/status"
                                this.error = "job not found"
                            }
                        throw RcloneRcd.RcdOpException(error)
                    },
                    jobsUpdateHandler = RcloneRcd.JobsUpdateHandler { updates.add(it) },
                    dispatch = { dispatched.add(it) },
                )
            monitor.register(11, RcloneRcd.JobStatusHandler { handled.add(it) })

            monitor.monitorPendingJobs()
            dispatched.forEach { it.run() }

            assertFalse(monitor.hasPendingJobs())
            assertEquals(1, handled.size)
            assertEquals(11, handled[0].id)
            assertTrue(handled[0].finished)
            assertFalse(handled[0].success)
            assertEquals("job not found", handled[0].error)
            assertEquals(1, updates.size)
            assertFalse(updates[0].get(11).success)
            assertEquals(0, handlerCount(monitor))
        }

    @Test
    fun unexpectedRuntimeErrorDispatchesFailureAndDropsJob() =
        runBlocking {
            val dispatched = ArrayList<Runnable>()
            val handled = ArrayList<RcloneRcd.JobStatusResponse>()
            var polls = 0
            val monitor =
                RcdJobMonitor(
                    fetchStatus = { id ->
                        polls++
                        error("permanent transport failure")
                    },
                    jobsUpdateHandler = null,
                    dispatch = { dispatched.add(it) },
                )
            monitor.register(9, RcloneRcd.JobStatusHandler { handled.add(it) })

            monitor.monitorPendingJobs()
            dispatched.forEach { it.run() }

            assertFalse(monitor.hasPendingJobs())
            assertEquals(1, handled.size)
            assertEquals(9, handled[0].id)
            assertTrue(handled[0].finished)
            assertFalse(handled[0].success)
            assertEquals("permanent transport failure", handled[0].error)
            assertEquals(1, polls)
            assertEquals(0, handlerCount(monitor))
        }

    @Test
    fun finishedJobHandlerIsRemovedAfterDispatch() =
        runBlocking {
            val monitor =
                RcdJobMonitor(
                    fetchStatus = { id -> response(id, finished = true, success = true) },
                    jobsUpdateHandler = null,
                    dispatch = { it.run() },
                )
            var handled = 0
            monitor.register(12, RcloneRcd.JobStatusHandler { handled++ })

            monitor.monitorPendingJobs()

            assertEquals(1, handled)
            assertFalse(monitor.hasPendingJobs())
            assertEquals(0, handlerCount(monitor))
        }

    @Test
    fun jobsUpdateUsesSnapshotOfStatusAtDispatchTime() =
        runBlocking {
            val dispatched = ArrayList<Runnable>()
            val updates = ArrayList<SparseArray<RcloneRcd.JobStatusResponse>>()
            val monitor =
                RcdJobMonitor(
                    fetchStatus = { id -> response(id, finished = true, success = true) },
                    jobsUpdateHandler = RcloneRcd.JobsUpdateHandler { updates.add(it) },
                    dispatch = { dispatched.add(it) },
                )
            monitor.register(1, RcloneRcd.JobStatusHandler {})
            monitor.monitorPendingJobs()
            monitor.register(2, RcloneRcd.JobStatusHandler {})
            monitor.monitorPendingJobs()

            dispatched.forEach { it.run() }

            assertEquals(2, updates.size)
            assertEquals(1, updates[0].size())
            assertEquals(1, updates[0].get(1).id)
            assertEquals(2, updates[1].size())
            assertEquals(2, updates[1].get(2).id)
        }

    @Test
    fun pendingJobIsReportedWhileStatusFetchIsInFlight() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val handled = ArrayList<RcloneRcd.JobStatusResponse>()
        val monitor =
            RcdJobMonitor(
                fetchStatus = { id ->
                    entered.countDown()
                    assertTrue(release.await(5, TimeUnit.SECONDS))
                    response(id, finished = true, success = true)
                },
                jobsUpdateHandler = null,
                dispatch = { it.run() },
            )
        monitor.register(4, RcloneRcd.JobStatusHandler { handled.add(it) })
        val pool = Executors.newSingleThreadExecutor()
        try {
            val future = pool.submit { runBlocking { monitor.monitorPendingJobs() } }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            assertTrue(monitor.hasPendingJobs())
            release.countDown()
            future.get(5, TimeUnit.SECONDS)
            assertFalse(monitor.hasPendingJobs())
            assertEquals(1, handled.size)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test(timeout = 10_000)
    fun monitorStartIsIdempotentAndRestartableAfterStop() {
        val firstPoll = CountDownLatch(1)
        val secondPoll = CountDownLatch(1)
        val polls = AtomicInteger()
        val monitor =
            RcdJobMonitor(
                fetchStatus = { id ->
                    polls.incrementAndGet()
                    if (id == 1) firstPoll.countDown() else secondPoll.countDown()
                    response(id, finished = true, success = true)
                },
                jobsUpdateHandler = null,
                dispatch = { it.run() },
            )
        try {
            monitor.start(20)
            monitor.start(20)
            monitor.register(1, RcloneRcd.JobStatusHandler {})
            assertTrue(firstPoll.await(3, TimeUnit.SECONDS))
            monitor.stop()
            monitor.stop()
            val afterStop = polls.get()
            Thread.sleep(100)
            assertEquals(afterStop, polls.get())

            monitor.register(2, RcloneRcd.JobStatusHandler {})
            monitor.start(20)
            assertTrue(secondPoll.await(3, TimeUnit.SECONDS))
        } finally {
            monitor.stop()
        }
    }

    @Test(timeout = 10_000)
    fun stopClearsUnfinishedJobsAndStalePollDoesNotAffectRestart() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val restarted = CountDownLatch(1)
        val polls = AtomicInteger()
        val handled = ArrayList<RcloneRcd.JobStatusResponse>()
        val monitor =
            RcdJobMonitor(
                fetchStatus = { id ->
                    polls.incrementAndGet()
                    if (id == 1) {
                        entered.countDown()
                        assertTrue(release.await(5, TimeUnit.SECONDS))
                        response(id, finished = false)
                    } else {
                        restarted.countDown()
                        response(id, finished = true, success = true)
                    }
                },
                jobsUpdateHandler = null,
                dispatch = { it.run() },
            )
        try {
            monitor.start(20)
            monitor.register(1, RcloneRcd.JobStatusHandler { handled.add(it) })
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            monitor.stop()
            assertFalse(monitor.hasPendingJobs())

            monitor.register(2, RcloneRcd.JobStatusHandler { handled.add(it) })
            monitor.start(20)
            assertTrue(restarted.await(3, TimeUnit.SECONDS))
            // Release the stale fetch; it must not requeue job 1 or dispatch it.
            release.countDown()
            waitFor { handled.any { it.id == 2 } }
            assertFalse(handled.any { it.id == 1 })
            assertEquals(1, handled.count { it.id == 2 })
        } finally {
            release.countDown()
            monitor.stop()
        }
    }

    @Test(timeout = 10_000)
    fun concurrentRegisterAndStopDoesNotThrowOrLeavePendingJobs() {
        val monitor =
            RcdJobMonitor(
                fetchStatus = { id -> response(id, finished = true, success = true) },
                jobsUpdateHandler = null,
                dispatch = { it.run() },
            )
        val executor = Executors.newFixedThreadPool(2)
        try {
            repeat(200) { index ->
                val barrier = CyclicBarrier(2)
                val register =
                    executor.submit {
                        barrier.await(5, TimeUnit.SECONDS)
                        monitor.register(index, RcloneRcd.JobStatusHandler {})
                    }
                val stop =
                    executor.submit {
                        barrier.await(5, TimeUnit.SECONDS)
                        monitor.stop()
                    }
                register.get(5, TimeUnit.SECONDS)
                stop.get(5, TimeUnit.SECONDS)
            }
        } finally {
            executor.shutdownNow()
            monitor.stop()
        }
        assertFalse(monitor.hasPendingJobs())
    }

    private fun handlerCount(monitor: RcdJobMonitor): Int {
        val field = RcdJobMonitor::class.java.getDeclaredField("jobsHandlers")
        field.isAccessible = true
        return (field.get(monitor) as SparseArray<*>).size()
    }

    private fun waitFor(
        timeoutMillis: Long = 3000,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        assertTrue(condition())
    }
}
