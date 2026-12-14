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
    entries: List<FilterEntry>,
    private val onEntryChanged: (index: Int, filterType: Int, filter: String) -> Unit,
    private val onRemove: (index: Int) -> Unit
) : RecyclerView.Adapter<FilterEntryRecyclerViewAdapter.ViewHolder>() {
    private var entries: List<FilterEntry> = entries

    fun setEntries(entries: List<FilterEntry>) {
        val sizeChanged = this.entries.size != entries.size
        this.entries = entries
        if (sizeChanged) notifyDataSetChanged()
    }

    override fun getItemCount() = entries.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val row = LayoutInflater.from(parent.context)
            .inflate(R.layout.fragment_filter_item, parent, false)
        return ViewHolder(row)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(entries[position])

    override fun onViewRecycled(holder: ViewHolder) {
        holder.unbind()
        super.onViewRecycled(holder)
    }

    inner class ViewHolder(row: View) : RecyclerView.ViewHolder(row) {
        private val text = row.findViewById<EditText>(R.id.filter_entry_filter_text)
        private val type = row.findViewById<Spinner>(R.id.filter_entry_filter_type)
        private var bound: FilterEntry? = null
        private var entryChanged: () -> Unit = {}

        init {
            text.doAfterTextChanged {
                val entry = bound ?: return@doAfterTextChanged
                if (entry.filter != it.toString()) {
                    entry.filter = it.toString()
                    entryChanged()
                }
            }
            val labels = listOf(
                row.context.getString(R.string.filter_entry_filtertype_include),
                row.context.getString(R.string.filter_entry_filtertype_exclude)
            )
            type.adapter = ArrayAdapter(row.context, android.R.layout.simple_spinner_item, labels)
            type.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                    val entry = bound ?: return
                    if (entry.filterType != position) {
                        entry.filterType = position
                        entryChanged()
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>) = Unit
            }
            row.findViewById<View>(R.id.filter_entry_delete).setOnClickListener {
                val index = bindingAdapterPosition
                if (index != RecyclerView.NO_POSITION) onRemove(index)
            }
        }

        fun bind(entry: FilterEntry) {
            unbind()
            text.setText(entry.filter)
            type.setSelection(entry.filterType)
            bound = FilterEntry(entry.filterType, entry.filter)
            entryChanged = {
                val current = bound
                val index = bindingAdapterPosition
                if (current != null && index != RecyclerView.NO_POSITION) {
                    onEntryChanged(index, current.filterType, current.filter)
                }
            }
        }

        fun unbind() {
            bound = null
        }

    }
}
