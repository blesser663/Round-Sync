package ca.pkay.rcloneexplorer.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@OptIn(ExperimentalComposeUiApi::class)
@Suppress("LongParameterList")
@Composable
internal fun OnboardingScreen(
    state: OnboardingUiState,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onAppUpdatesChange: (Boolean) -> Unit,
    onRetryAppUpdates: () -> Unit = {},
    onKeepSavedAppUpdates: () -> Unit = {},
) {
    val slide = state.currentSlide ?: return
    val iconBackground =
        if (state.currentIndex % 2 == 0) RoundSyncTokens.colors.softAccent else MaterialTheme.colorScheme.surfaceVariant

    Surface(
        modifier =
            Modifier
                .fillMaxSize()
                .semantics { testTagsAsResourceId = true },
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Column(
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .widthIn(max = RoundSyncSpacing.WideContentMaxWidth)
                        .fillMaxWidth()
                        .fillMaxHeight()
                        .padding(horizontal = RoundSyncSpacing.Large, vertical = RoundSyncSpacing.Medium),
            ) {
                OnboardingHeader(state = state, onBack = onBack)
                PageIndicators(
                    count = state.slides.size,
                    currentIndex = state.currentIndex,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(top = RoundSyncSpacing.Small, bottom = RoundSyncSpacing.Medium),
                )
                OnboardingBody(
                    state = state,
                    slide = slide,
                    iconBackground = iconBackground,
                    onAppUpdatesChange = onAppUpdatesChange,
                    modifier = Modifier.weight(1f),
                )
                if (state.appUpdatesSaveFailed) {
                    OnboardingUpdateSaveErrorBanner(
                        onRetry = onRetryAppUpdates,
                        onKeepSaved = onKeepSavedAppUpdates,
                        modifier = Modifier.padding(bottom = RoundSyncSpacing.Small),
                    )
                }
                OnboardingFooter(
                    isLast = state.isLastSlide,
                    enabled = !state.isLastSlide || !state.appUpdatesSaveFailed,
                    onNext = onNext,
                )
            }
        }
    }
}

@Composable
private fun OnboardingHeader(
    state: OnboardingUiState,
    onBack: () -> Unit,
) {
    val stepDescription =
        stringResource(
            R.string.onboarding_step_description,
            state.currentIndex + 1,
            state.slides.size,
        )
    val context = LocalContext.current
    val backTag = remember(context) { onboardingResourceIdTag(context, R.id.back) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.currentIndex > 0) {
            TextButton(
                onClick = onBack,
                modifier =
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag(backTag),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_designsystem_back),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(text = stringResource(R.string.back))
            }
        } else {
            Spacer(Modifier.height(48.dp))
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = stepDescription,
            modifier =
                Modifier
                    .testTag(TAG_STEP)
                    .background(
                        color = RoundSyncTokens.colors.softAccent,
                        shape = MaterialTheme.shapes.small,
                    ).padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            color = RoundSyncTokens.colors.onSoftAccent,
        )
    }
}

@Composable
private fun OnboardingBody(
    state: OnboardingUiState,
    slide: OnboardingSlide,
    iconBackground: Color,
    onAppUpdatesChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val scrollState = key(slide.id) { rememberScrollState() }
        if (maxWidth >= 720.dp) {
            OnboardingWideLayout(
                slide = slide,
                state = state,
                iconBackground = iconBackground,
                scrollState = scrollState,
                onAppUpdatesChange = onAppUpdatesChange,
            )
        } else {
            OnboardingNarrowLayout(
                slide = slide,
                state = state,
                iconBackground = iconBackground,
                scrollState = scrollState,
                onAppUpdatesChange = onAppUpdatesChange,
            )
        }
    }
}

@Composable
private fun OnboardingWideLayout(
    slide: OnboardingSlide,
    state: OnboardingUiState,
    iconBackground: Color,
    scrollState: ScrollState,
    onAppUpdatesChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(RoundSyncSpacing.ExtraLarge),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SlideIllustration(
            slide = slide,
            containerColor = iconBackground,
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(vertical = RoundSyncSpacing.Medium),
        )
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(vertical = RoundSyncSpacing.Small),
        ) {
            SlideText(
                slide = slide,
                state = state,
                onAppUpdatesChange = onAppUpdatesChange,
            )
        }
    }
}

@Composable
private fun OnboardingNarrowLayout(
    slide: OnboardingSlide,
    state: OnboardingUiState,
    iconBackground: Color,
    scrollState: ScrollState,
    onAppUpdatesChange: (Boolean) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SlideIllustration(
            slide = slide,
            containerColor = iconBackground,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 152.dp, max = 220.dp),
        )
        Spacer(Modifier.height(RoundSyncSpacing.Large))
        SlideText(
            slide = slide,
            state = state,
            onAppUpdatesChange = onAppUpdatesChange,
        )
    }
}

@Composable
private fun OnboardingFooter(
    isLast: Boolean,
    enabled: Boolean,
    onNext: () -> Unit,
) {
    val context = LocalContext.current
    val primaryTag =
        remember(context, isLast) {
            onboardingResourceIdTag(context, if (isLast) R.id.done else R.id.next)
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = RoundSyncSpacing.Medium),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundSyncButton(
            text =
                if (isLast) {
                    stringResource(R.string.onboarding_done)
                } else {
                    stringResource(R.string.next)
                },
            onClick = onNext,
            enabled = enabled,
            modifier =
                Modifier
                    .defaultMinSize(minWidth = 160.dp, minHeight = 52.dp)
                    .testTag(primaryTag),
        )
    }
}

@Composable
private fun PageIndicators(
    count: Int,
    currentIndex: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .testTag(TAG_INDICATORS)
                .semantics {
                    progressBarRangeInfo =
                        ProgressBarRangeInfo(
                            current = currentIndex + 1f,
                            range = 1f..count.toFloat(),
                            steps = (count - 2).coerceAtLeast(0),
                        )
                },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(count) { index ->
                val selected = index == currentIndex
                Box(
                    modifier =
                        Modifier
                            .height(8.dp)
                            .width(if (selected) 28.dp else 8.dp)
                            .clip(CircleShape)
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                            ),
                )
            }
        }
    }
}

@Composable
private fun SlideIllustration(
    slide: OnboardingSlide,
    containerColor: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val imageTag = remember(context) { onboardingResourceIdTag(context, R.id.image) }
    val illustrationShape = RoundedCornerShape(16.dp)
    Box(
        modifier =
            modifier
                .clip(illustrationShape)
                .background(containerColor)
                .border(
                    width = 1.dp,
                    color = RoundSyncTokens.colors.border.copy(alpha = 0.35f),
                    shape = illustrationShape,
                ).padding(RoundSyncSpacing.Medium)
                .testTag(imageTag),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(slide.imageRes),
            contentDescription = null,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
private fun SlideText(
    slide: OnboardingSlide,
    state: OnboardingUiState,
    onAppUpdatesChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val titleTag = remember(context) { onboardingResourceIdTag(context, R.id.title) }
    val descriptionTag = remember(context) { onboardingResourceIdTag(context, R.id.description) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(slide.titleRes),
            modifier =
                Modifier
                    .testTag(titleTag)
                    .semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(RoundSyncSpacing.Medium))
        val description = stringResource(slide.descriptionRes)
        if (slide.isPermissionExplanation) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, RoundSyncTokens.colors.border),
            ) {
                Text(
                    text = description,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(RoundSyncSpacing.Medium)
                            .testTag(descriptionTag),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            Text(
                text = description,
                modifier = Modifier.testTag(descriptionTag),
                style = MaterialTheme.typography.bodyLarge,
                color = RoundSyncTokens.colors.secondaryText,
                textAlign = TextAlign.Center,
            )
        }
        if (slide.id == OnboardingSlideId.UPDATE_CHECK) {
            Spacer(Modifier.height(RoundSyncSpacing.Large))
            UpdateCheckSwitch(
                checked = state.appUpdatesEnabled,
                onCheckedChange = onAppUpdatesChange,
            )
        }
    }
}

private val OnboardingSlide.isPermissionExplanation: Boolean
    get() =
        id == OnboardingSlideId.STORAGE ||
            id == OnboardingSlideId.NOTIFICATIONS ||
            id == OnboardingSlideId.BATTERY_OPTIMIZATION

@Composable
private fun UpdateCheckSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val shape = MaterialTheme.shapes.medium
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = RoundSyncSpacing.Small)
                .clip(shape)
                .toggleable(
                    value = checked,
                    role = Role.Switch,
                    onValueChange = onCheckedChange,
                ).defaultMinSize(minHeight = 56.dp)
                .testTag(TAG_UPDATE_SWITCH),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, RoundSyncTokens.colors.border),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RoundSyncSpacing.Medium, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.onboarding_update_switch_label),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.width(RoundSyncSpacing.Medium))
            Switch(
                checked = checked,
                onCheckedChange = null,
            )
        }
    }
}

internal const val TAG_INDICATORS = "onboarding_indicators"
internal const val TAG_STEP = "onboarding_step"
internal const val TAG_UPDATE_SWITCH = "onboarding_update_switch"
internal const val TAG_UPDATE_ERROR = "onboarding_update_error"
internal const val TAG_UPDATE_RETRY = "onboarding_update_retry"
internal const val TAG_UPDATE_KEEP_SAVED = "onboarding_update_keep_saved"
