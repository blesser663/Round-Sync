package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.util.FLog

private const val PENDING_TAG = "VirtualContentProvider"

internal sealed interface JobStatusLookup {
    data class Status(
        val status: RcloneRcd.JobStatusResponse,
    ) : JobStatusLookup

    data class TerminalFailure(
        val status: RcloneRcd.JobStatusResponse,
    ) : JobStatusLookup

    data object TransientFailure : JobStatusLookup
}

/** Probes asynchronous rcd jobs and classifies missing/transient failures. */
internal class RcdJobStatusProbe(
    private val clock: () -> Long,
) {
    @Suppress("TooGenericExceptionCaught")
    fun lookup(
        client: ProviderRcdClient,
        jobId: Int,
    ): JobStatusLookup =
        try {
            val status = client.jobStatus(jobId)
            if (status == null) {
                JobStatusLookup.TerminalFailure(missingJobStatus(jobId, null))
            } else {
                JobStatusLookup.Status(status)
            }
        } catch (e: RcloneRcd.RcdOpException) {
            if (e.getError() == "job not found") {
                JobStatusLookup.TerminalFailure(missingJobStatus(jobId, e))
            } else {
                FLog.w(PENDING_TAG, "jobStatus failed for job %d: %s", jobId, e.getError())
                JobStatusLookup.TransientFailure
            }
        } catch (e: Exception) {
            FLog.e(PENDING_TAG, "jobStatus failed for job %d", jobId, e)
            JobStatusLookup.TerminalFailure(missingJobStatus(jobId, e))
        }

    fun missingJobStatus(
        jobId: Int?,
        cause: Throwable?,
    ): RcloneRcd.JobStatusResponse =
        RcloneRcd.JobStatusResponse().apply {
            id = jobId ?: -1
            finished = true
            success = false
            error =
                when (cause) {
                    is RcloneRcd.RcdOpException -> cause.getError() ?: "job not found"
                    null -> "job not found"
                    else -> cause.message ?: cause.javaClass.simpleName
                }
            endTime = clock()
        }
}

@Suppress("LongParameterList")
private class PendingReservation(
    val handle: Long,
    val shortId: String,
    val operation: String,
    val jobId: Int?,
    val sessionGeneration: Long,
    val startedMillis: Long,
    val listener: RcloneRcd.JobStatusHandler,
    val retire: () -> Unit,
) {
    private var stopInFlight = false
    private var stopSucceeded = false

    @Synchronized
    fun beginStop(): Boolean {
        if (stopSucceeded || stopInFlight) return false
        stopInFlight = true
        return true
    }

    @Synchronized
    fun finishStop(succeeded: Boolean) {
        stopInFlight = false
        if (succeeded) stopSucceeded = true
    }

    fun isPastTtl(
        now: Long,
        ttlMillis: Long,
    ): Boolean = now - startedMillis >= ttlMillis
}

/**
 * Tracks asynchronous rcd mutation reservations until a terminal job status
 * is delivered to the original listener, or retires them when the rcd session
 * generation changes.
 *
 * Jobs that are still running without a confirmed terminal state keep their
 * reservation: releasing it could allow a colliding mutation while the
 * original job may still write. Read-path reconciliation only inspects
 * reservations past their TTL or bound to an older generation.
 */
internal class PendingReservationTracker(
    private val gateway: ProviderRcdGateway,
    private val probe: RcdJobStatusProbe,
    private val reservationClock: () -> Long,
    private val reservationTtlMillis: Long,
) {
    private val pendingLock = Any()
    private val pendingReservations = HashMap<Long, PendingReservation>()
    private var nextReservationHandle = 0L
    private val reconciler = PendingReservationReconciler()

    @Suppress("LongParameterList")
    fun register(
        shortId: String,
        operation: String,
        jobId: Int?,
        sessionGeneration: Long,
        listener: RcloneRcd.JobStatusHandler,
        retire: () -> Unit,
    ): Long {
        val now = reservationClock()
        synchronized(pendingLock) {
            val pending =
                PendingReservation(
                    handle = ++nextReservationHandle,
                    shortId = shortId,
                    operation = operation,
                    jobId = jobId,
                    sessionGeneration = sessionGeneration,
                    startedMillis = now,
                    listener = listener,
                    retire = retire,
                )
            pendingReservations[pending.handle] = pending
            return pending.handle
        }
    }

    fun remove(handle: Long): Boolean =
        synchronized(pendingLock) {
            pendingReservations.remove(handle) != null
        }

    fun reconcilePendingReservations(staleOnly: Boolean = false) = reconciler.reconcile(staleOnly)

    /**
     * Bounded read-path trigger: only inspects reservations that are past their TTL or bound
     * to an older rcd generation, so ordinary reads do not acquire or call rclone.
     */
    @Suppress("TooGenericExceptionCaught")
    fun reconcileStaleReservationsOnRead() {
        try {
            reconcilePendingReservations(staleOnly = true)
        } catch (e: Exception) {
            FLog.w(PENDING_TAG, "Read-path reservation reconciliation failed: %s", e.message)
        }
    }

    private inner class PendingReservationReconciler {
        fun reconcile(staleOnly: Boolean) {
            val snapshot =
                synchronized(pendingLock) {
                    if (pendingReservations.isEmpty()) {
                        null
                    } else {
                        pendingReservations.values.toList()
                    }
                } ?: return
            val now = reservationClock()
            val active = collectReservationsToReconcile(snapshot, staleOnly, now)
            if (active.isNotEmpty()) {
                reconcileActiveReservations(active, now)
            }
        }

        private fun collectReservationsToReconcile(
            snapshot: List<PendingReservation>,
            staleOnly: Boolean,
            now: Long,
        ): List<PendingReservation> {
            val currentGeneration = gateway.generation
            val active = ArrayList<PendingReservation>()
            for (pending in snapshot) {
                if (pending.sessionGeneration != currentGeneration) {
                    retirePendingReservation(pending)
                } else if (!staleOnly || pending.isPastTtl(now, reservationTtlMillis)) {
                    active.add(pending)
                }
            }
            return active
        }

        private fun reconcileActiveReservations(
            active: List<PendingReservation>,
            now: Long,
        ) {
            var acquired: AcquiredRcdClient? = null
            for (pending in active) {
                val jobId = pending.jobId
                when {
                    pending.sessionGeneration != gateway.generation -> {
                        retirePendingReservation(pending)
                    }

                    jobId == null -> {
                        reconcilePendingWithoutJobId(pending, now)
                    }

                    else -> {
                        val session =
                            acquired ?: gateway.acquireSession()?.also { acquired = it } ?: return
                        reconcileWithSession(session, pending, jobId, now)
                    }
                }
            }
        }

        private fun reconcileWithSession(
            session: AcquiredRcdClient,
            pending: PendingReservation,
            jobId: Int,
            now: Long,
        ) {
            if (session.generation != pending.sessionGeneration ||
                pending.sessionGeneration != gateway.generation
            ) {
                retirePendingReservation(pending)
            } else {
                reconcilePendingReservation(session.client, pending, jobId, now)
            }
        }

        private fun reconcilePendingWithoutJobId(
            pending: PendingReservation,
            now: Long,
        ) {
            if (pending.isPastTtl(now, reservationTtlMillis)) {
                dispatchTerminalPending(pending, probe.missingJobStatus(null, null))
            }
        }

        private fun retirePendingReservation(pending: PendingReservation) {
            if (!remove(pending.handle)) return
            runCatching { pending.retire() }
                .onFailure {
                    FLog.w(
                        PENDING_TAG,
                        "Retiring pending reservation failed for %s: %s",
                        pending.operation,
                        it.message,
                    )
                }
        }

        private fun reconcilePendingReservation(
            client: ProviderRcdClient,
            pending: PendingReservation,
            jobId: Int,
            now: Long,
        ) {
            when (val lookup = probe.lookup(client, jobId)) {
                is JobStatusLookup.Status -> {
                    if (pending.sessionGeneration != gateway.generation) {
                        retirePendingReservation(pending)
                    } else if (lookup.status.finished) {
                        dispatchTerminalPending(pending, lookup.status)
                    } else {
                        handlePendingPastTtl(client, pending, jobId, now)
                    }
                }

                is JobStatusLookup.TerminalFailure -> {
                    if (pending.sessionGeneration != gateway.generation) {
                        retirePendingReservation(pending)
                    } else {
                        dispatchTerminalPending(pending, lookup.status)
                    }
                }

                JobStatusLookup.TransientFailure -> {
                    handlePendingPastTtl(client, pending, jobId, now)
                }
            }
        }

        private fun dispatchTerminalPending(
            pending: PendingReservation,
            status: RcloneRcd.JobStatusResponse,
        ) {
            if (!remove(pending.handle)) return
            runCatching { pending.listener.handleJobStatus(status) }
                .onFailure {
                    FLog.w(
                        PENDING_TAG,
                        "Pending reconciliation listener failed for %s: %s",
                        pending.operation,
                        it.message,
                    )
                }
        }

        @Suppress("TooGenericExceptionCaught")
        private fun handlePendingPastTtl(
            client: ProviderRcdClient,
            pending: PendingReservation,
            jobId: Int,
            now: Long,
        ) {
            if (!pending.isPastTtl(now, reservationTtlMillis)) return
            if (pending.beginStop()) {
                val stopped =
                    try {
                        client.stopJob(jobId)
                    } catch (e: Exception) {
                        FLog.w(
                            PENDING_TAG,
                            "stopJob failed for pending %s: %s",
                            pending.operation,
                            e.message,
                        )
                        false
                    }
                pending.finishStop(stopped)
                if (stopped && pending.sessionGeneration == gateway.generation) {
                    stopAndDispatchIfFinished(client, pending, jobId)
                }
            }
            FLog.w(
                PENDING_TAG,
                "Retaining reservation %s for %s (jobId=%s) after TTL: terminal status not confirmed",
                pending.shortId,
                pending.operation,
                pending.jobId,
            )
        }

        private fun stopAndDispatchIfFinished(
            client: ProviderRcdClient,
            pending: PendingReservation,
            jobId: Int,
        ) {
            val stillTracked =
                synchronized(pendingLock) {
                    pendingReservations[pending.handle] === pending
                }
            if (!stillTracked) return
            when (val lookup = probe.lookup(client, jobId)) {
                is JobStatusLookup.Status -> {
                    if (lookup.status.finished && pending.sessionGeneration == gateway.generation) {
                        dispatchTerminalPending(pending, lookup.status)
                    }
                }

                is JobStatusLookup.TerminalFailure -> {
                    if (pending.sessionGeneration == gateway.generation) {
                        dispatchTerminalPending(pending, lookup.status)
                    }
                }

                JobStatusLookup.TransientFailure -> {
                    Unit
                }
            }
        }
    }
}
