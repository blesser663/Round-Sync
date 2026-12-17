package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Keeps native worker processes accounted for across bounded cleanup deadlines.
 *
 * A child that survives [destroyAndAwaitQuietly] remains registered for its
 * operation key until it is observed to exit. A later operation with the same
 * key cannot acquire ownership while that child is still alive: it first makes
 * one bounded cleanup attempt (so a child that has become killable can be
 * retired safely), then fails instead of starting an overlapping process.
 * Exited processes are retired lazily on the next acquire and by a lightweight
 * daemon monitor so a later run can recover even without an immediate retry.
 *
 * Ownership scope and limitations:
 * - `SyncWorker` uses `sync-task:<taskId>`, so only runs of the same persistent
 *   task are serialized; separate tasks touching overlapping remote paths are
 *   not cross-blocked.
 * - `EphemeralWorker` uses type + remote + source file (when applicable) +
 *   destination/target. Uploads key by destination path and name rather than
 *   the staged source path, so two uploads to the same destination conflict even
 *   with different staging files. Different ephemeral operation types and sync
 *   workers are not cross-blocked.
 * - Reservations are in-memory for this app process only. They are not persisted
 *   across process restarts, and malformed inputs with missing key fields can
 *   collapse to the same key.
 *
 * Import quiesce scope: [beginQuiesce] covers only transfer processes owned by
 * this registry through `SyncWorker` and `EphemeralWorker` lease spawns. It does
 * not track serve/rcd sessions, which are outside transfer ownership and rely on
 * their separate stale-session handling (for example `ServeProcessOwner`,
 * `RcdJobLock` and `ConnectionGate`) instead of import quiesce.
 */
@Suppress("TooManyFunctions")
internal class ProcessOwnershipRegistry(
    internal val graceMillis: Long = DEFAULT_DESTROY_GRACE_MILLIS,
    internal val forceWaitMillis: Long = FORCE_DESTROY_WAIT_MILLIS,
    internal val forceKiller: ProcessForceKiller = defaultForceKiller,
    private val monitorIntervalMillis: Long = RESIDUAL_MONITOR_INTERVAL_MILLIS,
    private val monitorExecutor: ScheduledExecutorService = residualMonitorExecutor,
) {
    internal enum class State {
        ACQUIRING,
        SPAWNING,
        ACTIVE,
        UNRESOLVED,
        RECOVERING,
    }

    internal class Entry(
        val key: String,
    ) {
        var state: State = State.ACQUIRING

        var process: Process? = null

        var monitor: ScheduledFuture<*>? = null

        var fallbackMonitor: Thread? = null

        @Volatile
        var resolved: Boolean = false

        var callbacksNotified: Boolean = false

        val onResolved = ArrayList<() -> Unit>()

        fun hasLiveProcess(): Boolean = process?.isProcessAlive() == true
    }

    inner class Lease internal constructor(
        internal val entry: Entry,
    ) {
        val key: String get() = entry.key

        @Volatile
        internal var cleanupResult: Boolean? = null

        @Volatile
        internal var unattachedProcess: Process? = null

        /**
         * Marks that the caller is about to spawn the child for this lease.
         * Fails while configuration transfers are being quiesced so no new
         * process can start during a live-state mutation.
         */
        fun beginSpawn(): Boolean = beginSpawn(this)

        /** Attaches the spawned process to this ownership reservation. */
        fun attach(process: Process): Boolean = attach(this, process)

        /**
         * Records the result of bounded cleanup. `false` keeps live ownership
         * unresolved and monitored; `true` retires it so a later run can start.
         */
        fun recordCleanup(exited: Boolean) = recordCleanup(this, exited)

        /** Releases a reservation that never spawned a process. */
        fun releaseIfUnused() = releaseIfUnused(this)

        /** Runs [callback] once when the attached process is known to have exited. */
        fun onResolved(callback: () -> Unit) = onResolved(this, callback)
    }

    private sealed interface AcquireStart {
        data class Ready(
            val lease: Lease,
        ) : AcquireStart

        data object Blocked : AcquireStart

        data class Recover(
            val entry: Entry,
        ) : AcquireStart
    }

    private val lock = Any()
    private val entries = HashMap<String, Entry>()
    private var quiescing = false

    /**
     * Reserves [key] for a new operation. Returns null when another active or
     * still-unresolved operation owns the key. An unresolved child gets one
     * bounded cleanup attempt first; if it exits during that attempt the new
     * reservation succeeds.
     */
    suspend fun acquire(key: String): Lease? =
        when (val start = prepareAcquire(key)) {
            is AcquireStart.Ready -> start.lease
            AcquireStart.Blocked -> null
            is AcquireStart.Recover -> recoverAcquire(key, start.entry)
        }

    private fun prepareAcquire(key: String): AcquireStart {
        val callbacks = ArrayList<() -> Unit>()
        var start: AcquireStart? = null
        synchronized(lock) {
            if (quiescing) {
                return AcquireStart.Blocked
            }
            val current = entries[key]
            val stale =
                current != null &&
                    (current.state == State.ACTIVE || current.state == State.UNRESOLVED) &&
                    !current.hasLiveProcess()
            when {
                current == null || stale -> {
                    if (current != null) {
                        retireLocked(current)?.let(callbacks::addAll)
                    }
                    start = AcquireStart.Ready(newLeaseLocked(key))
                }

                current.state == State.UNRESOLVED -> {
                    current.state = State.RECOVERING
                    start = AcquireStart.Recover(current)
                }

                else -> {
                    start = AcquireStart.Blocked
                }
            }
        }
        notifyCallbacks(callbacks)
        return requireNotNull(start)
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun recoverAcquire(
        key: String,
        entry: Entry,
    ): Lease? {
        val process = entry.process
        val exited =
            if (process == null) {
                true
            } else {
                try {
                    destroyAndAwait(process)
                } catch (error: CancellationException) {
                    restoreUnresolved(entry)
                    throw error
                } catch (error: Exception) {
                    restoreUnresolved(entry)
                    throw error
                }
            }
        return finishRecovery(key, entry, exited)
    }

    private fun finishRecovery(
        key: String,
        entry: Entry,
        exited: Boolean,
    ): Lease? {
        var nextLease: Lease? = null
        val retiredCallbacks = ArrayList<() -> Unit>()
        synchronized(lock) {
            if (entries[key] === entry && entry.state == State.RECOVERING) {
                if (exited || !entry.hasLiveProcess()) {
                    retireLocked(entry)?.let(retiredCallbacks::addAll)
                    nextLease = newLeaseLocked(key)
                } else {
                    entry.state = State.UNRESOLVED
                    scheduleMonitorLocked(entry)
                }
            } else if (entries[key] == null) {
                nextLease = newLeaseLocked(key)
            }
        }
        notifyCallbacks(retiredCallbacks)
        return nextLease
    }

    /** Performs the registry's bounded termination for [process]. */
    suspend fun destroyAndAwait(process: Process): Boolean =
        process.destroyAndAwaitQuietly(
            graceMillis = graceMillis,
            forceWaitMillis = forceWaitMillis,
            forceKiller = forceKiller,
        )

    /**
     * Settles a worker-owned process. Returns `true` when the process is still
     * unresolved and alive after bounded cleanup, so callers must retain their
     * reference and report failure instead of clearing ownership. A cleanup
     * that was already awaited by [watchProcess] is reconciled rather than
     * immediately timing out a second time.
     */
    suspend fun settleProcess(
        process: Process,
        lease: Lease?,
    ): Boolean {
        val existingResult = lease?.cleanupResult
        return if (lease != null && existingResult != null) {
            when {
                existingResult -> {
                    false
                }

                !process.isProcessAlive() -> {
                    lease.recordCleanup(true)
                    false
                }

                else -> {
                    lease.recordCleanup(false)
                    true
                }
            }
        } else {
            val exited = destroyAndAwait(process)
            lease?.recordCleanup(exited)
            !exited && process.isProcessAlive()
        }
    }

    internal fun activeKeyCount(): Int = synchronized(lock) { entries.size }

    internal fun unresolvedKeyCount(): Int =
        synchronized(lock) { entries.values.count { it.state == State.UNRESOLVED && it.hasLiveProcess() } }

    internal fun isTracked(key: String): Boolean = synchronized(lock) { entries.containsKey(key) }

    private fun beginSpawn(lease: Lease): Boolean =
        synchronized(lock) {
            val entry = lease.entry
            val invalidEntry =
                entries[entry.key] !== entry ||
                    entry.state != State.ACQUIRING ||
                    entry.resolved
            if (invalidEntry || quiescing) {
                false
            } else {
                entry.state = State.SPAWNING
                true
            }
        }

    /**
     * Blocks new process spawns and waits for all already-spawning/active owned
     * children to exit within [timeoutMillis]. The quiesce stays in effect until
     * [endQuiesce] is called so callers can mutate live configuration state
     * without an active transfer overlapping the mutation. Scope is limited to
     * transfer leases registered here (`SyncWorker` and `EphemeralWorker`);
     * serve/rcd sessions are not part of this registry and use separate
     * stale-session handling.
     *
     * Returns `false` when a child (or a pending spawn) is still unresolved at
     * the deadline; the caller must then abort fail-closed without mutating.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun beginQuiesce(timeoutMillis: Long = DEFAULT_QUIESCE_TIMEOUT_MILLIS): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        synchronized(lock) {
            quiescing = true
        }
        val quiesced =
            try {
                awaitQuiesced(deadline)
            } catch (error: Throwable) {
                synchronized(lock) {
                    quiescing = false
                }
                throw error
            }
        if (!quiesced) {
            synchronized(lock) {
                quiescing = false
            }
        }
        return quiesced
    }

    fun endQuiesce() {
        synchronized(lock) {
            quiescing = false
        }
    }

    private suspend fun awaitQuiesced(deadline: Long): Boolean {
        val terminationAttempted = java.util.IdentityHashMap<Process, Boolean>()
        while (true) {
            val processes =
                synchronized(lock) {
                    entries.values.mapNotNull { entry ->
                        entry.process?.takeIf { it.isProcessAlive() }
                    }
                }
            val newlyObserved = processes.filter { terminationAttempted.put(it, true) == null }
            if (newlyObserved.isNotEmpty()) {
                val destroyBudgetMillis = remainingMillis(deadline).coerceAtLeast(1L)
                coroutineScope {
                    newlyObserved
                        .map { process -> async { destroyAndAwaitWithin(process, destroyBudgetMillis) } }
                        .awaitAll()
                }
            }
            val stillBusy =
                synchronized(lock) {
                    entries.values.any { entry ->
                        entry.state == State.SPAWNING || entry.process?.isProcessAlive() == true
                    }
                }
            if (!stillBusy) {
                return true
            }
            val remainingMillis = remainingMillis(deadline)
            if (remainingMillis <= 0L) {
                return false
            }
            delay(minOf(QUIESCE_POLL_MILLIS, remainingMillis))
        }
    }

    private fun remainingMillis(deadline: Long): Long =
        TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()).coerceAtLeast(0L)

    private suspend fun destroyAndAwaitWithin(
        process: Process,
        budgetMillis: Long,
    ): Boolean {
        val grace = minOf(graceMillis, budgetMillis)
        val forceWait = minOf(forceWaitMillis, (budgetMillis - grace).coerceAtLeast(0L))
        return process.destroyAndAwaitQuietly(
            graceMillis = grace,
            forceWaitMillis = forceWait,
            forceKiller = forceKiller,
        )
    }

    internal fun clearForTests() {
        val callbacks = ArrayList<() -> Unit>()
        synchronized(lock) {
            quiescing = false
            entries.values.forEach { entry ->
                entry.monitor?.cancel(false)
                entry.monitor = null
                entry.fallbackMonitor?.interrupt()
                entry.fallbackMonitor = null
                entry.resolved = true
                if (!entry.callbacksNotified) {
                    entry.callbacksNotified = true
                    callbacks.addAll(entry.onResolved)
                    entry.onResolved.clear()
                }
            }
            entries.clear()
        }
        notifyCallbacks(callbacks)
    }

    private fun newLeaseLocked(key: String): Lease {
        val entry = Entry(key)
        entries[key] = entry
        return Lease(entry)
    }

    private fun attach(
        lease: Lease,
        process: Process,
    ): Boolean =
        synchronized(lock) {
            val entry = lease.entry
            val stateAllowsAttach =
                entry.state == State.ACQUIRING || entry.state == State.SPAWNING
            val canAttach =
                entries[entry.key] === entry && stateAllowsAttach && !entry.resolved
            val quiesceConflict = quiescing && entry.state != State.SPAWNING
            if (!canAttach || quiesceConflict) {
                // Keep the process available to recordCleanup so an attach failure
                // can still retire or keep a surviving child accounted for.
                lease.unattachedProcess = process
                false
            } else {
                entry.process = process
                entry.state = State.ACTIVE
                true
            }
        }

    private fun recordCleanup(
        lease: Lease,
        exited: Boolean,
    ) {
        val entry = lease.entry
        val process = lease.unattachedProcess ?: entry.process
        var effectiveExited = exited
        var callbacks: List<() -> Unit>? = null
        synchronized(lock) {
            if (exited || process?.isProcessAlive() != true) {
                effectiveExited = true
                callbacks = retireLocked(entry)
            } else {
                effectiveExited = false
                if (entry.process == null || entry.process === process) {
                    entry.process = process
                }
                entry.state = State.UNRESOLVED
                if (entry.resolved) {
                    // An attach-failure cleanup can revive a previously retired
                    // lease entry; old callbacks were already drained once.
                    entry.resolved = false
                    entry.callbacksNotified = false
                }
                val current = entries[entry.key]
                if (current == null || current === entry) {
                    entries[entry.key] = entry
                }
                scheduleMonitorLocked(entry)
            }
        }
        lease.cleanupResult = effectiveExited
        callbacks?.let(::notifyCallbacks)
    }

    private fun releaseIfUnused(lease: Lease) {
        val entry = lease.entry
        val callbacks: List<() -> Unit>?
        synchronized(lock) {
            callbacks =
                if (entries[entry.key] === entry &&
                    (entry.state == State.ACQUIRING || entry.state == State.SPAWNING)
                ) {
                    retireLocked(entry)
                } else {
                    null
                }
        }
        callbacks?.let(::notifyCallbacks)
    }

    private fun onResolved(
        lease: Lease,
        callback: () -> Unit,
    ) {
        val runImmediately =
            synchronized(lock) {
                val entry = lease.entry
                if (entry.resolved) {
                    true
                } else {
                    entry.onResolved += callback
                    false
                }
            }
        if (runImmediately) {
            runCatching(callback)
        }
    }

    private fun restoreUnresolved(entry: Entry) {
        val callbacks: List<() -> Unit>?
        synchronized(lock) {
            if (entries[entry.key] === entry && entry.state == State.RECOVERING) {
                if (!entry.hasLiveProcess()) {
                    callbacks = retireLocked(entry)
                } else {
                    entry.state = State.UNRESOLVED
                    scheduleMonitorLocked(entry)
                    callbacks = null
                }
            } else {
                callbacks = null
            }
        }
        callbacks?.let(::notifyCallbacks)
    }

    private fun retireLocked(entry: Entry): List<() -> Unit>? {
        entry.monitor?.cancel(false)
        entry.monitor = null
        entry.fallbackMonitor?.interrupt()
        entry.fallbackMonitor = null
        if (entries[entry.key] === entry) {
            entries.remove(entry.key)
        }
        if (entry.resolved) {
            return collectCallbacks(entry)
        }
        entry.resolved = true
        entry.process = null
        return collectCallbacks(entry)
    }

    private fun collectCallbacks(entry: Entry): List<() -> Unit>? {
        if (entry.callbacksNotified) {
            return null
        }
        entry.callbacksNotified = true
        return entry.onResolved
            .toList()
            .takeIf { it.isNotEmpty() }
            ?.also { entry.onResolved.clear() }
    }

    private fun scheduleMonitorLocked(entry: Entry) {
        if (entry.monitor != null || entry.fallbackMonitor != null || entry.resolved) return
        entry.monitor =
            try {
                monitorExecutor.scheduleWithFixedDelay(
                    { monitorEntry(entry) },
                    monitorIntervalMillis,
                    monitorIntervalMillis,
                    TimeUnit.MILLISECONDS,
                )
            } catch (error: RejectedExecutionException) {
                runCatching {
                    FLog.e(
                        PROCESS_OWNERSHIP_TAG,
                        "Unable to schedule rclone ownership monitor; falling back to polling thread",
                        error,
                    )
                }
                startFallbackMonitorLocked(entry)
                null
            }
    }

    private fun startFallbackMonitorLocked(entry: Entry) {
        if (entry.fallbackMonitor != null || entry.resolved) return
        val thread =
            Thread(
                { fallbackMonitorLoop(entry) },
                "rclone-process-ownership-fallback",
            ).apply { isDaemon = true }
        entry.fallbackMonitor = thread
        thread.start()
    }

    private fun fallbackMonitorLoop(entry: Entry) {
        var active = true
        while (active) {
            var retired = false
            var callbacks: List<() -> Unit>? = null
            synchronized(lock) {
                if (entry.resolved) {
                    active = false
                } else if (!entry.hasLiveProcess()) {
                    callbacks = retireLocked(entry)
                    retired = true
                }
            }
            if (retired) {
                callbacks?.let(::notifyCallbacks)
                return
            }
            if (active) {
                try {
                    Thread.sleep(monitorIntervalMillis.coerceAtLeast(1L))
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    private fun monitorEntry(entry: Entry) {
        val callbacks: List<() -> Unit>?
        synchronized(lock) {
            if (entry.resolved) return
            if (entry.hasLiveProcess()) return
            callbacks = retireLocked(entry)
        }
        callbacks?.let(::notifyCallbacks)
    }

    private fun notifyCallbacks(callbacks: List<() -> Unit>) {
        callbacks.forEach { callback -> runCatching(callback) }
    }
}

internal object ProcessOwnership {
    val registry: ProcessOwnershipRegistry = ProcessOwnershipRegistry()
}

private val residualMonitorExecutor: ScheduledExecutorService =
    Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "rclone-process-ownership").apply { isDaemon = true }
    }

private const val RESIDUAL_MONITOR_INTERVAL_MILLIS = 100L
private const val PROCESS_OWNERSHIP_TAG = "ProcessOwnership"
internal const val DEFAULT_QUIESCE_TIMEOUT_MILLIS = 3_000L
private const val QUIESCE_POLL_MILLIS = 25L
