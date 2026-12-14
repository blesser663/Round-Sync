package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Items.RemoteItem

class RemoteRow private constructor(row: View) : RecyclerView.ViewHolder(row) {
    private val name = row.findViewById<TextView>(R.id.remoteName)
    private val icon = row.findViewById<ImageView>(R.id.remoteIcon)
    private val pin = row.findViewById<View>(R.id.pin_icon)

    fun bind(item: RemoteItem, click: (RemoteItem) -> Unit) {
        name.text = item.displayName
        icon.setImageResource(item.getRemoteIcon())
        pin.visibility = if (item.isPinned) View.VISIBLE else View.INVISIBLE
        itemView.setOnClickListener {
            if (bindingAdapterPosition != RecyclerView.NO_POSITION) click(item)
        }
    }

    companion object {
        fun inflate(parent: ViewGroup, layout: Int) =
            RemoteRow(LayoutInflater.from(parent.context).inflate(layout, parent, false))
    }
}
