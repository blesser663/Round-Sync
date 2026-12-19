package ca.pkay.rcloneexplorer.shell

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.pkay.rcloneexplorer.R

private data class ShellTopLevelDestination(
    val menuItemId: Int,
    val tagId: Int,
    @StringRes val titleRes: Int,
    @DrawableRes val iconRes: Int,
    val opensExternalActivity: Boolean = false,
)

private val shellTopLevelDestinations =
    listOf(
        ShellTopLevelDestination(
            menuItemId = R.id.nav_remotes,
            tagId = R.id.shell_nav_remotes,
            titleRes = R.string.remotes,
            iconRes = R.drawable.ic_twotone_cloud_24,
        ),
        ShellTopLevelDestination(
            menuItemId = R.id.nav_tasks,
            tagId = R.id.shell_nav_tasks,
            titleRes = R.string.tasks,
            iconRes = R.drawable.ic_round_swap_vert_24,
        ),
        ShellTopLevelDestination(
            menuItemId = R.id.nav_logs,
            tagId = R.id.shell_nav_activity,
            titleRes = R.string.shell_activity,
            iconRes = R.drawable.ic_round_list_24,
        ),
        ShellTopLevelDestination(
            menuItemId = R.id.navSettings,
            tagId = R.id.shell_nav_settings,
            titleRes = R.string.settings,
            iconRes = R.drawable.ic_twotone_settings_24,
            opensExternalActivity = true,
        ),
    )

private val shellPrimaryDestinations = shellTopLevelDestinations.filterNot { it.opensExternalActivity }

private val shellExternalDestinations = shellTopLevelDestinations.filter { it.opensExternalActivity }

/** Phone-sized Material 3 bottom navigation with the four Blue shell destinations. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MainShellBottomBar(
    state: ShellDrawerUiState,
    onDestinationSelected: (Int) -> Unit,
    onSettingsSelected: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { testTagsAsResourceId = true },
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
            )
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .height(68.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                shellTopLevelDestinations.forEach { destination ->
                    ShellBottomBarItem(
                        destination = destination,
                        selected = state.selectedItemId == destination.menuItemId,
                        onClick = {
                            if (destination.opensExternalActivity) {
                                onSettingsSelected()
                            } else {
                                onDestinationSelected(destination.menuItemId)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ShellBottomBarItem(
    destination: ShellTopLevelDestination,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(destination.titleRes)
    val contentColor =
        if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    Box(
        modifier =
            modifier
                .fillMaxHeight()
                .selectable(
                    selected = selected,
                    onClick = onClick,
                    role = Role.Tab,
                ).then(shellTestTagModifier(destination.tagId)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .width(66.dp)
                    .height(3.dp)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                    ),
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 4.dp),
        ) {
            Icon(
                painter = painterResource(destination.iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(24.dp),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                style =
                    MaterialTheme.typography.labelMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    ),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** sw600dp+ shell navigation rail mirroring the phone bottom navigation destinations. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MainShellNavigationRail(
    state: ShellDrawerUiState,
    onDestinationSelected: (Int) -> Unit,
    onSettingsSelected: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier =
            modifier
                .fillMaxHeight()
                .semantics { testTagsAsResourceId = true },
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Box(modifier = Modifier.fillMaxHeight()) {
            NavigationRail(
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .navigationBarsPadding(),
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                windowInsets = WindowInsets(0, 0, 0, 0),
            ) {
                shellPrimaryDestinations.forEach { destination ->
                    ShellRailItem(
                        destination = destination,
                        selected = state.selectedItemId == destination.menuItemId,
                        onClick = { onDestinationSelected(destination.menuItemId) },
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                shellExternalDestinations.forEach { destination ->
                    ShellRailItem(
                        destination = destination,
                        selected = state.selectedItemId == destination.menuItemId,
                        onClick = onSettingsSelected,
                    )
                }
            }
            VerticalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

@Composable
private fun ShellRailItem(
    destination: ShellTopLevelDestination,
    selected: Boolean,
    onClick: () -> Unit,
) {
    NavigationRailItem(
        selected = selected,
        onClick = onClick,
        icon = {
            Icon(
                painter = painterResource(destination.iconRes),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
        },
        label = {
            Text(
                text = stringResource(destination.titleRes),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        colors =
            NavigationRailItemDefaults.colors(
                selectedIconColor = MaterialTheme.colorScheme.primary,
                selectedTextColor = MaterialTheme.colorScheme.primary,
                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        modifier = shellTestTagModifier(destination.tagId),
    )
}
