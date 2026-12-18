@file:Suppress("MatchingDeclarationName")

package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

internal data class RoundSyncBreadcrumb(
    val title: String,
    val path: String,
)

internal fun Modifier.breadcrumbRowSemantics(): Modifier = semantics { heading() }

internal fun Modifier.breadcrumbCrumbSemantics(
    isCurrent: Boolean,
    currentLocationLabel: String,
    onClick: () -> Unit,
    clickableFactory: (() -> Unit) -> Modifier = { action ->
        Modifier.clickable(
            role = Role.Button,
            onClick = action,
        )
    },
): Modifier {
    val interactionModifier =
        if (isCurrent) {
            Modifier.semantics(mergeDescendants = true) {
                selected = true
                stateDescription = currentLocationLabel
            }
        } else {
            Modifier
        }
    return this
        .then(interactionModifier)
        .then(clickableFactory(onClick))
}

@Composable
internal fun RoundSyncBreadcrumbRow(
    crumbs: List<RoundSyncBreadcrumb>,
    currentPath: String,
    onCrumbClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (crumbs.isEmpty()) return
    val currentLocationLabel = stringResource(R.string.agent1_breadcrumb_current_location)
    val scrollState = rememberBreadcrumbScrollState(crumbs)
    val borderColor = RoundSyncTokens.colors.border
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .drawBehind {
                    val stroke = 1.dp.toPx()
                    drawLine(
                        color = borderColor,
                        start = Offset(0f, size.height - stroke / 2f),
                        end = Offset(size.width, size.height - stroke / 2f),
                        strokeWidth = stroke,
                    )
                },
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
                    .then(Modifier.breadcrumbRowSemantics())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            crumbs.forEachIndexed { index, crumb ->
                if (index > 0) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_right),
                        contentDescription = null,
                        tint = RoundSyncTokens.colors.secondaryText,
                        modifier = Modifier.size(18.dp),
                    )
                }
                BreadcrumbCrumb(
                    title = crumb.title,
                    isRoot = index == 0,
                    isCurrent = crumb.path == currentPath,
                    currentLocationLabel = currentLocationLabel,
                    onClick = { onCrumbClick(crumb.path) },
                )
            }
        }
    }
}

@Composable
private fun BreadcrumbCrumb(
    title: String,
    isRoot: Boolean,
    isCurrent: Boolean,
    currentLocationLabel: String,
    onClick: () -> Unit,
) {
    val color =
        if (isCurrent) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    val background =
        if (isCurrent) {
            Modifier.background(
                color = RoundSyncTokens.colors.softAccent,
                shape = RoundedCornerShape(8.dp),
            )
        } else {
            Modifier
        }
    Row(
        modifier =
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .then(background)
                .breadcrumbCrumbSemantics(
                    isCurrent = isCurrent,
                    currentLocationLabel = currentLocationLabel,
                    onClick = onClick,
                ).defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isRoot) {
            Icon(
                painter = painterResource(R.drawable.twotone_home_24),
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = title,
            color = color,
            style =
                MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun rememberBreadcrumbScrollState(crumbs: List<RoundSyncBreadcrumb>): ScrollState {
    val scrollState = rememberScrollState()
    LaunchedEffect(crumbs, scrollState.maxValue) {
        // ScrollState reports Int.MAX_VALUE until the first layout pass.
        if (scrollState.maxValue in 1 until Int.MAX_VALUE) {
            scrollState.scrollTo(scrollState.maxValue)
        }
    }
    return scrollState
}
