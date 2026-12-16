package ca.pkay.rcloneexplorer.services

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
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

    private class ControllableExitProcess : Process() {
        private val exited = CountDownLatch(1)
        val destroys = AtomicInteger()
        val forceDestroys = AtomicInteger()
        private val out = ByteArrayOutputStream()
        private val input = ByteArrayInputStream(ByteArray(0))

        fun markExited() {
            exited.countDown()
        }

        override fun getOutputStream(): OutputStream = out

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            exited.await()
            return 0
        }

        override fun exitValue(): Int {
            if (exited.count == 0L) return 0
            throw IllegalThreadStateException()
        }

        override fun destroy() {
            destroys.incrementAndGet()
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            return this
        }
    }

    private class ThrowingExitProcess : Process() {
        val destroys = AtomicInteger()
        val forceDestroys = AtomicInteger()
        private val out = ByteArrayOutputStream()
        private val input = ByteArrayInputStream(ByteArray(0))

        override fun getOutputStream(): OutputStream = out

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int = 0

        override fun exitValue(): Int = throw UnsupportedOperationException("liveness unavailable")

        override fun destroy() {
            destroys.incrementAndGet()
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            return this
        }
    }

    @Test
    fun exitValueFailureIsTreatedAsAliveDuringRetirement() =
        runBlocking {
            val owner = ServeProcessOwner(retiredWaitMillis = 20, forceRetiredWaitMillis = 20)
            val retired = ThrowingExitProcess()
            val firstSession = owner.beginSession()
            assertTrue(owner.attach(firstSession, retired))
            val replacementSession = owner.beginSession()

            assertFalse(owner.awaitRetired(timeoutMillis = 20))
            assertEquals(
                ServeProcessOwner.AwaitResult.RETIRED_STILL_RUNNING,
                owner.awaitCurrent(replacementSession),
            )
            assertTrue(retired.forceDestroys.get() >= 1)
        }

    @Test
    fun retiredProcessIsAwaitedUntilExitAndStaleSessionIsNotCurrent() =
        runBlocking {
            val owner = ServeProcessOwner()
            val first = ControllableExitProcess()
            val firstSession = owner.beginSession()
            assertTrue(owner.isCurrent(firstSession))
            assertTrue(owner.attach(firstSession, first))

            val secondSession = owner.beginSession()
            assertFalse(owner.isCurrent(firstSession))
            assertTrue(owner.isCurrent(secondSession))
            assertFalse(owner.awaitRetired(timeoutMillis = 20))

            first.markExited()
            assertTrue(owner.awaitRetired(timeoutMillis = 500))
        }

    @Test
    fun lateAttachProcessIsAwaitedAfterDestroy() =
        runBlocking {
            val owner = ServeProcessOwner()
            val stale = ControllableExitProcess()
            val staleSession = owner.beginSession()
            val replacementSession = owner.beginSession()

            assertFalse(owner.attach(staleSession, stale))
            assertTrue(stale.destroys.get() >= 1)
            assertFalse(owner.awaitRetired(timeoutMillis = 20))

            stale.markExited()
            assertTrue(owner.awaitRetired(timeoutMillis = 500))
            assertTrue(owner.isCurrent(replacementSession))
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
    fun awaitCurrentReportsRetiredStillRunningWhileCurrentAndReadyAfterExit() =
        runBlocking {
            val owner = ServeProcessOwner(retiredWaitMillis = 20, forceRetiredWaitMillis = 20)
            val retired = ControllableExitProcess()
            val firstSession = owner.beginSession()
            assertTrue(owner.attach(firstSession, retired))

            val replacementSession = owner.beginSession()
            assertEquals(
                ServeProcessOwner.AwaitResult.RETIRED_STILL_RUNNING,
                owner.awaitCurrent(replacementSession),
            )
            assertTrue(owner.isCurrent(replacementSession))
            assertTrue(retired.forceDestroys.get() >= 1)

            retired.markExited()
            assertEquals(ServeProcessOwner.AwaitResult.READY, owner.awaitCurrent(replacementSession))
            assertTrue(owner.attach(replacementSession, TrackingProcess()))
        }

    @Test
    fun awaitCurrentReportsStaleWhenReplacedWhileWaitingForRetired() =
        runBlocking {
            val owner = ServeProcessOwner(retiredWaitMillis = 5_000)
            val retired = ControllableExitProcess()
            val firstSession = owner.beginSession()
            assertTrue(owner.attach(firstSession, retired))
            val secondSession = owner.beginSession()
            val waiting = async(Dispatchers.Default) { owner.awaitCurrent(secondSession) }
            delay(30)
            assertFalse(waiting.isCompleted)

            val thirdSession = owner.beginSession()

            assertEquals(
                ServeProcessOwner.AwaitResult.STALE,
                withTimeout(1_000) { waiting.await() },
            )
            assertTrue(owner.isCurrent(thirdSession))
        }

    @Test
    fun awaitCurrentIsCancellationAwareWhileWaitingForRetired() =
        runBlocking {
            val owner = ServeProcessOwner(retiredWaitMillis = 10_000)
            val retired = ControllableExitProcess()
            val firstSession = owner.beginSession()
            assertTrue(owner.attach(firstSession, retired))
            val secondSession = owner.beginSession()
            val waiting = async(Dispatchers.Default) { owner.awaitCurrent(secondSession) }
            delay(30)
            assertFalse(waiting.isCompleted)

            withTimeout(1_000) { waiting.cancelAndJoin() }

            assertTrue(waiting.isCancelled)
        }

    @Test
    fun acquireSpawnSerializesAndStaleWaiterDoesNotBlockLatestSession() =
        runBlocking {
            val owner = ServeProcessOwner()
            val firstSession = owner.beginSession()
            assertTrue(owner.acquireSpawn(firstSession))
            val secondSession = owner.beginSession()
            val secondAcquired = CompletableDeferred<Boolean>()
            val secondWaiter =
                launch(Dispatchers.Default) {
                    secondAcquired.complete(owner.acquireSpawn(secondSession))
                }
            delay(30)
            assertFalse(secondAcquired.isCompleted)

            val thirdSession = owner.beginSession()
            owner.releaseSpawn(firstSession)

            assertFalse(withTimeout(1_000) { secondAcquired.await() })
            assertTrue(owner.acquireSpawn(thirdSession))
            owner.releaseSpawn(thirdSession)
            secondWaiter.join()
        }

    @Test
    fun shutdownDestroysActiveAndRetiredProcessesAndDropsRetiredTracking() =
        runBlocking {
            val owner = ServeProcessOwner()
            val retired = ControllableExitProcess()
            val active = ControllableExitProcess()
            val firstSession = owner.beginSession()
            assertTrue(owner.attach(firstSession, retired))
            val secondSession = owner.beginSession()
            assertTrue(owner.attach(secondSession, active))
            assertTrue(retired.destroys.get() >= 1)

            owner.shutdown()

            assertTrue(retired.destroys.get() >= 2)
            assertTrue(active.destroys.get() >= 1)
            assertTrue(owner.awaitRetired(timeoutMillis = 0))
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
