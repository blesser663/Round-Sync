package ca.pkay.rcloneexplorer.process

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class ProcessForceKillerTest {
    @Test
    fun sendsSigkillToExtractedPidAndReportsSuccess() {
        val signaledPid = AtomicLong(-1)
        val forciblyCalled = AtomicBoolean(false)
        val destroyed = AtomicBoolean(false)
        val process = FakeProcess()
        val killer =
            ProcessForceKiller(
                pidExtractor = { 4321L },
                sigkillSender = { pid ->
                    signaledPid.set(pid)
                    true
                },
                destroyForciblyInvoker = {
                    forciblyCalled.set(true)
                    true
                },
                destroyInvoker = { destroyed.set(true) },
            )

        assertTrue(killer.forceKill(process))
        assertEquals(4321L, signaledPid.get())
        assertFalse(forciblyCalled.get())
        assertFalse(destroyed.get())
    }

    @Test
    fun fallsBackToDestroyForciblyWhenSigkillDeliveryFails() {
        val forciblyCalled = AtomicBoolean(false)
        val destroyed = AtomicBoolean(false)
        val killer =
            ProcessForceKiller(
                pidExtractor = { 4321L },
                sigkillSender = { false },
                destroyForciblyInvoker = {
                    forciblyCalled.set(true)
                    true
                },
                destroyInvoker = { destroyed.set(true) },
            )

        assertFalse(killer.forceKill(FakeProcess()))
        assertTrue(forciblyCalled.get())
        assertFalse(destroyed.get())
    }

    @Test
    fun fallsBackToDestroyWhenDestroyForciblyIsUnavailable() {
        val destroyed = AtomicBoolean(false)
        val killer =
            ProcessForceKiller(
                pidExtractor = { null },
                sigkillSender = { true },
                destroyForciblyInvoker = { false },
                destroyInvoker = { destroyed.set(true) },
            )

        assertFalse(killer.forceKill(FakeProcess()))
        assertTrue(destroyed.get())
    }

    @Test
    fun doesNotRepeatGracefulDestroyWhenDestroyForciblyThrows() {
        val destroyed = AtomicBoolean(false)
        val killer =
            ProcessForceKiller(
                pidExtractor = { null },
                sigkillSender = { true },
                destroyForciblyInvoker = { error("destroyForcibly failed") },
                destroyInvoker = { destroyed.set(true) },
            )

        assertFalse(killer.forceKill(FakeProcess()))
        assertFalse(destroyed.get())
    }

    @Test
    fun extractsPidFromPrivateFieldAndToStringFallback() {
        assertEquals(1234L, extractProcessId(FakeProcess()))
        assertEquals(5678L, extractProcessId(ToStringPidProcess()))
    }

    private class FakeProcess : Process() {
        @Suppress("unused")
        private val pid = 1234L

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int = 0

        override fun exitValue(): Int = 0

        override fun destroy() = Unit
    }

    private class ToStringPidProcess : Process() {
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int = 0

        override fun exitValue(): Int = 0

        override fun destroy() = Unit

        override fun toString(): String = "Process[pid=5678, exitValue=1]"
    }
}
