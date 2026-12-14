package ca.pkay.rcloneexplorer

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Each callback belongs to one attempt. Late callbacks cannot revive a stale binding. */
internal class ConnectionGate<T : Any>(private val timeoutMillis: Long) {
    enum class State { DISCONNECTED, CONNECTING, READY, FAILED, STOPPING }

    private var attempt = CountDownLatch(1)
    private var value: T? = null
    @Volatile var state = State.DISCONNECTED
        private set

    fun acquire(alive: (T) -> Boolean, start: ((T?) -> Unit) -> Unit): T? {
        val ticket = synchronized(this) {
            value?.takeIf(alive)?.let { return it }
            if (state != State.CONNECTING) {
                value = null
                state = State.CONNECTING
                val current = CountDownLatch(1)
                attempt = current
                try {
                    start { complete(current, it) }
                } catch (_: RuntimeException) {
                    complete(current, null)
                }
            }
            attempt
        }
        try {
            if (!ticket.await(timeoutMillis, TimeUnit.MILLISECONDS)) complete(ticket, null)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        }
        return synchronized(this) { if (ticket === attempt) value?.takeIf(alive) else null }
    }

    @Synchronized private fun complete(ticket: CountDownLatch, result: T?) {
        if (ticket !== attempt || state != State.CONNECTING) return
        value = result
        state = if (result == null) State.FAILED else State.READY
        ticket.countDown()
    }

    @Synchronized fun disconnect(stop: () -> Unit = {}) {
        state = State.STOPPING
        value = null
        attempt.countDown()
        try {
            stop()
        } finally {
            state = State.DISCONNECTED
        }
    }
}
