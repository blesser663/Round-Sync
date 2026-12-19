package de.felixnuesse.extract.updates

import android.content.Context
import android.os.Build
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import de.felixnuesse.extract.updates.workmanager.UpdateManager

class UpdateChecker(
    private var mContext: Context,
) {
    private val settingsStore = SettingsStore(mContext)

    private val updateManager = UpdateManager(mContext)

    internal fun isUpdateCheckEnabled(): Boolean =
        settingsStore.current().appUpdates && !isManagedInstallation()

    fun schedule() {
        if (!isUpdateCheckEnabled()) {
            updateManager.cancelAll()
            return
        }
        updateManager.queueRepeating()
    }

    fun isManagedInstallation(): Boolean {
        val storeApps =
            mutableListOf(
                "com.android.vending",
                "com.google.android.feedback",
                "org.fdroid.basic",
                "org.fdroid.fdroid",
                "com.aurora.store",
                "dev.imranr.obtainium",
            )

        val sourcePackage =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                mContext.packageManager.getInstallSourceInfo(mContext.packageName).installingPackageName
            } else {
                mContext.packageManager.getInstallerPackageName(mContext.packageName)
            }

        return storeApps.contains(sourcePackage)
    }
}
