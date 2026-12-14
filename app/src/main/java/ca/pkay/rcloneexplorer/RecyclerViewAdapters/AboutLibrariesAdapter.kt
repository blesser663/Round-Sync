package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Activities.LibraryCredit
import ca.pkay.rcloneexplorer.R

internal class AboutLibrariesAdapter(
    private val credits: List<LibraryCredit>,
    private val open: (String) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    override fun getItemCount() = credits.size + 1
    override fun getItemViewType(position: Int) =
        if (position == credits.size) R.layout.about_icon_item else R.layout.about_libraries_item

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val row = LayoutInflater.from(parent.context).inflate(viewType, parent, false)
        if (viewType == R.layout.about_libraries_item) return CreditHolder(row)
        row.findViewById<View>(R.id.smashicons).setOnClickListener {
            open("https://www.flaticon.com/authors/smashicons")
        }
        row.findViewById<View>(R.id.flaticon).setOnClickListener { open("https://www.flaticon.com/") }
        return object : RecyclerView.ViewHolder(row) {}
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder !is CreditHolder) return
        val credit = credits[position]
        holder.name.text = credit.name
        holder.licence.text = credit.licence
        holder.name.setOnClickListener { open(credit.url) }
        holder.licence.setOnClickListener { open(credit.licenceUrl) }
    }

    private class CreditHolder(row: View) : RecyclerView.ViewHolder(row) {
        val name = row.findViewById<TextView>(R.id.library_name)
        val licence = row.findViewById<TextView>(R.id.library_licence)
    }
}
