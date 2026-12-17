package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.ListenableWorker
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.Services.TriggerWorkKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TriggerWorkerTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun resetGeneration() {
        ConfigurationGeneration.resetForTest(context)
    }

    @After
    fun clearGeneration() {
        ConfigurationGeneration.resetForTest(context)
    }

    private fun input(
        id: Long? = 42L,
        kind: String? = null,
        generation: Long? = null,
    ): Data =
        Data
            .Builder()
            .apply {
                if (id != null) putLong(TriggerWorker.TRIGGER_ID, id)
                if (kind != null) putString(TriggerService.WORK_KIND, kind)
                if (generation != null) putLong(TriggerWorker.CONFIG_GENERATION, generation)
            }.build()

    @Test
    fun dispatchPassesDeliveredScheduleKind() =
        runBlocking {
            val calls = mutableListOf<Pair<Long, TriggerWorkKind?>>()
            val result =
                TriggerWorker.dispatch(
                    input(kind = TriggerWorkKind.SCHEDULE.name),
                ) { id, kind -> calls += id to kind }

            assertTrue(result is ListenableWorker.Result.Success)
            assertEquals(listOf(42L to TriggerWorkKind.SCHEDULE), calls)
        }

    @Test
    fun dispatchPassesDeliveredIntervalKind() =
        runBlocking {
            val calls = mutableListOf<Pair<Long, TriggerWorkKind?>>()
            val result =
                TriggerWorker.dispatch(
                    input(id = 7L, kind = TriggerWorkKind.INTERVAL.name),
                ) { id, kind -> calls += id to kind }

            assertTrue(result is ListenableWorker.Result.Success)
            assertEquals(listOf(7L to TriggerWorkKind.INTERVAL), calls)
        }

    @Test
    fun dispatchFallsBackToNullForMissingMalformedOrUnknownKind() =
        runBlocking {
            for (raw in listOf(null, "", "schedule", "UNKNOWN", "INTERVAL ")) {
                val calls = mutableListOf<Pair<Long, TriggerWorkKind?>>()
                val result = TriggerWorker.dispatch(input(kind = raw)) { id, kind -> calls += id to kind }

                assertTrue(
                    "Raw kind $raw should still complete successfully",
                    result is ListenableWorker.Result.Success,
                )
                assertEquals(
                    "Raw kind $raw should use the null fallback without failing",
                    listOf(42L to null),
                    calls,
                )
            }
        }

    @Test
    fun dispatchFailsWithoutRunningTriggerWhenIdMissingOrInvalid() =
        runBlocking {
            for (id in listOf(null, -1L)) {
                var called = false
                val result = TriggerWorker.dispatch(input(id = id)) { _, _ -> called = true }

                assertTrue(result is ListenableWorker.Result.Failure)
                assertTrue("Invalid id $id must not run trigger work", !called)
            }
        }

    @Test
    fun dispatchRejectsStaleGenerationAndLegacyRequestAfterRestoreWithoutRunningTrigger() =
        runBlocking {
            for (staleInput in listOf(input(generation = 0L), input(generation = null))) {
                var called = false
                val result =
                    TriggerWorker.dispatch(
                        inputData = staleInput,
                        currentGeneration = 1L,
                    ) { _, _ -> called = true }

                assertTrue(result is ListenableWorker.Result.Failure)
                assertTrue("Stale generation must not run trigger work", !called)
            }
        }

    @Test
    fun dispatchAcceptsCurrentAndLegacyGenerationBeforeFirstRestore() =
        runBlocking {
            for ((request, current) in listOf(input(generation = null) to 0L, input(generation = 2L) to 2L)) {
                val calls = mutableListOf<Long>()
                val result =
                    TriggerWorker.dispatch(
                        inputData = request,
                        currentGeneration = current,
                    ) { id, _ -> calls += id }

                assertTrue(result is ListenableWorker.Result.Success)
                assertEquals(listOf(42L), calls)
            }
        }
}
