package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PendingReservationTrackerTest {
    private class ProbeClient : FakeProviderRcdClient() {
        var status: (Int) -> RcloneRcd.JobStatusResponse? = { null }
        var stops: (Int) -> Boolean = { false }
        var statusCalls = 0
        var stopCalls = 0

        override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse? {
            statusCalls++
            return status(jobId)
        }

        override fun stopJob(jobId: Int): Boolean {
            stopCalls++
            return stops(jobId)
        }
    }

    private class Fixture(
        ttlMillis: Long = 100L,
    ) {
        val client = ProbeClient()
        val gateway = FakeProviderRcdGateway(client)
        var now = 0L
        val tracker =
            PendingReservationTracker(
                gateway = gateway,
                probe = RcdJobStatusProbe { now },
                reservationClock = { now },
                reservationTtlMillis = ttlMillis,
            )
    }

    private fun finished(
        success: Boolean,
        error: String? = null,
    ) = RcloneRcd.JobStatusResponse().apply {
        id = 7
        finished = true
        this.success = success
        this.error = error
        endTime = 55L
    }

    @Test
    fun staleReadSkipsFreshReservationWithoutAcquiringClient() {
        val fixture = Fixture()
        val statuses = ArrayList<RcloneRcd.JobStatusResponse>()
        val handle =
            fixture.tracker.register(
                "remote:/a",
                "rename",
                7,
                1L,
                RcloneRcd.JobStatusHandler { statuses.add(it) },
            ) {}
        fixture.now = 50L

        fixture.tracker.reconcileStaleReservationsOnRead()

        assertEquals(0, fixture.client.statusCalls)
        assertEquals(0, fixture.gateway.acquireCalls)
        assertTrue(statuses.isEmpty())
        assertTrue(fixture.tracker.remove(handle))
    }

    @Test
    fun staleReadDispatchesFinishedStatusAndRemovesReservation() {
        val fixture = Fixture()
        fixture.client.status = { finished(true) }
        val statuses = ArrayList<RcloneRcd.JobStatusResponse>()
        val handle =
            fixture.tracker.register(
                "remote:/a",
                "copy",
                7,
                1L,
                RcloneRcd.JobStatusHandler { statuses.add(it) },
            ) {}
        fixture.now = 150L

        fixture.tracker.reconcileStaleReservationsOnRead()

        assertEquals(1, fixture.client.statusCalls)
        assertEquals(1, statuses.size)
        assertTrue(statuses.single().success)
        assertFalse(fixture.tracker.remove(handle))
        assertEquals(1, fixture.gateway.acquireCalls)
    }

    @Test
    fun staleReadRetainsRunningReservationWhenStopNotConfirmed() {
        val fixture = Fixture()
        fixture.client.status = {
            RcloneRcd.JobStatusResponse().apply {
                id = 7
                finished = false
                success = false
            }
        }
        fixture.client.stops = { false }
        val statuses = ArrayList<RcloneRcd.JobStatusResponse>()
        val handle =
            fixture.tracker.register(
                "remote:/a",
                "move",
                7,
                1L,
                RcloneRcd.JobStatusHandler { statuses.add(it) },
            ) {}
        fixture.now = 150L

        fixture.tracker.reconcileStaleReservationsOnRead()

        assertEquals(1, fixture.client.stopCalls)
        assertTrue(statuses.isEmpty())
        assertTrue(fixture.tracker.remove(handle))
    }

    @Test
    fun staleReadDispatchesTerminalStatusAfterConfirmedStop() {
        val fixture = Fixture()
        val running =
            RcloneRcd.JobStatusResponse().apply {
                id = 7
                finished = false
                success = false
            }
        val stopped = finished(false, "stopped")
        var calls = 0
        fixture.client.status = {
            calls++
            if (calls == 1) running else stopped
        }
        fixture.client.stops = { true }
        val statuses = ArrayList<RcloneRcd.JobStatusResponse>()
        val handle =
            fixture.tracker.register(
                "remote:/a",
                "move",
                7,
                1L,
                RcloneRcd.JobStatusHandler { statuses.add(it) },
            ) {}
        fixture.now = 150L

        fixture.tracker.reconcileStaleReservationsOnRead()

        assertEquals(1, fixture.client.stopCalls)
        assertEquals(2, fixture.client.statusCalls)
        assertEquals("stopped", statuses.single().error)
        assertFalse(fixture.tracker.remove(handle))
    }

    @Test
    fun generationChangeRetiresReservationWithoutProbingClient() {
        val fixture = Fixture()
        var retired = 0
        val handle =
            fixture.tracker.register("remote:/a", "rename", 7, 1L, RcloneRcd.JobStatusHandler {}) {
                retired++
            }
        fixture.gateway.generation = 2L

        fixture.tracker.reconcileStaleReservationsOnRead()

        assertEquals(1, retired)
        assertEquals(0, fixture.client.statusCalls)
        assertEquals(0, fixture.client.stopCalls)
        assertFalse(fixture.tracker.remove(handle))
    }

    @Test
    fun missingJobDispatchesTerminalFailureWithClockTimestamp() {
        val fixture = Fixture()
        fixture.client.status = { null }
        val statuses = ArrayList<RcloneRcd.JobStatusResponse>()
        fixture.tracker.register(
            "remote:/a",
            "rename",
            7,
            1L,
            RcloneRcd.JobStatusHandler { statuses.add(it) },
        ) {}
        fixture.now = 150L

        fixture.tracker.reconcileStaleReservationsOnRead()

        val terminal = statuses.single()
        assertTrue(terminal.finished)
        assertFalse(terminal.success)
        assertEquals(7, terminal.id)
        assertEquals("job not found", terminal.error)
        assertEquals(150L, terminal.endTime)
    }

    @Test
    fun jobNotFoundErrorIsTreatedAsTerminalAndOtherErrorsAsTransient() {
        val fixture = Fixture()
        fixture.client.status = { throw FakeRcdOpException("job not found") }
        val statuses = ArrayList<RcloneRcd.JobStatusResponse>()
        fixture.tracker.register(
            "remote:/a",
            "rename",
            7,
            1L,
            RcloneRcd.JobStatusHandler { statuses.add(it) },
        ) {}
        fixture.now = 150L

        fixture.tracker.reconcileStaleReservationsOnRead()
        assertEquals(1, statuses.size)
        assertEquals("job not found", statuses.single().error)

        val transient = Fixture()
        transient.client.status = { throw FakeRcdOpException("transport") }
        val transientStatuses = ArrayList<RcloneRcd.JobStatusResponse>()
        val transientHandle =
            transient.tracker.register(
                "remote:/b",
                "rename",
                7,
                1L,
                RcloneRcd.JobStatusHandler { transientStatuses.add(it) },
            ) {}
        transient.now = 150L
        transient.tracker.reconcileStaleReservationsOnRead()
        assertEquals(1, transient.client.stopCalls)
        assertTrue(transientStatuses.isEmpty())
        assertTrue(transient.tracker.remove(transientHandle))
    }
}
