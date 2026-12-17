package ca.pkay.rcloneexplorer.Fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.PermissionHost
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.PermissionManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class PermissionUiState(
    val storageGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val batteryOptimizationsExempt: Boolean = false,
) {
    val allGranted: Boolean
        get() = storageGranted && notificationsGranted && batteryOptimizationsExempt
}

class PermissionFragment : Fragment() {
    private lateinit var mPermissionManager: PermissionManager
    private var permissionState by mutableStateOf(PermissionUiState())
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
                    withContext(permissionDispatcher) {
                        PermissionUiState(
                            storageGranted = manager.grantedStorage(),
                            notificationsGranted = manager.grantedNotifications(),
                            batteryOptimizationsExempt =
                                manager.grantedBatteryOptimizationExemption(),
                        )
                    }
                if (!isAdded || view == null) return@launch
                permissionState = state
                if (state.allGranted) {
                    (activity as? PermissionHost)?.startRemotesFragment()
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
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
        ) {
            if (!state.notificationsGranted) {
                PermissionCard(
                    label = stringResource(R.string.permissions_notifications_label),
                    description = stringResource(R.string.permissions_notifications_description),
                    onRequest = onOpenNotificationSettings,
                )
            }
            if (!state.batteryOptimizationsExempt) {
                PermissionCard(
                    label = stringResource(R.string.permissions_batteryoptimizations_label),
                    description = stringResource(R.string.permissions_batteryoptimizations_description),
                    onRequest = onRequestBatteryOptimizations,
                )
            }
            if (!state.storageGranted) {
                PermissionCard(
                    label = stringResource(R.string.permissions_storage_label),
                    description = stringResource(R.string.permissions_storage_description),
                    onRequest = onRequestStorage,
                )
            }
        }
    }
}

@Composable
private fun PermissionCard(
    label: String,
    description: String,
    onRequest: () -> Unit,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        shape = MaterialTheme.shapes.medium,
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(onClick = onRequest) {
                    Text(text = stringResource(R.string.permissions_button_request))
                }
            }
            Text(
                text = description,
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
