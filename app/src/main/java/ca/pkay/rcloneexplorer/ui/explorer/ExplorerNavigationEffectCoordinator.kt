package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.ui.ExplorerBreadcrumb
import ca.pkay.rcloneexplorer.ui.ExplorerEffect

/** Routes navigation, chrome and preference effects emitted by the explorer ViewModel. */
@Suppress("LongParameterList")
internal class ExplorerNavigationEffectCoordinator(
    private val onCancelListing: () -> Unit,
    private val onLoadDirectory: (ExplorerEffect.LoadDirectory) -> Unit,
    private val onCloseFab: () -> Unit,
    private val onRenderBreadcrumbs: (List<ExplorerBreadcrumb>) -> Unit,
    private val onSaveSortOrder: (Int) -> Unit,
    private val onSaveGoToPreference: (ExplorerEffect.SaveGoToPreference) -> Unit,
    private val onShowSearch: () -> Unit,
    private val onHideSearch: () -> Unit,
    private val onSetSearchQuery: (String) -> Unit,
    private val onHideSearchKeyboard: () -> Unit,
) {
    fun handle(effect: ExplorerEffect) {
        when (effect) {
            ExplorerEffect.CancelListing -> {
                onCancelListing()
            }

            is ExplorerEffect.LoadDirectory -> {
                onLoadDirectory(effect)
            }

            ExplorerEffect.CloseFab -> {
                onCloseFab()
            }

            is ExplorerEffect.ReplaceBreadcrumbs -> {
                onRenderBreadcrumbs(effect.breadcrumbs)
            }

            is ExplorerEffect.SaveSortOrder -> {
                onSaveSortOrder(effect.sortOrder)
            }

            is ExplorerEffect.SaveGoToPreference -> {
                onSaveGoToPreference(effect)
            }

            ExplorerEffect.ShowSearch -> {
                onShowSearch()
            }

            ExplorerEffect.HideSearch -> {
                onHideSearch()
            }

            is ExplorerEffect.SetSearchQuery -> {
                onSetSearchQuery(effect.query)
            }

            ExplorerEffect.HideSearchKeyboard -> {
                onHideSearchKeyboard()
            }

            else -> {
                Unit
            }
        }
    }
}
