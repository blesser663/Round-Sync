package ca.pkay.rcloneexplorer.services

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.util.concurrent.TimeUnit

/**
 * Owns at most one native serve child per foreground service.
 *
 * Overlapping service starts invalidate the earlier session and destroy its process so a stale
 * start can neither keep a second child alive nor clear the newer process when it completes.
 * Late attaches after replacement or shutdown are destroyed immediately instead of leaking.
 * Sessions must be allocated synchronously when the service start arrives so generation order
 * matches start delivery order; retired processes are awaited briefly before a replacement spawns
 * so a new serve can rebind the same port after the old listener exits. The spawn phase is
 * serialized so a blocked earlier spawn cannot race a replacement for the same port.
 */
internal class ServeProcessOwner(
    private val retiredWaitMillis: Long = RETIRED_WAIT_MILLIS,
    private val forceRetiredWaitMillis: Long = FORCE_RETIRED_WAIT_MILLIS,
) {
    enum class AwaitResult {
        READY,
        STALE,
        RETIRED_STILL_RUNNING,
    }

    class Session internal constructor(
        internal val generation: Long,
    )

    private val lock = Any()
    private val spawnLock = Object()
    private var generation = 0L
    private var activeSession: Session? = null
    private var activeProcess: Process? = null
    private var spawningSession: Session? = null
    private val retiredProcesses = ArrayList<Process>()
    private var closed = false

    fun beginSession(): Session {
        val (session, previous) =
            synchronized(lock) {
                pruneExited(retiredProcesses)
                val next = Session(++generation)
                val prior = activeProcess
                if (prior != null) {
                    retiredProcesses += prior
                }
                activeProcess = null
                activeSession = null
                next to prior
            }
        previous?.let { destroyQuietly(it) }
        return session
    }

    /** Returns whether [session] is still the latest open session. */
    fun isCurrent(session: Session): Boolean =
        synchronized(lock) {
            !closed && session.generation == generation
        }

    /**
     * Reserves the single spawn phase for [session]. Blocks while another session is spawning,
     * then re-checks that [session] is still current. Returns false if it became stale or the
     * owner was shut down.
     */
    fun acquireSpawn(session: Session): Boolean {
        synchronized(spawnLock) {
            var interrupted = false
            while (spawningSession != null && !interrupted && isCurrent(session)) {
                try {
                    spawnLock.wait()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    interrupted = true
                }
            }
            val acquired = !interrupted && spawningSession == null && isCurrent(session)
            if (acquired) spawningSession = session
            return acquired
        }
    }

    /** Releases the spawn phase previously acquired for [session]. */
    fun releaseSpawn(session: Session) {
        synchronized(spawnLock) {
            if (spawningSession === session) {
                spawningSession = null
                spawnLock.notifyAll()
            }
        }
    }

    /**
     * Waits up to [timeoutMillis] for previously retired processes to finish exiting.
     * Returns true when no retired process remains.
     */
    suspend fun awaitRetired(timeoutMillis: Long = retiredWaitMillis): Boolean {
        currentCoroutineContext().ensureActive()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        var waiting = true
        while (waiting) {
            val hasRetired = pendingRetiredProcesses().isNotEmpty()
            if (!hasRetired) {
                waiting = false
            } else {
                val remainingNanos = deadline - System.nanoTime()
                if (remainingNanos <= 0) {
                    waiting = false
                } else {
                    delay(retryDelayMillis(remainingNanos))
                }
            }
        }
        return pendingRetiredProcesses().isEmpty()
    }

    /**
     * Waits up to the configured retirement timeout for retired processes when [session] is still
     * current. If they are still alive, force-destroys them and waits one bounded force grace
     * period. Distinguishes a replacement/shutdown from a still-current session whose retired
     * process is taking too long to exit.
     */
    suspend fun awaitCurrent(session: Session): AwaitResult {
        currentCoroutineContext().ensureActive()
        var deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(retiredWaitMillis)
        var escalated = false
        var result: AwaitResult? = null
        while (result == null) {
            val current = isCurrent(session)
            val retired = if (current) pendingRetiredProcesses() else emptyList()
            val remainingNanos = deadline - System.nanoTime()
            when {
                !current -> {
                    result = AwaitResult.STALE
                }

                retired.isEmpty() -> {
                    result = if (isCurrent(session)) AwaitResult.READY else AwaitResult.STALE
                }

                remainingNanos > 0 -> {
                    delay(retryDelayMillis(remainingNanos))
                }

                !escalated -> {
                    escalated = true
                    retired.forEach(::forceDestroyQuietly)
                    deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(forceRetiredWaitMillis)
                }

                else -> {
                    result =
                        if (isCurrent(session)) {
                            AwaitResult.RETIRED_STILL_RUNNING
                        } else {
                            AwaitResult.STALE
                        }
                }
            }
        }
        return result ?: AwaitResult.STALE
    }

    /**
     * Makes [process] the active child for [session].
     *
     * Returns false and destroys [process] when a newer session exists or the owner was shut down.
     */
    fun attach(
        session: Session,
        process: Process,
    ): Boolean {
        val stale =
            synchronized(lock) {
                if (closed || session.generation != generation) {
                    if (!closed) retiredProcesses += process
                    true
                } else {
                    activeSession = session
                    activeProcess = process
                    false
                }
            }
        if (stale) {
            destroyQuietly(process)
        }
        return !stale
    }

    /** Releases [session] if it is still active and destroys its process. */
    fun release(session: Session) {
        val process =
            synchronized(lock) {
                if (activeSession !== session) {
                    null
                } else {
                    val current = activeProcess
                    activeProcess = null
                    activeSession = null
                    current
                }
            }
        process?.let { destroyQuietly(it) }
    }

    /** Permanently closes the owner and destroys any active or retired processes. */
    fun shutdown() {
        val processes =
            synchronized(lock) {
                closed = true
                val toDestroy = ArrayList<Process>()
                activeProcess?.let { toDestroy += it }
                toDestroy += retiredProcesses
                activeProcess = null
                activeSession = null
                retiredProcesses.clear()
                toDestroy
            }
        synchronized(spawnLock) {
            spawnLock.notifyAll()
        }
        processes.forEach(::destroyQuietly)
    }

    private fun pendingRetiredProcesses(): List<Process> =
        synchronized(lock) {
            pruneExited(retiredProcesses)
            retiredProcesses.toList()
        }
}

private fun pruneExited(processes: MutableList<Process>) {
    val iterator = processes.iterator()
    while (iterator.hasNext()) {
        if (processHasExited(iterator.next())) {
            iterator.remove()
        }
    }
}

private fun retryDelayMillis(remainingNanos: Long): Long =
    minOf(RETIRED_POLL_MILLIS, maxOf(1L, TimeUnit.NANOSECONDS.toMillis(remainingNanos)))

private fun processHasExited(process: Process): Boolean =
    try {
        process.exitValue()
        true
    } catch (_: IllegalThreadStateException) {
        false
    } catch (_: RuntimeException) {
        false
    }

private fun destroyQuietly(process: Process) {
    runCatching { process.destroy() }
}

private fun forceDestroyQuietly(process: Process) {
    val forced =
        runCatching {
            val method = process.javaClass.getMethod("destroyForcibly")
            method.invoke(process)
        }.isSuccess
    if (!forced) destroyQuietly(process)
}

private const val RETIRED_WAIT_MILLIS = 1000L
private const val FORCE_RETIRED_WAIT_MILLIS = 500L
private const val RETIRED_POLL_MILLIS = 10L
