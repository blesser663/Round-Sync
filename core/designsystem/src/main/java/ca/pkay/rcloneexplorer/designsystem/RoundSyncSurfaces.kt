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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Grouped list surface matching [RoundSyncCard] with consistent border, radius and fill. */
@Composable
fun RoundSyncGroupedList(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.medium
    Surface(
        modifier = modifier.border(1.dp, RoundSyncTokens.colors.border.copy(alpha = 0.75f), shape),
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

/** Standard inset divider between grouped rows. */
@Composable
fun RoundSyncListDivider(
    modifier: Modifier = Modifier,
    startIndent: Dp = RoundSyncSpacing.CardHorizontal,
) {
    HorizontalDivider(
        modifier = modifier.padding(start = startIndent),
        thickness = 1.dp,
        color = RoundSyncTokens.colors.border.copy(alpha = 0.55f),
    )
}

/**
 * Shared grouped-list row with a leading icon badge, title/subtitle stack, optional trailing
 * content and a 56dp minimum touch target. Clickable rows expose button semantics and disabled
 * state for accessibility. Pass [selected] as non-null for selectable rows; leaving it null avoids
 * announcing ordinary navigation rows as selected or not selected.
 */
@Suppress("LongParameterList", "LongMethod")
@Composable
fun RoundSyncListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @DrawableRes leadingIconRes: Int? = null,
    leadingIconTint: Color = Color.Unspecified,
    leadingIconBackground: Color = Color.Unspecified,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    showChevron: Boolean = false,
    selected: Boolean? = null,
    enabled: Boolean = true,
    showDivider: Boolean = false,
    minHeight: Dp = RoundSyncSpacing.ListRowMinHeight,
    horizontalPadding: Dp = RoundSyncSpacing.CardHorizontal,
    titleMaxLines: Int = 2,
    onClick: (() -> Unit)? = null,
) {
    val colors = RoundSyncTokens.colors
    val contentAlpha = if (enabled) 1f else RoundSyncMotion.DISABLED_ALPHA
    val titleColor = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
    val subtitleColor = colors.secondaryText.copy(alpha = contentAlpha)
    val iconTint = if (leadingIconTint == Color.Unspecified) MaterialTheme.colorScheme.primary else leadingIconTint
    val iconBackground =
        if (leadingIconBackground == Color.Unspecified) colors.softAccent else leadingIconBackground
    val interactionModifier = listRowInteractionModifier(onClick, selected, enabled)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(
                        if (selected == true) colors.softAccent.copy(alpha = 0.55f) else Color.Transparent,
                    ).then(interactionModifier)
                    .defaultMinSize(minHeight = minHeight)
                    .padding(horizontal = horizontalPadding, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIconRes != null) {
                Box(
                    modifier =
                        Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(iconBackground.copy(alpha = iconBackground.alpha * contentAlpha)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(leadingIconRes),
                        contentDescription = null,
                        tint = iconTint.copy(alpha = contentAlpha),
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = titleColor,
                    maxLines = titleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = subtitleColor,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailingContent != null) {
                Spacer(Modifier.width(RoundSyncSpacing.Small))
                trailingContent()
            } else if (showChevron) {
                Spacer(Modifier.width(RoundSyncSpacing.Small))
                Icon(
                    painter = painterResource(R.drawable.ic_wave8_chevron_right),
                    contentDescription = null,
                    tint = colors.secondaryText.copy(alpha = contentAlpha),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (showDivider) {
            RoundSyncListDivider(startIndent = horizontalPadding + if (leadingIconRes != null) 48.dp else 0.dp)
        }
    }
}

private fun listRowInteractionModifier(
    onClick: (() -> Unit)?,
    selected: Boolean?,
    enabled: Boolean,
): Modifier =
    when {
        onClick != null -> {
            Modifier
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics {
                    selected?.let { this.selected = it }
                    if (!enabled) disabled()
                }
        }

        selected != null -> {
            Modifier.semantics {
                this.selected = selected
            }
        }

        else -> {
            Modifier
        }
    }

/** Pill-shaped status chip with optional leading icon and semantic text. */
@Suppress("LongParameterList")
@Composable
fun RoundSyncStatusChip(
    text: String,
    tone: RoundSyncStatusTone,
    modifier: Modifier = Modifier,
    @DrawableRes iconRes: Int? = null,
) {
    val colors = RoundSyncTokens.colors
    val (container, content) =
        when (tone) {
            RoundSyncStatusTone.Ok -> colors.softAccent to colors.onSoftAccent
            RoundSyncStatusTone.Error -> colors.dangerBackground to colors.danger
            RoundSyncStatusTone.Warning -> colors.warningBackground to colors.warning
            RoundSyncStatusTone.Paused -> colors.disabledBackground to colors.secondaryText
        }
    Row(
        modifier =
            modifier
                .clip(RoundedCornerShape(18.dp))
                .background(container)
                .padding(horizontal = 10.dp, vertical = 5.dp)
                .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Selectable filter chip with a 48dp touch target and selected semantics. */
@Suppress("LongParameterList")
@Composable
fun RoundSyncFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    @DrawableRes iconRes: Int? = null,
) {
    val colors = RoundSyncTokens.colors
    val container = if (selected) colors.softAccent else MaterialTheme.colorScheme.surface
    val content = if (selected) colors.onSoftAccent else colors.secondaryText
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else colors.border.copy(alpha = 0.65f)
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier =
            modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .clip(shape)
                .border(1.dp, if (enabled) borderColor else colors.border.copy(alpha = 0.35f), shape)
                .background(container)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics {
                    this.selected = selected
                    if (!enabled) disabled()
                }.padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = if (enabled) content else colors.onDisabled,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) content else colors.onDisabled,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Blue-styled search field with leading glyph and a clear action. */
@Suppress("LongParameterList")
@Composable
fun RoundSyncSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    onClear: (() -> Unit)? = null,
) {
    val colors = RoundSyncTokens.colors
    val trailingIcon: (@Composable () -> Unit)? =
        if (value.isNotEmpty() && enabled) {
            {
                IconButton(
                    onClick = {
                        if (onClear != null) onClear() else onValueChange("")
                    },
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_wave8_close),
                        contentDescription = stringResource(R.string.designsystem_search_clear),
                        tint = colors.secondaryText,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        } else {
            null
        }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier =
            modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = RoundSyncSpacing.SearchFieldMinHeight),
        enabled = enabled,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium,
        placeholder = {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = {
            Icon(
                painter = painterResource(R.drawable.ic_wave8_search),
                contentDescription = null,
                tint = colors.secondaryText,
                modifier = Modifier.size(20.dp),
            )
        },
        trailingIcon = trailingIcon,
        shape = MaterialTheme.shapes.small,
        colors = searchFieldColors(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    )
}

@Composable
private fun searchFieldColors() =
    OutlinedTextFieldDefaults.colors(
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = RoundSyncTokens.colors.border.copy(alpha = 0.7f),
        disabledBorderColor = RoundSyncTokens.colors.border.copy(alpha = 0.35f),
        focusedContainerColor = MaterialTheme.colorScheme.surface,
        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
        disabledContainerColor = RoundSyncTokens.colors.disabledBackground,
        cursorColor = MaterialTheme.colorScheme.primary,
        focusedTextColor = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
        disabledTextColor = RoundSyncTokens.colors.onDisabled,
    )

/** Bottom action bar with a top divider, used for picker confirmations and selection actions. */
@Composable
fun RoundSyncPrimaryActionBar(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues =
        PaddingValues(
            horizontal = RoundSyncSpacing.PageHorizontal,
            vertical = RoundSyncSpacing.Small,
        ),
    content: @Composable RowScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
    ) {
        Column {
            HorizontalDivider(color = RoundSyncTokens.colors.border.copy(alpha = 0.65f))
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(contentPadding)
                        .defaultMinSize(minHeight = RoundSyncSpacing.TopActionBarMinHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
                content = content,
            )
        }
    }
}

/** Bordered intro/state surface for empty, error and onboarding-style messaging. */
@Suppress("LongParameterList")
@Composable
fun RoundSyncIntroPanel(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    @DrawableRes iconRes: Int? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = RoundSyncTokens.colors
    Surface(
        modifier = modifier.widthIn(max = 420.dp).fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, colors.border.copy(alpha = 0.75f)),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = RoundSyncSpacing.Large, vertical = RoundSyncSpacing.Large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Medium),
        ) {
            if (iconRes != null) {
                Box(
                    modifier =
                        Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(colors.softAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = colors.onSoftAccent,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            if (!description.isNullOrBlank()) {
                Text(
                    text = description,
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
}
