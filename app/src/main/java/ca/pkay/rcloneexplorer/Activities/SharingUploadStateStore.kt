@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Activities

import android.os.Bundle
import ca.pkay.rcloneexplorer.Items.RemoteItem

internal data class SharingUploadState(
    val uploadList: List<String> = emptyList(),
    val isDataReady: Boolean = false,
    val pendingRemote: RemoteItem? = null,
    val pendingTargetPath: String? = null,
    val pendingTargetRootMode: Boolean = false,
) {
    val hasPendingUpload: Boolean
        get() = pendingRemote != null && pendingTargetPath != null
}

internal object SharingUploadStateStore {
    private const val STATE_UPLOAD_LIST = "ca.pkay.rcexplorer.SharingActivity.UPLOAD_LIST"
    private const val STATE_DATA_READY = "ca.pkay.rcexplorer.SharingActivity.DATA_READY"
    private const val STATE_PENDING_REMOTE = "ca.pkay.rcexplorer.SharingActivity.PENDING_REMOTE"
    private const val STATE_PENDING_TARGET_PATH = "ca.pkay.rcexplorer.SharingActivity.PENDING_TARGET_PATH"
    private const val STATE_PENDING_TARGET_ROOT_MODE =
        "ca.pkay.rcexplorer.SharingActivity.PENDING_TARGET_ROOT_MODE"

    @Suppress("DEPRECATION")
    fun restore(savedInstanceState: Bundle?): SharingUploadState {
        val savedList =
            if (savedInstanceState != null && savedInstanceState.containsKey(STATE_UPLOAD_LIST)) {
                savedInstanceState.getStringArrayList(STATE_UPLOAD_LIST)
            } else {
                null
            }
        val isDataReady =
            if (savedList != null) {
                savedInstanceState?.getBoolean(STATE_DATA_READY, false) == true
            } else {
                false
            }
        return SharingUploadState(
            uploadList = savedList?.toList().orEmpty(),
            isDataReady = isDataReady,
            pendingRemote = savedInstanceState?.getParcelable(STATE_PENDING_REMOTE),
            pendingTargetPath = savedInstanceState?.getString(STATE_PENDING_TARGET_PATH),
            pendingTargetRootMode =
                savedInstanceState?.getBoolean(STATE_PENDING_TARGET_ROOT_MODE, false) == true,
        )
    }

    fun save(
        outState: Bundle,
        state: SharingUploadState,
    ) {
        outState.putStringArrayList(STATE_UPLOAD_LIST, ArrayList(state.uploadList))
        outState.putBoolean(STATE_DATA_READY, state.isDataReady)
        outState.putParcelable(STATE_PENDING_REMOTE, state.pendingRemote)
        outState.putString(STATE_PENDING_TARGET_PATH, state.pendingTargetPath)
        outState.putBoolean(STATE_PENDING_TARGET_ROOT_MODE, state.pendingTargetRootMode)
    }
}
