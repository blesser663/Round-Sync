package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.ProviderListUiState
import ca.pkay.rcloneexplorer.RemoteConfig.providerIconRes
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncFab
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens
import ca.pkay.rcloneexplorer.rclone.Provider

@Composable
internal fun ProviderListScreen(
    state: ProviderListUiState,
    onProviderSelected: (Provider) -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val providers = state.filteredProviders
            when {
                state.isLoading -> {
                    RoundSyncLoadingState(
                        label = stringResource(R.string.loading),
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                providers.isEmpty() -> {
                    ProviderListEmptyState(hasQuery = state.query.isNotBlank())
                }

                else -> {
                    ProviderListRows(
                        providers = providers,
                        selectedProviderName = state.selectedProvider?.name,
                        onProviderSelected = onProviderSelected,
                    )
                }
            }
            if (state.canContinue && !state.isLoading) {
                RoundSyncFab(
                    onClick = onNext,
                    contentDescription = stringResource(R.string.remote_creation_next_step),
                    iconRes = R.drawable.ic_appintro_arrow,
                    modifier =
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(16.dp),
                )
            }
        }
    }
}

@Composable
private fun ProviderListEmptyState(hasQuery: Boolean) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title =
                stringResource(
                    if (hasQuery) {
                        R.string.no_search_results
                    } else {
                        R.string.provider_list_empty
                    },
                ),
            iconRes = R.drawable.ic_empty_box,
            modifier =
                Modifier
                    .widthIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
        )
    }
}

@Composable
private fun ProviderListRows(
    providers: List<Provider>,
    selectedProviderName: String?,
    onProviderSelected: (Provider) -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier =
                Modifier
                    .widthIn(max = ListContentMaxWidth)
                    .fillMaxSize(),
            contentPadding =
                PaddingValues(
                    start = RoundSyncSpacing.PageHorizontal,
                    end = RoundSyncSpacing.PageHorizontal,
                    top = 4.dp,
                    bottom = 88.dp,
                ),
        ) {
            items(providers, key = { it.name }) { provider ->
                ProviderRow(
                    provider = provider,
                    selected = selectedProviderName == provider.name,
                    onClick = { onProviderSelected(provider) },
                )
            }
        }
    }
}

@Composable
private fun ProviderRow(
    provider: Provider,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val containerColor =
        if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        }
    val contentColor =
        if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = RoundSyncSpacing.CardVertical / 2)
                .selectable(
                    selected = selected,
                    role = Role.RadioButton,
                    onClick = onClick,
                ).semantics(mergeDescendants = true) {},
        shape = MaterialTheme.shapes.medium,
        border =
            BorderStroke(
                if (selected) 2.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.primary else RoundSyncTokens.colors.border,
            ),
        colors = CardDefaults.cardColors(containerColor = containerColor, contentColor = contentColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = RoundSyncSpacing.ListRowMinHeight)
                    .padding(
                        start = RoundSyncSpacing.CardHorizontal,
                        top = 8.dp,
                        bottom = 8.dp,
                        end = 4.dp,
                    ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProviderIconTile(provider = provider)
            Spacer(Modifier.width(RoundSyncSpacing.CardHorizontal))
            ProviderRowDetails(provider = provider, selected = selected)
            RadioButton(
                selected = selected,
                onClick = null,
            )
        }
    }
}

@Composable
private fun RowScope.ProviderRowDetails(
    provider: Provider,
    selected: Boolean,
) {
    val primaryTextColor =
        if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    val secondaryTextColor =
        if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
        } else {
            RoundSyncTokens.colors.secondaryText
        }
    Column(modifier = Modifier.weight(1f)) {
        Text(
            text = provider.getNameCapitalized(),
            style = MaterialTheme.typography.titleMedium,
            color = primaryTextColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (provider.description.isNotBlank()) {
            Text(
                text = provider.description,
                style = MaterialTheme.typography.bodySmall,
                color = secondaryTextColor,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ProviderIconTile(provider: Provider) {
    Box(
        modifier =
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(RoundSyncTokens.colors.softAccent),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(providerIconRes(provider.name)),
            contentDescription = null,
            tint = Color.Unspecified,
            modifier = Modifier.size(24.dp),
        )
    }
}
