@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Database

import android.content.Context
import android.content.ContextWrapper
import ca.pkay.rcloneexplorer.Database.json.Exporter
import ca.pkay.rcloneexplorer.Database.json.Importer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class ConfigurationGenerationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
        ConfigurationGeneration.resetForTest(context)
    }

    @After
    fun tearDown() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
        ConfigurationGeneration.resetForTest(context)
    }

    private fun backupJson(
        taskTitle: String = "Task",
        triggerId: Long = 5L,
    ): String =
        """{"tasks":[{"id":5,"name":"$taskTitle"}],""" +
            """"trigger":[{"id":$triggerId,"title":"Trigger","enabled":true,"target":5}],"filters":[]}"""

    @Test
    fun successfulImportAdvancesDurableGenerationAcrossDatabaseAndPreferencesReset() =
        runBlocking(Dispatchers.IO) {
            assertEquals(0L, ConfigurationGeneration.current(context))

            Importer.importJson(backupJson(), context)

            assertEquals(1L, ConfigurationGeneration.current(context))
            // The generation lives outside the database and default preference
            // backup/restore data, so both can be replaced without resetting it.
            AppDatabase.clearInstanceForTest()
            context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
            context
                .getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
            val recreatedContext = ContextWrapper(context)
            assertEquals(1L, ConfigurationGeneration.current(recreatedContext))

            // Backup JSON compatibility is preserved: no metadata key is added.
            val exported = JSONObject(Exporter.create(context))
            assertEquals(setOf("tasks", "trigger", "filters"), exported.keys().asSequence().toSet())
        }

    @Test
    fun legacyRequestGenerationDefaultsToZeroAndBecomesStaleAfterFirstImport() =
        runBlocking(Dispatchers.IO) {
            assertTrue(ConfigurationGeneration.isCurrent(context, null))
            assertTrue(ConfigurationGeneration.isCurrent(context, 0L))
            assertEquals(0L, ConfigurationGeneration.requestedGeneration(null))

            Importer.importJson(backupJson(), context)

            assertFalse(ConfigurationGeneration.isCurrent(context, null))
            assertFalse(ConfigurationGeneration.isCurrent(context, 0L))
            assertTrue(ConfigurationGeneration.isCurrent(context, 1L))
        }

    @Test
    fun failedImportsDoNotAdvanceGenerationOrChangeDatabase() =
        runBlocking(Dispatchers.IO) {
            val initial = backupJson("Original")
            Importer.importJson(initial, context)
            assertEquals(1L, ConfigurationGeneration.current(context))

            val invalidJson =
                listOf(
                    "not-json",
                    """{"tasks":[],"trigger":[]}""",
                    """{"tasks":[{"id":1,"filterId":99}],"trigger":[],"filters":[]}""",
                )
            for (json in invalidJson) {
                assertTrue(runCatching { Importer.importJson(json, context) }.isFailure)
                assertEquals(1L, ConfigurationGeneration.current(context))
                DatabaseHandler(context).use { db ->
                    assertEquals("Original", db.getTask(5L)!!.title)
                }
            }
        }

    @Test
    fun rollbackImportRestoresSnapshotWithoutAdvancingGeneration() =
        runBlocking(Dispatchers.IO) {
            Importer.importJson(backupJson("First", triggerId = 5L), context)
            val afterFirst = ConfigurationGeneration.current(context)
            val firstBackup = Exporter.create(context)
            Importer.importJson(backupJson("Second", triggerId = 6L), context)
            val afterSecond = ConfigurationGeneration.current(context)
            assertEquals(afterFirst + 1, afterSecond)

            Importer.importJsonForRollback(firstBackup, context)

            assertEquals(afterSecond, ConfigurationGeneration.current(context))
            DatabaseHandler(context).use { db ->
                assertEquals("First", db.getTask(5L)!!.title)
                assertEquals(5L, db.getTrigger(5L)!!.id)
            }
        }

    @Test
    fun capturedGenerationCanBeRestoredAfterRollback() {
        repeat(3) { ConfigurationGeneration.advance(context) }
        assertEquals(3L, ConfigurationGeneration.current(context))

        ConfigurationGeneration.restore(context, 1L)

        assertEquals(1L, ConfigurationGeneration.current(context))
        assertTrue(ConfigurationGeneration.isCurrent(context, 1L))
        assertFalse(ConfigurationGeneration.isCurrent(context, 3L))
    }

    @Test
    fun beginImportKeepsOldGenerationUntilCompleteImportCommitsAtomically() {
        val target = ConfigurationGeneration.beginImport(context, previousGeneration = 0L)

        assertEquals(1L, target)
        assertEquals(0L, ConfigurationGeneration.current(context))
        assertEquals(1L, pendingGeneration())
        assertTrue(ConfigurationGeneration.isCurrent(context, 0L))

        assertEquals(1L, ConfigurationGeneration.completeImport(context))
        assertEquals(1L, ConfigurationGeneration.current(context))
        assertNull(pendingGeneration())
        assertTrue(ConfigurationGeneration.isCurrent(context, 1L))
        assertFalse(ConfigurationGeneration.isCurrent(context, 0L))
    }

    @Test
    fun processRestartRecoveryAdvancesPendingMarkerOnceAndRejectsStaleRequests() {
        val prefs =
            context.getSharedPreferences(ConfigurationGeneration.PREFERENCES_NAME, Context.MODE_PRIVATE)
        prefs
            .edit()
            .putLong(ConfigurationGeneration.KEY_GENERATION, 2L)
            .putLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 3L)
            .commit()

        assertEquals(3L, ConfigurationGeneration.recoverPending(context))
        assertEquals(3L, ConfigurationGeneration.current(context))
        assertNull(pendingGeneration())
        assertFalse(ConfigurationGeneration.isCurrent(context, 2L))
        assertFalse(ConfigurationGeneration.isCurrent(context, null))
        assertTrue(ConfigurationGeneration.isCurrent(context, 3L))

        // Recovery is idempotent and does not advance a second time.
        assertEquals(3L, ConfigurationGeneration.recoverPending(context))
        assertEquals(3L, ConfigurationGeneration.current(context))
    }

    @Test
    fun plainGenerationReadDoesNotRecoverPendingMarkerBeforeExplicitRecovery() {
        val prefs =
            context.getSharedPreferences(ConfigurationGeneration.PREFERENCES_NAME, Context.MODE_PRIVATE)
        prefs
            .edit()
            .putLong(ConfigurationGeneration.KEY_GENERATION, 0L)
            .putLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 1L)
            .commit()

        // During an import (or crash simulation) the old generation remains visible
        // until recovery or commit explicitly advances it.
        assertEquals(0L, ConfigurationGeneration.current(context))
        assertTrue(ConfigurationGeneration.isCurrent(context, 0L))
        assertEquals(1L, pendingGeneration())

        assertEquals(1L, ConfigurationGeneration.recoverPending(context))
        assertEquals(1L, ConfigurationGeneration.current(context))
        assertNull(pendingGeneration())
        assertFalse(ConfigurationGeneration.isCurrent(context, 0L))
        assertTrue(ConfigurationGeneration.isCurrent(context, 1L))
    }

    @Test
    fun recoverPendingIfPresentReportsOnlyTheTransitionThatClearedTheMarker() {
        assertNull(ConfigurationGeneration.recoverPendingIfPresent(context))
        val prefs =
            context.getSharedPreferences(ConfigurationGeneration.PREFERENCES_NAME, Context.MODE_PRIVATE)
        prefs
            .edit()
            .putLong(ConfigurationGeneration.KEY_GENERATION, 2L)
            .putLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 3L)
            .commit()

        assertEquals(3L, ConfigurationGeneration.recoverPendingIfPresent(context))
        assertEquals(3L, ConfigurationGeneration.current(context))
        assertNull(pendingGeneration())
        assertNull(ConfigurationGeneration.recoverPendingIfPresent(context))
    }

    @Test
    fun restoreClearsPendingMarkerAndRestoresPreviousGeneration() {
        ConfigurationGeneration.beginImport(context, previousGeneration = 0L)

        ConfigurationGeneration.restore(context, 0L)

        assertEquals(0L, ConfigurationGeneration.current(context))
        assertNull(pendingGeneration())
        assertTrue(ConfigurationGeneration.isCurrent(context, 0L))
    }

    @Test
    fun completeImportMarksReconciliationPendingUntilClearedExplicitly() {
        ConfigurationGeneration.completeImport(context)

        assertTrue(ConfigurationGeneration.isReconciliationPending(context))
        // Idempotent reads do not clear the marker.
        assertTrue(ConfigurationGeneration.isReconciliationPending(context))

        ConfigurationGeneration.clearReconciliationPending(context)

        assertFalse(ConfigurationGeneration.isReconciliationPending(context))
        // Clearing an already cleared marker is a no-op.
        ConfigurationGeneration.clearReconciliationPending(context)
        assertFalse(ConfigurationGeneration.isReconciliationPending(context))
    }

    @Test
    fun pendingRecoveryDurablyMarksReconciliationPendingBeforeCallerCanFail() {
        val prefs =
            context.getSharedPreferences(ConfigurationGeneration.PREFERENCES_NAME, Context.MODE_PRIVATE)
        prefs
            .edit()
            .putLong(ConfigurationGeneration.KEY_GENERATION, 2L)
            .putLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 3L)
            .commit()

        assertEquals(3L, ConfigurationGeneration.recoverPendingIfPresent(context))

        assertTrue(ConfigurationGeneration.isReconciliationPending(context))
        // A second idempotent recovery read must not disturb the durable marker.
        assertNull(ConfigurationGeneration.recoverPendingIfPresent(context))
        assertTrue(ConfigurationGeneration.isReconciliationPending(context))

        ConfigurationGeneration.clearReconciliationPending(context)
        assertFalse(ConfigurationGeneration.isReconciliationPending(context))
    }

    private fun pendingGeneration(): Long? {
        val prefs =
            context.getSharedPreferences(ConfigurationGeneration.PREFERENCES_NAME, Context.MODE_PRIVATE)
        return if (prefs.contains(ConfigurationGeneration.KEY_PENDING_GENERATION)) {
            prefs.getLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 0L)
        } else {
            null
        }
    }
}
