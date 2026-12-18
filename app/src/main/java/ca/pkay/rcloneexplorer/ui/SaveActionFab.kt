package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButtonStyle
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

internal fun Modifier.disabledFabSemantics(label: String): Modifier =
    clearAndSetSemantics {
        role = Role.Button
        contentDescription = label
        disabled()
    }

@Composable
internal fun SaveActionFab(
    enabled: Boolean,
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val tokens = RoundSyncTokens.colors
    val containerColor =
        if (enabled) {
            MaterialTheme.colorScheme.primary
        } else {
            tokens.disabledBackground
        }
    val contentColor =
        if (enabled) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            tokens.onDisabled
        }
    if (enabled) {
        FloatingActionButton(
            onClick = onClick,
            modifier = modifier,
            shape = RoundedCornerShape(12.dp),
            containerColor = containerColor,
            contentColor = contentColor,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_twotone_save_24),
                contentDescription = contentDescription,
            )
        }
    } else {
        Surface(
            modifier =
                modifier
                    .size(56.dp)
                    .disabledFabSemantics(contentDescription),
            shape = RoundedCornerShape(12.dp),
            color = containerColor,
            contentColor = contentColor,
            shadowElevation = 4.dp,
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_twotone_save_24),
                    contentDescription = null,
                )
            }
        }
    }
}

/**
 * Full-width bottom action bar used by editors. It keeps a visible save label,
 * lifts above the navigation bar and soft keyboard, and surfaces the active
 * validation message directly above the action so it stays visible at any scroll
 * position.
 */
@Composable
internal fun EditorSaveBar(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    validationMessage: String? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.navigationBars.only(
                            WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                        ),
                    ),
        ) {
            HorizontalDivider(color = RoundSyncTokens.colors.border)
            if (validationMessage != null) {
                EditorValidationSummary(message = validationMessage)
            }
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = RoundSyncSpacing.PageHorizontal,
                            vertical = RoundSyncSpacing.Small,
                        ),
                contentAlignment = Alignment.Center,
            ) {
                RoundSyncButton(
                    text = label,
                    onClick = onClick,
                    enabled = enabled,
                    style = RoundSyncButtonStyle.Primary,
                    iconRes = R.drawable.ic_twotone_save_24,
                    modifier =
                        Modifier
                            .widthIn(max = FormContentMaxWidth)
                            .fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun EditorValidationSummary(message: String) {
    val tokens = RoundSyncTokens.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = tokens.dangerBackground,
        contentColor = tokens.danger,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = RoundSyncSpacing.PageHorizontal,
                        vertical = RoundSyncSpacing.Small,
                    ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_twotone_error_24),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(RoundSyncSpacing.Small))
            Text(
                text = message,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
