package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Fragments.RemotesFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R

class RemotesRecyclerViewAdapter(
    private var remotes: MutableList<RemoteItem>,
    private val listener: RemotesFragment.OnRemoteClickListener?,
    private val options: OnRemoteOptionsClick
) : RecyclerView.Adapter<RemoteRow>() {
    fun interface OnRemoteOptionsClick {
        fun onRemoteOptionsClicked(view: View, remoteItem: RemoteItem)
    }

    init {
        remotes.sort()
    }

    override fun getItemCount() = remotes.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        RemoteRow.inflate(parent, R.layout.fragment_remotes_item)

    override fun onBindViewHolder(holder: RemoteRow, position: Int) {
        val remote = remotes[position]
        holder.bind(remote) { listener?.onRemoteClick(it) }
        holder.itemView.findViewById<View>(R.id.remote_options).setOnClickListener {
            if (holder.bindingAdapterPosition != RecyclerView.NO_POSITION) {
                options.onRemoteOptionsClicked(it, remote)
            }
        }
    }

    fun newData(data: List<RemoteItem>) {
        remotes = ArrayList(data)
        notifyDataSetChanged()
    }

    fun removeItem(item: RemoteItem) {
        val index = remotes.indexOf(item)
        if (index < 0) return
        remotes.removeAt(index)
        notifyItemRemoved(index)
    }

    fun moveDataItem(data: List<RemoteItem>, from: Int, to: Int) {
        if (from !in remotes.indices || to !in data.indices || data.size != itemCount) {
            newData(data)
            return
        }
        remotes = ArrayList(data)
        if (from != to) notifyItemMoved(from, to)
        notifyItemChanged(to)
    }
}
