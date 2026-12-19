package ca.pkay.rcloneexplorer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFolderPickerChromeControllerTest {
    private class Harness {
        var hasHostActivity = true
        var currentHostTitle: String? = "Task editor"
        var pickerTitle = "Folder picker"
        var defaultHostTitle = "Create a new Task"
        var sortOrder = 3

        val titles = mutableListOf<String>()
        val events = mutableListOf<String>()
        val sortDialogs = mutableListOf<Int>()
        var newFolderDialogs = 0
        var goToDialogs = 0

        val controller =
            RemoteFolderPickerChromeController(
                RemoteFolderPickerChromeOperations(
                    hasHostActivity = { hasHostActivity },
                    currentHostTitle = { currentHostTitle },
                    setHostTitle = { title ->
                        titles += title
                        events += "title:$title"
                    },
                    pickerTitle = { pickerTitle },
                    defaultHostTitle = { defaultHostTitle },
                    sortOrder = { sortOrder },
                    showSortDialog = { sortDialogs += it },
                    showNewFolderDialog = { newFolderDialogs++ },
                    showGoToDialog = { goToDialogs++ },
                    onSearchSelected = { events += "search" },
                    onNewFolderRequested = { events += "newFolder" },
                    removePicker = { events += "remove" },
                ),
            )
    }

    @Test
    fun configureCapturesHostTitleOnceAndAlwaysSetsPickerTitle() {
        val harness = Harness()

        harness.controller.configureToolbar()
        assertEquals(listOf("Folder picker"), harness.titles)

        harness.currentHostTitle = "Changed title"
        harness.controller.configureToolbar()
        assertEquals(listOf("Folder picker", "Folder picker"), harness.titles)

        harness.titles.clear()
        harness.controller.restoreHostTitle()
        assertEquals(listOf("Task editor"), harness.titles)
    }

    @Test
    fun blankOrPickerHostTitleFallsBackToDefaultHostTitleOnRestore() {
        val blank = Harness().apply { currentHostTitle = " " }
        blank.controller.configureToolbar()
        blank.titles.clear()
        blank.controller.restoreHostTitle()
        assertEquals(listOf("Create a new Task"), blank.titles)

        val picker = Harness().apply { currentHostTitle = "Folder picker" }
        picker.controller.configureToolbar()
        picker.titles.clear()
        picker.controller.restoreHostTitle()
        assertEquals(listOf("Create a new Task"), picker.titles)
    }

    @Test
    fun missingHostActivitySkipsCaptureUntilActivityIsAvailable() {
        val harness = Harness().apply { hasHostActivity = false }

        harness.controller.configureToolbar()
        harness.controller.restoreHostTitle()
        assertTrue(harness.titles.isEmpty())
        assertTrue(harness.events.isEmpty())

        harness.hasHostActivity = true
        harness.currentHostTitle = "Recovered title"
        harness.controller.configureToolbar()
        assertEquals(listOf("Folder picker"), harness.titles)
        harness.titles.clear()
        harness.controller.restoreHostTitle()
        assertEquals(listOf("Recovered title"), harness.titles)
    }

    @Test
    fun onStartOnlySetsTitleWhenViewExists() {
        val harness = Harness()

        harness.controller.onStart(hasView = false)
        assertTrue(harness.titles.isEmpty())

        harness.controller.onStart(hasView = true)
        assertEquals(listOf("Folder picker"), harness.titles)
    }

    @Test
    fun menuActionsRouteSearchSortGoToAndNewFolder() {
        val harness = Harness().apply { sortOrder = 5 }

        assertTrue(harness.controller.onMenuItemSelected(R.id.action_search))
        assertTrue(harness.controller.onMenuItemSelected(R.id.action_sort))
        assertTrue(harness.controller.onMenuItemSelected(R.id.action_go_to))
        assertTrue(harness.controller.onMenuItemSelected(R.id.action_new_folder))
        assertFalse(harness.controller.onMenuItemSelected(Int.MAX_VALUE))

        assertEquals(listOf("search", "newFolder"), harness.events)
        assertEquals(listOf(5), harness.sortDialogs)
        assertEquals(1, harness.goToDialogs)
        assertEquals(0, harness.newFolderDialogs)
    }

    @Test
    fun exitRestoresHostTitleBeforeRemovingPicker() {
        val harness = Harness()
        harness.controller.configureToolbar()
        harness.events.clear()

        assertTrue(harness.controller.onMenuItemSelected(android.R.id.home))

        assertEquals(listOf("title:Task editor", "remove"), harness.events)
    }

    @Test
    fun showDialogsDelegateAndSortUsesLatestSortOrder() {
        val harness = Harness()

        harness.controller.showNewFolderDialog()
        harness.controller.showGoToDialog()
        harness.sortOrder = 6
        harness.controller.showSortDialog()

        assertEquals(1, harness.newFolderDialogs)
        assertEquals(1, harness.goToDialogs)
        assertEquals(listOf(6), harness.sortDialogs)
    }
}
