package ca.pkay.rcloneexplorer.ui.explorer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExplorerContentJobsTest {
    @Test
    fun launchesCaptureTheirOwnGenerationAndCancellationAdvancesIt() =
        runTest {
            val jobs = ExplorerContentJobs()
            val navigationStarted = mutableListOf<Long>()
            val searchStarted = mutableListOf<Long>()
            val sortStarted = mutableListOf<Long>()
            val gate = CompletableDeferred<Unit>()
            var navigationCancelled = false

            jobs.launchNavigation(this) { generation ->
                navigationStarted += generation
                try {
                    gate.await()
                } finally {
                    navigationCancelled = true
                }
            }
            jobs.launchSearch(this) { generation ->
                searchStarted += generation
            }
            jobs.launchSort(this) { generation ->
                sortStarted += generation
            }
            runCurrent()
            assertEquals(listOf(0L), navigationStarted)
            assertEquals(listOf(0L), searchStarted)
            assertEquals(listOf(0L), sortStarted)

            jobs.cancelNavigation()
            runCurrent()
            assertTrue(navigationCancelled)
            assertEquals(1L, jobs.navigationGeneration)
            assertEquals(0L, jobs.searchGeneration)
            assertEquals(0L, jobs.sortGeneration)

            jobs.cancelSearch()
            assertEquals(1L, jobs.searchGeneration)
            assertEquals(0L, jobs.sortGeneration)
            jobs.cancelSort()
            assertEquals(1L, jobs.sortGeneration)
        }

    @Test
    fun cancelAllAdvancesEveryGenerationEvenWithoutActiveJobs() =
        runTest {
            val jobs = ExplorerContentJobs()
            jobs.cancelAll()
            assertEquals(1L, jobs.navigationGeneration)
            assertEquals(1L, jobs.searchGeneration)
            assertEquals(1L, jobs.sortGeneration)

            val started = mutableListOf<Long>()
            jobs.launchSort(this) { generation -> started += generation }
            runCurrent()
            assertEquals(listOf(1L), started)
        }
}
