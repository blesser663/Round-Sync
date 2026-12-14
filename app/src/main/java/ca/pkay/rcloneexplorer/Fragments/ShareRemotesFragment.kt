package ca.pkay.rcloneexplorer.Fragments

import ca.pkay.rcloneexplorer.appContainer
import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.ShareRemotesRecyclerViewAdapter

class ShareRemotesFragment : Fragment(R.layout.fragment_share_remotes_list) {
    fun interface OnRemoteClickListener {
        fun onRemoteClick(remote: RemoteItem)
    }

    companion object {
        @JvmStatic fun newInstance() = ShareRemotesFragment()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        requireActivity().setTitle(R.string.remotes_toolbar_title)
        val context = requireContext()
        val hidden = PreferenceManager.getDefaultSharedPreferences(context)
            .getStringSet(getString(R.string.shared_preferences_hidden_remotes), emptySet()).orEmpty()
        val remotes = context.appContainer.rclone.remotes.filterNotTo(ArrayList()) { it.name in hidden }
        RemoteItem.prepareDisplay(context, remotes)
        remotes.sort()
        view.configureList(R.id.share_remotes_list)
        view.findViewById<RecyclerView>(R.id.share_remotes_list).adapter =
            ShareRemotesRecyclerViewAdapter(remotes, requireActivity() as OnRemoteClickListener)
    }
}
