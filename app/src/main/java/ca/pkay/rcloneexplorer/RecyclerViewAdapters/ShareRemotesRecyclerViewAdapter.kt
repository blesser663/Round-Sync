package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Fragments.ShareRemotesFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R

class ShareRemotesRecyclerViewAdapter(
    private val remotes: List<RemoteItem>,
    private val listener: ShareRemotesFragment.OnRemoteClickListener
) : RecyclerView.Adapter<RemoteRow>() {
    override fun getItemCount() = remotes.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        RemoteRow.inflate(parent, R.layout.fragment_share_remotes_item)

    override fun onBindViewHolder(holder: RemoteRow, position: Int) {
        holder.bind(remotes[position], listener::onRemoteClick)
    }
}
