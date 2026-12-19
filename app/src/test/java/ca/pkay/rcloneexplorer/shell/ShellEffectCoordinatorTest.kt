package ca.pkay.rcloneexplorer.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class ShellEffectCoordinatorTest {
    private class RecordingHost : ShellEffectHost {
        val events = mutableListOf<String>()
        var openedRemote: ShellEffect.OpenPinnedRemote? = null

        override fun hideSearch() {
            events += "hideSearch"
        }

        override fun selectDrawerItem(menuItemId: Int) {
            events += "checked:$menuItemId"
        }

        override fun recordLastOpenFragment(destination: ShellDestination) {
            events += "record:${destination.name}"
        }

        override fun showDestination(destination: ShellDestination) {
            events += "show:${destination.name}"
        }

        override fun openPinnedRemote(effect: ShellEffect.OpenPinnedRemote) {
            openedRemote = effect
            events += "remote:${effect.remoteMenuItemId}"
        }

        override fun closeDrawer() {
            events += "closeDrawer"
        }

        override fun clearCurrentFragment() {
            events += "clearFragment"
        }

        override fun openSettings() {
            events += "settings"
        }

        override fun openAbout() {
            events += "about"
        }

        override fun startConfigImport() {
            events += "import"
        }

        override fun startConfigExport() {
            events += "export"
        }
    }

    @Test
    fun executesEveryEffectInOrder() {
        val host = RecordingHost()
        val coordinator = ShellEffectCoordinator(host)
        val pinnedRemote =
            ShellEffect.OpenPinnedRemote(
                remoteMenuItemId = 7,
                addToBackStack = true,
                clearBackStack = false,
            )
        val destination = ShellDestination.LOGS

        coordinator.execute(
            listOf(
                ShellEffect.HideSearch,
                ShellEffect.SetCheckedItem(3),
                ShellEffect.RecordLastOpenFragment(destination),
                ShellEffect.ShowDestination(destination),
                pinnedRemote,
                ShellEffect.CloseDrawer,
                ShellEffect.ClearCurrentFragment,
                ShellEffect.OpenSettings,
                ShellEffect.OpenAbout,
                ShellEffect.StartConfigImport,
                ShellEffect.StartConfigExport,
            ),
        )

        assertEquals(
            listOf(
                "hideSearch",
                "checked:3",
                "record:LOGS",
                "show:LOGS",
                "remote:7",
                "closeDrawer",
                "clearFragment",
                "settings",
                "about",
                "import",
                "export",
            ),
            host.events,
        )
        assertEquals(pinnedRemote, host.openedRemote)
    }

    @Test
    fun emptyEffectsDoNoWork() {
        val host = RecordingHost()
        ShellEffectCoordinator(host).execute(emptyList())
        assertEquals(emptyList<String>(), host.events)
    }
}
