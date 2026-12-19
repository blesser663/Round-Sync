package ca.pkay.rcloneexplorer.shell

/** Activity-facing operations needed to execute pure [ShellEffect]s. */
@Suppress("TooManyFunctions")
internal interface ShellEffectHost {
    fun hideSearch()

    fun selectDrawerItem(menuItemId: Int)

    fun recordLastOpenFragment(destination: ShellDestination)

    fun showDestination(destination: ShellDestination)

    fun openPinnedRemote(effect: ShellEffect.OpenPinnedRemote)

    fun closeDrawer()

    fun clearCurrentFragment()

    fun openSettings()

    fun openAbout()

    fun startConfigImport()

    fun startConfigExport()
}

/** Maps pure shell navigation effects to host adapters in order. */
internal class ShellEffectCoordinator(
    private val host: ShellEffectHost,
) {
    fun execute(effects: List<ShellEffect>) {
        for (effect in effects) {
            when (effect) {
                ShellEffect.HideSearch -> host.hideSearch()
                is ShellEffect.SetCheckedItem -> host.selectDrawerItem(effect.menuItemId)
                is ShellEffect.RecordLastOpenFragment -> host.recordLastOpenFragment(effect.destination)
                is ShellEffect.ShowDestination -> host.showDestination(effect.destination)
                is ShellEffect.OpenPinnedRemote -> host.openPinnedRemote(effect)
                ShellEffect.CloseDrawer -> host.closeDrawer()
                ShellEffect.ClearCurrentFragment -> host.clearCurrentFragment()
                ShellEffect.OpenSettings -> host.openSettings()
                ShellEffect.OpenAbout -> host.openAbout()
                ShellEffect.StartConfigImport -> host.startConfigImport()
                ShellEffect.StartConfigExport -> host.startConfigExport()
            }
        }
    }
}
