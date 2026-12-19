package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFolderPickerEffectHandlerTest {
    private data class LoadCall(
        val remote: RemoteItem,
        val path: String,
        val startAtRoot: Boolean,
        val silent: Boolean,
    )

    private data class Delivery(
        val path: String,
        val remoteName: String?,
        val rootMode: Boolean,
    )

    private class FakeMaker(
        private val result: Boolean = true,
        private val calls: MutableList<String>? = null,
    ) : RemoteFolderPickerDirectoryMaker {
        override suspend fun makeDirectory(
            remote: RemoteItem,
            path: String,
            startAtRoot: Boolean,
        ): Boolean {
            calls?.add("${remote.name}:$path:$startAtRoot")
            return result
        }
    }

    private class Harness {
        var remote: RemoteItem? = RemoteItem("drive", "drive")
        var remoteName: String? = "drive"
        var rcloneAvailable = true
        var startAtRoot = false
        var isAdded = true
        var maker: RemoteFolderPickerDirectoryMaker? = null

        val events = mutableListOf<String>()
        val loadCalls = mutableListOf<LoadCall>()
        var delivered: Delivery? = null
        val toasts = mutableListOf<Pair<Int, Boolean>>()
        val finished = mutableListOf<Pair<String, Boolean>>()
        val cancelledMakeDirs = mutableListOf<String>()
        val sortOrders = mutableListOf<Int>()
        val goToPreferences = mutableListOf<Pair<Boolean, Boolean>>()
        val launchedBlocks = mutableListOf<suspend () -> Unit>()
        val launchedJobs = mutableListOf<Job>()
        var launchOverride: ((suspend () -> Unit) -> Job)? = null
        val errors = mutableListOf<Throwable>()

        val handler =
            RemoteFolderPickerEffectHandler(
                RemoteFolderPickerEffectOperations(
                    remoteItem = { remote },
                    remoteName = { remoteName },
                    rcloneAvailable = { rcloneAvailable },
                    startAtRoot = { startAtRoot },
                    cancelListing = { events += "cancel" },
                    loadDirectory = { remoteItem, path, rootMode, silent ->
                        loadCalls += LoadCall(remoteItem, path, rootMode, silent)
                    },
                    deliverDirectoryResult = { path, remoteNameValue, rootMode ->
                        events += "deliver"
                        delivered = Delivery(path, remoteNameValue, rootMode)
                    },
                    exitPicker = { events += "exit" },
                    showNewFolderDialog = { events += "newFolderDialog" },
                    showToast = { messageRes, isError -> toasts += messageRes to isError },
                    onMakeDirectoryFinished = { path, success -> finished += path to success },
                    onMakeDirectoryCancelled = { path -> cancelledMakeDirs += path },
                    saveSortOrder = { sortOrders += it },
                    saveGoToPreference = { rootMode, isDefault ->
                        goToPreferences += rootMode to isDefault
                    },
                    launchMakeDirectory = { block ->
                        launchOverride?.invoke(block)
                            ?: Job().also {
                                launchedBlocks += block
                                launchedJobs += it
                            }
                    },
                    isAdded = { isAdded },
                    makeDirectoryProvider = { maker },
                    logError = { _, error -> errors += error },
                ),
            )

        fun runNextLaunch() {
            val block = launchedBlocks.removeAt(0)
            runBlocking { block() }
        }
    }

    @Test
    fun cancelListingDelegatesToOperation() {
        val harness = Harness()

        harness.handler.handle(RemoteFolderPickerEffect.CancelListing)

        assertEquals(listOf("cancel"), harness.events)
    }

    @Test
    fun loadDirectoryUsesListingPathOnlyForMatchingRemoteWhenRcloneAvailable() {
        val harness = Harness()
        val effect =
            RemoteFolderPickerEffect.LoadDirectory(
                remoteName = "drive",
                path = "//drive/folder/child",
                startAtRoot = true,
                silent = true,
            )

        harness.handler.handle(effect)
        assertEquals(
            listOf(LoadCall(harness.remote!!, "folder/child", true, true)),
            harness.loadCalls,
        )

        harness.rcloneAvailable = false
        harness.handler.handle(effect)
        assertEquals(1, harness.loadCalls.size)

        harness.rcloneAvailable = true
        harness.handler.handle(effect.copy(remoteName = "other"))
        assertEquals(1, harness.loadCalls.size)

        harness.remote = null
        harness.handler.handle(effect)
        assertEquals(1, harness.loadCalls.size)
    }

    @Test
    fun directorySelectedDeliversResultWithRootModeThenExits() {
        val harness =
            Harness().apply {
                remoteName = "drive"
                startAtRoot = true
            }

        harness.handler.handle(RemoteFolderPickerEffect.DirectorySelected("/folder"))

        assertEquals(Delivery("/folder", "drive", true), harness.delivered)
        assertEquals(listOf("deliver", "exit"), harness.events)
    }

    @Test
    fun simpleEffectsRouteDialogsToastsAndSortOrder() {
        val harness = Harness()

        harness.handler.handle(RemoteFolderPickerEffect.ShowDirectoryError)
        harness.handler.handle(RemoteFolderPickerEffect.ShowNewFolderDialog)
        harness.handler.handle(RemoteFolderPickerEffect.FolderCreated)
        harness.handler.handle(RemoteFolderPickerEffect.FolderCreationFailed)
        harness.handler.handle(RemoteFolderPickerEffect.SaveSortOrder(6))

        assertEquals(listOf("newFolderDialog"), harness.events)
        assertEquals(
            listOf(
                R.string.error_getting_dir_content to true,
                R.string.make_directory_success to false,
                R.string.error_mkdir to true,
            ),
            harness.toasts,
        )
        assertEquals(listOf(6), harness.sortOrders)
    }

    @Test
    fun saveGoToPreferenceOnlyRunsForSftpRemote() {
        val harness = Harness()

        harness.remote = RemoteItem("drive", "sftp")
        harness.handler.handle(RemoteFolderPickerEffect.SaveGoToPreference(true, true))
        harness.handler.handle(RemoteFolderPickerEffect.SaveGoToPreference(false, false))

        assertEquals(listOf(true to true, false to false), harness.goToPreferences)

        harness.remote = RemoteItem("drive", "drive")
        harness.handler.handle(RemoteFolderPickerEffect.SaveGoToPreference(true, true))
        harness.remote = null
        harness.handler.handle(RemoteFolderPickerEffect.SaveGoToPreference(true, true))
        assertEquals(2, harness.goToPreferences.size)
    }

    @Test
    fun makeDirectoryUsesStartAtRootPathAndReportsSuccess() {
        val calls = mutableListOf<String>()
        val harness =
            Harness().apply {
                startAtRoot = true
                maker = FakeMaker(result = true, calls = calls)
            }

        harness.handler.handle(
            RemoteFolderPickerEffect.MakeDirectory(
                newPath = "//drive/new folder",
                pathWhenStarted = "//drive",
            ),
        )

        assertTrue(harness.finished.isEmpty())
        harness.runNextLaunch()

        assertEquals(listOf("drive:/new folder:true"), calls)
        assertEquals(listOf("//drive" to true), harness.finished)
    }

    @Test
    fun makeDirectoryUsesStartAtRootAtLaunchTimeForDirectoryMakerCall() {
        val calls = mutableListOf<String>()
        val harness =
            Harness().apply {
                startAtRoot = false
                maker = FakeMaker(calls = calls)
            }

        harness.handler.handle(
            RemoteFolderPickerEffect.MakeDirectory(
                newPath = "//drive/new",
                pathWhenStarted = "//drive",
            ),
        )
        harness.startAtRoot = true
        harness.runNextLaunch()

        assertEquals(listOf("drive:new:true"), calls)
        assertEquals(listOf("//drive" to true), harness.finished)
    }

    @Test
    fun makeDirectoryWithoutRemoteOrMakerFinishesFailedImmediately() {
        val missingRemote = Harness().apply { remote = null }
        missingRemote.handler.handle(
            RemoteFolderPickerEffect.MakeDirectory("//drive/new", "//drive"),
        )
        assertTrue(missingRemote.launchedBlocks.isEmpty())
        assertEquals(listOf("//drive" to false), missingRemote.finished)

        val missingMaker = Harness()
        missingMaker.handler.handle(
            RemoteFolderPickerEffect.MakeDirectory("//drive/new", "//drive"),
        )
        assertTrue(missingMaker.launchedBlocks.isEmpty())
        assertEquals(listOf("//drive" to false), missingMaker.finished)
    }

    @Test
    fun makeDirectoryExceptionIsLoggedAndReportedAsFailure() {
        val harness =
            Harness().apply {
                maker =
                    object : RemoteFolderPickerDirectoryMaker {
                        override suspend fun makeDirectory(
                            remote: RemoteItem,
                            path: String,
                            startAtRoot: Boolean,
                        ): Boolean = error("mkdir failed")
                    }
            }

        harness.handler.handle(
            RemoteFolderPickerEffect.MakeDirectory("//drive/new", "//drive"),
        )
        harness.runNextLaunch()

        assertEquals(listOf("//drive" to false), harness.finished)
        assertEquals(1, harness.errors.size)
        assertEquals("mkdir failed", harness.errors.single().message)
    }

    @Test
    fun makeDirectoryCancellationIsRethrownWithoutReporting() {
        val harness =
            Harness().apply {
                maker =
                    object : RemoteFolderPickerDirectoryMaker {
                        override suspend fun makeDirectory(
                            remote: RemoteItem,
                            path: String,
                            startAtRoot: Boolean,
                        ): Boolean = throw CancellationException("cancelled")
                    }
            }

        harness.handler.handle(
            RemoteFolderPickerEffect.MakeDirectory("//drive/new", "//drive"),
        )
        val block = harness.launchedBlocks.removeAt(0)
        assertThrows(CancellationException::class.java) {
            runBlocking { block() }
        }

        assertTrue(harness.finished.isEmpty())
        assertTrue(harness.errors.isEmpty())
    }

    @Test
    fun replacingMakeDirectoryCancelsPreviousJobAndIgnoresStaleCompletion() {
        val calls = mutableListOf<String>()
        val harness = Harness().apply { maker = FakeMaker(calls = calls) }

        harness.handler.handle(
            RemoteFolderPickerEffect.MakeDirectory("//drive/first", "//drive"),
        )
        val firstJob = harness.launchedJobs.single()
        harness.handler.handle(
            RemoteFolderPickerEffect.MakeDirectory("//drive/second", "//drive/folder"),
        )

        assertTrue(firstJob.isCancelled)
        assertEquals(2, harness.launchedBlocks.size)

        harness.runNextLaunch()
        assertTrue(harness.finished.isEmpty())
        harness.runNextLaunch()
        assertEquals(listOf("//drive/folder" to true), harness.finished)
        assertEquals(listOf("drive:first:false", "drive:second:false"), calls)
    }

    @Test
    fun detachedViewIgnoresCompletionUntilViewDestroyedReportsCancellation() {
        val harness = Harness().apply { maker = FakeMaker() }

        harness.handler.handle(
            RemoteFolderPickerEffect.MakeDirectory("//drive/new", "//drive"),
        )
        harness.isAdded = false
        harness.runNextLaunch()

        assertTrue(harness.finished.isEmpty())
        harness.handler.onViewDestroyed()
        assertEquals(listOf("//drive"), harness.cancelledMakeDirs)
    }

    @Test
    fun viewDestroyedCancelsActiveJobAndReportsPendingCancellation() {
        val harness = Harness().apply { maker = FakeMaker() }
        harness.handler.onViewDestroyed()
        assertTrue(harness.cancelledMakeDirs.isEmpty())

        harness.handler.handle(
            RemoteFolderPickerEffect.MakeDirectory("//drive/new", "//drive"),
        )
        val job = harness.launchedJobs.single()
        harness.handler.onViewDestroyed()

        assertTrue(job.isCancelled)
        assertEquals(listOf("//drive"), harness.cancelledMakeDirs)
    }

    @Test
    fun destroyAndDetachCleanupCancelWithoutCancellationCallback() {
        val destroyHarness = Harness().apply { maker = FakeMaker() }
        destroyHarness.handler.handle(
            RemoteFolderPickerEffect.MakeDirectory("//drive/new", "//drive"),
        )
        val destroyJob = destroyHarness.launchedJobs.single()
        destroyHarness.handler.onDestroyed()
        assertTrue(destroyJob.isCancelled)
        assertTrue(destroyHarness.cancelledMakeDirs.isEmpty())

        val detachHarness = Harness().apply { maker = FakeMaker() }
        detachHarness.handler.handle(
            RemoteFolderPickerEffect.MakeDirectory("//drive/new", "//drive"),
        )
        val detachJob = detachHarness.launchedJobs.single()
        detachHarness.handler.cancelForDetach()
        assertTrue(detachJob.isCancelled)
        detachHarness.handler.onViewDestroyed()
        assertTrue(detachHarness.cancelledMakeDirs.isEmpty())
        assertFalse(detachHarness.finished.isNotEmpty())
    }
}
