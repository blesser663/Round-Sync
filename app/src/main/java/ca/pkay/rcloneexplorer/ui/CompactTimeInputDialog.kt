package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ca.pkay.rcloneexplorer.R

/**
 * Compact-height time picker dialog that stays scrollable and above the soft keyboard
 * when the Material text input opens the IME.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CompactTimeInputDialog(
    state: TimePickerState,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties =
            DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .imePadding(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .pointerInput(onDismiss) {
                            detectTapGestures { onDismiss() }
                        },
            )
            CompactTimeDialogSurface(
                state = state,
                onDismiss = onDismiss,
                onConfirm = onConfirm,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompactTimeDialogSurface(
    state: TimePickerState,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Surface(
        modifier =
            Modifier
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectTapGestures { }
                },
        shape = AlertDialogDefaults.shape,
        color = AlertDialogDefaults.containerColor,
        contentColor = AlertDialogDefaults.textContentColor,
        tonalElevation = AlertDialogDefaults.TonalElevation,
    ) {
        Column(
            modifier =
                Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            CompactTimeDialogHeader(
                onDismiss = onDismiss,
                onConfirm = onConfirm,
            )
            Spacer(Modifier.height(4.dp))
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
            ) {
                TimeInput(state = state)
            }
        }
    }
}

@Composable
private fun CompactTimeDialogHeader(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End,
    ) {
        Text(
            text = stringResource(R.string.time),
            style = MaterialTheme.typography.titleLarge,
            color = AlertDialogDefaults.titleContentColor,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onDismiss, shape = MaterialTheme.shapes.small) {
            Text(
                text = stringResource(R.string.cancel),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(4.dp))
        TextButton(onClick = onConfirm, shape = MaterialTheme.shapes.small) {
            Text(
                text = stringResource(R.string.select),
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
