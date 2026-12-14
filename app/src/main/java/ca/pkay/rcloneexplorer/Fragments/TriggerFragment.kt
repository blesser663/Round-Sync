package ca.pkay.rcloneexplorer.Fragments

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import androidx.core.view.isVisible
import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.Activities.TriggerActivity
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.TriggerRecyclerViewAdapter
import ca.pkay.rcloneexplorer.Services.TriggerService

class TriggerFragment : Fragment(R.layout.fragment_trigger) {
    companion object {
        @JvmStatic fun newInstance() = TriggerFragment()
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
    }

    override fun onResume() {
        super.onResume()
        val root = requireView()
        val (hasTasks, triggers) = DatabaseHandler(requireContext()).use {
            it.allTasks.isNotEmpty() to it.allTrigger
        }
        if (!hasTasks) {
            val service = TriggerService(requireContext())
            triggers.forEach { service.cancelTrigger(it.id) }
        }
        val rows = TriggerRecyclerViewAdapter(triggers, requireContext())
        root.findViewById<RecyclerView>(R.id.trigger_list).showRows(rows) { count ->
            val screen = triggerScreen(hasTasks, count)
            root.findViewById<View>(R.id.layout_error).isVisible = screen == TriggerScreen.NEEDS_TASK
            root.findViewById<View>(R.id.layout_empty).isVisible = screen == TriggerScreen.EMPTY
            root.findViewById<View>(R.id.layout_triggerlist).isVisible = screen == TriggerScreen.LIST
        }
    }
}
