package ca.pkay.rcloneexplorer.config

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConfigurationImportWorkCoordinatorTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        ConfigurationGeneration.resetForTest(context)
    }

    @After
    fun tearDown() {
        ConfigurationGeneration.resetForTest(context)
    }

    @Test
    fun cancelsAllSyncWorkAndReconcilesTriggersAfterSuccessfulImport() =
        runBlocking {
            var syncCancelled = false
            var reconciledIds: Collection<Long>? = null
            val coordinator =
                ConfigurationImportWorkCoordinator(
                    cancelSyncWork = { target ->
                        assertEquals(context, target)
                        syncCancelled = true
                    },
                    reconcileTriggers = { target, previousTriggerIds ->
                        assertEquals(context, target)
                        reconciledIds = previousTriggerIds
                    },
                )

            coordinator.afterSuccessfulImport(context, listOf(7L, 9L))

            assertTrue(syncCancelled)
            assertEquals(listOf(7L, 9L), reconciledIds)
        }

    @Test
    fun syncCancellationFailureStillReconcilesTriggers() =
        runBlocking {
            var reconciledIds: Collection<Long>? = null
            val coordinator =
                ConfigurationImportWorkCoordinator(
                    cancelSyncWork = { throw IllegalStateException("WorkManager unavailable") },
                    reconcileTriggers = { _, previousTriggerIds ->
                        reconciledIds = previousTriggerIds
                    },
                )

            coordinator.afterSuccessfulImport(context, listOf(4L))

            assertEquals(listOf(4L), reconciledIds)
        }

    @Test
    fun triggerReconciliationFailureDoesNotEscapeCoordinatorAndKeepsPendingMarker() =
        runBlocking {
            var syncCancelled = false
            ConfigurationGeneration.markReconciliationPending(context)
            val coordinator =
                ConfigurationImportWorkCoordinator(
                    cancelSyncWork = { syncCancelled = true },
                    reconcileTriggers = { _, _ -> throw IllegalStateException("scheduler unavailable") },
                )

            coordinator.afterSuccessfulImport(context, emptyList())

            assertTrue(syncCancelled)
            assertTrue(ConfigurationGeneration.isReconciliationPending(context))
        }

    @Test
    fun successfulTriggerReconciliationClearsPendingMarker() =
        runBlocking {
            ConfigurationGeneration.markReconciliationPending(context)
            val coordinator =
                ConfigurationImportWorkCoordinator(
                    cancelSyncWork = { },
                    reconcileTriggers = { _, _ -> },
                )

            coordinator.afterSuccessfulImport(context, emptyList())

            assertFalse(ConfigurationGeneration.isReconciliationPending(context))
        }
}
