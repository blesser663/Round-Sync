package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncWorkerCancellationTest {
    @Test
    fun cancellationReportsCancellationRunsCleanupAndRethrows() =
        runBlocking {
            var cancellationReported = false
            var failureReported = false
            var cleanedUp = false

            val failure =
                runCatching {
                    runSyncWorkerAttempt(
                        onCancellation = { cancellationReported = true },
                        onFailure = { failureReported = true },
                        onFinally = { cleanedUp = true },
                        block = { throw CancellationException("worker stopped") },
                    )
                }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            assertTrue(cancellationReported)
            assertTrue(cleanedUp)
            assertFalse(failureReported)
        }

    @Test
    fun ordinaryFailureIsReportedAndCleanupRuns() =
        runBlocking {
            var cancellationReported = false
            var reported: Exception? = null
            var cleanedUp = false

            runSyncWorkerAttempt(
                onCancellation = { cancellationReported = true },
                onFailure = { reported = it },
                onFinally = { cleanedUp = true },
                block = { throw IllegalStateException("boom") },
            )

            assertTrue(reported is IllegalStateException)
            assertTrue(cleanedUp)
            assertFalse(cancellationReported)
        }
}
