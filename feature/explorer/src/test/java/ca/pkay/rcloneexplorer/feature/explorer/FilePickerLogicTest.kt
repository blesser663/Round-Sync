@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.feature.explorer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FilePickerLogicTest {
    private val root = "/storage/root"
    private val directories =
        mapOf(
            root to
                listOf(
                    entry("notes.txt", "$root/notes.txt", size = 10, modTime = 5),
                    entry("Photos", "$root/Photos", isDir = true, modTime = 20),
                    entry("alpha.txt", "$root/alpha.txt", size = 99, modTime = 1),
                ),
            "$root/Photos" to listOf(entry("image.jpg", "$root/Photos/image.jpg", size = 500)),
        )

    private fun entry(
        name: String,
        path: String,
        size: Long = 0,
        modTime: Long = 0,
        isDir: Boolean = false,
    ) = FilePickerEntry(name, path, size, modTime, isDir)

    private fun lister(path: String): List<FilePickerEntry> = directories[path].orEmpty()

    private fun initialState(
        destination: Boolean = false,
        sortOrder: Int = SortOrder.ALPHA_ASCENDING,
    ) = FilePickerLogic.initialState(
        FilePickerState(
            rootPath = root,
            currentPath = root,
            storageRoots = listOf(root),
            destinationPickerType = destination,
            sortOrder = sortOrder,
        ),
        lister = ::lister,
    )

    @Test
    fun initialStateSortsDirectoriesFirstAndKeepsSelectionEmpty() {
        val state = initialState()
        assertEquals(listOf("Photos", "alpha.txt", "notes.txt"), state.entries.map { it.name })
        assertTrue(state.isEmpty == false)
        assertTrue(state.isAtRoot)
        assertFalse(state.showConfirmFab)
        assertTrue(state.showSelectAllAction)
        assertFalse(state.showNewFolderAction)
        assertEquals("root", state.currentDirectoryName)
    }

    @Test
    fun destinationModeShowsNewFolderInsteadOfSelectAll() {
        val state = initialState(destination = true)
        assertTrue(state.showNewFolderAction)
        assertFalse(state.showSelectAllAction)
    }

    @Test
    fun navigateIntoDirectoryClearsSelectionAndNavigateUpStopsAtRoot() {
        val initial = initialState()
        val selected = FilePickerLogic.toggleSelection(initial, "$root/alpha.txt")
        assertTrue(selected.hasSelection)
        assertTrue(selected.showConfirmFab)

        val opened = FilePickerLogic.openDirectory(selected, "$root/Photos", ::lister)
        assertEquals("$root/Photos", opened.currentPath)
        assertFalse(opened.hasSelection)
        assertEquals(listOf("image.jpg"), opened.entries.map { it.name })

        val up = FilePickerLogic.navigateUp(opened, ::lister)
        assertEquals(root, up.currentPath)
        assertEquals(root, FilePickerLogic.navigateUp(up, ::lister).currentPath)
    }

    @Test
    fun selectionToggleAndSelectAllMatchLegacyBehavior() {
        val initial = initialState()
        val one = FilePickerLogic.toggleSelection(initial, "$root/alpha.txt")
        val two = FilePickerLogic.toggleSelection(one, "$root/Photos")
        assertEquals(listOf("$root/alpha.txt", "$root/Photos"), two.selectedPaths)

        val toggledOff = FilePickerLogic.toggleSelection(two, "$root/alpha.txt")
        assertEquals(listOf("$root/Photos"), toggledOff.selectedPaths)

        val all = FilePickerLogic.toggleSelectAll(initial)
        assertEquals(
            listOf("$root/Photos", "$root/alpha.txt", "$root/notes.txt"),
            all.selectedPaths,
        )
        assertTrue(FilePickerLogic.toggleSelectAll(all).selectedPaths.isEmpty())
    }

    @Test
    fun destinationModeHidesSelectionAndIgnoresSelectionChanges() {
        val state = initialState(destination = true)
        assertTrue(state.showConfirmFab)
        val unchanged = FilePickerLogic.toggleSelection(state, "$root/alpha.txt")
        assertEquals(state, unchanged)
        assertEquals(state, FilePickerLogic.toggleSelectAll(state))
    }

    @Test
    fun explicitSortUpdatesTokenAndOrderWithoutClearingSelection() {
        val selected = FilePickerLogic.toggleSelection(initialState(), "$root/alpha.txt")
        val bySize = FilePickerLogic.sortBySelection(selected, SortField.SIZE, ascending = false)
        assertEquals(listOf("Photos", "alpha.txt", "notes.txt"), bySize.entries.map { it.name })
        assertEquals(SortOrder.SIZE_DESCENDING, bySize.sortOrder)
        assertEquals(listOf("$root/alpha.txt"), bySize.selectedPaths)

        val byDate = FilePickerLogic.sortBySelection(bySize, SortField.DATE, ascending = true)
        assertEquals(listOf("Photos", "alpha.txt", "notes.txt"), byDate.entries.map { it.name })
        assertEquals(SortOrder.MOD_TIME_ASCENDING, byDate.sortOrder)
        assertEquals(SortField.DATE, FilePickerLogic.sortFieldFor(SortOrder.MOD_TIME_ASCENDING))
        assertTrue(FilePickerLogic.isAscending(SortOrder.MOD_TIME_ASCENDING))
        assertEquals(SortField.NAME, FilePickerLogic.sortFieldFor(SortOrder.ALPHA_DESCENDING))
        assertFalse(FilePickerLogic.isAscending(SortOrder.ALPHA_DESCENDING))
    }

    @Test
    fun directoryLoadsPreserveLegacySortOrderToggleForDateAndSize() {
        val dateDescending = initialState(sortOrder = SortOrder.MOD_TIME_DESCENDING)
        assertEquals(SortOrder.MOD_TIME_ASCENDING, dateDescending.sortOrder)
        assertEquals(listOf("Photos", "notes.txt", "alpha.txt"), dateDescending.entries.map { it.name })

        val sizeAscending = initialState(sortOrder = SortOrder.SIZE_ASCENDING)
        assertEquals(SortOrder.SIZE_DESCENDING, sizeAscending.sortOrder)
        assertEquals(listOf("Photos", "notes.txt", "alpha.txt"), sizeAscending.entries.map { it.name })
    }

    @Test
    fun breadcrumbsNavigateOnlyWithinStorageRoot() {
        val opened = FilePickerLogic.openDirectory(initialState(), "$root/Photos", ::lister)
        assertEquals(
            listOf(
                FilePickerBreadcrumb("root", root, isRoot = true),
                FilePickerBreadcrumb("Photos", "$root/Photos", isRoot = false),
            ),
            opened.breadcrumbs,
        )
        val outside = FilePickerLogic.navigateTo(opened, "/storage/other", ::lister)
        assertEquals(opened, outside)
        assertEquals(root, FilePickerLogic.navigateTo(opened, root, ::lister).currentPath)
    }

    @Test
    fun createFolderRefreshesCurrentDirectoryAndRejectsBlankOrFailedNames() {
        val tempRoot = createTempDir("file-picker-logic")
        try {
            val before =
                FilePickerLogic.initialState(
                    FilePickerState(
                        rootPath = tempRoot.absolutePath,
                        currentPath = tempRoot.absolutePath,
                        storageRoots = listOf(tempRoot.absolutePath),
                        destinationPickerType = false,
                        sortOrder = SortOrder.ALPHA_ASCENDING,
                    ),
                )
            val created = FilePickerLogic.createFolder(before, "Backup")
            assertEquals(listOf("Backup"), created.entries.map { it.name })
            assertTrue(File(tempRoot, "Backup").isDirectory)

            assertEquals(created, FilePickerLogic.createFolder(created, "   "))
            assertEquals(created, FilePickerLogic.createFolder(created, "Backup"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun unavailableDirectoryProducesErrorStateInsteadOfEmptyFolder() {
        val tempRoot = createTempDir("file-picker-listing")
        try {
            val empty = File(tempRoot, "empty").apply { mkdirs() }
            assertTrue(FilePickerLogic.listDirectory(empty.absolutePath).isEmpty())

            val missing = File(tempRoot, "missing").absolutePath
            assertNull(FilePickerLogic.listDirectoryOrNull(missing))
            val state =
                FilePickerLogic.initialState(
                    FilePickerState(
                        rootPath = missing,
                        currentPath = missing,
                        storageRoots = listOf(missing),
                    ),
                    lister = FilePickerLogic::listDirectoryOrNull,
                )
            assertEquals(FilePickerListingError.STORAGE_UNAVAILABLE, state.listingError)
            assertEquals(missing, state.error?.path)
            assertFalse(state.actionsEnabled)
            assertFalse(state.showConfirmFab)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun selectedEntriesFollowSelectionOrderAndIgnoreMissingPaths() {
        val initial = initialState()
        assertTrue(initial.selectedEntries.isEmpty())

        val selected =
            initial.copy(
                selectedPaths =
                    listOf("$root/notes.txt", "$root/missing", "$root/Photos"),
            )
        assertEquals(
            listOf("notes.txt", "Photos"),
            selected.selectedEntries.map { it.name },
        )
        assertTrue(initial.copy(selectedPaths = listOf("$root/missing")).selectedEntries.isEmpty())
    }

    @Test
    fun selectionToggleRemovesOnlyFirstDuplicateOccurrence() {
        val state =
            initialState().copy(
                selectedPaths = listOf("$root/Photos", "$root/alpha.txt", "$root/Photos"),
            )
        val toggled = FilePickerLogic.toggleSelection(state, "$root/Photos")
        assertEquals(listOf("$root/alpha.txt", "$root/Photos"), toggled.selectedPaths)
        val added = FilePickerLogic.toggleSelection(toggled, "$root/notes.txt")
        assertEquals(
            listOf("$root/alpha.txt", "$root/Photos", "$root/notes.txt"),
            added.selectedPaths,
        )
    }

    @Test
    fun failedListingShowsStorageErrorAndRecoversAfterDirectoryIsAvailable() {
        val unavailable =
            FilePickerLogic.initialState(
                FilePickerState(
                    rootPath = "/storage/unavailable",
                    currentPath = "/storage/unavailable",
                    storageRoots = listOf("/storage/unavailable"),
                    destinationPickerType = true,
                ),
                lister = { null },
            )

        assertEquals(FilePickerListingError.STORAGE_UNAVAILABLE, unavailable.listingError)
        assertTrue(unavailable.entries.isEmpty())
        assertFalse(unavailable.showConfirmFab)
        assertFalse(unavailable.showNewFolderAction)
        assertFalse(unavailable.showSelectAllAction)

        val recovered =
            FilePickerLogic.initialState(
                unavailable.copy(rootPath = root, currentPath = root),
                lister = ::lister,
            )

        assertNull(recovered.listingError)
        assertEquals(listOf("Photos", "alpha.txt", "notes.txt"), recovered.entries.map { it.name })
        assertTrue(recovered.showConfirmFab)
        assertTrue(recovered.showNewFolderAction)
    }

    @Test
    fun storageErrorBlocksSelectionAndUnavailableRootSwitchShowsStorageError() {
        val emptyError =
            FilePickerLogic.initialState(
                FilePickerState(
                    rootPath = "/storage/unavailable",
                    currentPath = "/storage/unavailable",
                    storageRoots = listOf("/storage/unavailable"),
                ),
                lister = { null },
            )
        val unavailable = emptyError.copy(selectedPaths = listOf("$root/alpha.txt"))

        assertFalse(unavailable.hasSelection)
        assertTrue(unavailable.selectedEntries.isEmpty())
        assertEquals(unavailable, FilePickerLogic.toggleSelection(unavailable, "$root/notes.txt"))
        assertEquals(unavailable, FilePickerLogic.toggleSelectAll(unavailable))

        val switched =
            FilePickerLogic.switchStorage(
                initialState(),
                "/storage/round-sync-missing-root",
                lister = ::lister,
            )
        assertEquals("/storage/round-sync-missing-root", switched.rootPath)
        assertEquals("/storage/round-sync-missing-root", switched.currentPath)
        assertEquals(FilePickerListingError.STORAGE_UNAVAILABLE, switched.listingError)
        assertTrue(switched.entries.isEmpty())
        assertTrue(switched.selectedPaths.isEmpty())
        assertFalse(switched.showConfirmFab)
    }

    @Test
    fun listDirectoryOrNullReportsMissingDirectoryInsteadOfEmptyList() {
        assertNull(FilePickerLogic.listDirectoryOrNull("/storage/round-sync-missing-dir"))
        assertTrue(FilePickerLogic.listDirectory("/storage/round-sync-missing-dir").isEmpty())
    }

    private fun createTempDir(prefix: String): File {
        val base = File(System.getProperty("java.io.tmpdir"), prefix)
        base.deleteRecursively()
        base.mkdirs()
        return base
    }
}
