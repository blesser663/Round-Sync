package ca.pkay.rcloneexplorer.Settings

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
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
import ca.pkay.rcloneexplorer.preferences.setAppNotificationReports
import ca.pkay.rcloneexplorer.preferences.setAppUpdates
import ca.pkay.rcloneexplorer.ui.NotificationSettingsScreen
import de.felixnuesse.extract.updates.UpdateChecker
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch

class NotificationPreferencesFragment : Fragment() {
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
        requireActivity().title = getString(R.string.notifications_pref_title)
        val showUpdateGroup = !UpdateChecker(requireContext()).isManagedInstallation()
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncTheme {
                    val current = snapshot
                    if (current != null) {
                        NotificationSettingsScreen(
                            snapshot = current,
                            showUpdateGroup = showUpdateGroup,
                            onAppUpdatesChange = { value ->
                                lifecycleScope.launch {
                                    settingsStore.setAppUpdates(value)
                                    UpdateChecker(requireContext()).schedule()
                                }
                            },
                            onNotificationReportsChange = { value ->
                                lifecycleScope.launch {
                                    settingsStore.setAppNotificationReports(value)
                                }
                            },
                            onOpenNotificationSettings = { openNotificationSettings() },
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

    private fun openNotificationSettings() {
        val intent = Intent()
        intent.action = "android.settings.APP_NOTIFICATION_SETTINGS"

        // for Android 5-7
        intent.putExtra("app_package", requireContext().packageName)
        intent.putExtra("app_uid", requireContext().applicationInfo.uid)

        // for Android O
        intent.putExtra("android.provider.extra.APP_PACKAGE", requireContext().packageName)
        if (intent.resolveActivity(requireContext().packageManager) != null) {
            startActivity(intent)
        } else {
            Toasty
                .error(
                    requireContext(),
                    "Couldn't find activity to start",
                    Toast.LENGTH_SHORT,
                    true,
                ).show()
        }
    }
}
