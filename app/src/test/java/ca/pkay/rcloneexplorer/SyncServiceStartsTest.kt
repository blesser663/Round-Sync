package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Services.SyncServiceStarts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncServiceStartsTest {
    @Test
    fun fasterSecondRequestCannotStopTheFirst() =
        runTest {
            val stops = mutableListOf<Int>()
            val starts = SyncServiceStarts { stops.add(it) }
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val first =
                launch {
                    starts.handle(1) {
                        entered.complete(Unit)
                        release.await()
                    }
                }
            entered.await()
            starts.handle(2) {}
            assertTrue(stops.isEmpty())
            release.complete(Unit)
            first.join()
            assertEquals(listOf(2), stops)
        }

    @Test
    fun failedRequestDoesNotKeepServiceAlive() =
        runTest {
            val stops = mutableListOf<Int>()
            val starts = SyncServiceStarts { stops.add(it) }
            val failure = runCatching { starts.handle(1) { error("lookup failed") } }
            assertTrue(failure.isFailure)
            starts.handle(2) {}
            assertEquals(listOf(1, 2), stops)
        }

    @Test
    fun latestStopIdIsUnavailableWhileANewerStartIsPending() {
        val stops = mutableListOf<Int>()
        val starts = SyncServiceStarts { stops.add(it) }
        starts.started(1)
        starts.finished()
        assertEquals(1, starts.latestStopIdIfIdle())

        starts.started(2)
        assertNull(starts.latestStopIdIfIdle())
        starts.finished()
        assertEquals(2, starts.latestStopIdIfIdle())
        assertEquals(listOf(1, 2), stops)
    }

    @Test
    fun latestStopIdIncludesPendingNewerStart() {
        val stops = mutableListOf<Int>()
        val starts = SyncServiceStarts { stops.add(it) }
        starts.started(1)
        starts.finished()
        assertEquals(1, starts.latestStopId())

        starts.started(2)
        assertEquals(2, starts.latestStopId())
        assertNull(starts.latestStopIdIfIdle())
        starts.finished()
    }

    @Test
    fun startRegisteredBeforeLaunchPreventsEarlierCompletionFromStoppingService() {
        val stops = mutableListOf<Int>()
        val starts = SyncServiceStarts { stops.add(it) }
        starts.started(1)
        starts.started(2)

        starts.finished()
        assertTrue(stops.isEmpty())

        starts.finished()
        assertEquals(listOf(2), stops)
    }
}
