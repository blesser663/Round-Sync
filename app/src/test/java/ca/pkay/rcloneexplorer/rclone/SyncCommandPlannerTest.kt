package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SyncCommandPlannerTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun directionTokensMirrorCopyAndSyncDirectionOrder() {
        assertEquals(
            listOf("sync", "/local", "drive:folder"),
            SyncCommandPlanner.directionTokens(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, "/local", "drive:folder"),
        )
        assertEquals(
            listOf("sync", "drive:folder", "/local"),
            SyncCommandPlanner.directionTokens(SyncDirectionObject.SYNC_REMOTE_TO_LOCAL, "/local", "drive:folder"),
        )
        assertEquals(
            listOf("copy", "/local", "drive:folder"),
            SyncCommandPlanner.directionTokens(SyncDirectionObject.COPY_LOCAL_TO_REMOTE, "/local", "drive:folder"),
        )
        assertEquals(
            listOf("copy", "drive:folder", "/local"),
            SyncCommandPlanner.directionTokens(SyncDirectionObject.COPY_REMOTE_TO_LOCAL, "/local", "drive:folder"),
        )
        assertNull(SyncCommandPlanner.directionTokens(-1, "/local", "drive:folder"))
    }

    @Test
    fun bisyncTokensAddModeFlags() {
        val initial =
            SyncCommandPlanner.directionTokens(
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                "/local",
                "drive:folder",
            )
        assertEquals(listOf("bisync", "drive:folder", "/local", "--max-lock=2m", "--resync"), initial)
        val incremental =
            SyncCommandPlanner.directionTokens(
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                "/local",
                "drive:folder",
            )
        assertEquals(listOf("bisync", "drive:folder", "/local", "--max-lock=2m", "--recover"), incremental)
        assertTrue(SyncCommandPlanner.isBisync(SyncDirectionObject.SYNC_BIDIRECTIONAL))
        assertFalse(SyncCommandPlanner.isBisync(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE))
    }

    @Test
    fun syncOptionsAddChecksumDeleteExcludedAndFilters() {
        val options =
            SyncOptions(
                useMD5Sum = true,
                filters =
                    listOf(
                        FilterEntry(FilterEntry.FILTER_INCLUDE, "*.jpg"),
                        FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.tmp"),
                    ),
                deleteExcluded = true,
            )
        val flags = SyncCommandPlanner.syncOptions(options, deleteExcluded = true)
        assertTrue(flags.contains("--checksum"))
        assertTrue(flags.contains("--delete-excluded"))
        assertTrue(flags.containsAll(listOf("--filter", "+ *.jpg", "- *.tmp")))
        assertFalse(SyncCommandPlanner.syncOptions(options, deleteExcluded = false).contains("--delete-excluded"))
    }

    @Test
    fun remoteSectionResolvesRootPickerAndExplorerPaths() {
        val remote = RemoteItem("drive", "drive")
        assertEquals(
            "drive:folder",
            SyncCommandPlanner.remoteSection(remote, "folder", context),
        )
        val target =
            SyncRemoteTarget.create(
                remoteName = "drive",
                rootMode = true,
                relativeSegments = listOf("folder", "nested"),
            )
        assertEquals(
            "drive:/folder/nested",
            SyncCommandPlanner.remoteSection(remote, target, context),
        )
        val invalidTarget = SyncRemoteTarget.create("other", rootMode = false, relativeSegments = emptyList())
        assertNull(SyncCommandPlanner.remoteSection(remote, invalidTarget, context))
    }

    @Test
    fun remoteSectionRejectsTraversalAndAmbiguousLegacySftpPaths() {
        val sftp = RemoteItem("nas", "sftp")
        assertNull(SyncCommandPlanner.remoteSection(RemoteItem("drive", "drive"), "../escape", context))
        assertNull(SyncCommandPlanner.remoteSection(sftp, "/absolute/path", context))
    }

    @Test
    fun aliasConfigParserAcceptsSimpleAliasAndRejectsMalformedSections() {
        val config =
            """
            # comment
            [docs]
            type = alias
            remote = /storage/emulated/0/Documents
            """.trimIndent()
        assertEquals("/storage/emulated/0/Documents", AliasConfigParser.resolveAliasTarget(config, "docs"))
        assertNull(AliasConfigParser.resolveAliasTarget(config, "other"))
        assertNull(
            AliasConfigParser.resolveAliasTarget(
                "[docs]\ntype = alias\ntype = alias\nremote = /tmp",
                "docs",
            ),
        )
        assertNull(
            AliasConfigParser.resolveAliasTarget(
                "[docs]\ntype = local\nremote = /tmp",
                "docs",
            ),
        )
    }
}
