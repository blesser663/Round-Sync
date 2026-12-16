package ca.pkay.rcloneexplorer.services

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger

class ServeProcessOwnerTest {
    private class TrackingProcess : Process() {
        val destroys = AtomicInteger()
        private val out = ByteArrayOutputStream()
        private val input = ByteArrayInputStream(ByteArray(0))

        override fun getOutputStream(): OutputStream = out

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int = 0

        override fun exitValue(): Int = 0

        override fun destroy() {
            destroys.incrementAndGet()
        }
    }

    @Test
    fun newSessionDestroysPreviousProcessAndOldReleaseLeavesNewProcessAlive() {
        val owner = ServeProcessOwner()
        val first = TrackingProcess()
        val second = TrackingProcess()
        val firstSession = owner.beginSession()
        assertTrue(owner.attach(firstSession, first))

        val secondSession = owner.beginSession()
        assertTrue(first.destroys.get() >= 1)

        assertTrue(owner.attach(secondSession, second))
        owner.release(firstSession)
        assertTrue(second.destroys.get() == 0)

        owner.release(secondSession)
        assertTrue(second.destroys.get() >= 1)
    }

    @Test
    fun lateAttachAfterReplacementIsRejectedAndDestroyed() {
        val owner = ServeProcessOwner()
        val stale = TrackingProcess()
        val staleSession = owner.beginSession()
        val replacementSession = owner.beginSession()
        val current = TrackingProcess()

        assertFalse(owner.attach(staleSession, stale))
        assertTrue(stale.destroys.get() >= 1)
        assertTrue(owner.attach(replacementSession, current))

        owner.release(replacementSession)
        assertTrue(current.destroys.get() >= 1)
    }

    @Test
    fun shutdownDestroysActiveAndRejectsLateAttach() {
        val owner = ServeProcessOwner()
        val active = TrackingProcess()
        val session = owner.beginSession()
        assertTrue(owner.attach(session, active))

        owner.shutdown()
        assertTrue(active.destroys.get() >= 1)

        val late = TrackingProcess()
        val lateSession = owner.beginSession()
        assertFalse(owner.attach(lateSession, late))
        assertTrue(late.destroys.get() >= 1)
        owner.release(lateSession)
        assertTrue(late.destroys.get() >= 1)
    }

    @Test
    fun releaseRejectsStaleSessionWithoutTouchingCurrentProcess() {
        val owner = ServeProcessOwner()
        val current = TrackingProcess()
        val session = owner.beginSession()
        assertTrue(owner.attach(session, current))

        val stale = ServeProcessOwner.Session(session.generation - 1)
        owner.release(stale)
        assertTrue(current.destroys.get() == 0)

        owner.release(session)
        assertTrue(current.destroys.get() >= 1)
    }
}
