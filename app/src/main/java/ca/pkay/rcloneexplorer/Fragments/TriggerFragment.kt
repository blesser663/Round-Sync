package ca.pkay.rcloneexplorer.Fragments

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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.Activities.TriggerActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TriggerViewModel
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.ui.TriggerListEvent
import ca.pkay.rcloneexplorer.ui.TriggerListScreen
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch

class TriggerFragment : Fragment() {
    companion object {
        @JvmStatic fun newInstance() = TriggerFragment()
    }

    private var uiState by mutableStateOf(TriggerViewModel.UiState())

    private val viewModel: TriggerViewModel by lazy {
        val container = requireContext().appContainer
        ViewModelProvider(
            this,
            TriggerViewModel.factory(container.dataRepository, container.triggerService),
        )[TriggerViewModel::class.java]
    }

    private val onEvent: (TriggerListEvent) -> Unit = { event ->
        when (event) {
            TriggerListEvent.CreateTrigger -> {
                startActivity(Intent(requireContext(), TriggerActivity::class.java))
            }

            TriggerListEvent.CreateTask -> {
                parentFragmentManager
                    .beginTransaction()
                    .replace(R.id.flFragment, TasksFragment.newInstance())
                    .commit()
                startActivity(Intent(requireContext(), TaskActivity::class.java))
            }

            is TriggerListEvent.Toggle -> {
                val message =
                    if (event.enabled) {
                        R.string.message_trigger_enabled
                    } else {
                        R.string.message_trigger_disabled
                    }
                Toasty.info(requireContext(), requireContext().resources.getString(message)).show()
                viewModel.setTriggerEnabled(event.trigger, event.enabled)
            }

            is TriggerListEvent.Edit -> {
                startActivity(
                    Intent(requireContext(), TriggerActivity::class.java)
                        .putExtra(TriggerActivity.ID_EXTRA, event.trigger.id),
                )
            }

            is TriggerListEvent.Copy -> {
                val copy = event.trigger.duplicate(newId = 0)
                copy.title =
                    copy.title + requireContext().getString(R.string.trigger_copy_suffix)
                viewModel.copyTrigger(copy)
            }

            is TriggerListEvent.Delete -> {
                viewModel.deleteTrigger(event.trigger)
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        requireActivity().setTitle(R.string.trigger)
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncHostTheme {
                    TriggerListScreen(
                        state = uiState,
                        onEvent = onEvent,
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
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }
}
