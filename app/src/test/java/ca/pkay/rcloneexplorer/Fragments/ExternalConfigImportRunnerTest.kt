@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Fragments

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ExternalConfigImportRunnerTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun searchRunsAsynchronouslyAndDeliversResultOnCallerDispatcher() =
        runTest {
            val ioDispatcher = StandardTestDispatcher(testScheduler)
            val uri = Uri.parse("content://external/config")
            var searches = 0
            var delivered: Uri? = null
            val runner =
                ExternalConfigImportRunner(
                    searchExternalConfig = {
                        searches++
                        uri
                    },
                    ioDispatcher = ioDispatcher,
                )

            runner.run(this, context, isHostReady = { true }) { delivered = it }

            assertEquals(0, searches)
            assertNull(delivered)
            advanceUntilIdle()
            assertEquals(1, searches)
            assertEquals(uri, delivered)
        }

    @Test
    fun repeatedRequestsWhileSearchIsInFlightAreIgnored() =
        runTest {
            val ioDispatcher = StandardTestDispatcher(testScheduler)
            val searchStarted = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Uri?>()
            val uri = Uri.parse("content://external/config")
            var searches = 0
            var delivered: Uri? = null
            val runner =
                ExternalConfigImportRunner(
                    searchExternalConfig = {
                        searches++
                        searchStarted.complete(Unit)
                        release.await()
                    },
                    ioDispatcher = ioDispatcher,
                )

            runner.run(this, context, isHostReady = { true }) { delivered = it }
            advanceUntilIdle()
            assertTrue(searchStarted.isCompleted)

            runner.run(this, context, isHostReady = { true }) { delivered = it }
            advanceUntilIdle()
            assertEquals(1, searches)

            release.complete(uri)
            advanceUntilIdle()
            assertEquals(uri, delivered)
        }

    @Test
    fun resultIsDroppedWhenHostIsNoLongerReady() =
        runTest {
            val ioDispatcher = StandardTestDispatcher(testScheduler)
            var delivered = false
            val runner =
                ExternalConfigImportRunner(
                    searchExternalConfig = { Uri.parse("content://external/config") },
                    ioDispatcher = ioDispatcher,
                )

            runner.run(this, context, isHostReady = { false }) { delivered = true }
            advanceUntilIdle()

            assertFalse(delivered)
        }

    @Test
    fun resultIsDroppedWhenSearchReturnsNullAndHostIsNotReady() =
        runTest {
            val ioDispatcher = StandardTestDispatcher(testScheduler)
            var delivered = false
            val runner =
                ExternalConfigImportRunner(
                    searchExternalConfig = { null },
                    ioDispatcher = ioDispatcher,
                )

            runner.run(this, context, isHostReady = { false }) { delivered = true }
            advanceUntilIdle()

            assertFalse(delivered)
        }

    @Test
    fun searchFailureFallsBackToNoExternalConfig() =
        runTest {
            val ioDispatcher = StandardTestDispatcher(testScheduler)
            val sentinel = Uri.parse("content://external/config")
            var delivered: Uri? = sentinel
            var deliveries = 0
            val runner =
                ExternalConfigImportRunner(
                    searchExternalConfig = { error("unable to inspect config") },
                    ioDispatcher = ioDispatcher,
                )

            runner.run(
                scope = this,
                appContext = context,
                isHostReady = { true },
                onResult = {
                    deliveries++
                    delivered = it
                },
            )
            advanceUntilIdle()

            assertEquals(1, deliveries)
            assertNull(delivered)
        }

    @Test
    fun scopeCancellationDuringSearchDropsResult() =
        runTest {
            val ioDispatcher = StandardTestDispatcher(testScheduler)
            val searchStarted = CompletableDeferred<Unit>()
            val searchCancelled = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Uri?>()
            val runner =
                ExternalConfigImportRunner(
                    searchExternalConfig = {
                        searchStarted.complete(Unit)
                        try {
                            release.await()
                        } catch (cancellation: CancellationException) {
                            searchCancelled.complete(Unit)
                            throw cancellation
                        }
                    },
                    ioDispatcher = ioDispatcher,
                )
            val ownerJob = Job()
            val ownerScope = CoroutineScope(ioDispatcher + ownerJob)
            var delivered = false

            runner.run(
                scope = ownerScope,
                appContext = context,
                isHostReady = { true },
                onResult = { delivered = true },
            )
            advanceUntilIdle()
            assertTrue(searchStarted.isCompleted)

            ownerJob.cancel()
            advanceUntilIdle()

            assertTrue(searchCancelled.isCompleted)
            assertFalse(delivered)
        }
}
