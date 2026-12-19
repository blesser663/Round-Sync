package ca.pkay.rcloneexplorer.sharing

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SharePreflightControllerTest {
    private fun operations(
        load: suspend () -> SharePreflightResult,
        events: MutableList<String>,
        canDeliver: () -> Boolean,
        isHostDead: () -> Boolean = { false },
    ): SharePreflightOperations =
        SharePreflightOperations(
            load = load,
            isHostDead = isHostDead,
            canDeliver = canDeliver,
            onLoadingChanged = { loading -> events.add("loading:$loading") },
            onReady = { events.add("ready") },
            onNotConfigured = { events.add("not-configured") },
            onFailure = { events.add("failure") },
            onLoadError = { error -> events.add("error:${error.message}") },
        )

    @Test
    fun defersResultUntilLifecycleCanDeliverThenDeliversOnce() =
        runTest {
            var canDeliver = false
            val events = mutableListOf<String>()
            val controller =
                SharePreflightController(
                    this,
                    operations(
                        load = { SharePreflightResult.Ready },
                        events = events,
                        canDeliver = { canDeliver },
                    ),
                )

            controller.start()
            assertEquals(listOf("loading:true"), events)
            runCurrent()
            assertEquals(listOf("loading:true"), events)

            canDeliver = true
            controller.deliverPendingResult()
            controller.deliverPendingResult()

            assertEquals(listOf("loading:true", "loading:false", "ready"), events)
            assertTrue(controller.isReady)
        }

    @Test
    fun notConfiguredResultClearsLoadingAndNotifiesHost() =
        runTest {
            val events = mutableListOf<String>()
            val controller =
                SharePreflightController(
                    this,
                    operations(
                        load = { SharePreflightResult.NotConfigured },
                        events = events,
                        canDeliver = { true },
                    ),
                )

            controller.start()
            runCurrent()

            assertEquals(listOf("loading:true", "loading:false", "not-configured"), events)
            assertFalse(controller.isReady)
        }

    @Test
    fun newStartIgnoresStaleResultThatCompletesDespiteCancellation() =
        runTest {
            var canDeliver = false
            val events = mutableListOf<String>()
            val secondGate = CompletableDeferred<SharePreflightResult>()
            var firstContinuation: Continuation<SharePreflightResult>? = null
            var firstReturned = false
            var calls = 0
            val controller =
                SharePreflightController(
                    this,
                    operations(
                        load = {
                            calls++
                            if (calls == 1) {
                                // Model a loader that finishes without honoring cancellation,
                                // so only the generation guard can reject its result.
                                val result =
                                    suspendCoroutine<SharePreflightResult> { continuation ->
                                        firstContinuation = continuation
                                    }
                                firstReturned = true
                                result
                            } else {
                                secondGate.await()
                            }
                        },
                        events = events,
                        canDeliver = { canDeliver },
                    ),
                )

            controller.start()
            runCurrent()
            controller.start()
            runCurrent()

            firstContinuation!!.resume(SharePreflightResult.Ready)
            runCurrent()
            assertTrue("Stale loader must finish to exercise the generation guard", firstReturned)
            assertFalse(controller.isReady)
            assertEquals(listOf("loading:true", "loading:true"), events)

            canDeliver = true
            controller.deliverPendingResult()
            assertFalse("Stale result must not be pending for later delivery", controller.isReady)
            assertEquals(listOf("loading:true", "loading:true"), events)

            secondGate.complete(SharePreflightResult.Failure)
            runCurrent()

            assertEquals(
                listOf("loading:true", "loading:true", "loading:false", "failure"),
                events,
            )
            assertFalse(controller.isReady)
        }

    @Test
    fun loaderExceptionLogsAndDeliversFailure() =
        runTest {
            val events = mutableListOf<String>()
            val controller =
                SharePreflightController(
                    this,
                    operations(
                        load = { throw IllegalStateException("boom") },
                        events = events,
                        canDeliver = { true },
                    ),
                )

            controller.start()
            runCurrent()

            assertEquals(
                listOf("loading:true", "error:boom", "loading:false", "failure"),
                events,
            )
        }

    @Test
    fun destroyIgnoresInFlightResultAndClearsPendingDelivery() =
        runTest {
            val events = mutableListOf<String>()
            val gate = CompletableDeferred<SharePreflightResult>()
            var canDeliver = false
            val controller =
                SharePreflightController(
                    this,
                    operations(
                        load = { withContext(NonCancellable) { gate.await() } },
                        events = events,
                        canDeliver = { canDeliver },
                    ),
                )

            controller.start()
            runCurrent()
            controller.onDestroy()
            canDeliver = true
            gate.complete(SharePreflightResult.Ready)
            runCurrent()
            controller.deliverPendingResult()

            assertEquals(listOf("loading:true"), events)
            assertFalse(controller.isReady)
        }

    @Test
    fun restoreReadyNotifiesHostAndClearsLoading() {
        val events = mutableListOf<String>()
        val controller =
            SharePreflightController(
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
                operations(
                    load = { SharePreflightResult.Ready },
                    events = events,
                    canDeliver = { true },
                ),
            )

        controller.restoreReady()

        assertEquals(listOf("loading:false", "ready"), events)
        assertTrue(controller.isReady)
    }
}
