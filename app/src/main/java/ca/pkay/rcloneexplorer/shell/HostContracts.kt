package ca.pkay.rcloneexplorer.shell

import android.net.Uri

/** Host contract used by fragments that start configuration import flows. */
interface ConfigImportHost {
    fun askUseExternalConfig(uri: Uri)

    fun importConfigFile()
}

/** Host contract used by the permission screen instead of casting to MainActivity. */
interface PermissionHost {
    fun onStoragePermissionResult()

    fun startRemotesFragment()
}

/** Host contract exposing the activity-owned explorer chrome. */
interface ExplorerChromeHost {
    fun explorerChrome(): ExplorerChrome
}
