@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Dialogs

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncCard
import ca.pkay.rcloneexplorer.ui.FilePropertiesUiState
import ca.pkay.rcloneexplorer.ui.HashKind
import ca.pkay.rcloneexplorer.ui.RemotePropertiesUiState

@Composable
internal fun FilePropertiesDialogContent(
    state: FilePropertiesUiState,
    onHashClick: (HashKind) -> Unit,
    onDismiss: () -> Unit,
) {
    DialogTitle(stringResource(R.string.properties))
    RoundSyncCard(modifier = Modifier.fillMaxWidth()) {
        DialogPropertyRow(
            label = stringResource(R.string.filename),
            value = state.item.name,
            selectable = true,
        )
        if (state.showModifiedTime) {
            DialogCardDivider()
            DialogPropertyRow(
                label = stringResource(R.string.modified_time),
                value = state.item.formattedModTime,
                selectable = true,
            )
        }
        if (state.showSize) {
            DialogCardDivider()
            DialogPropertyRow(
                label = stringResource(R.string.size),
                value = state.item.humanReadableSize,
                selectable = true,
            )
        }
    }
    if (state.showHashes) {
        RoundSyncCard(modifier = Modifier.fillMaxWidth()) {
            DialogPropertyRow(
                label = stringResource(R.string.md5),
                value = state.md5Text ?: stringResource(R.string.tap_to_calculate),
                selectable = state.md5Selectable,
                liveRegion = true,
                onClick = { onHashClick(HashKind.MD5) },
            )
            DialogCardDivider()
            DialogPropertyRow(
                label = stringResource(R.string.sha1),
                value = state.sha1Text ?: stringResource(R.string.tap_to_calculate),
                selectable = state.sha1Selectable,
                liveRegion = true,
                onClick = { onHashClick(HashKind.SHA1) },
            )
        }
    }
    DialogButtons(
        negativeText = null,
        positiveText = stringResource(R.string.ok),
        onNegative = {},
        onPositive = onDismiss,
    )
}

@Composable
internal fun RemotePropertiesDialogContent(
    state: RemotePropertiesUiState,
    onReloadStorage: () -> Unit,
    onReconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    DialogTitle(stringResource(R.string.properties))
    RoundSyncCard(modifier = Modifier.fillMaxWidth()) {
        DialogPropertyRow(
            label = stringResource(R.string.remote_properties_remote_name),
            value = state.remoteName,
            selectable = true,
            headingLabel = true,
        )
        DialogCardDivider()
        DialogPropertyRow(
            label = stringResource(R.string.remote_properties_storage_usage),
            value = state.storageText ?: stringResource(R.string.tap_to_calculate),
            liveRegion = true,
            headingLabel = true,
            onClick = onReloadStorage,
        )
        if (state.showAuthorization) {
            DialogCardDivider()
            DialogPropertyRow(
                label = stringResource(R.string.remote_properties_authorization),
                value = stringResource(R.string.remote_properties_authorize_tap),
                headingLabel = true,
                onClick = onReconnect,
            )
        }
    }
    DialogButtons(
        negativeText = null,
        positiveText = stringResource(R.string.ok),
        onNegative = {},
        onPositive = onDismiss,
    )
}
