package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertFalse(args.contains("--recover"))
        assertTrue(args.contains("--max-lock=2m"))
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
        assertTrue(args.contains("--recover"))
        assertTrue(args.contains("--max-lock=2m"))
        assertFalse(args.contains("--resilient"))
        assertFalse(args.contains("--conflict-resolve"))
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
        remotePath: String,
        direction: Int = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
    ): Pair<Process?, List<String>?> {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val fileSystem =
            RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))
        val process =
            fileSystem.sync(
                remote,
                "/local",
                remotePath,
                direction,
                SyncOptions(false, ArrayList(), false),
            )
        return process to captured.get()?.first?.toList()
    }

    @Test
    fun sameNamedChildMapsToChildForAllDirectionsOnNormalAndLocalAliasRemotes() {
        val cases =
            listOf(
                RemoteItem("drive", "drive") to "drive:/drive",
                RemoteItem("storage", "local").apply { setIsPathAlias(true) } to "storage://storage",
            )
        for ((remote, expected) in cases) {
            val result = RemoteFolderPickerLogic.resultPath(remote.name, "//${remote.name}/${remote.name}")
            for (direction in allSyncDirections) {
                val (process, args) = runSync(remote, result, direction)
                assertNotNull("${remote.name} direction $direction", process)
                val remoteArg = remoteArgument(direction, args!!)
                assertEquals("${remote.name} direction $direction", expected, remoteArg)
                assertFalse("${remote.name} direction $direction", remoteArg == "${remote.name}:")
            }
        }
    }

    @Test
    fun syncTaskMapsSameNamedChildPickerResultToLocalAliasChild() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val fileSystem =
            RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))
        val localAlias =
            RemoteItem("storage", "local").apply {
                setIsPathAlias(true)
            }
        val result = RemoteFolderPickerLogic.resultPath(localAlias.name, "//${localAlias.name}/${localAlias.name}")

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
        assertEquals("storage://storage", args[commandIndex + 2])
    }

    @Test
    fun syncTaskMapsSameNamedChildPickerResultToManagedLocalChild() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val fileSystem =
            RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))
        val managedLocal = RemoteItem("local", "local")
        val result =
            RemoteFolderPickerLogic.resultPath(managedLocal.name, "//${managedLocal.name}/${managedLocal.name}")
        val prefix = RclonePaths.localRemotePathPrefix(managedLocal, context)

        val process =
            fileSystem.sync(
                managedLocal,
                "/local/task-source",
                result,
                SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                SyncOptions(false, ArrayList(), false),
            )

        assertNotNull(process)
        val args = captured.get().first.toList()
        val commandIndex = args.indexOf("copy")
        assertTrue(commandIndex >= 0)
        assertEquals("local:$prefix//local", args[commandIndex + 2])
    }

    @Test
    fun canonicalExplorerPathsMapToRemoteRootAndSubdirectories() {
        val cases =
            listOf(
                RemoteItem("drive", "drive") to
                    mapOf(
                        "//drive" to "drive:",
                        "//drive/" to "drive:",
                        "//drive/folder" to "drive:/folder",
                        "//drive/folder/" to "drive:/folder",
                        "//drive//folder" to "drive:/folder",
                        "//drive/drive" to "drive:/drive",
                        "//drive/drive/" to "drive:/drive",
                    ),
                RemoteItem("storage", "local").apply { setIsPathAlias(true) } to
                    mapOf(
                        "//storage" to "storage:/",
                        "//storage/" to "storage:/",
                        "//storage/folder" to "storage://folder",
                        "//storage/folder/" to "storage://folder",
                        "//storage//folder" to "storage://folder",
                        "//storage/storage" to "storage://storage",
                    ),
            )
        for ((remote, expectedByPath) in cases) {
            for ((remotePath, expected) in expectedByPath) {
                val (process, args) = runSync(remote, remotePath)
                assertNotNull("${remote.name} $remotePath", process)
                val remoteArg = remoteArgument(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, args!!)
                assertEquals("${remote.name} $remotePath", expected, remoteArg)
            }
        }
    }

    @Test
    fun legacyAndRelativeSyncPathsKeepDestinations() {
        val normal = RemoteItem("drive", "drive")
        val alias = RemoteItem("storage", "local").apply { setIsPathAlias(true) }
        val cases =
            listOf(
                Triple(normal, "/drive", "drive:"),
                Triple(normal, "/drive/", "drive:"),
                Triple(normal, "//drive", "drive:"),
                Triple(normal, "//drive/", "drive:"),
                Triple(normal, "/folder", "drive:/folder"),
                Triple(normal, "/folder/", "drive:/folder"),
                Triple(normal, "/a/b", "drive:/a/b"),
                Triple(normal, "/a/b/", "drive:/a/b"),
                Triple(normal, "folder", "drive:folder"),
                Triple(normal, "folder/", "drive:folder"),
                Triple(alias, "/storage", "storage:/"),
                Triple(alias, "/storage/", "storage:/"),
                Triple(alias, "//storage", "storage:/"),
                Triple(alias, "//storage/", "storage:/"),
                Triple(alias, "/folder", "storage://folder"),
                Triple(alias, "/folder/", "storage://folder"),
                Triple(alias, "/a/b", "storage://a/b"),
                Triple(alias, "folder", "storage:/folder"),
                Triple(alias, "//storage/folder", "storage://folder"),
                Triple(alias, "//storage/folder/", "storage://folder"),
            )
        for ((remote, remotePath, expected) in cases) {
            val (process, args) = runSync(remote, remotePath)
            assertNotNull("${remote.name} $remotePath", process)
            val remoteArg = remoteArgument(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, args!!)
            assertEquals("${remote.name} $remotePath", expected, remoteArg)
        }
    }

    @Test
    fun wrappedLocalRemotesDoNotReceiveManagedLocalPrefixForAllSyncDirections() {
        val remotes =
            listOf(
                RemoteItem("crypt", "local").apply { setIsCrypt(true) },
                RemoteItem("alias", "local").apply { setIsAlias(true) },
                RemoteItem("cache", "local").apply { setIsCache(true) },
            )
        for (remote in remotes) {
            val rootResult = RemoteFolderPickerLogic.resultPath(remote.name, "//${remote.name}")
            val nestedResult = RemoteFolderPickerLogic.resultPath(remote.name, "//${remote.name}/folder")
            for (direction in allSyncDirections) {
                val (rootProcess, rootArgs) = runSync(remote, rootResult, direction)
                assertNotNull("${remote.name} root direction $direction", rootProcess)
                assertEquals(
                    "${remote.name} root direction $direction",
                    "${remote.name}:",
                    remoteArgument(direction, rootArgs!!),
                )
                val (nestedProcess, nestedArgs) = runSync(remote, nestedResult, direction)
                assertNotNull("${remote.name} nested direction $direction", nestedProcess)
                assertEquals(
                    "${remote.name} nested direction $direction",
                    "${remote.name}:/folder",
                    remoteArgument(direction, nestedArgs!!),
                )
            }
        }
    }

    @Test
    fun ambiguousOrMismatchedCanonicalPathsFailWithoutSpawning() {
        val invalidPaths =
            listOf(
                "//",
                "//other/folder",
                "//other/folder/",
                "//drive-other/folder",
                "///drive",
            )
        for (remotePath in invalidPaths) {
            val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
            val fileSystem =
                RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))

            val process =
                fileSystem.sync(
                    RemoteItem("drive", "drive"),
                    "/local",
                    remotePath,
                    SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                    SyncOptions(false, ArrayList(), false),
                )

            assertEquals(remotePath, null, process)
            assertEquals(remotePath, null, captured.get())
        }
    }

    @Test
    fun traversalSegmentsFailWithoutSpawningForAllDirections() {
        val normal = RemoteItem("drive", "drive")
        val managedLocal = RemoteItem("local", "local")
        val invalidCases =
            listOf(
                normal to "//drive/../x",
                normal to "/../x",
                normal to "//drive/a/../b",
                normal to "//drive/./x",
                normal to "/./x",
                normal to "./x",
                normal to "../x",
                normal to "folder/../x",
                normal to "//drive//../outside",
                managedLocal to "//local/../outside",
                managedLocal to "//local//../outside",
                managedLocal to "/../outside",
                managedLocal to "/local/../outside",
            )
        for ((remote, remotePath) in invalidCases) {
            for (direction in allSyncDirections) {
                val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
                val fileSystem =
                    RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))

                val process =
                    fileSystem.sync(
                        remote,
                        "/local",
                        remotePath,
                        direction,
                        SyncOptions(false, ArrayList(), false),
                    )

                val label = "${remote.name} $remotePath direction $direction"
                assertNull(label, process)
                assertNull(label, captured.get())
            }
        }
    }

    @Test
    fun structuredSftpSyncTargetsDistinguishHomeAbsoluteRootAndNestedPathsInAllDirections() {
        val remote = RemoteItem("drive", "sftp")
        val homeRoot = SyncRemoteTarget.create("drive", rootMode = false, relativeSegments = emptyList())
        val absoluteRoot = SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = emptyList())
        val absoluteSameNamedChild =
            SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = listOf("drive"))
        val absoluteOrdinaryChild =
            SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = listOf("folder"))
        val homeSameNamedChild =
            SyncRemoteTarget.create("drive", rootMode = false, relativeSegments = listOf("drive"))
        val homeNestedChild =
            SyncRemoteTarget.create("drive", rootMode = false, relativeSegments = listOf("folder", "sub"))
        val absoluteNestedChild =
            SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = listOf("folder", "sub"))
        val cases =
            listOf(
                homeRoot to "drive:",
                absoluteRoot to "drive:/",
                absoluteSameNamedChild to "drive:/drive",
                absoluteOrdinaryChild to "drive:/folder",
                homeSameNamedChild to "drive:drive",
                homeNestedChild to "drive:folder/sub",
                absoluteNestedChild to "drive:/folder/sub",
            )
        for ((target, expected) in cases) {
            for (direction in allSyncDirections) {
                val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
                val fileSystem =
                    RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))
                val process =
                    fileSystem.sync(
                        remote,
                        "/local",
                        target,
                        direction,
                        SyncOptions(false, ArrayList(), false),
                    )
                val label = "$target direction $direction"
                assertNotNull(label, process)
                assertEquals(label, expected, remoteArgument(direction, captured.get().first.toList()))
            }
        }
    }

    @Test
    fun invalidStructuredSyncTargetsFailWithoutSpawningForAllDirections() {
        val remote = RemoteItem("drive", "sftp")
        val invalidTargets =
            listOf(
                SyncRemoteTarget(0, "drive", rootMode = true, relativeSegments = emptyList()),
                SyncRemoteTarget(2, "drive", rootMode = true, relativeSegments = emptyList()),
                SyncRemoteTarget.create("", rootMode = true, relativeSegments = emptyList()),
                SyncRemoteTarget.create("other", rootMode = true, relativeSegments = emptyList()),
                SyncRemoteTarget.create("drive/evil", rootMode = true, relativeSegments = emptyList()),
                SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = listOf("")),
                SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = listOf(".")),
                SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = listOf("..")),
                SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = listOf("a/b")),
            )
        for (target in invalidTargets) {
            for (direction in allSyncDirections) {
                val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
                val fileSystem =
                    RcloneFileSystem(context, RcloneProcessRunner(context, recordingExecutor(captured)))
                val process =
                    fileSystem.sync(
                        remote,
                        "/local",
                        target,
                        direction,
                        SyncOptions(false, ArrayList(), false),
                    )
                val label = "$target direction $direction"
                assertNull(label, process)
                assertNull(label, captured.get())
            }
        }
    }

    @Test
    fun legacyAbsoluteFilesystemRootMapsToRemoteRootForSync() {
        val normal = RemoteItem("drive", "sftp")
        val alias = RemoteItem("storage", "local").apply { setIsPathAlias(true) }
        val cases =
            listOf(
                Triple(normal, "/", "drive:/"),
                Triple(alias, "/", "storage:/"),
            )
        for ((remote, remotePath, expected) in cases) {
            val (process, args) = runSync(remote, remotePath)
            assertNotNull("${remote.name} $remotePath", process)
            assertEquals(
                "${remote.name} $remotePath",
                expected,
                remoteArgument(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, args!!),
            )
        }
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
