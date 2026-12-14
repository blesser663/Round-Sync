package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.R

class FilterEntryRecyclerViewAdapter(
    private val entries: MutableList<FilterEntry>
) : RecyclerView.Adapter<FilterEntryRecyclerViewAdapter.ViewHolder>() {
    override fun getItemCount() = entries.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val row = LayoutInflater.from(parent.context)
            .inflate(R.layout.fragment_filter_item, parent, false)
        return ViewHolder(row) { entry ->
            val index = entries.indexOf(entry)
            if (index >= 0) {
                entries.removeAt(index)
                notifyItemRemoved(index)
            }
        }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(entries[position])

    override fun onViewRecycled(holder: ViewHolder) {
        holder.unbind()
        super.onViewRecycled(holder)
    }

    class ViewHolder(row: View, remove: (FilterEntry) -> Unit) : RecyclerView.ViewHolder(row) {
        private val text = row.findViewById<EditText>(R.id.filter_entry_filter_text)
        private val type = row.findViewById<Spinner>(R.id.filter_entry_filter_type)
        private var bound: FilterEntry? = null

        init {
            text.doAfterTextChanged { bound?.filter = it.toString() }
            val labels = listOf(
                row.context.getString(R.string.filter_entry_filtertype_include),
                row.context.getString(R.string.filter_entry_filtertype_exclude)
            )
            type.adapter = ArrayAdapter(row.context, android.R.layout.simple_spinner_item, labels)
            type.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                    bound?.filterType = position
                }

                override fun onNothingSelected(parent: AdapterView<*>) = Unit
            }
            row.findViewById<View>(R.id.filter_entry_delete).setOnClickListener {
                bound?.let(remove)
            }
        }

        fun bind(entry: FilterEntry) {
            // Programmatic changes during rebinding must not edit the previous row.
            unbind()
            text.setText(entry.filter)
            type.setSelection(entry.filterType)
            bound = entry
        }

        fun unbind() {
            bound = null
        }
    }
}
