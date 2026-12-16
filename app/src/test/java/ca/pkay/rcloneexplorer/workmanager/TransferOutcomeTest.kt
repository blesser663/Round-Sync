package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferOutcomeTest {
    @Test fun allOperationsRequireCleanExit() {
        for (type in Type.values()) {
            for (exit in listOf(0, 1, 6, null)) {
                val result =
                    TransferOutcome.execute(type, { false }) {
                        assertEquals(type, it)
                        exit
                    }
                assertEquals(if (exit == 0) TransferOutcome.SUCCESS else TransferOutcome.FAILED, result)
            }
        }
    }

    @Test
    fun coroutineCancellationPropagatesInsteadOfReportingTransferOutcome() =
        runTest {
            var cancellationPropagated = false
            val started = CompletableDeferred<Unit>()
            val job =
                launch {
                    try {
                        TransferOutcome.execute(Type.UPLOAD, { false }) {
                            started.complete(Unit)
                            awaitCancellation()
                        }
                    } catch (e: CancellationException) {
                        cancellationPropagated = true
                        throw e
                    }
                }
            started.await()
            job.cancel()
            job.join()
            assertTrue(cancellationPropagated)
        }

    @Test fun stopWinsEvenIfProcessExitsCleanly() {
        var stopped = false
        assertEquals(
            TransferOutcome.CANCELLED,
            TransferOutcome.execute(Type.MOVE, { stopped }) {
                stopped = true
                0
            },
        )
        assertEquals(
            TransferOutcome.CANCELLED,
            TransferOutcome.execute(Type.DELETE, { true }) {
                throw AssertionError("started after cancellation")
            },
        )
        assertEquals(
            TransferOutcome.FAILED,
            TransferOutcome.execute(Type.UPLOAD, { false }) {
                throw java.io.IOException()
            },
        )
    }
}
