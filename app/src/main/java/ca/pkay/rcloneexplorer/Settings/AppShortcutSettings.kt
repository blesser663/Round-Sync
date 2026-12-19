@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Settings

import android.content.Context
import android.content.DialogInterface
import android.os.Build
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class AppShortcutSettings(
    private val fragment: Fragment,
) {
    fun show() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) {
            return
        }
        val context = fragment.requireContext()
        val appContext = context.applicationContext
        val owner = fragment.viewLifecycleOwner
        owner.lifecycleScope.launch {
            val (appShortcuts, remotes) =
                withContext(Dispatchers.IO) {
                    val shortcutIds = appContext.appContainer.appStateStore.getAppShortcutIds()
                    val loadedRemotes = ArrayList(appContext.appContainer.rclone.remotes)
                    RemoteItem.prepareDisplay(appContext, loadedRemotes)
                    loadedRemotes.sortWith { a: RemoteItem, b: RemoteItem ->
                        a.displayName.compareTo(b.displayName)
                    }
                    shortcutIds to loadedRemotes
                }
            if (!fragment.isAdded || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                return@launch
            }
            showDialog(context, appShortcuts, remotes)
        }
    }

    private fun showDialog(
        context: Context,
        appShortcuts: Set<String>,
        remotes: ArrayList<RemoteItem>,
    ) {
        val builder = AlertDialog.Builder(context)
        builder.setTitle(R.string.app_shortcuts_settings_dialog_title)

        val options = arrayOfNulls<CharSequence>(remotes.size)
        var i = 0
        for (remoteItem in remotes) {
            options[i++] = remoteItem.displayName
        }

        val userSelected = ArrayList<String>()
        val checkedItems = BooleanArray(options.size)
        i = 0
        for (item in remotes) {
            val s = item.name.toString()
            val hash = AppShortcutsHelper.getUniqueIdFromString(s)
            if (appShortcuts.contains(hash)) {
                userSelected.add(item.name.toString())
                checkedItems[i] = true
            }
            i++
        }

        builder.setMultiChoiceItems(
            options,
            checkedItems,
        ) { _: DialogInterface?, which: Int, isChecked: Boolean ->
            if (userSelected.size >= 4 && isChecked) {
                Toasty
                    .info(
                        context,
                        context.getString(R.string.app_shortcuts_max_toast),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            }
            if (isChecked) {
                userSelected.add(options[which].toString())
            } else {
                userSelected.remove(options[which].toString())
            }
        }

        builder.setNegativeButton(R.string.cancel, null)
        builder.setPositiveButton(R.string.select) { _: DialogInterface?, _: Int ->
            val appContext = context.applicationContext
            fragment.lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    setAppShortcuts(
                        appContext,
                        remotes,
                        userSelected,
                    )
                }
            }
        }

        builder.show()
    }

    private suspend fun setAppShortcuts(
        appContext: Context,
        remoteItems: ArrayList<RemoteItem>,
        appShortcuts: ArrayList<String>,
    ) {
        var shortcuts = appShortcuts
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) {
            return
        }

        if (shortcuts.size > 4) {
            shortcuts = ArrayList(shortcuts.subList(0, 4))
        }

        val savedAppShortcutIds = appContext.appContainer.appStateStore.getAppShortcutIds()
        val updatedAppShortcutIds: MutableSet<String> = HashSet(savedAppShortcutIds)

        // Remove app shortcuts first
        val appShortcutIds = ArrayList<String>()
        for (s in shortcuts) {
            appShortcutIds.add(AppShortcutsHelper.getUniqueIdFromString(s))
        }
        val removedIds: MutableList<String> = ArrayList(savedAppShortcutIds)
        removedIds.removeAll(appShortcutIds)
        if (removedIds.isNotEmpty()) {
            AppShortcutsHelper.removeAppShortcutIds(appContext, removedIds)
        }

        updatedAppShortcutIds.removeAll(removedIds)

        // add new app shortcuts
        for (appShortcut in shortcuts) {
            val id = AppShortcutsHelper.getUniqueIdFromString(appShortcut)
            val remoteItem = remoteItems.firstOrNull { it.name == appShortcut }
            if (!updatedAppShortcutIds.contains(id) && remoteItem != null) {
                AppShortcutsHelper.addRemoteToAppShortcuts(appContext, remoteItem, id)
                updatedAppShortcutIds.add(id)
            }
        }

        appContext.appContainer.appStateStore.setAppShortcutIds(updatedAppShortcutIds)
    }
}
