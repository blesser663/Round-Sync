package ca.pkay.rcloneexplorer.sharing

import android.os.Bundle

internal object SharingStatusStateStore {
    private const val STATE_FAILURE = "ca.pkay.rcexplorer.SharingActivity.STATUS_FAILURE"
    private const val STATE_FAILED_FILE_NAME = "ca.pkay.rcexplorer.SharingActivity.STATUS_FAILED_FILE_NAME"
    private const val STATE_DESTINATION_REMOTE_NAME =
        "ca.pkay.rcexplorer.SharingActivity.STATUS_DESTINATION_REMOTE_NAME"
    private const val STATE_DESTINATION_REMOTE_DISPLAY_NAME =
        "ca.pkay.rcexplorer.SharingActivity.STATUS_DESTINATION_REMOTE_DISPLAY_NAME"
    private const val STATE_DESTINATION_PATH = "ca.pkay.rcexplorer.SharingActivity.STATUS_DESTINATION_PATH"

    fun save(
        outState: Bundle,
        state: SharingStatusUiState,
    ) {
        outState.putString(STATE_FAILURE, state.failure?.name)
        outState.putString(STATE_FAILED_FILE_NAME, state.failedFileName)
        val destination = state.destination
        outState.putString(STATE_DESTINATION_REMOTE_NAME, destination?.remoteName)
        outState.putString(STATE_DESTINATION_REMOTE_DISPLAY_NAME, destination?.remoteDisplayName)
        outState.putString(STATE_DESTINATION_PATH, destination?.path)
    }

    fun restore(savedInstanceState: Bundle?): SharingStatusUiState {
        val saved = savedInstanceState ?: return SharingStatusUiState()
        val failure =
            saved
                .getString(STATE_FAILURE)
                ?.let { name -> ShareFailure.entries.firstOrNull { it.name == name } }
        val destination =
            saved.getString(STATE_DESTINATION_REMOTE_NAME)?.let { remoteName ->
                val displayName = saved.getString(STATE_DESTINATION_REMOTE_DISPLAY_NAME) ?: return@let null
                val path = saved.getString(STATE_DESTINATION_PATH) ?: return@let null
                ShareDestinationSummary(
                    remoteName = remoteName,
                    remoteDisplayName = displayName,
                    path = path,
                )
            }
        return SharingStatusUiState(
            destination = destination,
            failure = failure,
            failedFileName = if (failure != null) saved.getString(STATE_FAILED_FILE_NAME) else null,
        )
    }
}
