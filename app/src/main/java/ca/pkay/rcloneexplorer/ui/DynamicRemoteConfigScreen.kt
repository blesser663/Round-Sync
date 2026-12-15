package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone.Companion.RCLONE_CONFIG_NAME_KEY
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigFormState
import ca.pkay.rcloneexplorer.RemoteConfig.isRemoteNameFieldVisible
import ca.pkay.rcloneexplorer.RemoteConfig.visibleProviderOptions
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
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CircularProgressIndicator()
            Text(
                text = stringResource(R.string.waiting_for_code),
                style = MaterialTheme.typography.bodyLarge,
            )
            Button(onClick = onCancelAuth) {
                Text(text = stringResource(R.string.cancel))
            }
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
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    )
                }
                EmptyOptionsMessage(modifier = Modifier.weight(1f))
            }
        } else {
            RemoteConfigList(
                state = state,
                titleLabel = titleLabel,
                titleVisible = titleVisible,
                options = options,
                onEvent = onEvent,
            )
        }
        SaveOptionsFab(
            useOauth = state.useOauth,
            onNext = { onEvent(RemoteConfigFormEvent.Next) },
        )
    }
}

@Composable
private fun EmptyOptionsMessage(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.dynamic_config_no_matching_options),
            modifier = Modifier.padding(24.dp),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun RemoteConfigList(
    state: RemoteConfigFormState,
    titleLabel: String,
    titleVisible: Boolean,
    options: List<ProviderOption>,
    onEvent: (RemoteConfigFormEvent) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
        items(options, key = { "option_${it.name}" }) { option ->
            OptionCard(
                state = state,
                option = option,
                onEvent = onEvent,
            )
        }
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
    val messages = ArrayList<Int>()
    if (state.submissionInterrupted) {
        messages.add(R.string.remote_config_submission_interrupted)
    }
    if (state.credentialReentryFields.isNotEmpty()) {
        messages.add(R.string.remote_config_credentials_cleared)
    }
    if (state.missingRequiredFields.isNotEmpty()) {
        messages.add(R.string.remote_config_required_fields_missing)
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        messages.forEach { message ->
            WarningBanner(text = stringResource(message))
        }
    }
}

@Composable
private fun WarningBanner(
    text: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun BoxScope.SaveOptionsFab(
    useOauth: Boolean,
    onNext: () -> Unit,
) {
    FloatingActionButton(
        onClick = onNext,
        modifier =
            Modifier
                .align(Alignment.BottomEnd)
                .padding(32.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_twotone_save_24),
            contentDescription =
                stringResource(
                    if (useOauth) {
                        R.string.next
                    } else {
                        R.string.save
                    },
                ),
        )
    }
}

@Composable
private fun RemoteNameCard(
    remoteName: String,
    nameLocked: Boolean,
    titleLabel: String,
    isError: Boolean,
    onRemoteNameChange: (String) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = titleLabel,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            OutlinedTextField(
                value = remoteName,
                onValueChange = onRemoteNameChange,
                enabled = !nameLocked,
                isError = isError,
                label = { Text(stringResource(R.string.remote_name_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (isError) {
                Text(
                    text = stringResource(R.string.remote_config_required_field_missing),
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = option.getNameCapitalized(),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            if (option.help.isNotBlank()) {
                Text(
                    text = option.help,
                    style = MaterialTheme.typography.bodyMedium,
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
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
