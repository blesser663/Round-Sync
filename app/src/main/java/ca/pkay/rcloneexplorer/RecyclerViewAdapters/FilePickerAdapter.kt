package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.content.Context
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import java.io.File
import java.util.ArrayList
import java.util.Locale

class FilePickerAdapter(
    private val context: Context,
    fileList: ArrayList<File>,
    private val destinationPickerType: Boolean,
    private val emptyView: View
) : RecyclerView.Adapter<FilePickerAdapter.ViewHolder>() {

    private var fileList: ArrayList<File> = ArrayList(fileList)
    private var selection: ArrayList<File> = ArrayList()
    private val listener: OnClickListener = context as OnClickListener

    interface OnClickListener {
        fun onDirectoryClicked(file: File)
        fun onFileClicked(file: File)
        fun onSelectionChanged(isSelected: Boolean)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.file_picker_item, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val file = fileList[position]

        if (file.isDirectory) {
            holder.fileIcon.setVisibility(View.INVISIBLE)
            holder.dirIcon.setVisibility(View.VISIBLE)

            holder.interpunct.setVisibility(View.INVISIBLE)
            holder.fileSize.setVisibility(View.INVISIBLE)
        } else {
            holder.fileIcon.setVisibility(View.VISIBLE)
            holder.dirIcon.setVisibility(View.INVISIBLE)

            holder.interpunct.setVisibility(View.VISIBLE)
            holder.fileSize.setVisibility(View.VISIBLE)

            holder.fileSize.setText(sizeToHumanReadable(file.length()))

            val mimeType = FileItem.getMimeType("application/octet-stream", file.path)
            if (mimeType != null && (mimeType.startsWith("image") || mimeType.startsWith("video"))) {
                val glideOption = RequestOptions()
                    .centerCrop()
                    .placeholder(R.drawable.ic_file)
                Glide
                    .with(context)
                    .load(file)
                    .apply(glideOption)
                    .into(holder.fileIcon)
            } else {
                holder.fileIcon.setImageResource(R.drawable.ic_file)
            }
        }

        val now = System.currentTimeMillis()
        val humanReadable = DateUtils.getRelativeTimeSpanString(
            file.lastModified(),
            now,
            DateUtils.MINUTE_IN_MILLIS
        )
        holder.fileModTime.setText(humanReadable.toString())
        holder.fileName.setText(file.name)

        if (destinationPickerType) {
            holder.checkBox.setVisibility(View.GONE)

            if (file.isDirectory) {
                holder.view.setAlpha(1f)
            } else {
                holder.view.setAlpha(.5f)
            }
        } else {
            if (holder.view.getAlpha() == .5f) {
                holder.view.setAlpha(1f)
            }

            holder.checkBox.setVisibility(View.VISIBLE)
            holder.checkBox.setChecked(selection.contains(file))

            holder.checkBox.setOnClickListener { toggleSelection(file) }

            holder.view.setOnLongClickListener {
                toggleSelection(file)
                true
            }
        }
        holder.view.setOnClickListener {
            if (file.isDirectory) {
                listener.onDirectoryClicked(file)
            } else if (!destinationPickerType) {
                toggleSelection(file)
            }
        }
    }

    private fun toggleSelection(file: File) {
        //listener.onFileClicked(file);
        if (selection.contains(file)) {
            selection.remove(file)
        } else {
            selection.add(file)
        }
        notifyItemChanged(fileList.indexOf(file))

        if (selection.isEmpty()) {
            listener.onSelectionChanged(false)
        } else {
            listener.onSelectionChanged(true)
        }
    }

    fun setNewData(data: ArrayList<File>) {
        if (data.isEmpty()) {
            emptyView.setVisibility(View.VISIBLE)
        } else {
            emptyView.setVisibility(View.GONE)
        }

        fileList.clear()
        fileList = ArrayList(data)
        selection.clear()
        notifyDataSetChanged()
    }

    fun updateData(data: ArrayList<File>) {
        fileList.clear()
        fileList = ArrayList(data)
        notifyDataSetChanged()
    }

    fun toggleSelectAll() {
        if (selection.isEmpty()) {
            selection.addAll(fileList)
        } else {
            selection.clear()
        }
        notifyDataSetChanged()

        if (selection.isEmpty()) {
            listener.onSelectionChanged(false)
        } else {
            listener.onSelectionChanged(true)
        }
    }

    fun setSelectedFiles(data: ArrayList<File>) {
        selection = ArrayList(data)
        notifyDataSetChanged()

        if (selection.isEmpty()) {
            listener.onSelectionChanged(false)
        } else {
            listener.onSelectionChanged(true)
        }
    }

    fun getSelectedFiles(): ArrayList<File> {
        return selection
    }

    fun isDataSelected(): Boolean {
        return selection.isNotEmpty()
    }

    override fun getItemCount(): Int {
        return fileList.size
    }

    private fun sizeToHumanReadable(size: Long): String {
        val unit = 1000
        if (size < unit) return "$size B"
        val exp = (Math.log(size.toDouble()) / Math.log(unit.toDouble())).toInt()
        val pre = "kMGTPE"[exp - 1]
        return String.format(
            Locale.US,
            "%.1f %sB",
            size / Math.pow(unit.toDouble(), exp.toDouble()),
            pre
        )
    }

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        @JvmField
        val view: View = itemView

        @JvmField
        val fileIcon: ImageView = itemView.findViewById(R.id.file_icon)

        @JvmField
        val dirIcon: ImageView = itemView.findViewById(R.id.folder_icon)

        @JvmField
        val fileName: TextView = itemView.findViewById(R.id.file_name)

        @JvmField
        val fileModTime: TextView = itemView.findViewById(R.id.file_modtime)

        @JvmField
        val fileSize: TextView = itemView.findViewById(R.id.file_size)

        @JvmField
        val interpunct: TextView = itemView.findViewById(R.id.interpunct)

        @JvmField
        val checkBox: CheckBox = itemView.findViewById(R.id.file_checkbox)
    }
}
