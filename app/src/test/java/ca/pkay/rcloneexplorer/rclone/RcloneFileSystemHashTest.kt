package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RcloneFileSystemHashTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun outputProcess(output: String): Process {
        val escaped = output.replace("'", "'\\''")
        return ProcessBuilder("sh", "-c", "printf '%s' '$escaped'").start()
    }

    private fun recordingExecutor(
        captured: AtomicReference<Pair<Array<String>, Array<String>>>,
        output: String = "abc123  file.txt\n",
    ) = ProcessExecutor { args, env ->
        captured.set(args to env)
        outputProcess(output)
    }

    private fun fileItem(
        remote: RemoteItem,
        path: String,
        name: String,
        startAtRoot: Boolean,
    ): FileItem =
        FileItem(
            remote,
            path,
            name,
            10,
            "2026-06-01T00:00:00Z",
            "text/plain",
            false,
            startAtRoot,
        )

    private fun hashOperand(
        remote: RemoteItem,
        item: FileItem,
        sha1: Boolean = false,
    ): String {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val fileSystem =
            RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))
        val result =
            if (sha1) {
                fileSystem.calculateSHA1(remote, item)
            } else {
                fileSystem.calculateMD5(remote, item)
            }
        assertEquals("abc123", result)
        val args = captured.get().first.toList()
        val command = if (sha1) "sha1sum" else "md5sum"
        return args[args.indexOf(command) + 1]
    }

    @Test
    fun sftpHomeModeHashesRootAndNestedFilesRelativeToHome() {
        val remote = RemoteItem("drive", "sftp")

        assertEquals(
            "drive:report.txt",
            hashOperand(remote, fileItem(remote, "report.txt", "report.txt", startAtRoot = false)),
        )
        assertEquals(
            "drive:docs/report.txt",
            hashOperand(remote, fileItem(remote, "docs/report.txt", "report.txt", startAtRoot = false)),
        )
    }

    @Test
    fun sftpRootModeHashesRootAndNestedFilesUnderAbsoluteRoot() {
        val remote = RemoteItem("drive", "sftp")

        assertEquals(
            "drive:/report.txt",
            hashOperand(remote, fileItem(remote, "report.txt", "report.txt", startAtRoot = true)),
        )
        assertEquals(
            "drive:/docs/report.txt",
            hashOperand(remote, fileItem(remote, "docs/report.txt", "report.txt", startAtRoot = true)),
        )
        assertEquals(
            "drive:/docs/report.txt",
            hashOperand(
                remote,
                fileItem(remote, "docs/report.txt", "report.txt", startAtRoot = true),
                sha1 = true,
            ),
        )
    }

    @Test
    fun legacyCanonicalPathsRespectExplicitRootMode() {
        val remote = RemoteItem("drive", "sftp")

        assertEquals(
            "drive:docs/report.txt",
            hashOperand(
                remote,
                fileItem(remote, "//drive/docs/report.txt", "report.txt", startAtRoot = false),
            ),
        )
        assertEquals(
            "drive:/docs/report.txt",
            hashOperand(
                remote,
                fileItem(remote, "//drive/docs/report.txt", "report.txt", startAtRoot = true),
            ),
        )
        assertEquals(
            "drive:docs/report.txt",
            hashOperand(
                remote,
                fileItem(remote, "/docs/report.txt", "report.txt", startAtRoot = false),
            ),
        )
    }

    @Test
    fun nonSftpRemoteKeepsLegacyRelativeAndRootOperands() {
        val remote = RemoteItem("gdrive", "drive")

        assertEquals(
            "gdrive:report.txt",
            hashOperand(remote, fileItem(remote, "report.txt", "report.txt", startAtRoot = false)),
        )
        assertEquals(
            "gdrive:docs/report.txt",
            hashOperand(remote, fileItem(remote, "docs/report.txt", "report.txt", startAtRoot = false)),
        )
        assertEquals(
            "gdrive:docs/report.txt",
            hashOperand(
                remote,
                fileItem(remote, "/docs/report.txt", "report.txt", startAtRoot = false),
            ),
        )
        assertEquals(
            "gdrive:/docs/report.txt",
            hashOperand(
                remote,
                fileItem(remote, "docs/report.txt", "report.txt", startAtRoot = true),
            ),
        )
    }
}
