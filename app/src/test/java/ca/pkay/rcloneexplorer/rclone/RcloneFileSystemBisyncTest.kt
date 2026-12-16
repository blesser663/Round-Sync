package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RcloneFileSystemBisyncTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun outputProcess(): Process = ProcessBuilder("sh", "-c", ":").start()

    private fun recordingExecutor(captured: AtomicReference<Pair<Array<String>, Array<String>>>) =
        ProcessExecutor { args, env ->
            captured.set(args to env)
            outputProcess()
        }

    @Test
    fun initialBidirectionalSyncRunsBisyncWithResyncAndRemoteAsPath1() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val fileSystem =
            RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))

        val process =
            fileSystem.sync(
                RemoteItem("drive", "drive"),
                "/local",
                "folder",
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                SyncOptions(false, ArrayList(), false),
            )

        assertNotNull(process)
        val args = captured.get().first.toList()
        val commandIndex = args.indexOf("bisync")
        assertTrue(commandIndex >= 0)
        assertEquals("drive:folder", args[commandIndex + 1])
        assertEquals("/local", args[commandIndex + 2])
        assertTrue(args.contains("--resync"))
        assertTrue(args.contains("--transfers"))
        assertTrue(args.contains("--stats=1s"))
        assertTrue(args.contains("--stats-log-level"))
        assertTrue(args.contains("--use-json-log"))
        assertFalse(args.contains("--delete-excluded"))
    }

    @Test
    fun subsequentBidirectionalSyncOmitsResyncAndUnsafeDeleteExcluded() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val fileSystem =
            RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))
        val filters =
            arrayListOf(
                FilterEntry(FilterEntry.FILTER_INCLUDE, "*.jpg"),
                FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.tmp"),
            )

        val process =
            fileSystem.sync(
                RemoteItem("drive", "drive"),
                "/local",
                "folder",
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                SyncOptions(true, filters, true),
            )

        assertNotNull(process)
        val args = captured.get().first.toList()
        val commandIndex = args.indexOf("bisync")
        assertTrue(commandIndex >= 0)
        assertEquals("drive:folder", args[commandIndex + 1])
        assertEquals("/local", args[commandIndex + 2])
        assertFalse(args.contains("--resync"))
        assertTrue(args.contains("--checksum"))
        assertTrue(args.contains("+ *.jpg"))
        assertTrue(args.contains("- *.tmp"))
        assertFalse(args.contains("--delete-excluded"))
    }

    @Test
    fun bidirectionalSyncMapsPickerNestedResultToRelativeRemotePath() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val fileSystem =
            RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))
        val result = RemoteFolderPickerLogic.resultPath("drive", "//drive/folder")

        val process =
            fileSystem.sync(
                RemoteItem("drive", "drive"),
                "/local",
                result,
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                SyncOptions(false, ArrayList(), false),
            )

        assertNotNull(process)
        val args = captured.get().first.toList()
        val commandIndex = args.indexOf("bisync")
        assertTrue(commandIndex >= 0)
        assertEquals("drive:/folder", args[commandIndex + 1])
        assertEquals("/local", args[commandIndex + 2])
    }

    @Test
    fun bidirectionalSyncMapsRemoteRootToPath1() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val fileSystem =
            RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))

        val process =
            fileSystem.sync(
                RemoteItem("drive", "drive"),
                "/local",
                "//drive",
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                SyncOptions(false, ArrayList(), false),
            )

        assertNotNull(process)
        val args = captured.get().first.toList()
        val commandIndex = args.indexOf("bisync")
        assertTrue(commandIndex >= 0)
        assertEquals("drive:", args[commandIndex + 1])
        assertEquals("/local", args[commandIndex + 2])
    }

    @Test
    fun syncTaskMapsPickerRootResultToRemoteRoot() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val fileSystem =
            RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))
        val remote = RemoteItem("drive", "drive")
        val result = RemoteFolderPickerLogic.resultPath(remote.name, "//${remote.name}")

        val process =
            fileSystem.sync(
                remote,
                "/local",
                result,
                SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                SyncOptions(false, ArrayList(), false),
            )

        assertNotNull(process)
        val args = captured.get().first.toList()
        val commandIndex = args.indexOf("sync")
        assertTrue(commandIndex >= 0)
        assertEquals("/local", args[commandIndex + 1])
        assertEquals("drive:", args[commandIndex + 2])
    }

    @Test
    fun copyTaskMapsPickerRootResultToLocalAliasRoot() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val fileSystem =
            RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))
        val localAlias =
            RemoteItem("storage", "local").apply {
                setIsPathAlias(true)
            }
        val result = RemoteFolderPickerLogic.resultPath(localAlias.name, "//${localAlias.name}")

        val process =
            fileSystem.sync(
                localAlias,
                "/local/task-source",
                result,
                SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                SyncOptions(false, ArrayList(), false),
            )

        assertNotNull(process)
        val args = captured.get().first.toList()
        val commandIndex = args.indexOf("copy")
        assertTrue(commandIndex >= 0)
        assertEquals("/local/task-source", args[commandIndex + 1])
        assertEquals("storage:/", args[commandIndex + 2])
    }

    @Test
    fun copyTaskMapsPickerNestedResultToLocalAliasSubdirectory() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val fileSystem =
            RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))
        val localAlias =
            RemoteItem("storage", "local").apply {
                setIsPathAlias(true)
            }
        val result = RemoteFolderPickerLogic.resultPath(localAlias.name, "//${localAlias.name}/folder")

        val process =
            fileSystem.sync(
                localAlias,
                "/local/task-source",
                result,
                SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                SyncOptions(false, ArrayList(), false),
            )

        assertNotNull(process)
        val args = captured.get().first.toList()
        val commandIndex = args.indexOf("copy")
        assertTrue(commandIndex >= 0)
        assertEquals("/local/task-source", args[commandIndex + 1])
        assertEquals("storage://folder", args[commandIndex + 2])
    }
}
