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
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.setTheme
import ca.pkay.rcloneexplorer.preferences.setWrapFilenames
import ca.pkay.rcloneexplorer.ui.ThemingSettingsScreen
import kotlinx.coroutines.launch

class ThemingPreferencesFragment : Fragment() {
    private lateinit var settingsStore: SettingsStore
    private var snapshot by mutableStateOf<SettingsSnapshot?>(null)

    override fun onAttach(context: Context) {
        super.onAttach(context)
        settingsStore = context.appContainer.settingsStore
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        requireActivity().title = getString(R.string.look_and_feel)
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncTheme {
                    val current = snapshot
                    if (current != null) {
                        ThemingSettingsScreen(
                            snapshot = current,
                            themeLabels =
                                resources.getStringArray(R.array.theme_userfacing).toList(),
                            themeIds = resources.getStringArray(R.array.theme_ids).toList(),
                            onThemeChange = { value ->
                                if (value != current.theme) {
                                    lifecycleScope.launch {
                                        settingsStore.setTheme(value)
                                        activity?.recreate()
                                    }
                                }
                            },
                            onWrapFilenamesChange = { value ->
                                lifecycleScope.launch {
                                    settingsStore.setWrapFilenames(value)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                settingsStore.settings.collect { snapshot = it }
            }
        }
    }
}
