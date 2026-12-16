package ca.pkay.rcloneexplorer.shell

/** Top-level destinations hosted by the shell. */
enum class ShellDestination {
    REMOTES,
    TASKS,
    TRIGGER,
    LOGS,
    PERMISSIONS,
    EXPLORER,
}

/** Destinations that remain separate activities during the shell migration. */
enum class ShellExternalDestination {
    SETTINGS,
    ABOUT,
}

/** Immutable shell navigation state mirrored by the activity. */
data class ShellState(
    val currentDestination: ShellDestination? = null,
    val drawerOpen: Boolean = false,
    val explorerBackStackEntryCount: Int = 0,
)

/** A drawer selection expressed without Android view ids. */
sealed interface ShellSelection {
    val menuItemId: Int

    data class TopLevel(
        override val menuItemId: Int,
        val destination: ShellDestination,
    ) : ShellSelection

    data class PinnedRemote(
        override val menuItemId: Int,
    ) : ShellSelection

    data class ImportConfig(
        override val menuItemId: Int,
    ) : ShellSelection

    data class ExportConfig(
        override val menuItemId: Int,
    ) : ShellSelection

    data class Unhandled(
        override val menuItemId: Int,
    ) : ShellSelection
}

/** Side effects executed by the activity adapter. */
sealed interface ShellEffect {
    data object HideSearch : ShellEffect

    data class SetCheckedItem(
        val menuItemId: Int,
    ) : ShellEffect

    data class RecordLastOpenFragment(
        val destination: ShellDestination,
    ) : ShellEffect

    data class ShowDestination(
        val destination: ShellDestination,
    ) : ShellEffect

    data class OpenPinnedRemote(
        val remoteMenuItemId: Int,
        val addToBackStack: Boolean,
        val clearBackStack: Boolean,
    ) : ShellEffect

    data object CloseDrawer : ShellEffect

    data object ClearCurrentFragment : ShellEffect

    data object OpenSettings : ShellEffect

    data object OpenAbout : ShellEffect

    data object StartConfigImport : ShellEffect

    data object StartConfigExport : ShellEffect
}

data class ShellTransition(
    val state: ShellState,
    val effects: List<ShellEffect>,
)

data class ShellBackTransition(
    val state: ShellState,
    val effects: List<ShellEffect>,
    val consumed: Boolean,
)

/** Pure shell navigation rules for drawer selection, pinned remotes and back precedence. */
object ShellNavigator {
    fun select(
        state: ShellState,
        selection: ShellSelection,
    ): ShellTransition =
        when (selection) {
            is ShellSelection.TopLevel -> selectTopLevel(state, selection)
            is ShellSelection.PinnedRemote -> selectPinnedRemote(state, selection)
            is ShellSelection.ImportConfig -> selectConfigTransfer(state, selection.menuItemId, import = true)
            is ShellSelection.ExportConfig -> selectConfigTransfer(state, selection.menuItemId, import = false)
            is ShellSelection.Unhandled -> selectUnhandled(state, selection.menuItemId)
        }

    private fun selectTopLevel(
        state: ShellState,
        selection: ShellSelection.TopLevel,
    ): ShellTransition {
        val effects =
            listOf(
                ShellEffect.HideSearch,
                ShellEffect.SetCheckedItem(selection.menuItemId),
                ShellEffect.RecordLastOpenFragment(selection.destination),
                ShellEffect.ShowDestination(selection.destination),
                ShellEffect.CloseDrawer,
            )
        val next =
            state.copy(
                currentDestination = selection.destination,
                drawerOpen = false,
                explorerBackStackEntryCount = 0,
            )
        return ShellTransition(next, effects)
    }

    private fun selectPinnedRemote(
        state: ShellState,
        selection: ShellSelection.PinnedRemote,
    ): ShellTransition {
        val explorerActive = state.currentDestination == ShellDestination.EXPLORER
        val clearBackStack = explorerActive && state.explorerBackStackEntryCount > 0
        val addToBackStack = !(explorerActive && state.explorerBackStackEntryCount == 0)
        val effects =
            listOf(
                ShellEffect.HideSearch,
                ShellEffect.SetCheckedItem(selection.menuItemId),
                ShellEffect.OpenPinnedRemote(
                    remoteMenuItemId = selection.menuItemId,
                    addToBackStack = addToBackStack,
                    clearBackStack = clearBackStack,
                ),
                ShellEffect.CloseDrawer,
            )
        val next =
            state.copy(
                currentDestination = ShellDestination.EXPLORER,
                drawerOpen = false,
                explorerBackStackEntryCount = if (addToBackStack) 1 else 0,
            )
        return ShellTransition(next, effects)
    }

    private fun selectConfigTransfer(
        state: ShellState,
        menuItemId: Int,
        import: Boolean,
    ): ShellTransition {
        val effects =
            buildList {
                add(ShellEffect.HideSearch)
                add(ShellEffect.SetCheckedItem(menuItemId))
                add(ShellEffect.RecordLastOpenFragment(ShellDestination.REMOTES))
                if (import) {
                    add(ShellEffect.StartConfigImport)
                } else {
                    add(ShellEffect.StartConfigExport)
                }
                add(ShellEffect.CloseDrawer)
            }
        return ShellTransition(state.copy(drawerOpen = false), effects)
    }

    private fun selectUnhandled(
        state: ShellState,
        menuItemId: Int,
    ): ShellTransition {
        val effects =
            listOf(
                ShellEffect.HideSearch,
                ShellEffect.SetCheckedItem(menuItemId),
                ShellEffect.CloseDrawer,
            )
        return ShellTransition(state.copy(drawerOpen = false), effects)
    }

    fun openExternal(destination: ShellExternalDestination): List<ShellEffect> =
        when (destination) {
            ShellExternalDestination.SETTINGS ->
                listOf(ShellEffect.OpenSettings, ShellEffect.CloseDrawer)
            ShellExternalDestination.ABOUT ->
                listOf(ShellEffect.OpenAbout, ShellEffect.CloseDrawer)
        }

    fun handleBack(
        state: ShellState,
        explorerBackHandler: () -> Boolean,
    ): ShellBackTransition {
        val effects = mutableListOf<ShellEffect>(ShellEffect.HideSearch)
        if (state.drawerOpen) {
            return ShellBackTransition(
                state = state.copy(drawerOpen = false),
                effects = effects + ShellEffect.CloseDrawer,
                consumed = true,
            )
        }

        return when (state.currentDestination) {
            ShellDestination.EXPLORER -> handleExplorerBack(state, effects, explorerBackHandler)
            ShellDestination.TASKS, ShellDestination.TRIGGER -> handleListBackToRemotes(state, effects)
            else -> ShellBackTransition(state, effects, consumed = false)
        }
    }

    private fun handleExplorerBack(
        state: ShellState,
        effects: MutableList<ShellEffect>,
        explorerBackHandler: () -> Boolean,
    ): ShellBackTransition {
        if (explorerBackHandler()) {
            return ShellBackTransition(state, effects, consumed = true)
        }
        effects += ShellEffect.ClearCurrentFragment
        val next = state.copy(currentDestination = null, explorerBackStackEntryCount = 0)
        return ShellBackTransition(next, effects, consumed = false)
    }

    private fun handleListBackToRemotes(
        state: ShellState,
        effects: MutableList<ShellEffect>,
    ): ShellBackTransition {
        effects += ShellEffect.ShowDestination(ShellDestination.REMOTES)
        val next = state.copy(currentDestination = ShellDestination.REMOTES, explorerBackStackEntryCount = 0)
        return ShellBackTransition(next, effects, consumed = true)
    }
}
