package ca.pkay.rcloneexplorer.services

/**
 * Owns at most one native serve child per foreground service.
 *
 * Overlapping service starts invalidate the earlier session and destroy its process so a stale
 * start can neither keep a second child alive nor clear the newer process when it completes.
 * Late attaches after replacement or shutdown are destroyed immediately instead of leaking.
 */
internal class ServeProcessOwner {
    class Session internal constructor(
        internal val generation: Long,
    )

    private val lock = Any()
    private var generation = 0L
    private var activeSession: Session? = null
    private var activeProcess: Process? = null
    private var closed = false

    fun beginSession(): Session {
        val (session, previous) =
            synchronized(lock) {
                val next = Session(++generation)
                val prior = activeProcess
                activeProcess = null
                activeSession = null
                next to prior
            }
        previous?.let { destroyQuietly(it) }
        return session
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

    /** Permanently closes the owner and destroys any active process. */
    fun shutdown() {
        val process =
            synchronized(lock) {
                closed = true
                val current = activeProcess
                activeProcess = null
                activeSession = null
                current
            }
        process?.let { destroyQuietly(it) }
    }

    private fun destroyQuietly(process: Process) {
        runCatching { process.destroy() }
    }
}
