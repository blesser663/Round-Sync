@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteConfigSubmissionGateTest {
    @Test
    fun duplicateSubmissionsWhileActiveAreRejected() =
        runTest {
            val gate = RemoteConfigSubmissionGate()
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var onStartCalls = 0
            var blockRuns = 0

            val firstAccepted =
                gate.submit(
                    scope = this,
                    onStart = { onStartCalls++ },
                ) {
                    blockRuns++
                    started.complete(Unit)
                    release.await()
                }
            runCurrent()

            assertTrue(firstAccepted)
            assertTrue(started.isCompleted)
            assertTrue(gate.isSubmitting())
            assertEquals(1, onStartCalls)
            assertEquals(1, blockRuns)

            val duplicateAccepted =
                gate.submit(
                    scope = this,
                    onStart = { onStartCalls++ },
                ) {
                    blockRuns++
                }
            runCurrent()

            assertFalse(duplicateAccepted)
            assertEquals(1, onStartCalls)
            assertEquals(1, blockRuns)

            release.complete(Unit)
            advanceUntilIdle()

            assertFalse(gate.isSubmitting())
            assertTrue(
                gate.submit(scope = this) {
                    blockRuns++
                },
            )
            advanceUntilIdle()
            assertEquals(2, blockRuns)
            assertFalse(gate.isSubmitting())
        }

    @Test
    fun cancelCancelsActiveSubmissionAndAllowsRetry() =
        runTest {
            val gate = RemoteConfigSubmissionGate()
            val started = CompletableDeferred<Unit>()
            var cancelled = false

            assertTrue(
                gate.submit(scope = this) {
                    try {
                        started.complete(Unit)
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                },
            )
            runCurrent()
            assertTrue(started.isCompleted)
            assertTrue(gate.isSubmitting())

            gate.cancel()
            advanceUntilIdle()

            assertTrue(cancelled)
            assertFalse(gate.isSubmitting())

            var retried = false
            assertTrue(
                gate.submit(scope = this) {
                    retried = true
                },
            )
            advanceUntilIdle()
            assertTrue(retried)
            assertFalse(gate.isSubmitting())
        }

    @Test
    fun cancelThenImmediateResubmitKeepsNewSubmissionActive() =
        runTest {
            val gate = RemoteConfigSubmissionGate()
            val oldStarted = CompletableDeferred<Unit>()
            var oldCancelled = false

            assertTrue(
                gate.submit(scope = this) {
                    try {
                        oldStarted.complete(Unit)
                        awaitCancellation()
                    } finally {
                        oldCancelled = true
                    }
                },
            )
            runCurrent()
            assertTrue(oldStarted.isCompleted)

            gate.cancel()
            val newStarted = CompletableDeferred<Unit>()
            var newCancelled = false
            assertTrue(
                gate.submit(scope = this) {
                    try {
                        newStarted.complete(Unit)
                        awaitCancellation()
                    } finally {
                        newCancelled = true
                    }
                },
            )
            runCurrent()

            assertTrue(oldCancelled)
            assertFalse(newCancelled)
            assertTrue(newStarted.isCompleted)
            assertTrue(gate.isSubmitting())

            var duplicateRan = false
            assertFalse(
                gate.submit(scope = this) {
                    duplicateRan = true
                },
            )
            advanceUntilIdle()
            assertFalse(duplicateRan)
            assertTrue(gate.isSubmitting())

            gate.cancel()
            advanceUntilIdle()
            assertTrue(newCancelled)
            assertFalse(gate.isSubmitting())
        }

    @Test
    fun alreadyCancelledScopeIsRejectedWithoutStartingOrMarkingSubmission() =
        runTest {
            val gate = RemoteConfigSubmissionGate()
            val cancelledScope =
                CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { it.cancel() }
            var onStartCalls = 0
            var blockRuns = 0

            val accepted =
                gate.submit(
                    scope = cancelledScope,
                    onStart = { onStartCalls++ },
                ) {
                    blockRuns++
                }
            advanceUntilIdle()

            assertFalse(accepted)
            assertEquals(0, onStartCalls)
            assertEquals(0, blockRuns)
            assertFalse(gate.isSubmitting())

            assertTrue(
                gate.submit(
                    scope = this,
                    onStart = { onStartCalls++ },
                ) {
                    blockRuns++
                },
            )
            advanceUntilIdle()
            assertEquals(1, onStartCalls)
            assertEquals(1, blockRuns)
            assertFalse(gate.isSubmitting())
        }

    @Test
    fun immediateBlockOnUnconfinedDispatcherIsAcceptedAndClearsGate() {
        val gate = RemoteConfigSubmissionGate()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var onStartCalls = 0
        var blockRuns = 0

        val accepted =
            gate.submit(
                scope = scope,
                onStart = { onStartCalls++ },
            ) {
                blockRuns++
            }

        assertTrue(accepted)
        assertEquals(1, onStartCalls)
        assertEquals(1, blockRuns)
        assertFalse(gate.isSubmitting())
        assertTrue(
            gate.submit(
                scope = scope,
                onStart = { onStartCalls++ },
            ) {
                blockRuns++
            },
        )
        assertEquals(2, onStartCalls)
        assertEquals(2, blockRuns)
        assertFalse(gate.isSubmitting())
    }

    @Test
    fun synchronousFailureClearsGate() =
        runTest {
            val gate = RemoteConfigSubmissionGate()
            val failures = mutableListOf<Throwable>()
            val scope =
                CoroutineScope(
                    SupervisorJob() +
                        StandardTestDispatcher(testScheduler) +
                        CoroutineExceptionHandler { _, throwable -> failures += throwable },
                )
            var attempts = 0

            assertTrue(
                gate.submit(scope = scope) {
                    attempts++
                    error("native failure")
                },
            )
            advanceUntilIdle()

            assertEquals(1, failures.size)
            assertFalse(gate.isSubmitting())
            assertTrue(
                gate.submit(scope = scope) {
                    attempts++
                },
            )
            advanceUntilIdle()
            assertEquals(2, attempts)
            assertFalse(gate.isSubmitting())
        }
}
