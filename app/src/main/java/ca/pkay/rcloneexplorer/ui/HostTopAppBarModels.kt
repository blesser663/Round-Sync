package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.shell.ShellActionItem

internal data class HostSearchState(
    val visible: Boolean = false,
    val query: String = "",
    val onQueryChange: (String) -> Unit = {},
    val onButtonClick: (() -> Unit)? = null,
    val onClearClick: (() -> Unit)? = null,
    val focusRequest: Int = 0,
)

internal data class HostTopBarMenu(
    val items: List<ShellActionItem> = emptyList(),
    val onSelected: (Int) -> Unit = {},
)
