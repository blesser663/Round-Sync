package ca.pkay.rcloneexplorer

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class ConnectionGateTest {
    @Test fun coldCallersShareBindingAndRecoverAfterDeath() {
        val gate = ConnectionGate<String>(2000)
        val pool = Executors.newFixedThreadPool(4)
        val started = CountDownLatch(1)
        val starts = AtomicInteger()
        lateinit var connected: (String?) -> Unit
        try {
            val requests = List(4) {
                pool.submit<String?> {
                    gate.acquire({ true }) {
                        starts.incrementAndGet()
                        connected = it
                        started.countDown()
                    }
                }
            }
            assertTrue(started.await(1, TimeUnit.SECONDS))
            assertFalse(requests.first().isDone)
            connected("ready")
            requests.forEach { assertEquals("ready", it.get(3, TimeUnit.SECONDS)) }
            assertEquals(1, starts.get())
            gate.disconnect()
            assertEquals("new", gate.acquire({ true }) { it("new") })
            assertEquals("restart", gate.acquire({ it != "new" }) { it("restart") })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun timedOutCallbackCannotReplaceNewConnection() {
        val gate = ConnectionGate<String>(5)
        lateinit var late: (String?) -> Unit
        assertNull(gate.acquire({ true }) { late = it })
        assertEquals(ConnectionGate.State.FAILED, gate.state)
        assertEquals("fresh", gate.acquire({ true }) { it("fresh") })
        late("stale")
        assertEquals("fresh", gate.acquire({ true }) { fail() })
    }
}
