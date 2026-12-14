package ca.pkay.rcloneexplorer.Fragments

import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.LogRecyclerViewAdapter
import ca.pkay.rcloneexplorer.util.SyncLog

class LogFragment : Fragment(R.layout.fragment_logs) {
    companion object {
        @JvmStatic fun newInstance() = LogFragment()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        requireActivity().setTitle(R.string.logFragment)
        view.configureList(R.id.log_list)
    }

    override fun onResume() {
        super.onResume()
        requireView().findViewById<RecyclerView>(R.id.log_list).adapter =
            LogRecyclerViewAdapter(SyncLog.getLog(requireContext()))
    }
}
