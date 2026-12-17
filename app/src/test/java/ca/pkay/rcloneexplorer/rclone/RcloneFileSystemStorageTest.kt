package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.process.ProcessRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RcloneFileSystemStorageTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private class StorageContext(
        base: Context,
        var externalFilesDir: File?,
    ) : ContextWrapper(base) {
        override fun getExternalFilesDir(type: String?): File? = externalFilesDir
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

    private fun outputProcess(): Process = ProcessBuilder("sh", "-c", ":").start()

    private fun fileSystem(
        context: Context,
        executor: ProcessExecutor,
    ): RcloneFileSystem = RcloneFileSystem(context, RcloneProcessRunner(context, executor))

    private fun fileItem(remote: RemoteItem): FileItem =
        FileItem(
            remote,
            "file.txt",
            "file.txt",
            1,
            "2026-01-01T00:00:00Z",
            "text/plain",
            false,
            false,
        )

    private fun assertAllDirectionsFailClosed(
        fileSystem: RcloneFileSystem,
        remote: RemoteItem,
    ) {
        for (direction in allSyncDirections) {
            assertNull(
                "direction $direction",
                fileSystem.sync(
                    remote,
                    "/local",
                    "//local",
                    direction,
                    SyncOptions(false, ArrayList(), false),
                ),
            )
        }
    }

    private fun assertFileOperationsFailClosed(
        fileSystem: RcloneFileSystem,
        remote: RemoteItem,
    ) {
        val item = fileItem(remote)
        assertNull(fileSystem.getDirectoryContent(remote, "//local", false))
        val outcome = fileSystem.listDirectoryOutcome(remote, "//local", false, ProcessRequest())
        assertNull(outcome.items)
        assertTrue(outcome.storageUnavailable)
        assertNull(
            fileSystem.serve(
                ServeConfig(RcloneFileSystem.SERVE_PROTOCOL_HTTP, 8080, false, null, null),
                remote,
                "//local",
                null,
            ),
        )
        assertNull(fileSystem.downloadFile(remote, item, "/tmp/download"))
        assertNull(fileSystem.uploadFile(remote, "//local", "/tmp/upload.txt"))
        assertNull(fileSystem.deleteItems(remote, item))
        assertNull(fileSystem.moveTo(remote, item, "//local"))
        assertFalse(fileSystem.moveTo(remote, "old.txt", "new.txt"))
        assertNull(fileSystem.link(remote, "//local/file.txt"))
        assertEquals(context.getString(R.string.hash_error), fileSystem.calculateMD5(remote, item))
        assertFalse(fileSystem.makeDirectory(remote, "new"))
        runBlocking {
            assertFalse(fileSystem.makeDirectoryCancellable(remote, "new"))
        }
    }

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

    @Test
    fun unavailableManagedLocalStorageFailsClosedForStructuredSyncTargets() {
        val storageContext = StorageContext(context, externalFilesDir = null)
        val spawns = AtomicInteger()
        val fileSystem =
            fileSystem(
                storageContext,
                ProcessExecutor { _, _ ->
                    spawns.incrementAndGet()
                    outputProcess()
                },
            )
        val managedLocal = RemoteItem("local", "local")
        val target = SyncRemoteTarget.create("local", rootMode = false, relativeSegments = emptyList())
        for (direction in allSyncDirections) {
            assertNull(
                "direction $direction",
                fileSystem.sync(
                    managedLocal,
                    "/local",
                    target,
                    direction,
                    SyncOptions(false, ArrayList(), false),
                ),
            )
        }
        assertEquals(0, spawns.get())
    }

    @Test
    fun unavailableManagedLocalStorageFailsClosedWithoutSpawning() {
        val fallback = File(context.filesDir, "fallback-local").apply { deleteRecursively() }
        val storageContext = StorageContext(context, externalFilesDir = null)
        val spawns = AtomicInteger()
        val fileSystem =
            fileSystem(
                storageContext,
                ProcessExecutor { _, _ ->
                    spawns.incrementAndGet()
                    outputProcess()
                },
            )
        val managedLocal = RemoteItem("local", "local")

        assertAllDirectionsFailClosed(fileSystem, managedLocal)
        assertFileOperationsFailClosed(fileSystem, managedLocal)

        assertEquals(0, spawns.get())
        assertFalse(fallback.exists())
    }

    @Test
    fun unavailableStoragePreservesMarkersAndReconnectUsesOriginalRoot() {
        val root = File(context.filesDir, "managed-root-${System.nanoTime()}").apply { mkdirs() }
        val fallback = File(context.filesDir, "fallback-local").apply { deleteRecursively() }
        val sourceMarker = File(root, "source-marker.txt").apply { writeText("source") }
        val destinationMarker = File(root, "destination-marker.txt").apply { writeText("destination") }
        try {
            val storageContext = StorageContext(context, externalFilesDir = root)
            val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
            val spawns = AtomicInteger()
            val fileSystem =
                fileSystem(
                    storageContext,
                    ProcessExecutor { args, env ->
                        spawns.incrementAndGet()
                        captured.set(args to env)
                        outputProcess()
                    },
                )
            val managedLocal = RemoteItem("local", "local")

            assertSyncUsesRoot(
                fileSystem,
                managedLocal,
                SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                root,
                captured,
            )
            assertMarkers(sourceMarker, destinationMarker)

            storageContext.externalFilesDir = null
            val spawnsBeforeFailure = spawns.get()
            assertAllDirectionsFailClosed(fileSystem, managedLocal)
            assertEquals(spawnsBeforeFailure, spawns.get())
            assertListingFailsClosed(fileSystem, managedLocal, spawns)
            assertFalse(fallback.exists())
            assertMarkers(sourceMarker, destinationMarker)

            storageContext.externalFilesDir = root
            assertSyncUsesRoot(
                fileSystem,
                managedLocal,
                SyncDirectionObject.SYNC_REMOTE_TO_LOCAL,
                root,
                captured,
            )
            assertEquals(spawnsBeforeFailure + 1, spawns.get())
            assertMarkers(sourceMarker, destinationMarker)
        } finally {
            root.deleteRecursively()
            fallback.deleteRecursively()
        }
    }

    private fun assertSyncUsesRoot(
        fileSystem: RcloneFileSystem,
        remote: RemoteItem,
        direction: Int,
        root: File,
        captured: AtomicReference<Pair<Array<String>, Array<String>>>,
    ) {
        val process =
            fileSystem.sync(
                remote,
                "/local",
                "//local",
                direction,
                SyncOptions(false, ArrayList(), false),
            )
        assertNotNull(process)
        val remoteArg = remoteArgument(direction, captured.get()!!.first.toList())
        assertTrue(remoteArg.contains(root.absolutePath))
    }

    private fun assertListingFailsClosed(
        fileSystem: RcloneFileSystem,
        remote: RemoteItem,
        spawns: AtomicInteger,
    ) {
        val before = spawns.get()
        val outcome = fileSystem.listDirectoryOutcome(remote, "//local", false, ProcessRequest())
        assertNull(outcome.items)
        assertTrue(outcome.storageUnavailable)
        assertEquals(before, spawns.get())
    }

    private fun assertMarkers(
        sourceMarker: File,
        destinationMarker: File,
    ) {
        assertEquals("source", sourceMarker.readText())
        assertEquals("destination", destinationMarker.readText())
    }

    @Test
    fun pathAliasToExplicitInternalFolderStillRunsWhenExternalStorageMissing() {
        val internalRoot = File(context.filesDir, "chosen-internal-${System.nanoTime()}").apply { mkdirs() }
        val fallback = File(context.filesDir, "fallback-local").apply { deleteRecursively() }
        val marker = File(internalRoot, "marker.txt").apply { writeText("keep") }
        try {
            val storageContext = StorageContext(context, externalFilesDir = null)
            val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
            val spawns = AtomicInteger()
            val fileSystem =
                fileSystem(
                    storageContext,
                    ProcessExecutor { args, env ->
                        spawns.incrementAndGet()
                        captured.set(args to env)
                        outputProcess()
                    },
                )
            val alias =
                RemoteItem("internal", "local").apply {
                    setIsAlias(true)
                    setIsPathAlias(true)
                }

            assertNotNull(syncAliasPath(fileSystem, alias, internalRoot, "//internal"))
            assertEquals(
                "internal:/",
                remoteArgument(
                    SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                    captured.get()!!.first.toList(),
                ),
            )
            assertNotNull(
                syncAliasPath(fileSystem, alias, internalRoot, "//internal/folder"),
            )
            assertEquals(
                "internal://folder",
                remoteArgument(
                    SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                    captured.get()!!.first.toList(),
                ),
            )
            assertEquals(2, spawns.get())
            assertFalse(fallback.exists())
            assertTrue(marker.isFile)
            assertEquals("keep", marker.readText())
        } finally {
            internalRoot.deleteRecursively()
            fallback.deleteRecursively()
        }
    }

    private fun syncAliasPath(
        fileSystem: RcloneFileSystem,
        alias: RemoteItem,
        internalRoot: File,
        remotePath: String,
    ): Process? =
        fileSystem.sync(
            alias,
            internalRoot.absolutePath,
            remotePath,
            SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
            SyncOptions(false, ArrayList(), false),
        )
}
