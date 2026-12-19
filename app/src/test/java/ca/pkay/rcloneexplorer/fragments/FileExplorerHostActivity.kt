package ca.pkay.rcloneexplorer.fragments

import android.os.Bundle
import android.view.View
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.ExplorerChrome
import ca.pkay.rcloneexplorer.shell.ExplorerChromeHost
import ca.pkay.rcloneexplorer.shell.ExplorerChromeWindow
import ca.pkay.rcloneexplorer.shell.ExplorerNavigationIcon
import ca.pkay.rcloneexplorer.shell.MainShellTopBar
import ca.pkay.rcloneexplorer.shell.ShellChromeController
import ca.pkay.rcloneexplorer.shell.ShellChromeUiState
import ca.pkay.rcloneexplorer.shell.ShellExplorerChrome
import ca.pkay.rcloneexplorer.shell.ShellTopBarCallbacks
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper

class FileExplorerHostActivity :
    FragmentActivity(),
    ExplorerChromeHost {
    var lastNavigationIcon: ExplorerNavigationIcon? = null
    var drawerOpened = false

    private val chromeController = ShellChromeController()
    private lateinit var explorerChromeInstance: ShellExplorerChrome

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        explorerChromeInstance =
            ShellExplorerChrome(
                controller = chromeController,
                window =
                    object : ExplorerChromeWindow {
                        override fun currentTitle(): CharSequence? = this@FileExplorerHostActivity.title

                        override fun setTitle(title: CharSequence) {
                            this@FileExplorerHostActivity.title = title
                        }

                        override fun setTitle(titleRes: Int) {
                            this@FileExplorerHostActivity.setTitle(titleRes)
                        }

                        override fun setNavigationIcon(icon: ExplorerNavigationIcon) {
                            lastNavigationIcon = icon
                        }

                        override fun openNavigationDrawer() {
                            drawerOpened = true
                        }
                    },
                titleResolver = { titleRes -> getString(titleRes) },
            )
        super.onCreate(savedInstanceState)
        setContentView(View.inflate(this, R.layout.activity_main, null))
        val topBar = findViewById<ComposeView>(R.id.shell_top_bar)
        val callbacks =
            ShellTopBarCallbacks(
                onNavigationClick = { explorerChromeInstance.openNavigationDrawer() },
                onSearchButtonClick = { explorerChromeInstance.onSearchButtonClicked() },
                onSearchQueryChange = { query -> explorerChromeInstance.onSearchQueryChanged(query) },
                onSearchClearClick = { explorerChromeInstance.onSearchClearClicked() },
                onBreadcrumbClick = { path -> explorerChromeInstance.onBreadcrumbClicked(path) },
                onActionSelected = {},
            )
        val darkTheme = ActivityHelper.isDarkTheme(this)
        topBar.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        topBar.setContent {
            RoundSyncHostTheme(darkTheme = darkTheme) {
                MainShellTopBar(
                    state = chromeController.state,
                    callbacks = callbacks,
                )
            }
        }
    }

    internal val chromeState: ShellChromeUiState
        get() = chromeController.state

    internal fun dispatchShellSearchButtonClick() = explorerChromeInstance.onSearchButtonClicked()

    override fun explorerChrome(): ExplorerChrome = explorerChromeInstance
}
