package ca.pkay.rcloneexplorer.ui

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import ca.pkay.rcloneexplorer.R

@Composable
internal fun ClearTextFieldButton(onClear: () -> Unit) {
    IconButton(onClick = onClear) {
        Icon(
            painter = painterResource(R.drawable.ic_close),
            contentDescription = stringResource(R.string.text_clear_button),
        )
    }
}
