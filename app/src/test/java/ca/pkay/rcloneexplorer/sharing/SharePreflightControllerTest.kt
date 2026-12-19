package ca.pkay.rcloneexplorer.sharing

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun newStartIgnoresStaleResultFromPreviousGeneration() =
        runTest {
            var canDeliver = false
            val events = mutableListOf<String>()
            val gate = CompletableDeferred<SharePreflightResult>()
            var calls = 0
            val controller =
                SharePreflightController(
                    this,
                    operations(
                        load = {
                            calls++
                            if (calls == 1) gate.await() else SharePreflightResult.Failure
                        },
                        events = events,
                        canDeliver = { canDeliver },
                    ),
                )

            controller.start()
            runCurrent()
            controller.start()
            runCurrent()
            gate.complete(SharePreflightResult.Ready)
            runCurrent()
            canDeliver = true
            controller.deliverPendingResult()

            assertEquals(
                listOf("loading:true", "loading:true", "loading:false", "failure"),
                events,
            )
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
                        load = { gate.await() },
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
