package ca.pkay.rcloneexplorer.services

import java.util.concurrent.TimeUnit

/**
 * Owns at most one native serve child per foreground service.
 *
 * Overlapping service starts invalidate the earlier session and destroy its process so a stale
 * start can neither keep a second child alive nor clear the newer process when it completes.
 * Late attaches after replacement or shutdown are destroyed immediately instead of leaking.
 * Sessions must be allocated synchronously when the service start arrives so generation order
 * matches start delivery order; retired processes are awaited briefly before a replacement spawns
 * so a new serve can rebind the same port after the old listener exits.
 */
internal class ServeProcessOwner(
    private val retiredWaitMillis: Long = RETIRED_WAIT_MILLIS,
) {
    class Session internal constructor(
        internal val generation: Long,
    )

    private val lock = Any()
    private var generation = 0L
    private var activeSession: Session? = null
    private var activeProcess: Process? = null
    private val retiredProcesses = ArrayList<Process>()
    private var closed = false

    fun beginSession(): Session {
        val (session, previous) =
            synchronized(lock) {
                pruneExitedLocked()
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
     * Waits up to [timeoutMillis] for previously retired processes to finish exiting.
     * Returns true when no retired process remains.
     */
    fun awaitRetired(timeoutMillis: Long = retiredWaitMillis): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        var interrupted = false
        while (!interrupted && System.nanoTime() < deadline) {
            val hasRetired =
                synchronized(lock) {
                    pruneExitedLocked()
                    retiredProcesses.isNotEmpty()
                }
            if (!hasRetired) return true
            try {
                Thread.sleep(RETIRED_POLL_MILLIS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                interrupted = true
            }
        }
        return synchronized(lock) {
            pruneExitedLocked()
            retiredProcesses.isEmpty()
        }
    }

    /**
     * Waits briefly for retired processes when [session] is still current and returns whether it
     * may spawn its serve child.
     */
    fun awaitCurrent(session: Session): Boolean {
        if (!isCurrent(session)) return false
        return awaitRetired() && isCurrent(session)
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
        processes.forEach(::destroyQuietly)
    }

    private fun pruneExitedLocked() {
        val iterator = retiredProcesses.iterator()
        while (iterator.hasNext()) {
            if (processHasExited(iterator.next())) {
                iterator.remove()
            }
        }
    }

    private fun processHasExited(process: Process): Boolean =
        try {
            process.exitValue()
            true
        } catch (_: IllegalThreadStateException) {
            false
        } catch (_: Exception) {
            true
        }

    private fun destroyQuietly(process: Process) {
        runCatching { process.destroy() }
    }

    private companion object {
        const val RETIRED_WAIT_MILLIS = 1000L
        const val RETIRED_POLL_MILLIS = 10L
    }
}
