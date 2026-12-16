package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicReference

@Suppress("DEPRECATION")
@RunWith(RobolectricTestRunner::class)
class TaskSyncRemoteResolutionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun outputProcess(output: String): Process {
        val escaped = output.replace("'", "'\\''")
        return ProcessBuilder("sh", "-c", "printf '%s' '$escaped'").start()
    }

    @Test
    fun localPathAliasTaskResolvesCatalogFlagsAndCopiesToAliasRoot() {
        val aliasId = "5d44cd8d-397c-4107-b79b-17f2b6a071e8"
        val configDump = """{"$aliasId":{"type":"alias","remote":"/storage/emulated/0"}}"""
        val capturedSyncArgs = AtomicReference<List<String>?>(null)
        val executor =
            ProcessExecutor { args, env ->
                if (args.contains("dump")) {
                    outputProcess(configDump)
                } else {
                    capturedSyncArgs.set(args.toList())
                    ProcessBuilder("sh", "-c", ":").start()
                }
            }
        val rclone = Rclone(context, executor)
        val task =
            Task(7L).apply {
                remoteId = aliasId
                remoteType = RemoteItem.LOCAL
                remotePath = "/$aliasId"
                localPath = "/storage/emulated/0/Download/roundsync-fixtures/task-source"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }

        val remoteItem = resolveTaskRemoteItem(task, rclone::getRemoteItemFromName)
        assertTrue(remoteItem.isPathAlias)
        assertEquals(RemoteItem.LOCAL, remoteItem.type)

        val process =
            rclone.sync(
                remoteItem,
                task.localPath,
                task.remotePath,
                task.direction,
                false,
                ArrayList(),
                false,
            )

        assertNotNull(process)
        val args = capturedSyncArgs.get()!!
        val copyIndex = args.indexOf("copy")
        assertTrue(copyIndex >= 0)
        assertEquals(task.localPath, args[copyIndex + 1])
        assertEquals("$aliasId:/", args[copyIndex + 2])
    }

    @Test
    fun nonLocalTaskSkipsCatalogLookupAndKeepsStoredRemoteType() {
        var lookups = 0
        val task =
            Task(8L).apply {
                remoteId = "drive"
                remoteType = RemoteItem.GOOGLE_DRIVE
                remotePath = "/photos"
                localPath = "/local/photos"
                direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
            }

        val remoteItem =
            resolveTaskRemoteItem(task) {
                lookups++
                error("non-local tasks must not load the remote catalog")
            }

        assertEquals(0, lookups)
        assertEquals("drive", remoteItem.name)
        assertEquals(RemoteItem.GOOGLE_DRIVE, remoteItem.type)
    }

    @Test
    fun managedLocalRemoteKeepsManagedPrefixAfterCatalogResolution() {
        val capturedSyncArgs = AtomicReference<List<String>?>(null)
        val executor =
            ProcessExecutor { args, env ->
                if (args.contains("dump")) {
                    outputProcess("""{"local":{"type":"local"}}""")
                } else {
                    capturedSyncArgs.set(args.toList())
                    ProcessBuilder("sh", "-c", ":").start()
                }
            }
        val rclone = Rclone(context, executor)
        val task =
            Task(10L).apply {
                remoteId = "local"
                remoteType = RemoteItem.LOCAL
                remotePath = "/local"
                localPath = "/local/source"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }

        val remoteItem = resolveTaskRemoteItem(task, rclone::getRemoteItemFromName)
        assertFalse(remoteItem.isPathAlias)

        val process =
            rclone.sync(
                remoteItem,
                task.localPath,
                task.remotePath,
                task.direction,
                false,
                ArrayList(),
                false,
            )

        assertNotNull(process)
        val args = capturedSyncArgs.get()!!
        val copyIndex = args.indexOf("copy")
        assertTrue(copyIndex >= 0)
        val destination = args[copyIndex + 2]
        assertTrue(destination.startsWith("local:/"))
        assertFalse(destination == "local:/")
    }

    @Test
    fun missingLocalAliasFallsBackToStoredTaskRemote() {
        val task =
            Task(9L).apply {
                remoteId = "missing"
                remoteType = RemoteItem.LOCAL
                remotePath = "/missing"
                localPath = "/local"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }

        val remoteItem = resolveTaskRemoteItem(task) { null }

        assertEquals("missing", remoteItem.name)
        assertEquals(RemoteItem.LOCAL, remoteItem.type)
        assertFalse(remoteItem.isPathAlias)
    }
}
