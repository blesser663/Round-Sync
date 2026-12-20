package ca.pkay.rcloneexplorer.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens
import ca.pkay.rcloneexplorer.shell.ShellActionItem

/**
 * Material 3 host top bar shared by fragment-hosting activities. It mirrors the
 * legacy toolbar title/back/search/menu contracts while rendering Compose UI.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
internal fun HostTopAppBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    menu: HostTopBarMenu = HostTopBarMenu(),
    search: HostSearchState = HostSearchState(),
) {
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    HostSearchFocusEffects(search, focusRequester)

    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { testTagsAsResourceId = true },
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        val borderColor = RoundSyncTokens.colors.border
        TopAppBar(
            modifier =
                Modifier
                    .testTag(context.hostResourceTag(R.id.toolbar))
                    .drawBehind {
                        val stroke = 1.dp.toPx()
                        drawLine(
                            color = borderColor,
                            start = Offset(0f, size.height - stroke / 2f),
                            end = Offset(size.width, size.height - stroke / 2f),
                            strokeWidth = stroke,
                        )
                    },
            title = { HostTopAppBarTitle(title, search, focusRequester) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.designsystem_navigate_back),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            },
            actions = {
                HostTopAppBarActions(
                    context = context,
                    search = search,
                    menu = menu,
                )
            },
            colors =
                TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.primary,
                ),
        )
    }
}

@Composable
private fun HostSearchFocusEffects(
    search: HostSearchState,
    focusRequester: FocusRequester,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(search.visible, search.focusRequest) {
        if (search.visible && search.focusRequest > 0) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }
    LaunchedEffect(search.visible) {
        if (!search.visible) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }
}

@Composable
private fun HostTopAppBarTitle(
    title: String,
    search: HostSearchState,
    focusRequester: FocusRequester,
) {
    if (search.visible) {
        val context = LocalContext.current
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag(context.hostResourceTag(R.id.search_bar)),
        ) {
            HostSearchField(
                query = search.query,
                focusRequester = focusRequester,
                onQueryChange = search.onQueryChange,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HostTopAppBarActions(
    context: Context,
    search: HostSearchState,
    menu: HostTopBarMenu,
) {
    if (search.visible) {
        HostTopBarSearchClearAction(context, search.onClearClick)
    } else {
        HostTopBarNormalActions(context, search.onButtonClick, menu)
    }
}

@Composable
private fun HostTopBarSearchClearAction(
    context: Context,
    onClearClick: (() -> Unit)?,
) {
    if (onClearClick == null) return
    IconButton(
        onClick = onClearClick,
        modifier = Modifier.testTag(context.hostResourceTag(R.id.search_clear)),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_cancel),
            contentDescription = stringResource(R.string.search_clear_button),
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun HostTopBarNormalActions(
    context: Context,
    onSearchButtonClick: (() -> Unit)?,
    menu: HostTopBarMenu,
) {
    if (onSearchButtonClick != null) {
        Box(
            modifier =
                Modifier.testTag(
                    context.hostResourceTag(R.id.app_bar_search),
                ),
        ) {
            IconButton(
                onClick = onSearchButtonClick,
                modifier = Modifier.testTag(context.hostResourceTag(R.id.searchButton)),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_search),
                    contentDescription = stringResource(R.string.search),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
    HostTopBarActionButtons(
        context = context,
        menu = menu,
    )
}

@Composable
private fun HostSearchField(
    query: String,
    focusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val searchLabel = stringResource(R.string.search)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier =
            modifier
                .focusRequester(focusRequester)
                .semantics { contentDescription = searchLabel }
                .testTag(context.hostResourceTag(R.id.search_field)),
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
private fun HostTopBarActionButtons(
    context: Context,
    menu: HostTopBarMenu,
) {
    val primaryActions = menu.items.filter { it.primary && it.iconRes != null }
    val overflowActions = menu.items.filterNot { action -> primaryActions.any { it.itemId == action.itemId } }
    primaryActions.forEach { action ->
        IconButton(
            onClick = { menu.onSelected(action.itemId) },
            modifier = Modifier.testTag(context.hostResourceTag(action.itemId)),
        ) {
            Icon(
                painter = painterResource(requireNotNull(action.iconRes)),
                contentDescription = action.title,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
    if (overflowActions.isNotEmpty()) {
        HostTopBarOverflowMenu(context, overflowActions, menu.onSelected)
    }
}

@Composable
private fun HostTopBarOverflowMenu(
    context: Context,
    overflowActions: List<ShellActionItem>,
    onActionSelected: (Int) -> Unit,
) {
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
                    onClick = {
                        expanded = false
                        onActionSelected(action.itemId)
                    },
                    modifier = Modifier.testTag(context.hostResourceTag(action.itemId)),
                )
            }
        }
    }
}

private fun Context.hostResourceTag(itemId: Int): String {
    val entryName = runCatching { resources.getResourceEntryName(itemId) }.getOrNull()
    return if (entryName != null) {
        "$packageName:id/$entryName"
    } else {
        "$packageName:id/$itemId"
    }
}
