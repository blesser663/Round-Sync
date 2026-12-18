package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListItem
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel
import ca.pkay.rcloneexplorer.RemoteConfig.getRemoteIcon
import ca.pkay.rcloneexplorer.designsystem.RoundSyncCard
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@Composable
internal fun ShareRemotesScreen(
    state: RemoteListViewModel.UiState,
    onRemoteClick: (RemoteListItem) -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                state.loading -> {
                    RoundSyncLoadingState(label = stringResource(R.string.loading))
                }

                state.loadError -> {
                    RemoteListLoadError(onRetry = onRetry)
                }

                state.remotes.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        RoundSyncEmptyState(
                            title = stringResource(R.string.share_no_remotes),
                            iconRes = R.drawable.ic_empty_box,
                            modifier =
                                Modifier
                                    .widthIn(max = 360.dp)
                                    .verticalScroll(rememberScrollState()),
                        )
                    }
                }

                else -> {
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
                            items(state.remotes, key = { it.name }) { remote ->
                                ShareRemoteRow(remote = remote, onClick = { onRemoteClick(remote) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareRemoteRow(
    remote: RemoteListItem,
    onClick: () -> Unit,
) {
    val selectLabel = stringResource(R.string.agent2_select_remote)
    RoundSyncCard(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = selectLabel,
                    onClick = onClick,
                ),
        contentPadding = PaddingValues(0.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 64.dp)
                    .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(remote.getRemoteIcon()),
                contentDescription = null,
                tint = Color.Unspecified,
                modifier = Modifier.size(32.dp),
            )
            Spacer(Modifier.width(RoundSyncSpacing.CardHorizontal))
            if (remote.isPinned) {
                Icon(
                    painter = painterResource(R.drawable.ic_pin),
                    contentDescription = stringResource(R.string.remote_pinned_content_description),
                    tint = RoundSyncTokens.colors.secondaryText,
                    modifier =
                        Modifier
                            .size(20.dp)
                            .rotate(40f),
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = remote.displayName,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(RoundSyncSpacing.Small))
            Icon(
                painter = painterResource(R.drawable.ic_arrow_right),
                contentDescription = null,
                tint = RoundSyncTokens.colors.secondaryText,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
