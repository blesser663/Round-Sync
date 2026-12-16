package ca.pkay.rcloneexplorer.shell

/** MainActivity launch actions that remain part of the public contract. */
object ShellActions {
    const val START_LOG = "MAIN_ACTIVITY_START_LOG"
    const val START_IMPORT = "MAIN_ACTIVITY_START_IMPORT"
    const val START_EXPORT = "MAIN_ACTIVITY_START_EXPORT"
}

enum class StartupAction {
    NONE,
    START_LOG,
    START_IMPORT,
    START_EXPORT,
}

data class StartupContentInput(
    val upgrading: Boolean,
    val locked: Boolean,
    val clearedLegacyShortcuts: Boolean,
    val hasSavedInstanceState: Boolean,
    val restoredExplorerAvailable: Boolean,
    val hasShortcutExtra: Boolean,
    val shortcutRemoteName: String?,
    val action: StartupAction,
)

sealed interface StartupInitialContent {
    data class Upgrade(
        val refreshShortcuts: Boolean,
    ) : StartupInitialContent

    data object Locked : StartupInitialContent

    data object RestoreExplorer : StartupInitialContent

    data class Shortcut(
        val remoteName: String?,
    ) : StartupInitialContent

    data object Remotes : StartupInitialContent
}

data class StartupPlan(
    val initialContent: StartupInitialContent,
    val persistVersion: Boolean,
    val refreshShortcuts: Boolean,
    val shortcutRemoteName: String?,
    val pinnedRemotes: Boolean,
    val startLog: Boolean,
    val startImport: Boolean,
    val startExport: Boolean,
)

/** Pure startup precedence and action decisions for the shell activity. */
object StartupCoordinator {
    fun requiresOnboarding(
        allPermissionsGranted: Boolean,
        completedIntroOnce: Boolean,
    ): Boolean = !allPermissionsGranted || !completedIntroOnce

    fun isUpgrading(
        lastVersionCode: Int,
        lastVersionName: String?,
        currentVersionCode: Int,
        currentVersionName: String,
    ): Boolean = lastVersionCode < currentVersionCode || lastVersionName != currentVersionName

    fun shouldClearLegacyShortcuts(
        upgrading: Boolean,
        lastVersionCode: Int,
    ): Boolean = upgrading && lastVersionCode == 9

    fun shouldCheckConfigEncryption(upgrading: Boolean): Boolean = !upgrading

    fun actionFor(intentAction: String?): StartupAction =
        when (intentAction) {
            ShellActions.START_LOG -> StartupAction.START_LOG
            ShellActions.START_IMPORT -> StartupAction.START_IMPORT
            ShellActions.START_EXPORT -> StartupAction.START_EXPORT
            else -> StartupAction.NONE
        }

    fun plan(input: StartupContentInput): StartupPlan {
        val initialContent = initialContent(input)
        val shortcutBranch = initialContent is StartupInitialContent.Shortcut
        val action = if (input.hasSavedInstanceState) StartupAction.NONE else input.action
        return StartupPlan(
            initialContent = initialContent,
            persistVersion = input.upgrading,
            refreshShortcuts = input.upgrading && input.clearedLegacyShortcuts,
            shortcutRemoteName = if (shortcutBranch) input.shortcutRemoteName else null,
            pinnedRemotes = !input.locked,
            startLog = action == StartupAction.START_LOG,
            startImport = action == StartupAction.START_IMPORT,
            startExport = action == StartupAction.START_EXPORT,
        )
    }

    private fun initialContent(input: StartupContentInput): StartupInitialContent =
        when {
            input.upgrading -> StartupInitialContent.Upgrade(refreshShortcuts = input.clearedLegacyShortcuts)
            input.locked -> StartupInitialContent.Locked
            input.hasSavedInstanceState -> restoredOrRemotes(input.restoredExplorerAvailable)
            input.hasShortcutExtra -> StartupInitialContent.Shortcut(input.shortcutRemoteName)
            else -> StartupInitialContent.Remotes
        }

    private fun restoredOrRemotes(restoredExplorerAvailable: Boolean): StartupInitialContent =
        if (restoredExplorerAvailable) {
            StartupInitialContent.RestoreExplorer
        } else {
            StartupInitialContent.Remotes
        }
}

/** Pure permission-driven refresh and drawer visibility decisions. */
object PermissionCoordinator {
    fun shouldRefreshOnRequest(
        refreshSettingEnabled: Boolean,
        refreshRequired: Boolean,
    ): Boolean = refreshSettingEnabled && refreshRequired

    fun shouldRefreshAfterStoragePermission(refreshRequired: Boolean): Boolean = refreshRequired

    fun isPermissionItemVisible(hasAllPermissions: Boolean): Boolean = !hasAllPermissions
}
