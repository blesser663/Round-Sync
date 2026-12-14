package ca.pkay.rcloneexplorer.Fragments

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import androidx.core.view.isVisible
import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.TasksRecyclerViewAdapter

class TasksFragment : Fragment(R.layout.fragment_tasks) {
    companion object {
        @JvmStatic fun newInstance() = TasksFragment()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        requireActivity().setTitle(R.string.tasks)
        view.configureList(R.id.task_list)
        val create = View.OnClickListener { startActivity(Intent(requireContext(), TaskActivity::class.java)) }
        view.findViewById<View>(R.id.newTask).setOnClickListener(create)
        view.findViewById<View>(R.id.newTask_empty).setOnClickListener(create)
    }

    override fun onResume() {
        super.onResume()
        val root = requireView()
        val tasks = DatabaseHandler(requireContext()).use { it.allTasks }
        val rows = TasksRecyclerViewAdapter(tasks, requireContext())
        root.findViewById<RecyclerView>(R.id.task_list).showRows(rows) { count ->
            root.findViewById<View>(R.id.layout_error).isVisible = count == 0
            root.findViewById<View>(R.id.layout_tasklist).isVisible = count > 0
        }
    }
}
