package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone.Companion.RCLONE_CONFIG_NAME_KEY
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigFormState
import ca.pkay.rcloneexplorer.RemoteConfig.isRemoteNameFieldVisible
import ca.pkay.rcloneexplorer.RemoteConfig.visibleProviderOptions
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBanner
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButtonStyle
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSectionCard
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSectionLabel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens
import ca.pkay.rcloneexplorer.rclone.ProviderOption

@Composable
internal fun DynamicRemoteConfigScreen(
    state: RemoteConfigFormState,
    onEvent: (RemoteConfigFormEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        if (state.authInProgress) {
            OAuthProgress(onCancelAuth = { onEvent(RemoteConfigFormEvent.CancelAuth) })
        } else {
            RemoteConfigForm(state = state, onEvent = onEvent)
        }
    }
}

@Composable
private fun OAuthProgress(onCancelAuth: () -> Unit) {
    val waitingLabel = stringResource(R.string.waiting_for_code)
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(RoundSyncSpacing.Large),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Medium),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.semantics { contentDescription = waitingLabel },
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = waitingLabel,
                style = MaterialTheme.typography.bodyLarge,
                color = RoundSyncTokens.colors.secondaryText,
            )
            RoundSyncButton(
                text = stringResource(R.string.cancel),
                onClick = onCancelAuth,
                style = RoundSyncButtonStyle.Outlined,
            )
        }
    }
}

@Composable
private fun RemoteConfigForm(
    state: RemoteConfigFormState,
    onEvent: (RemoteConfigFormEvent) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        val titleLabel = stringResource(R.string.remote_properties_remote_name)
        val options = visibleProviderOptions(state.options, state.query, state.showAdvanced, state.revealedFields)
        val titleVisible =
            RCLONE_CONFIG_NAME_KEY in state.revealedFields || isRemoteNameFieldVisible(state.query, titleLabel)
        if (options.isEmpty() && !titleVisible) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (state.hasRemoteConfigWarnings) {
                    RemoteConfigBanners(
                        state = state,
                        modifier =
                            Modifier.padding(
                                horizontal = RoundSyncSpacing.PageHorizontal,
                                vertical = 8.dp,
                            ),
                    )
                }
                if (state.options.any { it.advanced }) {
                    AdvancedOptionsToggle(
                        checked = state.showAdvanced,
                        onCheckedChange = {
                            onEvent(RemoteConfigFormEvent.ToggleAdvancedOptions)
                        },
                        modifier =
                            Modifier.padding(
                                horizontal = RoundSyncSpacing.PageHorizontal,
                                vertical = 8.dp,
                            ),
                    )
                }
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    RoundSyncEmptyState(
                        title = stringResource(R.string.dynamic_config_no_matching_options),
                        iconRes = R.drawable.ic_empty_box,
                    )
                }
            }
        } else {
            RemoteConfigFormList(
                state = state,
                titleLabel = titleLabel,
                options = options,
                onEvent = onEvent,
            )
        }
        SaveOptionsFab(
            enabled = !state.isSubmitting,
            useOauth = state.useOauth,
            onNext = { onEvent(RemoteConfigFormEvent.Next) },
        )
    }
}

@Composable
private fun RemoteConfigFormList(
    state: RemoteConfigFormState,
    titleLabel: String,
    options: List<ProviderOption>,
    onEvent: (RemoteConfigFormEvent) -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier =
                Modifier
                    .widthIn(max = FormContentMaxWidth)
                    .fillMaxSize(),
            contentPadding =
                PaddingValues(
                    start = RoundSyncSpacing.PageHorizontal,
                    end = RoundSyncSpacing.PageHorizontal,
                    top = 8.dp,
                    bottom = 88.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.CardVertical),
        ) {
            remoteConfigFormItems(
                state = state,
                titleLabel = titleLabel,
                options = options,
                onEvent = onEvent,
            )
        }
    }
}

private fun LazyListScope.remoteConfigFormItems(
    state: RemoteConfigFormState,
    titleLabel: String,
    options: List<ProviderOption>,
    onEvent: (RemoteConfigFormEvent) -> Unit,
) {
    val titleVisible =
        RCLONE_CONFIG_NAME_KEY in state.revealedFields || isRemoteNameFieldVisible(state.query, titleLabel)
    if (state.hasRemoteConfigWarnings) {
        item(key = "remote_config_banners") {
            RemoteConfigBanners(state = state)
        }
    }
    if (titleVisible) {
        item(key = "remote_name") {
            RemoteNameCard(
                remoteName = state.remoteName,
                nameLocked = state.nameLocked,
                titleLabel = titleLabel,
                isError = state.missingRequiredFields.contains(RCLONE_CONFIG_NAME_KEY),
                onRemoteNameChange = { onEvent(RemoteConfigFormEvent.RemoteNameChanged(it)) },
            )
        }
    }
    if (state.options.any { it.advanced }) {
        item(key = "advanced_toggle") {
            AdvancedOptionsToggle(
                checked = state.showAdvanced,
                onCheckedChange = {
                    onEvent(RemoteConfigFormEvent.ToggleAdvancedOptions)
                },
            )
        }
    }
    if (options.isNotEmpty()) {
        item(key = "options_section_label") {
            RoundSyncSectionLabel(
                text = stringResource(R.string.wave8_remote_provider_options),
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
    items(options, key = { "option_${it.name}" }) { option ->
        OptionCard(
            state = state,
            option = option,
            onEvent = onEvent,
        )
    }
}

@Composable
private fun AdvancedOptionsToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    RoundSyncSectionCard(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(0.dp),
    ) {
        SettingsToggleRow(
            title = stringResource(R.string.toggle_advanced_options),
            summary = stringResource(R.string.wave8_remote_advanced_options_summary),
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

private val RemoteConfigFormState.hasRemoteConfigWarnings: Boolean
    get() =
        submissionInterrupted ||
            credentialReentryFields.isNotEmpty() ||
            missingRequiredFields.isNotEmpty()

@Composable
private fun RemoteConfigBanners(
    state: RemoteConfigFormState,
    modifier: Modifier = Modifier,
) {
    val messages = ArrayList<Pair<Int, RoundSyncBannerTone>>()
    if (state.submissionInterrupted) {
        messages.add(R.string.remote_config_submission_interrupted to RoundSyncBannerTone.Warning)
    }
    if (state.credentialReentryFields.isNotEmpty()) {
        messages.add(R.string.remote_config_credentials_cleared to RoundSyncBannerTone.Warning)
    }
    if (state.missingRequiredFields.isNotEmpty()) {
        messages.add(R.string.remote_config_required_fields_missing to RoundSyncBannerTone.Error)
    }
    Column(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        messages.forEach { (message, tone) ->
            RoundSyncBanner(
                text = stringResource(message),
                tone = tone,
                iconRes = R.drawable.ic_twotone_error_24,
            )
        }
    }
}

@Composable
private fun BoxScope.SaveOptionsFab(
    enabled: Boolean,
    useOauth: Boolean,
    onNext: () -> Unit,
) {
    SaveActionFab(
        enabled = enabled,
        onClick = onNext,
        contentDescription =
            stringResource(
                if (useOauth) {
                    R.string.next
                } else {
                    R.string.save
                },
            ),
        modifier =
            Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
    )
}

@Composable
private fun RemoteNameCard(
    remoteName: String,
    nameLocked: Boolean,
    titleLabel: String,
    isError: Boolean,
    onRemoteNameChange: (String) -> Unit,
) {
    RoundSyncSectionCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = titleLabel,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            OutlinedTextField(
                value = remoteName,
                onValueChange = onRemoteNameChange,
                enabled = !nameLocked,
                isError = isError,
                label = { Text(stringResource(R.string.remote_name_hint)) },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            )
            if (isError) {
                Text(
                    text = stringResource(R.string.remote_config_required_field_missing),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun OptionCard(
    state: RemoteConfigFormState,
    option: ProviderOption,
    onEvent: (RemoteConfigFormEvent) -> Unit,
) {
    RoundSyncSectionCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = option.getNameCapitalized(),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            if (option.help.isNotBlank()) {
                Text(
                    text = option.help,
                    style = MaterialTheme.typography.bodyMedium,
                    color = RoundSyncTokens.colors.secondaryText,
                )
            }
            OptionControl(
                state = state,
                option = option,
                onEvent = onEvent,
            )
            if (state.missingRequiredFields.contains(option.name)) {
                Text(
                    text = stringResource(R.string.remote_config_required_field_missing),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
