package ca.pkay.rcloneexplorer.shell

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R

private data class ShellDrawerDestination(
    val menuItemId: Int,
    @StringRes val titleRes: Int,
    @DrawableRes val iconRes: Int,
)

/** Compose Material 3 navigation drawer content rendered inside the shell DrawerLayout. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MainShellDrawer(
    state: ShellDrawerUiState,
    onDestinationSelected: (Int) -> Unit,
    onFooterSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    ModalDrawerSheet(
        modifier =
            modifier
                .fillMaxHeight()
                .widthIn(max = 320.dp)
                .fillMaxWidth()
                .semantics { testTagsAsResourceId = true },
        windowInsets = DrawerDefaults.windowInsets,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxHeight()) {
            // Reserve room for navigation in landscape and when text is enlarged.
            val scrollFooter = maxHeight < 400.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            Column(modifier = Modifier.fillMaxHeight()) {
                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    ShellDrawerHeader()
                    ShellDrawerDestinations(state, onDestinationSelected)
                    if (state.pinnedRemotes.isNotEmpty()) {
                        ShellDrawerPinnedRemotes(state, onDestinationSelected)
                    }
                    if (scrollFooter) ShellDrawerFooter(onFooterSelected)
                }
                if (!scrollFooter) ShellDrawerFooter(onFooterSelected)
            }
        }
    }
}

@Composable
private fun ShellDrawerFooter(onFooterSelected: (Int) -> Unit) {
    HorizontalDivider()
    ShellDrawerDestinationItem(
        tagId = R.id.navSettings,
        title = stringResource(R.string.settings),
        iconRes = R.drawable.ic_twotone_settings_24,
        selected = null,
        onClick = { onFooterSelected(R.id.navSettings) },
    )
    ShellDrawerDestinationItem(
        tagId = R.id.navAbout,
        title = stringResource(R.string.about),
        iconRes = R.drawable.ic_twotone_info_24,
        selected = null,
        onClick = { onFooterSelected(R.id.navAbout) },
    )
}

private val shellDrawerDestinations =
    listOf(
        ShellDrawerDestination(R.id.nav_remotes, R.string.remotes, R.drawable.ic_twotone_cloud_24),
        ShellDrawerDestination(R.id.nav_tasks, R.string.tasks, R.drawable.ic_round_swap_vert_24),
        ShellDrawerDestination(R.id.nav_trigger, R.string.trigger, R.drawable.ic_round_av_timer_24),
        ShellDrawerDestination(R.id.nav_logs, R.string.logFragment, R.drawable.ic_round_list_24),
    )

private val shellDrawerPermissionDestination =
    ShellDrawerDestination(
        R.id.nav_permissions,
        R.string.permissionFragment,
        R.drawable.ic_twotone_error_24,
    )

private val shellDrawerDestinationsWithPermissions =
    shellDrawerDestinations + shellDrawerPermissionDestination

@Composable
private fun ShellDrawerDestinations(
    state: ShellDrawerUiState,
    onDestinationSelected: (Int) -> Unit,
) {
    val destinations = if (state.permissionsVisible) shellDrawerDestinationsWithPermissions else shellDrawerDestinations
    destinations.forEach { destination ->
        ShellDrawerDestinationItem(
            tagId = destination.menuItemId,
            title = stringResource(destination.titleRes),
            iconRes = destination.iconRes,
            selected = state.selectedItemId == destination.menuItemId,
            onClick = { onDestinationSelected(destination.menuItemId) },
        )
    }
}

@Composable
private fun ShellDrawerPinnedRemotes(
    state: ShellDrawerUiState,
    onDestinationSelected: (Int) -> Unit,
) {
    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
    Text(
        text = stringResource(R.string.nav_drawer_pinned_header),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
    state.pinnedRemotes.forEach { remote ->
        key(remote.menuItemId) {
            ShellDrawerDestinationItem(
                title = remote.title,
                iconRes = remote.iconRes,
                selected = state.selectedItemId == remote.menuItemId,
                onClick = { onDestinationSelected(remote.menuItemId) },
            )
        }
    }
}

@Composable
private fun ShellDrawerHeader() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(modifier = Modifier.padding(24.dp)) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.app_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun ShellDrawerDestinationItem(
    title: String,
    @DrawableRes iconRes: Int,
    selected: Boolean?,
    tagId: Int? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val action =
        if (selected == null) {
            Modifier.clickable(role = Role.Button, onClick = onClick)
        } else {
            Modifier.selectable(selected = selected, role = Role.Tab, onClick = onClick)
        }
    Row(
        modifier =
            Modifier
                .padding(horizontal = 12.dp, vertical = 2.dp)
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.extraLarge)
                .background(if (selected == true) colors.primaryContainer else Color.Transparent)
                .then(if (tagId == null) Modifier else shellTestTagModifier(tagId))
                .then(action)
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = if (selected == true) colors.primary else colors.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected == true) colors.primary else colors.onSurface,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}
