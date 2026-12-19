package ca.pkay.rcloneexplorer.Fragments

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
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.ui.LogScreen
import ca.pkay.rcloneexplorer.ui.LogViewModel
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.ui.logEntryUi
import ca.pkay.rcloneexplorer.util.SyncLog
import kotlinx.coroutines.launch

class LogFragment : Fragment() {
    companion object {
        @JvmStatic fun newInstance() = LogFragment()
    }

    private var uiState by mutableStateOf(LogViewModel.UiState())

    private val viewModel: LogViewModel by lazy {
        val appContext = requireContext().applicationContext
        ViewModelProvider(
            this,
            LogViewModel.factory {
                SyncLog.getLog(appContext).map(::logEntryUi)
            },
        )[LogViewModel::class.java]
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View =
        ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncHostTheme {
                    LogScreen(
                        state = uiState,
                        onRetry = viewModel::refresh,
                    )
                }
            }
        }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().setTitle(R.string.shell_activity)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    uiState = state
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }
}
