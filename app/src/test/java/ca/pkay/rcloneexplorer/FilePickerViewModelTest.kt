package ca.pkay.rcloneexplorer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerEntry
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerListingError
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerState
import ca.pkay.rcloneexplorer.feature.explorer.SortField
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FilePickerViewModelTest {
    private companion object {
        const val LARGE_DIRECTORY_SIZE = 5_000
    }

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private class FakeSortPreference(
        var value: Int = SortOrder.ALPHA_ASCENDING,
    ) : FilePickerSortPreference {
        val writes = ArrayList<Int>()

        override fun read(): Int = value

        override fun write(sortOrder: Int) {
            value = sortOrder
            writes.add(sortOrder)
        }
    }

    private inner class BackNavigationFixture {
        val root = "/storage/root"
        val child = "$root/child"
        val rootEntries = listOf(entry("child", child, isDir = true))
        val staleEntries = listOf(entry("stale.txt", "$child/stale.txt"))
        val rootCalls = AtomicInteger(0)
        private val startedGate = CountDownLatch(1)
        private val releaseGate = CountDownLatch(1)
        private val finishedGate = CountDownLatch(1)

        fun lister(): (String) -> List<FilePickerEntry> =
            { path ->
                when (path) {
                    root -> {
                        rootCalls.incrementAndGet()
                        rootEntries
                    }

                    child -> {
                        startedGate.countDown()
                        try {
                            assertTrue(
                                "child listing was not released",
                                releaseGate.await(5, TimeUnit.SECONDS),
                            )
                            staleEntries
                        } finally {
                            finishedGate.countDown()
                        }
                    }

                    else -> {
                        throw IOException("unexpected path $path")
                    }
                }
            }

        fun awaitChildStarted() {
            assertTrue("child listing did not start", startedGate.await(2, TimeUnit.SECONDS))
        }

        fun releaseChild() {
            releaseGate.countDown()
        }

        fun awaitChildFinished() {
            assertTrue("stale child listing did not finish", finishedGate.await(2, TimeUnit.SECONDS))
        }
    }

    private fun entry(
        name: String,
        path: String,
        isDir: Boolean = false,
        size: Long = 0,
        modTime: Long = 0,
    ) = FilePickerEntry(name, path, size, modTime, isDir)

    private fun largeDirectory(
        root: String,
        count: Int = LARGE_DIRECTORY_SIZE,
    ): List<FilePickerEntry> =
        (count - 1 downTo 0).map { index ->
            val suffix = index.toString().padStart(4, '0')
            entry("file-$suffix", "$root/file-$index", size = index.toLong(), modTime = index.toLong())
        }

    private fun viewModel(
        dispatcher: CoroutineDispatcher,
        lister: (String) -> List<FilePickerEntry>?,
        roots: List<String>,
        fallback: String = roots.firstOrNull().orEmpty(),
        sortPreference: FakeSortPreference = FakeSortPreference(),
    ): FilePickerViewModel =
        FilePickerViewModel(
            application = ApplicationProvider.getApplicationContext<Application>(),
            sortPreference = sortPreference,
            lister = lister,
            ioDispatcher = dispatcher,
            storageRootsProvider = { roots },
            fallbackRootProvider = { fallback },
        )

    private fun numberedEntriesDescending(
        root: String,
        count: Int,
    ): List<FilePickerEntry> =
        (0 until count)
            .map { index ->
                val suffix = index.toString().padStart(3, '0')
                entry("file-$suffix", "$root/file-$index")
            }.reversed()

    private fun awaitState(
        viewModel: FilePickerViewModel,
        timeoutMillis: Long = 5_000,
        condition: (FilePickerState) -> Boolean,
    ) {
        val scheduler = mainDispatcherRule.dispatcher.scheduler
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            scheduler.advanceUntilIdle()
            if (condition(viewModel.state.value)) return
            Thread.sleep(5)
        }
        scheduler.advanceUntilIdle()
        assertTrue("condition not met for state ${viewModel.state.value}", condition(viewModel.state.value))
    }

    private fun closedExecutor(
        prefix: String,
        threads: Int = 1,
    ) = Executors.newFixedThreadPool(threads) { runnable ->
        Thread(runnable, prefix).apply { isDaemon = true }
    }

    @Test(timeout = 15_000)
    fun initializeListsAndSortsLargeVolumeOffMainThread() {
        val root = "/storage/fake-primary"
        val rawEntries = largeDirectory(root)
        val listerThread = AtomicReference<Thread>()
        val listingStarted = CountDownLatch(1)
        val releaseListing = CountDownLatch(1)
        val executor = closedExecutor("picker-io-test")
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val viewModel =
                viewModel(
                    dispatcher = dispatcher,
                    lister = { path ->
                        assertEquals(root, path)
                        listerThread.set(Thread.currentThread())
                        listingStarted.countDown()
                        assertTrue(
                            "slow listing was not released",
                            releaseListing.await(5, TimeUnit.SECONDS),
                        )
                        rawEntries
                    },
                    roots = listOf(root),
                )

            val begin = System.nanoTime()
            viewModel.initialize(false, null, null)
            val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin)
            assertTrue("initialize blocked the main thread for ${elapsedMillis}ms", elapsedMillis < 500)

            mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()
            assertTrue("listing did not start", listingStarted.await(2, TimeUnit.SECONDS))
            assertNotSame(Thread.currentThread(), listerThread.get())
            assertTrue(listerThread.get().name.startsWith("picker-io-test"))
            assertTrue(viewModel.state.value.isLoading)

            releaseListing.countDown()
            awaitState(viewModel) {
                !it.isLoading && it.entries.size == LARGE_DIRECTORY_SIZE
            }
            val state = viewModel.state.value
            assertEquals(root, state.rootPath)
            assertEquals(root, state.currentPath)
            assertNull(state.error)
            assertEquals("file-0000", state.entries.first().name)
            assertEquals("file-${LARGE_DIRECTORY_SIZE - 1}", state.entries.last().name)
        } finally {
            releaseListing.countDown()
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test(timeout = 15_000)
    fun backNavigationStaysResponsiveDuringSlowListingAndStaleResultIsIgnored() {
        val fixture = BackNavigationFixture()
        val executor = closedExecutor("picker-io-test", threads = 2)
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val viewModel = viewModel(dispatcher, fixture.lister(), listOf(fixture.root))
            viewModel.initialize(false, null, null)
            awaitState(viewModel) {
                !it.isLoading && it.currentPath == fixture.root && it.entries == fixture.rootEntries
            }

            viewModel.openDirectory(fixture.child)
            assertEquals(fixture.child, viewModel.state.value.currentPath)
            assertTrue(viewModel.state.value.isLoading)
            mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()
            fixture.awaitChildStarted()

            val begin = System.nanoTime()
            viewModel.navigateUp()
            val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin)
            assertTrue("back navigation blocked for ${elapsedMillis}ms", elapsedMillis < 500)
            assertEquals(fixture.root, viewModel.state.value.currentPath)
            assertTrue(viewModel.state.value.isLoading)

            awaitState(viewModel) {
                !it.isLoading && it.currentPath == fixture.root && it.entries == fixture.rootEntries
            }
            assertTrue("parent directory was not reloaded", fixture.rootCalls.get() >= 2)

            fixture.releaseChild()
            fixture.awaitChildFinished()
            repeat(5) {
                Thread.sleep(5)
                mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()
            }
            assertEquals(fixture.root, viewModel.state.value.currentPath)
            assertEquals(fixture.rootEntries, viewModel.state.value.entries)
            assertNull(viewModel.state.value.error)
        } finally {
            fixture.releaseChild()
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test(timeout = 15_000)
    fun unavailableDirectoryShowsErrorInsteadOfSilentEmptyFolder() {
        val root = "/storage/root"
        val unavailable = "$root/disconnected"
        val rootEntries = listOf(entry("disconnected", unavailable, isDir = true))
        val executor = closedExecutor("picker-io-test")
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val viewModel =
                viewModel(
                    dispatcher = dispatcher,
                    lister = { path ->
                        when (path) {
                            root -> rootEntries
                            else -> throw IOException("storage unavailable: $path")
                        }
                    },
                    roots = listOf(root),
                )

            viewModel.initialize(false, null, null)
            awaitState(viewModel) { !it.isLoading && it.entries == rootEntries }

            viewModel.openDirectory(unavailable)
            awaitState(viewModel) { !it.isLoading && it.currentPath == unavailable }
            val state = viewModel.state.value
            assertTrue(state.entries.isEmpty())
            assertEquals(unavailable, state.error?.path)
            val effect = runBlocking { withTimeout(1_000) { viewModel.effects.first() } }
            assertEquals(FilePickerViewModel.Effect.ShowDirectoryError, effect)
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test(timeout = 15_000)
    fun switchingToDisconnectedStorageVolumeShowsError() {
        val root = "/storage/root"
        val disconnected = "/storage/disconnected"
        val executor = closedExecutor("picker-io-test")
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val viewModel =
                viewModel(
                    dispatcher = dispatcher,
                    lister = { path ->
                        when (path) {
                            root -> emptyList()
                            else -> throw IOException("storage unavailable: $path")
                        }
                    },
                    roots = listOf(root, disconnected),
                )

            viewModel.initialize(false, null, null)
            awaitState(viewModel) { !it.isLoading && it.rootPath == root }

            viewModel.switchStorage(disconnected)
            awaitState(viewModel) { !it.isLoading && it.currentPath == disconnected }
            val state = viewModel.state.value
            assertEquals(disconnected, state.rootPath)
            assertEquals(disconnected, state.error?.path)
            assertTrue(state.entries.isEmpty())
            val effect = runBlocking { withTimeout(1_000) { viewModel.effects.first() } }
            assertEquals(FilePickerViewModel.Effect.ShowDirectoryError, effect)
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test(timeout = 15_000)
    fun explicitSortRunsOffMainThread() {
        val root = "/storage/root"
        val rawEntries = numberedEntriesDescending(root, 500)
        val preference = FakeSortPreference()
        val executor = closedExecutor("picker-io-test")
        val dispatcher = executor.asCoroutineDispatcher()
        val blockerStarted = CountDownLatch(1)
        val releaseBlocker = CountDownLatch(1)
        try {
            val viewModel =
                viewModel(
                    dispatcher = dispatcher,
                    lister = { rawEntries },
                    roots = listOf(root),
                    sortPreference = preference,
                )

            viewModel.initialize(false, null, null)
            awaitState(viewModel) {
                !it.isLoading && it.entries.size == rawEntries.size
            }
            assertEquals(
                "file-000",
                viewModel.state.value.entries
                    .first()
                    .name,
            )

            executor.submit {
                blockerStarted.countDown()
                releaseBlocker.await(5, TimeUnit.SECONDS)
            }
            assertTrue("background blocker did not start", blockerStarted.await(2, TimeUnit.SECONDS))

            val begin = System.nanoTime()
            viewModel.sortBySelection(SortField.NAME, ascending = false)
            val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin)
            assertTrue("sort blocked the main thread for ${elapsedMillis}ms", elapsedMillis < 500)
            assertEquals(
                "file-000",
                viewModel.state.value.entries
                    .first()
                    .name,
            )

            releaseBlocker.countDown()
            awaitState(viewModel) {
                it.sortOrder == SortOrder.ALPHA_DESCENDING &&
                    it.entries.first().name == "file-499"
            }
            assertEquals(SortOrder.ALPHA_DESCENDING, preference.value)
            assertEquals(
                "file-000",
                viewModel.state.value.entries
                    .last()
                    .name,
            )
        } finally {
            releaseBlocker.countDown()
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test(timeout = 15_000)
    fun createFolderRunsOffMainAndRefreshesCurrentDirectory() {
        val tempRoot =
            File(System.getProperty("java.io.tmpdir"), "file-picker-vm").apply {
                deleteRecursively()
                mkdirs()
            }
        val root = tempRoot.absolutePath
        val executor = closedExecutor("picker-io-test")
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val viewModel =
                viewModel(
                    dispatcher = dispatcher,
                    lister = { path ->
                        ca.pkay.rcloneexplorer.feature.explorer.FilePickerLogic
                            .listDirectory(path)
                    },
                    roots = listOf(root),
                )

            viewModel.initialize(false, null, null)
            awaitState(viewModel) { !it.isLoading && it.currentPath == root }

            viewModel.createFolder("Backup")
            awaitState(viewModel) {
                !it.isLoading && it.entries.map { entry -> entry.name } == listOf("Backup")
            }
            assertTrue(File(tempRoot, "Backup").isDirectory)

            val created = viewModel.state.value
            viewModel.createFolder("Backup")
            awaitState(viewModel) { !it.isLoading }
            assertEquals(created, viewModel.state.value)
        } finally {
            dispatcher.close()
            executor.shutdownNow()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun storageErrorDropsSavedSelectionAndBlocksCompletion() {
        val vm =
            viewModel(
                dispatcher = mainDispatcherRule.dispatcher,
                lister = { null },
                roots = listOf("/storage/root"),
            )
        vm.initialize(
            destinationPickerType = false,
            savedPath = null,
            savedSelection = listOf("/saved/file.txt"),
        )
        awaitState(vm) { !it.isLoading && it.listingError != null }

        val state = vm.state.value
        assertEquals(FilePickerListingError.STORAGE_UNAVAILABLE, state.listingError)
        assertTrue(state.selectedPaths.isEmpty())
        assertFalse(state.hasSelection)
        vm.toggleSelection("/saved/file.txt")
        vm.toggleSelectAll()
        assertTrue(
            vm.state.value.selectedPaths
                .isEmpty(),
        )
        assertEquals(
            FilePickerViewModel.Effect.ShowDirectoryError,
            runBlocking { withTimeout(1_000) { vm.effects.first() } },
        )
        vm.complete()
        assertNull(runBlocking { withTimeoutOrNull(100) { vm.effects.first() } })
    }

    @Test
    fun destinationCompletionIsBlockedWhileStorageUnavailableAndWorksOtherwise() {
        val unavailable =
            viewModel(
                dispatcher = mainDispatcherRule.dispatcher,
                lister = { null },
                roots = listOf("/storage/unavailable"),
            )
        unavailable.initialize(
            destinationPickerType = true,
            savedPath = null,
            savedSelection = null,
        )
        awaitState(unavailable) { !it.isLoading && it.listingError != null }
        assertEquals(
            FilePickerListingError.STORAGE_UNAVAILABLE,
            unavailable.state.value.listingError,
        )
        assertEquals(
            FilePickerViewModel.Effect.ShowDirectoryError,
            runBlocking { withTimeout(1_000) { unavailable.effects.first() } },
        )
        unavailable.complete()
        assertNull(runBlocking { withTimeoutOrNull(100) { unavailable.effects.first() } })

        val root = "/storage/root"
        val available =
            viewModel(
                dispatcher = mainDispatcherRule.dispatcher,
                lister = { emptyList() },
                roots = listOf(root),
            )
        available.initialize(
            destinationPickerType = true,
            savedPath = null,
            savedSelection = null,
        )
        awaitState(available) { !it.isLoading && it.rootPath == root }
        assertNull(available.state.value.listingError)
        available.complete()
        val effect = runBlocking { withTimeoutOrNull(1_000) { available.effects.first() } }
        assertTrue(effect is FilePickerViewModel.Effect.ReturnDestination)
        assertEquals(
            available.state.value.currentPath,
            (effect as FilePickerViewModel.Effect.ReturnDestination).path,
        )
    }

    @Test(timeout = 15_000)
    fun actionsAreIgnoredBeforeInitializationAndDuringInitialListing() {
        val root = "/storage/root"
        val calls = AtomicInteger(0)
        val preference = FakeSortPreference()
        val vm =
            viewModel(
                dispatcher = mainDispatcherRule.dispatcher,
                lister = {
                    calls.incrementAndGet()
                    listOf(entry("saved.txt", "$root/saved.txt"))
                },
                roots = listOf(root),
                sortPreference = preference,
            )

        vm.complete()
        vm.toggleSelection("$root/before-init.txt")
        vm.toggleSelectAll()
        vm.sortBySelection(SortField.NAME, ascending = false)
        vm.createFolder("BeforeInit")
        vm.switchStorage(root)
        vm.retry()
        assertNull(runBlocking { withTimeoutOrNull(100) { vm.effects.first() } })
        assertEquals(0, calls.get())
        assertTrue(preference.writes.isEmpty())

        vm.initialize(
            destinationPickerType = false,
            savedPath = null,
            savedSelection = listOf("$root/saved.txt"),
        )
        assertTrue(vm.state.value.isLoading)
        assertFalse(vm.state.value.actionsEnabled)
        vm.complete()
        vm.toggleSelection("$root/during-loading.txt")
        vm.toggleSelectAll()
        vm.sortBySelection(SortField.SIZE, ascending = false)
        vm.createFolder("DuringLoading")
        vm.switchStorage("/storage/other")
        assertNull(runBlocking { withTimeoutOrNull(100) { vm.effects.first() } })
        assertEquals(0, calls.get())
        assertTrue(preference.writes.isEmpty())

        awaitState(vm) { !it.isLoading && it.rootPath == root }
        assertEquals(1, calls.get())
        assertTrue(preference.writes.isEmpty())
        assertEquals(listOf("$root/saved.txt"), vm.state.value.selectedPaths)
    }

    @Test(timeout = 15_000)
    fun errorStateBlocksCompleteSortCreateFolderSelectAllAndStorageSwitch() {
        val root = "/storage/root"
        val other = "/storage/other"
        val calls = AtomicInteger(0)
        val preference = FakeSortPreference()
        val vm =
            viewModel(
                dispatcher = mainDispatcherRule.dispatcher,
                lister = {
                    calls.incrementAndGet()
                    null
                },
                roots = listOf(root, other),
                sortPreference = preference,
            )
        vm.initialize(
            destinationPickerType = true,
            savedPath = null,
            savedSelection = null,
        )
        awaitState(vm) { !it.isLoading && it.listingError != null }
        assertEquals(
            FilePickerViewModel.Effect.ShowDirectoryError,
            runBlocking { withTimeout(1_000) { vm.effects.first() } },
        )
        val failed = vm.state.value
        assertFalse(failed.actionsEnabled)

        vm.complete()
        vm.toggleSelection("$root/file.txt")
        vm.toggleSelectAll()
        vm.sortBySelection(SortField.NAME, ascending = true)
        vm.createFolder("Blocked")
        vm.switchStorage(other)
        mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()

        assertEquals(failed, vm.state.value)
        assertEquals(1, calls.get())
        assertTrue(preference.writes.isEmpty())
        assertNull(runBlocking { withTimeoutOrNull(100) { vm.effects.first() } })
    }

    @Test(timeout = 15_000)
    @Suppress("LongMethod")
    fun retryReloadsFailedCurrentDirectoryAndNoOpsWhenHealthy() {
        val root = "/storage/root"
        val child = "$root/child"
        val childEntry = entry("child", child, isDir = true)
        val childEntries = listOf(entry("recovered.txt", "$child/recovered.txt"))
        val childCalls = AtomicInteger(0)
        val vm =
            viewModel(
                dispatcher = mainDispatcherRule.dispatcher,
                lister = { path ->
                    when (path) {
                        root -> {
                            listOf(childEntry)
                        }

                        child -> {
                            if (childCalls.incrementAndGet() == 1) {
                                null
                            } else {
                                childEntries
                            }
                        }

                        else -> {
                            throw IOException("unexpected path $path")
                        }
                    }
                },
                roots = listOf(root),
            )
        vm.initialize(
            destinationPickerType = false,
            savedPath = null,
            savedSelection = null,
        )
        awaitState(vm) { !it.isLoading && it.entries == listOf(childEntry) }

        vm.openDirectory(child)
        awaitState(vm) { !it.isLoading && it.currentPath == child && it.error != null }
        assertEquals(
            FilePickerViewModel.Effect.ShowDirectoryError,
            runBlocking { withTimeout(1_000) { vm.effects.first() } },
        )

        vm.retry()
        val loading = vm.state.value
        assertTrue(loading.isLoading)
        assertFalse(loading.actionsEnabled)
        assertNull(loading.error)
        assertNull(loading.listingError)
        assertTrue(loading.entries.isEmpty())
        assertEquals(child, loading.currentPath)
        assertEquals(root, loading.rootPath)

        awaitState(vm) { !it.isLoading && it.entries == childEntries }
        val recovered = vm.state.value
        assertEquals(child, recovered.currentPath)
        assertEquals(root, recovered.rootPath)
        assertNull(recovered.error)
        assertNull(recovered.listingError)
        assertEquals(2, childCalls.get())

        vm.retry()
        mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()
        assertEquals(2, childCalls.get())
        assertEquals(recovered, vm.state.value)
    }
}
