package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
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
