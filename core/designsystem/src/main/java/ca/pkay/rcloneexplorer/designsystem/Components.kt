package ca.pkay.rcloneexplorer.designsystem

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoundSyncTopAppBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val borderColor = RoundSyncTokens.colors.border
    TopAppBar(
        title = {
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier =
            modifier
                .defaultMinSize(minHeight = 60.dp)
                .drawBehind {
                    val stroke = 1.dp.toPx()
                    drawLine(
                        color = borderColor,
                        start = Offset(0f, size.height - stroke / 2f),
                        end = Offset(size.width, size.height - stroke / 2f),
                        strokeWidth = stroke,
                    )
                },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(
                        painter = painterResource(R.drawable.ic_designsystem_back),
                        contentDescription = stringResource(R.string.designsystem_navigate_back),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        },
        actions = actions,
        colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                actionIconContentColor = MaterialTheme.colorScheme.primary,
            ),
    )
}

/** Outlined Blue card surface (1dp border, 10dp corners, plain surface fill). */
@Composable
fun RoundSyncSectionCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(RoundSyncSpacing.Medium),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.medium
    Surface(
        modifier =
            modifier
                .border(1.dp, RoundSyncTokens.colors.border, shape),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content,
        )
    }
}

/**
 * Blue card/list container. Rows inside a card are expected to draw their own 1dp top divider
 * where needed, matching the mockup's grouped list cards.
 */
@Composable
fun RoundSyncCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.medium
    val interaction =
        if (onClick != null) {
            Modifier.clickable(role = Role.Button, onClick = onClick)
        } else {
            Modifier
        }
    Surface(
        modifier =
            modifier
                .border(1.dp, RoundSyncTokens.colors.border, shape)
                .then(interaction),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content,
        )
    }
}

/** Uppercase-free 14sp bold secondary section label used above cards. */
@Composable
fun RoundSyncSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        modifier =
            modifier
                .padding(horizontal = 2.dp)
                .semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        color = RoundSyncTokens.colors.secondaryText,
    )
}

enum class RoundSyncStatusTone {
    Ok,
    Error,
    Warning,
    Paused,
}

/** Pill-shaped status tag: 18dp radius, 13sp bold, 5x10 padding. */
@Composable
fun RoundSyncStatusTag(
    text: String,
    tone: RoundSyncStatusTone,
    modifier: Modifier = Modifier,
) {
    val colors = RoundSyncTokens.colors
    val (container, content) =
        when (tone) {
            RoundSyncStatusTone.Ok -> colors.softAccent to colors.onSoftAccent
            RoundSyncStatusTone.Error -> colors.dangerBackground to colors.danger
            RoundSyncStatusTone.Warning -> colors.warningBackground to colors.warning
            RoundSyncStatusTone.Paused -> colors.disabledBackground to colors.secondaryText
        }
    Text(
        text = text,
        modifier =
            modifier
                .clip(RoundedCornerShape(18.dp))
                .background(container)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        style = MaterialTheme.typography.labelMedium,
        color = content,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

enum class RoundSyncBannerTone {
    Info,
    Error,
    Warning,
    Paused,
}

/** Rounded inline banner (12dp padding, 8dp corners) with optional leading icon/action. */
@Composable
fun RoundSyncBanner(
    text: String,
    tone: RoundSyncBannerTone,
    modifier: Modifier = Modifier,
    @DrawableRes iconRes: Int? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = RoundSyncTokens.colors
    val (container, content) =
        when (tone) {
            RoundSyncBannerTone.Info -> colors.softAccent to colors.onSoftAccent
            RoundSyncBannerTone.Error -> colors.dangerBackground to colors.danger
            RoundSyncBannerTone.Warning -> colors.warningBackground to colors.warning
            RoundSyncBannerTone.Paused -> colors.disabledBackground to colors.secondaryText
        }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = container,
        contentColor = content,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                if (iconRes != null) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = content,
                        modifier = Modifier.padding(top = 2.dp, end = 10.dp).size(20.dp),
                    )
                }
                Text(
                    text = text,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = content,
                )
            }
            if (action != null) {
                Spacer(Modifier.height(RoundSyncSpacing.Small))
                action()
            }
        }
    }
}

/** Centered empty/error state with a 72dp rounded symbol, heading, description and action. */
@Composable
fun RoundSyncEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    @DrawableRes iconRes: Int? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = RoundSyncTokens.colors
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = RoundSyncSpacing.Large, vertical = RoundSyncSpacing.ExtraLarge),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Medium),
    ) {
        if (iconRes != null) {
            Box(
                modifier =
                    Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(colors.softAccent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = colors.onSoftAccent,
                    modifier = Modifier.size(36.dp),
                )
            }
        }
        Text(
            text = title,
            modifier =
                Modifier
                    .widthIn(max = 310.dp)
                    .semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        if (!description.isNullOrBlank()) {
            Text(
                text = description,
                modifier = Modifier.widthIn(max = 310.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.secondaryText,
                textAlign = TextAlign.Center,
            )
        }
        if (action != null) {
            Spacer(Modifier.height(RoundSyncSpacing.ExtraSmall))
            action()
        }
    }
}

enum class RoundSyncButtonStyle {
    Primary,
    Tonal,
    Outlined,
    Danger,
}

/** 48dp-minimum action button with the Blue mockup's 8dp corners and bold 15sp label. */
@Composable
@Suppress("LongParameterList", "LongMethod")
fun RoundSyncButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: RoundSyncButtonStyle = RoundSyncButtonStyle.Primary,
    @DrawableRes iconRes: Int? = null,
) {
    val colors = RoundSyncTokens.colors
    val minModifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
    val contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
    val content: @Composable RowScope.() -> Unit = {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (style == RoundSyncButtonStyle.Outlined) {
        OutlinedButton(
            onClick = onClick,
            modifier = minModifier,
            enabled = enabled,
            shape = MaterialTheme.shapes.small,
            contentPadding = contentPadding,
            border = BorderStroke(1.dp, if (enabled) MaterialTheme.colorScheme.primary else colors.border),
            colors =
                ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.primary,
                    disabledContentColor = colors.onDisabled,
                ),
            content = content,
        )
        return
    }
    val containerColor =
        when (style) {
            RoundSyncButtonStyle.Primary -> MaterialTheme.colorScheme.primary
            RoundSyncButtonStyle.Danger -> MaterialTheme.colorScheme.error
            RoundSyncButtonStyle.Tonal -> colors.softAccent
            RoundSyncButtonStyle.Outlined -> Color.Transparent
        }
    val contentColor =
        when (style) {
            RoundSyncButtonStyle.Primary -> MaterialTheme.colorScheme.onPrimary
            RoundSyncButtonStyle.Danger -> MaterialTheme.colorScheme.onError
            RoundSyncButtonStyle.Tonal -> colors.onSoftAccent
            RoundSyncButtonStyle.Outlined -> MaterialTheme.colorScheme.primary
        }
    Button(
        onClick = onClick,
        modifier = minModifier,
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        contentPadding = contentPadding,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = containerColor,
                contentColor = contentColor,
                disabledContainerColor = colors.disabledBackground,
                disabledContentColor = colors.onDisabled,
            ),
        content = content,
    )
}

/** Accent-filled 56dp FAB with 12dp corners matching the Blue mockup `.fb` token. */
@Composable
fun RoundSyncFab(
    onClick: () -> Unit,
    contentDescription: String,
    @DrawableRes iconRes: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = RoundSyncTokens.colors
    FloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        containerColor = if (enabled) MaterialTheme.colorScheme.primary else colors.disabledBackground,
        contentColor = if (enabled) MaterialTheme.colorScheme.onPrimary else colors.onDisabled,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
        )
    }
}

@Composable
fun RoundSyncLoadingState(
    label: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Medium),
        ) {
            CircularProgressIndicator(
                modifier =
                    Modifier
                        .size(40.dp)
                        .semantics {
                            contentDescription = label
                        },
                color = MaterialTheme.colorScheme.primary,
                trackColor = RoundSyncColorsTokenFallback.trackColor(),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = RoundSyncTokens.colors.secondaryText,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private object RoundSyncColorsTokenFallback {
    @Composable
    fun trackColor(): Color = RoundSyncTokens.colors.disabledBackground
}
