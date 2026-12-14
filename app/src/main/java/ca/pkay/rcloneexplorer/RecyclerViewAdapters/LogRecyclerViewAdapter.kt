package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import android.os.Build
import android.text.format.DateUtils
import ca.pkay.rcloneexplorer.util.SyncLog
import es.dmoral.toasty.Toasty
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

class LogRecyclerViewAdapter(private val entries: List<JSONObject>) :
    RecyclerView.Adapter<LogRecyclerViewAdapter.ViewHolder>() {
    override fun getItemCount() = entries.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(
        LayoutInflater.from(parent.context).inflate(R.layout.fragment_log_item, parent, false)
    )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(entries[position])

    class ViewHolder(row: View) : RecyclerView.ViewHolder(row) {
        private val title = row.findViewById<TextView>(R.id.logtitle)
        private val details = row.findViewById<TextView>(R.id.logDetails)
        private val date = row.findViewById<TextView>(R.id.logdate)
        private val icon = row.findViewById<ImageView>(R.id.log_icon)
        private val frame = row.findViewById<View>(R.id.log_item_frame)

        fun bind(entry: JSONObject) {
            val timestamp = entry.optLong(SyncLog.TIMESTAMP, -1L)
            val label = entry.optString(SyncLog.TITLE)
            title.text = label
            title.setOnClickListener { Toasty.info(it.context, label).show() }
            details.text = entry.optString(SyncLog.CONTENT)
            icon.setImageResource(when (entry.optInt(SyncLog.TYPE, -1)) {
                SyncLog.TYPE_ERROR -> R.drawable.ic_twotone_error_24
                SyncLog.TYPE_INFO -> R.drawable.ic_twotone_info_24
                else -> 0
            })
            date.text = if (timestamp >= 0) DateUtils.getRelativeTimeSpanString(timestamp) else ""
            frame.setOnClickListener {
                if (timestamp < 0) return@setOnClickListener
                val formatted = if (Build.VERSION.SDK_INT >= 24) {
                    android.icu.text.DateFormat.getDateTimeInstance(
                        android.icu.text.DateFormat.MEDIUM, android.icu.text.DateFormat.MEDIUM
                    ).format(Date(timestamp))
                } else {
                    SimpleDateFormat("dd.MM.yyyy - HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
                }
                Toasty.info(it.context, formatted).show()
            }
        }
    }
}
