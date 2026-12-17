package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RcloneFileSystemLegacySftpTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun outputProcess(): Process = ProcessBuilder("sh", "-c", ":").start()

    private fun recordingExecutor(captured: AtomicReference<Pair<Array<String>, Array<String>>>) =
        ProcessExecutor { args, env ->
            captured.set(args to env)
            outputProcess()
        }

    private val allSyncDirections =
        listOf(
            SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
            SyncDirectionObject.SYNC_REMOTE_TO_LOCAL,
            SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
            SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
            SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
            SyncDirectionObject.SYNC_BIDIRECTIONAL,
        )

    private fun remoteArgument(
        direction: Int,
        args: List<String>,
    ): String {
        val command =
            when (direction) {
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                -> "bisync"

                SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
                -> "copy"

                else -> "sync"
            }
        val commandIndex = args.indexOf(command)
        assertTrue("direction $direction command $command in $args", commandIndex >= 0)
        return when (direction) {
            SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
            SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
            -> args[commandIndex + 2]

            else -> args[commandIndex + 1]
        }
    }

    private fun runSync(
        remote: RemoteItem,
        path: String,
        direction: Int,
        captured: AtomicReference<Pair<Array<String>, Array<String>>>,
    ): Process? {
        val fileSystem =
            RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))
        return fileSystem.sync(
            remote,
            "/local",
            path,
            direction,
            SyncOptions(false, ArrayList(), false),
        )
    }

    @Test
    fun legacyAmbiguousSftpPathsFailClosedForAllDirections() {
        val remote = RemoteItem("drive", "sftp")
        val ambiguous = listOf("/drive", "/photos", "//drive/drive", "//drive/photos")
        for (path in ambiguous) {
            for (direction in allSyncDirections) {
                val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
                val process = runSync(remote, path, direction, captured)
                val label = "$path direction $direction"
                assertNull(label, process)
                assertNull(label, captured.get())
            }
        }
    }

    @Test
    fun unambiguousLegacySftpPathsKeepLegacyOperandsForAllDirections() {
        val remote = RemoteItem("drive", "sftp")
        val allowed =
            listOf(
                "/" to "drive:/",
                "photos" to "drive:photos",
                "photo " to "drive:photo ",
            )
        for ((path, expected) in allowed) {
            for (direction in allSyncDirections) {
                val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
                val process = runSync(remote, path, direction, captured)
                assertNotNull("$path direction $direction", process)
                assertEquals(
                    "$path direction $direction",
                    expected,
                    remoteArgument(direction, captured.get().first.toList()),
                )
            }
        }
    }
}
