package ca.pkay.rcloneexplorer.designsystem

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Material 3 alert dialog wrapper with the Blue dialog surface and heading semantics.
 *
 * The dialog uses a safe-drawing and IME-aware full-window container so that its body can
 * scroll while the title/actions remain reachable on compact heights, narrow widths, large
 * font scales and while the soft keyboard is open.
 */
@OptIn(ExperimentalLayoutApi::class)
@Suppress("LongParameterList")
@Composable
fun RoundSyncAlertDialog(
    onDismissRequest: () -> Unit,
    title: String,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    text: (@Composable () -> Unit)? = null,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties =
            DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
    ) {
        RoundSyncAlertDialogWindow(
            onDismissRequest = onDismissRequest,
            modifier = modifier,
        ) {
            RoundSyncAlertDialogBody(
                title = title,
                text = text,
                icon = icon,
                dismissButton = dismissButton,
                confirmButton = confirmButton,
            )
        }
    }
}

@Composable
private fun RoundSyncAlertDialogWindow(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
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
                    .pointerInput(onDismissRequest) {
                        detectTapGestures { onDismissRequest() }
                    },
        )
        Surface(
            modifier =
                modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectTapGestures { }
                    },
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 0.dp,
        ) {
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Suppress("LongParameterList")
@Composable
private fun RoundSyncAlertDialogBody(
    title: String,
    text: (@Composable () -> Unit)?,
    icon: (@Composable () -> Unit)?,
    dismissButton: (@Composable () -> Unit)?,
    confirmButton: @Composable () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        RoundSyncAlertDialogScrollableContent(
            title = title,
            text = text,
            icon = icon,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
        )
        Spacer(Modifier.height(16.dp))
        FlowRow(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.End),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            dismissButton?.invoke()
            confirmButton()
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun RoundSyncAlertDialogScrollableContent(
    title: String,
    text: (@Composable () -> Unit)?,
    icon: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .verticalScroll(rememberScrollState()),
    ) {
        if (icon != null) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                icon()
            }
        }
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (text != null) {
            Spacer(Modifier.height(16.dp))
            CompositionLocalProvider(
                LocalContentColor provides RoundSyncTokens.colors.secondaryText,
            ) {
                ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                    text()
                }
            }
        }
    }
}

/**
 * Text action styled for [RoundSyncAlertDialog].
 *
 * [contentColor] overrides the default primary/secondary action color, for example to mark a
 * destructive confirmation as an error action. Disabled actions keep the minimum touch target
 * and expose disabled semantics to accessibility services.
 */
@Suppress("LongParameterList")
@Composable
fun RoundSyncDialogButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
    contentColor: Color? = null,
) {
    val resolvedContentColor =
        contentColor
            ?: if (primary) {
                MaterialTheme.colorScheme.primary
            } else {
                RoundSyncTokens.colors.secondaryText
            }
    TextButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = resolvedContentColor),
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}
