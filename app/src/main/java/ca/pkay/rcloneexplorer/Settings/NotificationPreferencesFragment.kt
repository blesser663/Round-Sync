package ca.pkay.rcloneexplorer.Settings

import android.content.ActivityNotFoundException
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
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.ui.NotificationSettingsScreen
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.FLog
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch

class NotificationPreferencesFragment : Fragment() {
    private var uiState by mutableStateOf(NotificationPreferencesViewModel.UiState())

    private val viewModel: NotificationPreferencesViewModel by lazy {
        ViewModelProvider(
            this,
            NotificationPreferencesViewModel.factory(requireContext().applicationContext),
        )[NotificationPreferencesViewModel::class.java]
    }

    private val onAppUpdatesChange: (Boolean) -> Unit = { value ->
        viewModel.setAppUpdates(value)
    }

    private val onNotificationReportsChange: (Boolean) -> Unit = { value ->
        viewModel.setNotificationReports(value)
    }

    private val onOpenNotificationSettings: () -> Unit = {
        openNotificationSettings()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        requireActivity().title = getString(R.string.notifications_pref_title)
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncHostTheme {
                    val snapshot = uiState.snapshot
                    val showUpdateGroup = uiState.showUpdateGroup
                    if (snapshot != null && showUpdateGroup != null) {
                        NotificationSettingsScreen(
                            snapshot = snapshot,
                            showUpdateGroup = showUpdateGroup,
                            onAppUpdatesChange = onAppUpdatesChange,
                            onNotificationReportsChange = onNotificationReportsChange,
                            onOpenNotificationSettings = onOpenNotificationSettings,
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
                viewModel.state.collect { uiState = it }
            }
        }
    }

    private fun openNotificationSettings() {
        val context = context ?: return
        val intent = Intent()
        intent.action = "android.settings.APP_NOTIFICATION_SETTINGS"

        // for Android 5-7
        intent.putExtra("app_package", context.packageName)
        intent.putExtra("app_uid", context.applicationInfo.uid)

        // for Android O
        intent.putExtra("android.provider.extra.APP_PACKAGE", context.packageName)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            FLog.w("NotificationPreferencesFragment", "Could not open notification settings", e)
            Toasty
                .error(
                    context,
                    "Couldn't find activity to start",
                    Toast.LENGTH_SHORT,
                    true,
                ).show()
        }
    }
}
