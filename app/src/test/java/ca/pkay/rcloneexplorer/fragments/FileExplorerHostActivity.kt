package ca.pkay.rcloneexplorer.fragments

import android.os.Bundle
import android.view.View
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.ExplorerChrome
import ca.pkay.rcloneexplorer.shell.ExplorerChromeHost
import ca.pkay.rcloneexplorer.shell.ExplorerChromeWindow
import ca.pkay.rcloneexplorer.shell.ExplorerNavigationIcon
import ca.pkay.rcloneexplorer.shell.XmlExplorerChrome

class FileExplorerHostActivity :
    FragmentActivity(),
    ExplorerChromeHost {
    var lastNavigationIcon: ExplorerNavigationIcon? = null
    var drawerOpened = false

    private val explorerChromeInstance by lazy {
        XmlExplorerChrome(
            shellRootProvider = { findViewById<View>(android.R.id.content) },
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
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        setContentView(View.inflate(this, R.layout.activity_main, null))
    }

    override fun explorerChrome(): ExplorerChrome = explorerChromeInstance
}
