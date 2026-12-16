package ca.pkay.rcloneexplorer.config

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConfigurationImportWorkCoordinatorTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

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
    fun triggerReconciliationFailureDoesNotEscapeCoordinator() =
        runBlocking {
            var syncCancelled = false
            val coordinator =
                ConfigurationImportWorkCoordinator(
                    cancelSyncWork = { syncCancelled = true },
                    reconcileTriggers = { _, _ -> throw IllegalStateException("scheduler unavailable") },
                )

            coordinator.afterSuccessfulImport(context, emptyList())

            assertTrue(syncCancelled)
        }
}
