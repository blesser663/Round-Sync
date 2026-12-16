package ca.pkay.rcloneexplorer.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupCoordinatorTest {
    @Test
    fun onboardingIsRequiredWhenPermissionsOrIntroAreMissing() {
        assertTrue(StartupCoordinator.requiresOnboarding(allPermissionsGranted = false, completedIntroOnce = true))
        assertTrue(StartupCoordinator.requiresOnboarding(allPermissionsGranted = true, completedIntroOnce = false))
        assertTrue(StartupCoordinator.requiresOnboarding(allPermissionsGranted = false, completedIntroOnce = false))
        assertFalse(StartupCoordinator.requiresOnboarding(allPermissionsGranted = true, completedIntroOnce = true))
    }

    @Test
    fun upgradeDetectionPreservesCodeAndNameComparison() {
        assertTrue(StartupCoordinator.isUpgrading(410, "2.5.6", 411, "2.5.6"))
        assertTrue(StartupCoordinator.isUpgrading(411, "2.5.6", 411, "2.5.7"))
        assertTrue(StartupCoordinator.isUpgrading(411, null, 411, "2.5.7"))
        assertFalse(StartupCoordinator.isUpgrading(411, "2.5.7", 411, "2.5.7"))
        assertFalse(StartupCoordinator.isUpgrading(412, "2.5.7", 411, "2.5.7"))
    }

    @Test
    fun legacyShortcutClearingRequiresBothUpgradeAndVersionNine() {
        assertTrue(StartupCoordinator.shouldClearLegacyShortcuts(upgrading = true, lastVersionCode = 9))
        assertFalse(StartupCoordinator.shouldClearLegacyShortcuts(upgrading = false, lastVersionCode = 9))
        assertFalse(StartupCoordinator.shouldClearLegacyShortcuts(upgrading = true, lastVersionCode = 10))
        assertFalse(StartupCoordinator.shouldCheckConfigEncryption(upgrading = true))
        assertTrue(StartupCoordinator.shouldCheckConfigEncryption(upgrading = false))
    }

    @Test
    fun actionsMapToStartupBranches() {
        assertEquals(StartupAction.START_LOG, StartupCoordinator.actionFor(ShellActions.START_LOG))
        assertEquals(StartupAction.START_IMPORT, StartupCoordinator.actionFor(ShellActions.START_IMPORT))
        assertEquals(StartupAction.START_EXPORT, StartupCoordinator.actionFor(ShellActions.START_EXPORT))
        assertEquals(StartupAction.NONE, StartupCoordinator.actionFor(null))
        assertEquals(StartupAction.NONE, StartupCoordinator.actionFor("OTHER"))
    }

    @Test
    fun upgradingTakesPrecedenceAndPersistsVersion() {
        val plan =
            StartupCoordinator.plan(
                StartupContentInput(
                    upgrading = true,
                    locked = false,
                    clearedLegacyShortcuts = true,
                    hasSavedInstanceState = true,
                    restoredExplorerAvailable = true,
                    hasShortcutExtra = true,
                    shortcutRemoteName = "shortcut",
                    action = StartupAction.START_IMPORT,
                ),
            )

        assertEquals(StartupInitialContent.Upgrade(refreshShortcuts = true), plan.initialContent)
        assertTrue(plan.persistVersion)
        assertTrue(plan.refreshShortcuts)
        assertEquals(null, plan.shortcutRemoteName)
        assertTrue(plan.pinnedRemotes)
        assertFalse(plan.startImport)
        assertFalse(plan.startLog)
        assertFalse(plan.startExport)
    }

    @Test
    fun freshLaunchKeepsRequestedActionEvenWhenUpgradingOrLocked() {
        val upgradingPlan =
            StartupCoordinator.plan(
                StartupContentInput(
                    upgrading = true,
                    locked = false,
                    clearedLegacyShortcuts = false,
                    hasSavedInstanceState = false,
                    restoredExplorerAvailable = false,
                    hasShortcutExtra = false,
                    shortcutRemoteName = null,
                    action = StartupAction.START_IMPORT,
                ),
            )
        val lockedPlan =
            StartupCoordinator.plan(
                StartupContentInput(
                    upgrading = false,
                    locked = true,
                    clearedLegacyShortcuts = false,
                    hasSavedInstanceState = false,
                    restoredExplorerAvailable = false,
                    hasShortcutExtra = false,
                    shortcutRemoteName = null,
                    action = StartupAction.START_EXPORT,
                ),
            )

        assertTrue(upgradingPlan.startImport)
        assertFalse(upgradingPlan.startLog)
        assertTrue(lockedPlan.startExport)
        assertFalse(lockedPlan.startImport)
    }

    @Test
    fun savedStateSuppressesEveryLaunchAction() {
        StartupAction.values().forEach { action ->
            val plan =
                StartupCoordinator.plan(
                    StartupContentInput(
                        upgrading = false,
                        locked = false,
                        clearedLegacyShortcuts = false,
                        hasSavedInstanceState = true,
                        restoredExplorerAvailable = true,
                        hasShortcutExtra = false,
                        shortcutRemoteName = null,
                        action = action,
                    ),
                )

            assertFalse("START_LOG replayed for $action", plan.startLog)
            assertFalse("START_IMPORT replayed for $action", plan.startImport)
            assertFalse("START_EXPORT replayed for $action", plan.startExport)
        }
    }

    @Test
    fun upgradingWithoutLegacyClearDoesNotRefreshShortcuts() {
        val plan =
            StartupCoordinator.plan(
                StartupContentInput(
                    upgrading = true,
                    locked = false,
                    clearedLegacyShortcuts = false,
                    hasSavedInstanceState = false,
                    restoredExplorerAvailable = false,
                    hasShortcutExtra = false,
                    shortcutRemoteName = null,
                    action = StartupAction.NONE,
                ),
            )

        assertEquals(StartupInitialContent.Upgrade(refreshShortcuts = false), plan.initialContent)
        assertFalse(plan.refreshShortcuts)
        assertTrue(plan.persistVersion)
    }

    @Test
    fun lockedTakesPrecedenceOverSavedStateAndShortcut() {
        val plan =
            StartupCoordinator.plan(
                StartupContentInput(
                    upgrading = false,
                    locked = true,
                    clearedLegacyShortcuts = false,
                    hasSavedInstanceState = true,
                    restoredExplorerAvailable = true,
                    hasShortcutExtra = true,
                    shortcutRemoteName = "shortcut",
                    action = StartupAction.START_LOG,
                ),
            )

        assertEquals(StartupInitialContent.Locked, plan.initialContent)
        assertFalse(plan.persistVersion)
        assertFalse(plan.refreshShortcuts)
        assertEquals(null, plan.shortcutRemoteName)
        assertFalse(plan.pinnedRemotes)
        assertFalse(plan.startLog)
    }

    @Test
    fun savedStateRestoresExplorerBeforeCheckingShortcut() {
        val baseInput =
            StartupContentInput(
                upgrading = false,
                locked = false,
                clearedLegacyShortcuts = false,
                hasSavedInstanceState = true,
                restoredExplorerAvailable = true,
                hasShortcutExtra = true,
                shortcutRemoteName = "shortcut",
                action = StartupAction.START_LOG,
            )

        val restored = StartupCoordinator.plan(baseInput)
        val remotes = StartupCoordinator.plan(baseInput.copy(restoredExplorerAvailable = false))

        assertEquals(StartupInitialContent.RestoreExplorer, restored.initialContent)
        assertEquals(null, restored.shortcutRemoteName)
        assertTrue(restored.pinnedRemotes)
        assertFalse(restored.startLog)
        assertEquals(StartupInitialContent.Remotes, remotes.initialContent)
        assertEquals(null, remotes.shortcutRemoteName)
    }

    @Test
    fun shortcutBranchPreservesNameAndStillPinsRemotes() {
        val plan =
            StartupCoordinator.plan(
                StartupContentInput(
                    upgrading = false,
                    locked = false,
                    clearedLegacyShortcuts = false,
                    hasSavedInstanceState = false,
                    restoredExplorerAvailable = false,
                    hasShortcutExtra = true,
                    shortcutRemoteName = "work",
                    action = StartupAction.START_EXPORT,
                ),
            )

        assertEquals(StartupInitialContent.Shortcut("work"), plan.initialContent)
        assertEquals("work", plan.shortcutRemoteName)
        assertTrue(plan.pinnedRemotes)
        assertTrue(plan.startExport)
    }

    @Test
    fun defaultStartupShowsRemotesAndRunsNoActions() {
        val plan =
            StartupCoordinator.plan(
                StartupContentInput(
                    upgrading = false,
                    locked = false,
                    clearedLegacyShortcuts = false,
                    hasSavedInstanceState = false,
                    restoredExplorerAvailable = false,
                    hasShortcutExtra = false,
                    shortcutRemoteName = "ignored",
                    action = StartupAction.NONE,
                ),
            )

        assertEquals(StartupInitialContent.Remotes, plan.initialContent)
        assertFalse(plan.persistVersion)
        assertFalse(plan.refreshShortcuts)
        assertEquals(null, plan.shortcutRemoteName)
        assertTrue(plan.pinnedRemotes)
        assertFalse(plan.startLog)
        assertFalse(plan.startImport)
        assertFalse(plan.startExport)
    }

    @Test
    fun permissionDecisionsPreserveSettingAndVisibilityRules() {
        assertTrue(PermissionCoordinator.shouldRefreshOnRequest(true, true))
        assertFalse(PermissionCoordinator.shouldRefreshOnRequest(false, true))
        assertFalse(PermissionCoordinator.shouldRefreshOnRequest(true, false))
        assertTrue(PermissionCoordinator.shouldRefreshAfterStoragePermission(true))
        assertFalse(PermissionCoordinator.shouldRefreshAfterStoragePermission(false))
        assertTrue(PermissionCoordinator.isPermissionItemVisible(false))
        assertFalse(PermissionCoordinator.isPermissionItemVisible(true))
    }
}
