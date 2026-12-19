package ca.pkay.rcloneexplorer.Settings

import android.content.Context
import android.content.DialogInterface
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.setProxyHost
import ca.pkay.rcloneexplorer.preferences.setProxyPassword
import ca.pkay.rcloneexplorer.preferences.setProxyPort
import ca.pkay.rcloneexplorer.preferences.setProxyProtocol
import ca.pkay.rcloneexplorer.preferences.setProxyUsername
import ca.pkay.rcloneexplorer.preferences.setShowThumbnails
import ca.pkay.rcloneexplorer.preferences.setThumbnailSizeLimit
import ca.pkay.rcloneexplorer.preferences.setUseProxy
import ca.pkay.rcloneexplorer.preferences.setWifiOnlyTransfers
import ca.pkay.rcloneexplorer.ui.GeneralSettingsActions
import ca.pkay.rcloneexplorer.ui.GeneralSettingsScreen
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import de.felixnuesse.extract.settings.language.LanguagePicker
import de.felixnuesse.extract.settings.language.LanguagePickerDialog
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class GeneralPreferencesFragment :
    Fragment(),
    LanguagePickerDialog.OnLocaleSelected {
    private lateinit var settingsStore: SettingsStore
    private var snapshot by mutableStateOf<SettingsSnapshot?>(null)
    private var languageLabel by mutableStateOf("")

    override fun onAttach(context: Context) {
        super.onAttach(context)
        settingsStore = context.appContainer.settingsStore
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        requireActivity().title = getString(R.string.pref_header_general)
        val protocolOptions = resources.getStringArray(R.array.proxy_protocols).toList()
        val actions = createGeneralSettingsActions()
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncHostTheme {
                    val current = snapshot
                    if (current != null) {
                        GeneralSettingsScreen(
                            snapshot = current,
                            languageLabel = languageLabel,
                            protocolOptions = protocolOptions,
                            actions = actions,
                        )
                    }
                }
            }
        }
    }

    private fun createGeneralSettingsActions(): GeneralSettingsActions =
        GeneralSettingsActions(
            onShowThumbnailsChange = { value ->
                lifecycleScope.launch { settingsStore.setShowThumbnails(value) }
            },
            onThumbnailSizeChange = { bytes ->
                lifecycleScope.launch { settingsStore.setThumbnailSizeLimit(bytes) }
            },
            onWifiOnlyChange = { value ->
                lifecycleScope.launch { settingsStore.setWifiOnlyTransfers(value) }
            },
            onUseProxyChange = { value ->
                lifecycleScope.launch { settingsStore.setUseProxy(value) }
            },
            onProxyProtocolChange = { value ->
                lifecycleScope.launch { settingsStore.setProxyProtocol(value) }
            },
            onProxyHostChange = { value ->
                lifecycleScope.launch { settingsStore.setProxyHost(value) }
            },
            onProxyPortChange = { value ->
                lifecycleScope.launch { settingsStore.setProxyPort(value) }
            },
            onProxyUsernameChange = { value ->
                lifecycleScope.launch { settingsStore.setProxyUsername(value) }
            },
            onProxyPasswordChange = { value ->
                lifecycleScope.launch { settingsStore.setProxyPassword(value) }
            },
            onAppShortcutsClick = { showAppShortcutDialog() },
            onLanguageClick = { showLanguagePicker() },
        )

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        updateLanguageLabel()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                settingsStore.settings.collect { snapshot = it }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateLanguageLabel()
    }

    private fun showLanguagePicker() {
        if (childFragmentManager.findFragmentByTag(LanguagePickerDialog.TAG) != null) {
            return
        }
        LanguagePickerDialog().show(childFragmentManager, LanguagePickerDialog.TAG)
    }

    override fun onLocaleSelected(locale: Locale) {
        updateLanguageLabel(locale)
    }

    private fun updateLanguageLabel(selectedLocale: Locale? = null) {
        if (selectedLocale != null) {
            languageLabel = selectedLocale.displayLanguage
        } else if (context != null) {
            languageLabel =
                LanguagePicker(requireContext()).getCurrentLocale()?.displayLanguage.orEmpty()
        }
    }

    private fun showAppShortcutDialog() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) {
            return
        }
        val context = requireContext()
        val appContext = context.applicationContext
        val owner = viewLifecycleOwner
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
            if (!isAdded || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                return@launch
            }
            showAppShortcutDialog(context, appShortcuts, remotes)
        }
    }

    private fun showAppShortcutDialog(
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
            lifecycleScope.launch {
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
            if (updatedAppShortcutIds.contains(id)) {
                continue
            }

            var remoteItem: RemoteItem? = null
            for (item in remoteItems) {
                if (item.name == appShortcut) {
                    remoteItem = item
                    break
                }
            }
            if (remoteItem == null) {
                continue
            }

            AppShortcutsHelper.addRemoteToAppShortcuts(appContext, remoteItem, id)
            updatedAppShortcutIds.add(id)
        }

        appContext.appContainer.appStateStore.setAppShortcutIds(updatedAppShortcutIds)
    }
}
