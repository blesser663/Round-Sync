package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerRestoredState

internal data class RemoteFolderPickerStartupInput(
    val isSftp: Boolean,
    val goToDefaultSetPreference: Boolean = false,
    val startAtRootPreference: Boolean = false,
    val hasExplicitStartAtRoot: Boolean = false,
    val explicitStartAtRoot: Boolean = false,
    val restored: RemoteFolderPickerRestoredState? = null,
    val hasSavedInstanceState: Boolean = false,
)

internal data class RemoteFolderPickerStartupResolution(
    val goToDefaultSet: Boolean,
    val startAtRoot: Boolean,
    val restored: RemoteFolderPickerRestoredState?,
    val showGoToDialogOnCreate: Boolean,
)

/** Resolves picker startup preferences, restoration and SFTP dialog rules. */
internal object RemoteFolderPickerStartupPlanner {
    fun resolve(input: RemoteFolderPickerStartupInput): RemoteFolderPickerStartupResolution {
        val goToDefaultSet = input.isSftp && input.goToDefaultSetPreference
        val preferredStartAtRoot =
            if (goToDefaultSet) {
                input.startAtRootPreference
            } else {
                false
            }
        val explicitStartAtRoot =
            if (input.isSftp && input.hasExplicitStartAtRoot) {
                input.explicitStartAtRoot
            } else {
                null
            }
        val restored =
            if (input.isSftp) {
                input.restored
            } else {
                input.restored?.copy(startAtRoot = null)
            }
        val showGoToDialogOnCreate =
            input.isSftp &&
                !goToDefaultSet &&
                explicitStartAtRoot == null &&
                !input.hasSavedInstanceState
        val startAtRoot =
            if (input.isSftp) {
                explicitStartAtRoot ?: preferredStartAtRoot
            } else {
                false
            }
        return RemoteFolderPickerStartupResolution(
            goToDefaultSet = goToDefaultSet,
            startAtRoot = startAtRoot,
            restored = restored,
            showGoToDialogOnCreate = showGoToDialogOnCreate,
        )
    }
}
