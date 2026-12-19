package ca.pkay.rcloneexplorer.Settings

import android.content.Intent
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
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.ui.SettingsActions
import ca.pkay.rcloneexplorer.ui.SettingsScreen
import ca.pkay.rcloneexplorer.ui.SystemAccessStatus
import ca.pkay.rcloneexplorer.util.PermissionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsFragment : Fragment() {
    fun interface OnSettingCategorySelectedListener {
        fun onSettingCategoryClicked(category: Int)
    }

    interface OnSettingNavigationListener {
        fun onSystemAccessClicked()

        fun onAboutClicked()
    }

    companion object {
        const val GENERAL_SETTINGS = 1
        const val FILE_ACCESS_SETTINGS = 2
        const val LOOK_AND_FEEL_SETTINGS = 3
        const val LOGGING_SETTINGS = 4
        const val NOTIFICATION_SETTINGS = 5

        @JvmStatic fun newInstance() = SettingsFragment()
    }

    internal var systemAccessStatus by mutableStateOf<SystemAccessStatus>(SystemAccessStatus.Loading)
        private set
    private var refreshJob: Job? = null

    /** Dispatcher used for permission queries; tests may replace it with a deterministic one. */
    internal var permissionDispatcher: CoroutineDispatcher = Dispatchers.IO

    private val onCategorySelected: (Int) -> Unit = { category ->
        (activity as? OnSettingCategorySelectedListener)?.onSettingCategoryClicked(category)
    }

    private val onBackupAction: (String) -> Unit = { action ->
        context?.let { context ->
            startActivity(Intent(context, MainActivity::class.java).setAction(action))
        }
    }

    private val onSystemAccessSelected: () -> Unit = {
        (activity as? OnSettingNavigationListener)?.onSystemAccessClicked()
    }

    private val onAboutSelected: () -> Unit = {
        (activity as? OnSettingNavigationListener)?.onAboutClicked()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        requireActivity().setTitle(R.string.settings)
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncHostTheme {
                    SettingsScreen(
                        actions =
                            SettingsActions(
                                onCategorySelected = onCategorySelected,
                                onBackupAction = onBackupAction,
                                onSystemAccessSelected = onSystemAccessSelected,
                                onAboutSelected = onAboutSelected,
                            ),
                        systemAccessStatus = systemAccessStatus,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSystemAccessStatus()
    }

    override fun onDestroyView() {
        refreshJob?.cancel()
        refreshJob = null
        systemAccessStatus = SystemAccessStatus.Loading
        super.onDestroyView()
    }

    private fun refreshSystemAccessStatus() {
        if (!isAdded || view == null) return
        val context = requireContext()
        val owner = viewLifecycleOwner
        refreshJob?.cancel()
        systemAccessStatus = SystemAccessStatus.Loading
        refreshJob =
            owner.lifecycleScope.launch {
                val status =
                    try {
                        withContext(permissionDispatcher) {
                            val permissionManager = PermissionManager(context)
                            SystemAccessStatus.from(
                                storageGranted = permissionManager.grantedStorage(),
                                notificationsGranted = permissionManager.grantedNotifications(),
                                batteryOptimizationsExempt =
                                    permissionManager.grantedBatteryOptimizationExemption(),
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        SystemAccessStatus.Unavailable
                    }
                if (!isAdded || view == null) return@launch
                systemAccessStatus = status
            }
    }
}
