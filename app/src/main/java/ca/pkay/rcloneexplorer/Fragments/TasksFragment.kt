package ca.pkay.rcloneexplorer.Fragments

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
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.TasksRecyclerViewAdapter
import ca.pkay.rcloneexplorer.TasksViewModel
import kotlinx.coroutines.launch

class TasksFragment : Fragment(R.layout.fragment_tasks) {
    companion object {
        @JvmStatic fun newInstance() = TasksFragment()
    }

    private val viewModel: TasksViewModel by lazy {
        ViewModelProvider(
            this,
            TasksViewModel.factory(requireContext().appContainer.dataRepository)
        )[TasksViewModel::class.java]
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        requireActivity().setTitle(R.string.tasks)
        view.configureList(R.id.task_list)
        val create = View.OnClickListener { startActivity(Intent(requireContext(), TaskActivity::class.java)) }
        view.findViewById<View>(R.id.newTask).setOnClickListener(create)
        view.findViewById<View>(R.id.newTask_empty).setOnClickListener(create)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    if (!state.loading) render(state.tasks)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun render(tasks: List<ca.pkay.rcloneexplorer.Items.Task>) {
        val root = view ?: return
        val rows = TasksRecyclerViewAdapter(
            tasks = tasks,
            context = requireContext(),
            onCopyTask = viewModel::copyTask,
            onDeleteTask = viewModel::deleteTask
        )
        root.findViewById<RecyclerView>(R.id.task_list).showRows(rows) { count ->
            root.findViewById<View>(R.id.layout_error).isVisible = count == 0
            root.findViewById<View>(R.id.layout_tasklist).isVisible = count > 0
        }
    }
}
