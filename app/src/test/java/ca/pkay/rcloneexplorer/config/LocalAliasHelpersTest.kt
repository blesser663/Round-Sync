package ca.pkay.rcloneexplorer.config

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LocalAliasHelpersTest {
    private val firstAlias = LocalAliasDescriptor(id = "first", name = "First", path = "/first")
    private val secondAlias = LocalAliasDescriptor(id = "second", name = "Second", path = "/second")

    @Test
    fun descriptorBuildsExpectedRcloneOptions() {
        val alias = LocalAliasDescriptor(id = "id", name = "Name", path = "/storage/path")

        assertEquals(listOf("id", "alias", "remote", "/storage/path"), alias.createOptions)
        assertEquals(listOf("id", "remote", "/storage/path"), alias.updateOptions)
    }

    @Test
    fun volumeRootWalksFourParentsOrReturnsOriginalFile() {
        assertEquals(File("/a"), getVolumeRoot(File("/a/b/c/d/e")))

        val shallow = File("/a/b")
        assertEquals(shallow, getVolumeRoot(shallow))
    }

    @Test
    fun aliasChangesRollBackInReverseOrderOnlyOnce() =
        runBlocking {
            val operations = RecordingAliasOperations()
            val changes =
                AliasChanges().apply {
                    created += firstAlias
                    created += secondAlias
                    updated += "updated-1" to mapOf("type" to "alias")
                    updated += "updated-2" to mapOf("type" to "alias")
                    deleted += "deleted-1" to mapOf("type" to "alias")
                    deleted += "deleted-2" to mapOf("type" to "alias")
                }

            changes.rollbackOnce(operations)
            changes.rollbackOnce(operations)

            assertEquals(
                listOf(
                    "delete:second",
                    "delete:first",
                    "restore:updated-2",
                    "restore:updated-1",
                    "restore:deleted-2",
                    "restore:deleted-1",
                ),
                operations.events,
            )
        }

    @Test
    fun aliasChangesContinueRollbackAfterOperationFailures() =
        runBlocking {
            val operations =
                RecordingAliasOperations(
                    failingDeletes = setOf("first"),
                    failingRestores = setOf("updated-1"),
                )
            val changes =
                AliasChanges().apply {
                    created += firstAlias
                    created += secondAlias
                    updated += "updated-1" to mapOf("type" to "alias")
                    updated += "updated-2" to mapOf("type" to "alias")
                    deleted += "deleted-1" to mapOf("type" to "alias")
                }

            changes.rollbackOnce(operations)

            assertEquals(
                listOf(
                    "delete:second",
                    "delete:first",
                    "restore:updated-2",
                    "restore:updated-1",
                    "restore:deleted-1",
                ),
                operations.events,
            )
        }

    private class RecordingAliasOperations(
        private val failingDeletes: Set<String> = emptySet(),
        private val failingRestores: Set<String> = emptySet(),
    ) : LocalAliasOperations {
        val events = mutableListOf<String>()

        override suspend fun configOf(remoteId: String): Map<String, String>? = null

        override suspend fun createAlias(alias: LocalAliasDescriptor): Boolean = false

        override suspend fun updateAlias(alias: LocalAliasDescriptor): Boolean = false

        override suspend fun deleteAlias(remoteId: String): Boolean {
            events += "delete:$remoteId"
            return remoteId !in failingDeletes
        }

        override suspend fun restoreAlias(
            remoteId: String,
            config: Map<String, String>,
        ): Boolean {
            events += "restore:$remoteId"
            return remoteId !in failingRestores
        }
    }
}
