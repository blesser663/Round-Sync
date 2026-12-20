@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.shell

import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.pkay.rcloneexplorer.R

/** Compose Material 3 top bar and breadcrumbs owned by the shell activity. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun MainShellTopBar(
    state: ShellChromeUiState,
    callbacks: ShellTopBarCallbacks,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(state.searchFocusRequest) {
        if (state.searchVisible && state.searchFocusRequest > 0) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }
    LaunchedEffect(state.hideKeyboardRequest) {
        if (state.hideKeyboardRequest > 0) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { testTagsAsResourceId = true },
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ShellTopAppBar(
                state = state,
                focusRequester = focusRequester,
                callbacks = callbacks,
            )
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
            )
            if (state.breadcrumbsVisible && state.breadcrumbs.isNotEmpty()) {
                ShellBreadcrumbRow(
                    crumbs = state.breadcrumbs,
                    onBreadcrumbClick = callbacks.onBreadcrumbClick,
                )
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShellTopAppBar(
    state: ShellChromeUiState,
    focusRequester: FocusRequester,
    callbacks: ShellTopBarCallbacks,
) {
    val searchLabel = stringResource(R.string.search)
    TopAppBar(
        modifier = shellTestTagModifier(R.id.toolbar),
        title = {
            if (state.searchVisible) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .then(shellTestTagModifier(R.id.search_bar)),
                ) {
                    ShellSearchField(
                        query = state.searchQuery,
                        focusRequester = focusRequester,
                        searchLabel = searchLabel,
                        onQueryChange = callbacks.onSearchQueryChange,
                    )
                }
            } else {
                Text(
                    text = state.title,
                    style =
                        MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 21.sp,
                        ),
                    modifier = Modifier.semantics { heading() },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        navigationIcon = {
            ShellNavigationButton(
                icon = state.navigationIcon,
                onClick = callbacks.onNavigationClick,
            )
        },
        actions = {
            ShellTopBarActionSlot(
                state = state,
                searchLabel = searchLabel,
                onSearchButtonClick = callbacks.onSearchButtonClick,
                onSearchClearClick = callbacks.onSearchClearClick,
                onActionSelected = callbacks.onActionSelected,
            )
        },
        windowInsets = TopAppBarDefaults.windowInsets,
        colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                actionIconContentColor = MaterialTheme.colorScheme.primary,
            ),
    )
}

@Composable
private fun ShellSearchField(
    query: String,
    focusRequester: FocusRequester,
    searchLabel: String,
    onQueryChange: (String) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier =
            Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .semantics { contentDescription = searchLabel }
                .then(shellTestTagModifier(R.id.search_field)),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions =
            KeyboardActions(
                onSearch = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                },
            ),
        textStyle =
            MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface,
            ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = searchLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                innerTextField()
            }
        },
    )
}

@Composable
private fun ShellNavigationButton(
    icon: ExplorerNavigationIcon,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick) {
        val cancel = icon == ExplorerNavigationIcon.CANCEL
        Icon(
            painter =
                painterResource(
                    if (cancel) R.drawable.ic_cancel_white else R.drawable.ic_menu,
                ),
            contentDescription =
                stringResource(
                    if (cancel) {
                        R.string.cancel
                    } else {
                        R.string.navigation_menu_content_description
                    },
                ),
            tint = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ShellTopBarActionSlot(
    state: ShellChromeUiState,
    searchLabel: String,
    onSearchButtonClick: () -> Unit,
    onSearchClearClick: () -> Unit,
    onActionSelected: (Int) -> Unit,
) {
    if (state.searchVisible) {
        IconButton(
            onClick = onSearchClearClick,
            modifier = shellTestTagModifier(R.id.search_clear),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_cancel),
                contentDescription = stringResource(R.string.search_clear_button),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    } else if (state.searchButtonVisible) {
        IconButton(
            onClick = onSearchButtonClick,
            modifier = shellTestTagModifier(R.id.searchButton),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_search),
                contentDescription = searchLabel,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
    if (!state.searchVisible && state.actions.isNotEmpty()) {
        ShellTopBarActions(
            actions = state.actions,
            onActionSelected = onActionSelected,
        )
    }
}

@Composable
private fun ShellTopBarActions(
    actions: List<ShellActionItem>,
    onActionSelected: (Int) -> Unit,
) {
    val (primaryActions, overflowActions) =
        remember(actions) {
            val primary = actions.filter { it.primary && it.iconRes != null }
            primary to actions.filterNot { action -> primary.any { it.itemId == action.itemId } }
        }
    primaryActions.forEach { action ->
        IconButton(
            onClick = { onActionSelected(action.itemId) },
            modifier = shellTestTagModifier(action.itemId),
        ) {
            Icon(
                painter = painterResource(requireNotNull(action.iconRes)),
                contentDescription = action.title,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
    if (overflowActions.isNotEmpty()) {
        var expanded by remember { mutableStateOf(false) }
        Box {
            IconButton(onClick = { expanded = true }) {
                Icon(
                    painter = painterResource(R.drawable.ic_more_vert),
                    contentDescription = stringResource(R.string.nav_header_options_header),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                overflowActions.forEach { action ->
                    ShellOverflowActionItem(
                        action = action,
                        onClick = {
                            expanded = false
                            onActionSelected(action.itemId)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun ShellOverflowActionItem(
    action: ShellActionItem,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(text = action.title) },
        leadingIcon =
            action.iconRes?.let { iconRes ->
                {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                    )
                }
            },
        onClick = onClick,
        modifier = shellTestTagModifier(action.itemId),
    )
}

@Composable
private fun rememberBreadcrumbScrollState(crumbs: List<ShellBreadcrumb>): ScrollState {
    val scrollState = rememberScrollState()
    LaunchedEffect(crumbs, scrollState.maxValue) {
        // ScrollState reports Int.MAX_VALUE until the first layout pass.
        if (scrollState.maxValue in 1 until Int.MAX_VALUE) {
            scrollState.scrollTo(scrollState.maxValue)
        }
    }
    return scrollState
}

@Composable
private fun ShellBreadcrumbRow(
    crumbs: List<ShellBreadcrumb>,
    onBreadcrumbClick: (String) -> Unit,
) {
    val scrollState = rememberBreadcrumbScrollState(crumbs)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .then(shellTestTagModifier(R.id.breadcrumb_view))
                .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { index, crumb ->
            val active = index == crumbs.lastIndex
            if (index > 0) {
                Text(
                    text = "›",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier =
                        Modifier
                            .padding(horizontal = 2.dp)
                            .clearAndSetSemantics {},
                )
            }
            Box(
                modifier =
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (active) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                Color.Transparent
                            },
                        ).clickable(role = Role.Button) { onBreadcrumbClick(crumb.path) }
                        .semantics { if (active) selected = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = crumb.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color =
                        if (active) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 200.dp),
                )
            }
        }
    }
}

@Composable
internal fun shellTestTagModifier(itemId: Int): Modifier {
    val resourceTag = shellResourceIdTag(itemId) ?: return Modifier
    return Modifier.testTag(resourceTag)
}

@Composable
private fun shellResourceIdTag(itemId: Int): String? {
    val context = LocalContext.current
    return remember(context, itemId) { resourceIdTag(context, itemId) }
}

internal fun resourceIdTag(
    context: Context,
    itemId: Int,
): String? {
    val entryName = runCatching { context.resources.getResourceEntryName(itemId) }.getOrNull()
    return if (entryName != null) {
        "${context.packageName}:id/$entryName"
    } else {
        null
    }
}
