package ca.pkay.rcloneexplorer.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import ca.pkay.rcloneexplorer.Fragments.PermissionUiState
import ca.pkay.rcloneexplorer.R

internal enum class PermissionType {
    NOTIFICATIONS,
    BATTERY_OPTIMIZATION,
    STORAGE,
}

internal data class PermissionRowUi(
    val type: PermissionType,
    @StringRes val titleRes: Int,
    @StringRes val descriptionRes: Int,
    @StringRes val actionLabelRes: Int,
    val granted: Boolean,
)

internal data class PermissionSummaryUi(
    val allGranted: Boolean,
    val attentionCount: Int,
    @DrawableRes val iconRes: Int,
    @StringRes val titleRes: Int,
    @StringRes val messageRes: Int,
)

internal fun permissionRows(state: PermissionUiState): List<PermissionRowUi> =
    listOf(
        PermissionRowUi(
            type = PermissionType.NOTIFICATIONS,
            titleRes = R.string.permissions_notifications_label,
            descriptionRes = R.string.permissions_notifications_description,
            actionLabelRes = R.string.wave8_permissions_action_allow,
            granted = state.notificationsGranted,
        ),
        PermissionRowUi(
            type = PermissionType.BATTERY_OPTIMIZATION,
            titleRes = R.string.permissions_batteryoptimizations_label,
            descriptionRes = R.string.permissions_batteryoptimizations_description,
            actionLabelRes = R.string.wave8_permissions_action_review,
            granted = state.batteryOptimizationsExempt,
        ),
        PermissionRowUi(
            type = PermissionType.STORAGE,
            titleRes = R.string.permissions_storage_label,
            descriptionRes = R.string.permissions_storage_description,
            actionLabelRes = R.string.wave8_permissions_action_grant,
            granted = state.storageGranted,
        ),
    )

internal fun permissionSummary(state: PermissionUiState): PermissionSummaryUi {
    val missingCount = permissionRows(state).count { !it.granted }
    return if (missingCount == 0) {
        PermissionSummaryUi(
            allGranted = true,
            attentionCount = 0,
            iconRes = R.drawable.ic_twotone_check_circle_24,
            titleRes = R.string.wave8_permissions_summary_granted_title,
            messageRes = R.string.wave8_permissions_summary_granted_message,
        )
    } else {
        PermissionSummaryUi(
            allGranted = false,
            attentionCount = missingCount,
            iconRes = R.drawable.ic_twotone_error_24,
            titleRes = R.string.wave8_permissions_summary_attention_title,
            messageRes = R.string.wave8_permissions_summary_attention_message,
        )
    }
}
