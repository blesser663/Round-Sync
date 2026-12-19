package ca.pkay.rcloneexplorer.Settings

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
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
import ca.pkay.rcloneexplorer.settings.AppShortcutSettings
import ca.pkay.rcloneexplorer.ui.GeneralSettingsActions
import ca.pkay.rcloneexplorer.ui.GeneralSettingsScreen
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import de.felixnuesse.extract.settings.language.LanguagePicker
import de.felixnuesse.extract.settings.language.LanguagePickerDialog
import kotlinx.coroutines.launch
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
            onAppShortcutsClick = { AppShortcutSettings(this).show() },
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
}
