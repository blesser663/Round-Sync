package ca.pkay.rcloneexplorer.Fragments

import ca.pkay.rcloneexplorer.appContainer
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.Activities.TriggerActivity
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.TriggerRecyclerViewAdapter
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.TriggerViewModel
import kotlinx.coroutines.launch

class TriggerFragment : Fragment(R.layout.fragment_trigger) {
    companion object {
        @JvmStatic fun newInstance() = TriggerFragment()
    }

    private val viewModel: TriggerViewModel by lazy {
        ViewModelProvider(this)[TriggerViewModel::class.java]
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        requireActivity().setTitle(R.string.trigger)
        view.configureList(R.id.trigger_list)
        val create = View.OnClickListener { startActivity(Intent(requireContext(), TriggerActivity::class.java)) }
        view.findViewById<View>(R.id.newTrigger).setOnClickListener(create)
        view.findViewById<View>(R.id.newTrigger_empty).setOnClickListener(create)
        view.findViewById<View>(R.id.task_activity_button).setOnClickListener {
            parentFragmentManager.beginTransaction().replace(R.id.flFragment, TasksFragment()).commit()
            startActivity(Intent(requireContext(), TaskActivity::class.java))
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    if (!state.loading) render(state.hasTasks, state.triggers, state.taskTitles)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun render(hasTasks: Boolean, triggers: List<Trigger>, taskTitles: Map<Long, String>) {
        val root = view ?: return
        val service = requireContext().appContainer.triggerService
        if (!hasTasks) {
            triggers.forEach { service.cancelTrigger(it.id) }
        }
        val rows = TriggerRecyclerViewAdapter(
            triggers = triggers,
            context = requireContext(),
            taskTitles = taskTitles,
            scope = viewLifecycleOwner.lifecycleScope,
            onToggleTrigger = { trigger ->
                viewModel.updateTrigger(trigger)
                if (trigger.isEnabled) {
                    service.queueTrigger()
                } else {
                    service.cancelTrigger(trigger.id)
                }
            },
            onCopyTrigger = viewModel::copyTrigger,
            onDeleteTrigger = { trigger ->
                service.cancelTrigger(trigger.id)
                viewModel.deleteTrigger(trigger)
            }
        )
        root.findViewById<RecyclerView>(R.id.trigger_list).showRows(rows) { count ->
            val screen = triggerScreen(hasTasks, count)
            root.findViewById<View>(R.id.layout_error).isVisible = screen == TriggerScreen.NEEDS_TASK
            root.findViewById<View>(R.id.layout_empty).isVisible = screen == TriggerScreen.EMPTY
            root.findViewById<View>(R.id.layout_triggerlist).isVisible = screen == TriggerScreen.LIST
        }
    }
}
