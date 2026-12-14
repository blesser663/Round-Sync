package ca.pkay.rcloneexplorer

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import java.util.ArrayList
import java.util.Collections
import java.util.HashSet
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.preferences.AppStateStore

object AppShortcutsHelper {

    const val APP_SHORTCUT_REMOTE_NAME = "arg_remote_name"

    @JvmStatic
    suspend fun populateAppShortcuts(context: Context, remotes: List<RemoteItem>) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N_MR1) {
            return
        }

        val shortcutManager = context.getSystemService(ShortcutManager::class.java)
        if (shortcutManager == null) {
            return
        }

        val shortcutSet = HashSet<String>()
        val shortcutInfoList = ArrayList<ShortcutInfo>()

        RemoteItem.prepareDisplay(context, remotes)
        for (remoteItem in remotes) {
            val id = getUniqueIdFromString(remoteItem.name)

            val intent = Intent(Intent.ACTION_MAIN, Uri.EMPTY, context, MainActivity::class.java)
            intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
            intent.putExtra(APP_SHORTCUT_REMOTE_NAME, remoteItem.name)

            val shortcut = ShortcutInfo.Builder(context, id)
                .setShortLabel(remoteItem.displayName)
                .setIcon(Icon.createWithResource(context, getRemoteIcon(remoteItem.type, remoteItem.isCrypt)))
                .setIntent(intent)
                .build()

            shortcutInfoList.add(shortcut)
            shortcutSet.add(id)

            if (shortcutInfoList.size >= 4) {
                break
            }
        }

        shortcutManager.setDynamicShortcuts(shortcutInfoList)
        context.appContainer.appStateStore.setAppShortcutIds(shortcutSet)
    }

    @JvmStatic
    suspend fun removeAllAppShortcuts(context: Context) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N_MR1) {
            return
        }

        val shortcutManager = context.getSystemService(ShortcutManager::class.java)
        if (shortcutManager == null) {
            return
        }

        shortcutManager.removeAllDynamicShortcuts()
        context.appContainer.appStateStore.clearAppShortcutIds()
    }

    @JvmStatic
    suspend fun removeAppShortcut(context: Context, remoteName: String) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N_MR1) {
            return
        }

        val store = context.appContainer.appStateStore
        val appShortcutIds = store.getAppShortcutIds()
        val id = getUniqueIdFromString(remoteName)

        if (!appShortcutIds.contains(id)) {
            return
        }

        val shortcutManager = context.getSystemService(ShortcutManager::class.java)
        if (shortcutManager != null) {
            val matching = shortcutManager.dynamicShortcuts
                .filter { it.id == id }
                .map { it.id }
            if (matching.isNotEmpty()) {
                shortcutManager.removeDynamicShortcuts(matching)
            }
        }

        store.removeAppShortcutIds(setOf(id))
    }

    @JvmStatic
    fun removeAppShortcutIds(context: Context, ids: List<String>) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N_MR1) {
            return
        }

        val shortcutManager = context.getSystemService(ShortcutManager::class.java)
        if (shortcutManager == null) {
            return
        }

        shortcutManager.removeDynamicShortcuts(ids)
    }

    @JvmStatic
    suspend fun reportAppShortcutUsage(context: Context, remoteName: String) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N_MR1) {
            return
        }

        val appShortcutIds = context.appContainer.appStateStore.getAppShortcutIds()
        val id = getUniqueIdFromString(remoteName)

        if (appShortcutIds.contains(id)) {
            val shortcutManager = context.getSystemService(ShortcutManager::class.java)
            if (shortcutManager == null) {
                return
            }
            shortcutManager.reportShortcutUsed(id)
        }
    }

    @RequiresApi(Build.VERSION_CODES.N_MR1)
    @JvmStatic
    fun addRemoteToAppShortcuts(context: Context, remoteItem: RemoteItem, id: String) {
        val shortcutManager = context.getSystemService(ShortcutManager::class.java)
        if (shortcutManager == null) {
            return
        }

        val intent = Intent(Intent.ACTION_MAIN, Uri.EMPTY, context, MainActivity::class.java)
        intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        intent.putExtra(APP_SHORTCUT_REMOTE_NAME, remoteItem.name)

        val shortcut = ShortcutInfo.Builder(context, id)
            .setShortLabel(remoteItem.displayName)
            .setIcon(Icon.createWithResource(context, getRemoteIcon(remoteItem.type, remoteItem.isCrypt)))
            .setIntent(intent)
            .build()

        shortcutManager.addDynamicShortcuts(Collections.singletonList(shortcut))
    }

    @JvmStatic
    fun isRequestPinShortcutSupported(context: Context): Boolean {
        return ShortcutManagerCompat.isRequestPinShortcutSupported(context)
    }

    @JvmStatic
    fun addRemoteToHomeScreen(context: Context, remoteItem: RemoteItem) {
        val id = getUniqueIdFromString(remoteItem.name)

        val intent = Intent(Intent.ACTION_MAIN, Uri.EMPTY, context, MainActivity::class.java)
        intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        intent.putExtra(APP_SHORTCUT_REMOTE_NAME, remoteItem.name)

        val shortcutInfo = ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(remoteItem.displayName)
            .setIcon(IconCompat.createWithResource(context, getRemoteIcon(remoteItem.type, remoteItem.isCrypt)))
            .setIntent(intent)
            .build()

        ShortcutManagerCompat.requestPinShortcut(context, shortcutInfo, null)
    }

    @JvmStatic
    fun getUniqueIdFromString(s: String): String {
        val hash = StringBuilder()
        val chars = s.toCharArray()

        for (c in chars) {
            val ascii = c.code
            hash.append(ascii)
            hash.append(".")
        }

        return hash.toString()
    }

    private fun getRemoteIcon(remoteType: Int, isCrypt: Boolean): Int {
        if (isCrypt) {
            return R.mipmap.ic_shortcut_lock
        }
        return when (remoteType) {
            RemoteItem.AMAZON_DRIVE -> R.mipmap.ic_shortcut_amazon
            RemoteItem.GOOGLE_DRIVE -> R.mipmap.ic_shortcut_drive
            RemoteItem.DROPBOX -> R.mipmap.ic_shortcut_dropbox
            RemoteItem.GOOGLE_CLOUD_STORAGE -> R.mipmap.ic_shortcut_google
            RemoteItem.ONEDRIVE -> R.mipmap.ic_shortcut_onedrive
            RemoteItem.S3 -> R.mipmap.ic_shortcut_amazon
            RemoteItem.BOX -> R.mipmap.ic_shortcut_box
            RemoteItem.SFTP -> R.mipmap.ic_shortcut_terminal
            RemoteItem.LOCAL -> R.mipmap.ic_shortcut_local
            else -> R.mipmap.ic_shortcut_cloud
        }
    }
}
