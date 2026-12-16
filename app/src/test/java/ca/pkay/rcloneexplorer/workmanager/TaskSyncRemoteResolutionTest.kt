package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rclone.RemoteLookupResult
import kotlinx.coroutines.runBlocking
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

    private fun outputProcess(
        output: String,
        exitCode: Int = 0,
    ): Process {
        val escaped = output.replace("'", "'\\''")
        return ProcessBuilder("sh", "-c", "printf '%s' '$escaped'; exit $exitCode").start()
    }

    private fun resolvedRemote(resolution: TaskRemoteResolution): RemoteItem {
        assertTrue("expected resolved but was $resolution", resolution is TaskRemoteResolution.Resolved)
        return (resolution as TaskRemoteResolution.Resolved).remote
    }

    private fun resolveTask(
        task: Task,
        lookupRemote: suspend (String) -> RemoteLookupResult,
    ): TaskRemoteResolution = runBlocking { resolveTaskRemoteItem(task, lookupRemote) }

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

        val remoteItem = resolvedRemote(resolveTask(task, rclone::lookupRemote))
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
            resolvedRemote(
                resolveTask(task) {
                    lookups++
                    error("non-local tasks must not load the remote catalog")
                },
            )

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

        val remoteItem = resolvedRemote(resolveTask(task, rclone::lookupRemote))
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
    fun missingLocalRemoteFailsInsteadOfFallingBackToStoredTaskRemote() {
        val capturedSyncArgs = AtomicReference<List<String>?>(null)
        val executor =
            ProcessExecutor { args, env ->
                if (args.contains("dump")) {
                    outputProcess("""{"other":{"type":"local"}}""")
                } else {
                    capturedSyncArgs.set(args.toList())
                    ProcessBuilder("sh", "-c", ":").start()
                }
            }
        val rclone = Rclone(context, executor)
        val task =
            Task(9L).apply {
                remoteId = "missing"
                remoteType = RemoteItem.LOCAL
                remotePath = "/missing"
                localPath = "/local"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }

        val resolution = resolveTask(task, rclone::lookupRemote)

        assertTrue("expected failed but was $resolution", resolution is TaskRemoteResolution.Failed)
        assertTrue((resolution as TaskRemoteResolution.Failed).reason.contains("missing"))
        assertEquals(null, capturedSyncArgs.get())
    }

    @Test
    fun catalogLookupFailureFailsInsteadOfFallingBackToStoredTaskRemote() {
        val capturedSyncArgs = AtomicReference<List<String>?>(null)
        val executor =
            ProcessExecutor { args, env ->
                if (args.contains("dump")) {
                    outputProcess("", exitCode = 1)
                } else {
                    capturedSyncArgs.set(args.toList())
                    ProcessBuilder("sh", "-c", ":").start()
                }
            }
        val rclone = Rclone(context, executor)
        val task =
            Task(11L).apply {
                remoteId = "missing"
                remoteType = RemoteItem.LOCAL
                remotePath = "/missing"
                localPath = "/local"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }

        val resolution = resolveTask(task, rclone::lookupRemote)

        assertTrue("expected failed but was $resolution", resolution is TaskRemoteResolution.Failed)
        assertTrue((resolution as TaskRemoteResolution.Failed).reason.contains("could not resolve"))
        assertEquals(null, capturedSyncArgs.get())
    }

    @Test
    fun localTaskFailsWhenResolvedRemoteIsNoLongerLocal() {
        val task =
            Task(12L).apply {
                remoteId = "drive"
                remoteType = RemoteItem.LOCAL
                remotePath = "/drive"
                localPath = "/local"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }

        val resolution =
            resolveTask(task) {
                RemoteLookupResult.Found(RemoteItem("drive", "drive"))
            }

        assertTrue("expected failed but was $resolution", resolution is TaskRemoteResolution.Failed)
        assertTrue((resolution as TaskRemoteResolution.Failed).reason.contains("no longer a local"))
    }
}
