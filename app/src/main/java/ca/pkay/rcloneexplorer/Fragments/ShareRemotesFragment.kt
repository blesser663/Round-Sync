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
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel
import ca.pkay.rcloneexplorer.RemoteConfig.toRemoteItem
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.ui.ShareRemotesScreen
import kotlinx.coroutines.launch

class ShareRemotesFragment : Fragment() {
    fun interface OnRemoteClickListener {
        fun onRemoteClick(remote: RemoteItem)
    }

    private var uiState by mutableStateOf(RemoteListViewModel.UiState())

    private val viewModel: RemoteListViewModel by lazy {
        ViewModelProvider(
            this,
            RemoteListViewModel.factory(requireContext().applicationContext),
        )[RemoteListViewModel::class.java]
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        requireActivity().setTitle(R.string.remotes_toolbar_title)
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncTheme {
                    ShareRemotesScreen(
                        state = uiState,
                        onRemoteClick = { remote ->
                            (activity as? OnRemoteClickListener)?.onRemoteClick(remote.toRemoteItem())
                        },
                        onRetry = { viewModel.refresh() },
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
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    uiState = state
                }
            }
        }
        viewModel.refresh()
    }

    companion object {
        @JvmStatic
        fun newInstance(): ShareRemotesFragment = ShareRemotesFragment()
    }
}
