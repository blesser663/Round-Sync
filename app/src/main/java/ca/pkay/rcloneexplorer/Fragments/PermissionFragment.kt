package ca.pkay.rcloneexplorer.Fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.PermissionHost
import ca.pkay.rcloneexplorer.ui.PermissionScreenContent
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.PermissionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class PermissionUiState(
    val storageGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val batteryOptimizationsExempt: Boolean = false,
    val loading: Boolean = false,
) {
    val allGranted: Boolean
        get() = storageGranted && notificationsGranted && batteryOptimizationsExempt
}

class PermissionFragment : Fragment() {
    private lateinit var mPermissionManager: PermissionManager
    private var permissionState by mutableStateOf(PermissionUiState(loading = true))
    private var refreshJob: Job? = null

    /** Dispatcher used for permission queries; tests may replace it with a deterministic one. */
    internal var permissionDispatcher: CoroutineDispatcher = Dispatchers.IO

    private val onRequestStorage: () -> Unit = {
        mPermissionManager.requestStorage(
            allFilesLauncher,
            storagePermissionLauncher,
        )
    }

    private val onOpenNotificationSettings: () -> Unit = {
        context?.let { context ->
            ActivityHelper.tryStartActivity(
                context,
                PermissionManager.getNotificationSettingsIntent(context),
            )
        }
    }

    private val onRequestBatteryOptimizations: () -> Unit = {
        mPermissionManager.requestBatteryOptimizationException()
    }

    private val allFilesLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) {
            updateVisibilities()
        }

    private val storagePermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) {
                (activity as? PermissionHost)?.onStoragePermissionResult()
            }
            updateVisibilities()
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        mPermissionManager = PermissionManager(requireContext())
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncHostTheme {
                    PermissionScreen(
                        state = permissionState,
                        onRequestStorage = onRequestStorage,
                        onOpenNotificationSettings = onOpenNotificationSettings,
                        onRequestBatteryOptimizations = onRequestBatteryOptimizations,
                    )
                }
            }
        }
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().setTitle(R.string.permissionFragment)
    }

    override fun onResume() {
        super.onResume()
        updateVisibilities()
    }

    override fun onDestroyView() {
        refreshJob?.cancel()
        refreshJob = null
        super.onDestroyView()
    }

    fun updateVisibilities() {
        if (!::mPermissionManager.isInitialized || view == null) {
            return
        }
        val manager = mPermissionManager
        val owner = viewLifecycleOwner
        refreshJob?.cancel()
        refreshJob =
            owner.lifecycleScope.launch {
                val state =
                    try {
                        withContext(permissionDispatcher) {
                            PermissionUiState(
                                storageGranted = manager.grantedStorage(),
                                notificationsGranted = manager.grantedNotifications(),
                                batteryOptimizationsExempt =
                                    manager.grantedBatteryOptimizationExemption(),
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        permissionState.copy(loading = false)
                    }
                if (!isAdded || view == null) return@launch
                permissionState = state
                if (state.allGranted) {
                    (activity as? PermissionHost)?.let { host ->
                        requireActivity().setTitle(R.string.remotes)
                        host.startRemotesFragment()
                    }
                }
            }
    }

    companion object {
        fun newInstance(): PermissionFragment = PermissionFragment()
    }
}

@Composable
internal fun PermissionScreen(
    state: PermissionUiState,
    onRequestStorage: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onRequestBatteryOptimizations: () -> Unit,
) {
    PermissionScreenContent(
        state = state,
        onRequestStorage = onRequestStorage,
        onOpenNotificationSettings = onOpenNotificationSettings,
        onRequestBatteryOptimizations = onRequestBatteryOptimizations,
    )
}
