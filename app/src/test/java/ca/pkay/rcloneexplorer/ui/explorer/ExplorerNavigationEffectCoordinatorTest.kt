package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.ui.ExplorerBreadcrumb
import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerToast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExplorerNavigationEffectCoordinatorTest {
    private class Harness {
        val calls = mutableListOf<Any>()
        var loadEffect: ExplorerEffect.LoadDirectory? = null
        var savedSortOrder: Int? = null
        var savedGoTo: ExplorerEffect.SaveGoToPreference? = null

        fun coordinator() =
            ExplorerNavigationEffectCoordinator(
                onCancelListing = { calls += "cancel" },
                onLoadDirectory = {
                    loadEffect = it
                    calls += "load:${it.path}"
                },
                onCloseFab = { calls += "closeFab" },
                onRenderBreadcrumbs = { calls.add(it) },
                onSaveSortOrder = {
                    savedSortOrder = it
                    calls += "sort:$it"
                },
                onSaveGoToPreference = {
                    savedGoTo = it
                    calls += "goTo"
                },
                onShowSearch = { calls += "showSearch" },
                onHideSearch = { calls += "hideSearch" },
                onSetSearchQuery = { calls += "query:$it" },
                onHideSearchKeyboard = { calls += "hideKeyboard" },
            )
    }

    @Test
    fun routesNavigationChromeAndPreferenceEffects() {
        val harness = Harness()
        val coordinator = harness.coordinator()
        val breadcrumbs = listOf(ExplorerBreadcrumb("drive", "//drive"))

        coordinator.handle(ExplorerEffect.CancelListing)
        coordinator.handle(
            ExplorerEffect.LoadDirectory(
                remoteName = "drive",
                path = "//drive/folder",
                startAtRoot = false,
                silent = true,
                requestId = 4,
            ),
        )
        coordinator.handle(ExplorerEffect.CloseFab)
        coordinator.handle(ExplorerEffect.ReplaceBreadcrumbs(breadcrumbs))
        coordinator.handle(ExplorerEffect.SaveSortOrder(7))
        coordinator.handle(
            ExplorerEffect.SaveGoToPreference(startAtRoot = true, isSetAsDefault = true),
        )
        coordinator.handle(ExplorerEffect.ShowSearch)
        coordinator.handle(ExplorerEffect.HideSearch)
        coordinator.handle(ExplorerEffect.SetSearchQuery("report"))
        coordinator.handle(ExplorerEffect.HideSearchKeyboard)

        assertEquals(
            listOf<Any>(
                "cancel",
                "load://drive/folder",
                "closeFab",
                breadcrumbs,
                "sort:7",
                "goTo",
                "showSearch",
                "hideSearch",
                "query:report",
                "hideKeyboard",
            ),
            harness.calls,
        )
        assertEquals("//drive/folder", harness.loadEffect?.path)
        assertEquals(7, harness.savedSortOrder)
        assertEquals(
            ExplorerEffect.SaveGoToPreference(startAtRoot = true, isSetAsDefault = true),
            harness.savedGoTo,
        )
    }

    @Test
    fun ignoresEffectsOwnedByOtherHandlers() {
        val harness = Harness()
        harness.coordinator().handle(ExplorerEffect.ShowToast(ExplorerToast.FILE_RENAMED))
        assertTrue(harness.calls.isEmpty())
    }
}
