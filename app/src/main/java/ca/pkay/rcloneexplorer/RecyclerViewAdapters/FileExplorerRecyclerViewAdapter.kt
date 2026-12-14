package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.FLog
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.request.RequestOptions
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.file.FileAccessError
import androidx.recyclerview.widget.AsyncListDiffer
import androidx.recyclerview.widget.DiffUtil
import com.bumptech.glide.signature.ObjectKey

class FileExplorerRecyclerViewAdapter(
    private val context: Context,
    private val emptyView: View,
    private val noSearchResultsView: View,
    private val listener: OnClickListener
) : RecyclerView.Adapter<FileExplorerRecyclerViewAdapter.ViewHolder>() {

    private fun identity(item: FileItem) = item.remote?.name to item.path.trimEnd('/')
    private val selectionPayload = Any()
    private val differ = AsyncListDiffer(this, object : DiffUtil.ItemCallback<FileItem>() {
        override fun areItemsTheSame(oldItem: FileItem, newItem: FileItem) = identity(oldItem) == identity(newItem)
        override fun areContentsTheSame(oldItem: FileItem, newItem: FileItem) =
            oldItem.name == newItem.name && oldItem.modTime == newItem.modTime &&
                oldItem.size == newItem.size && oldItem.mimeType == newItem.mimeType &&
                oldItem.isDir == newItem.isDir && oldItem.remote?.type == newItem.remote?.type
    })
    private val files: List<FileItem> get() = differ.currentList
    private var inSelectMode = false
    private var selection: MutableList<FileItem> = ArrayList()
    private var inMoveMode = false
    private var inSearchMode = false
    private var canSelect = true
    private var thumbnailsVisible = false
    private var optionsDisabled = false
    private var wrapFileNames = true
    private val sizeLimit: Long = PreferenceManager.getDefaultSharedPreferences(context)
        .getLong(
            context.getString(R.string.pref_key_thumbnail_size_limit),
            context.resources.getInteger(R.integer.default_thumbnail_size_limit).toLong()
        )

    interface OnClickListener {
        fun onFileClicked(fileItem: FileItem)
        fun onDirectoryClicked(fileItem: FileItem, position: Int)
        fun onFilesSelected()
        fun onFileDeselected()
        fun onFileOptionsClicked(view: View, fileItem: FileItem)
        fun getThumbnailServerParams(): Array<String>
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.fragment_file_explorer_item, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = files[position]

        Glide.with(holder.fileIcon).clear(holder.fileIcon)
        holder.fileIcon.setImageResource(R.drawable.ic_file)
        holder.fileItem = item
        if (item.isDir) {
            holder.dirIcon.setVisibility(View.VISIBLE)
            holder.fileIcon.setVisibility(View.GONE)
            holder.fileSize.setVisibility(View.GONE)
            holder.interpunct.setVisibility(View.GONE)
        } else {
            holder.fileIcon.setVisibility(View.VISIBLE)
            holder.dirIcon.setVisibility(View.GONE)
            holder.fileSize.setText(item.humanReadableSize)
            holder.fileSize.setVisibility(View.VISIBLE)
            holder.interpunct.setVisibility(View.VISIBLE)
        }

        if (thumbnailsVisible && !item.isDir) {
            val localLoad = item.remote!!.type == RemoteItem.SAFW
            val mimeType = item.mimeType
            if ((mimeType.startsWith("image/") || mimeType.startsWith("video/")) && item.size <= sizeLimit) {
                val revision = ObjectKey(listOf(item.remote?.name, item.path, item.modTime, item.size))
                val glideOption = RequestOptions()
                    .signature(revision)
                    .centerCrop()
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .placeholder(R.drawable.ic_file)
                if (localLoad) {
                    bindSafFile(holder, item, glideOption)
                } else {
                    val serverParams = listener.getThumbnailServerParams()
                    val hiddenPath = serverParams[0]
                    val serverPort = serverParams[1].toInt()
                    val url = "http://127.0.0.1:$serverPort/$hiddenPath/${item.path}"
                    Glide
                        .with(context)
                        .load(GlideUrl(url))
                        .apply(glideOption)
                        .thumbnail(0.1f)
                        .into(holder.fileIcon)
                }
            } else {
                holder.fileIcon.setImageResource(R.drawable.ic_file)
            }
        }

        val itemRemote = item.remote!!
        if (!itemRemote.isDirectoryModifiedTimeSupported() && item.isDir) {
            holder.fileModTime.setVisibility(View.GONE)
        } else {
            holder.fileModTime.setVisibility(View.VISIBLE)
            holder.fileModTime.setText(item.humanReadableModTime)
        }

        holder.fileName.setText(item.name)

        bindSelection(holder, item)

        if (wrapFileNames) {
            holder.fileName.setEllipsize(TextUtils.TruncateAt.MIDDLE)
            holder.fileName.setSingleLine(true)
        } else {
            holder.fileName.setEllipsize(null)
            holder.fileName.setSingleLine(false)
        }

        holder.view.setOnClickListener {
            if (inSelectMode) {
                onLongClickAction(item, holder)
            } else {
                val index = holder.bindingAdapterPosition
                if (index != RecyclerView.NO_POSITION) onClickAction(item, index)
            }
        }

        holder.view.setOnLongClickListener {
            if (!inMoveMode && canSelect) {
                onLongClickAction(item, holder)
            }
            true
        }

        holder.icons.setOnClickListener {
            if (!inMoveMode && canSelect) {
                onLongClickAction(item, holder)
            }
        }
    }

    private fun bindSafFile(holder: ViewHolder, item: FileItem, glideOption: RequestOptions) {
        try {
            val contentUri: Uri =
                SafAccessProvider.getDirectServer(context).getDocumentUri("/" + item.path)
            Glide
                .with(context)
                .load(contentUri)
                .apply(glideOption)
                .thumbnail(0.1f)
                .into(holder.fileIcon)
        } catch (e: FileAccessError) {
            FLog.e(TAG, "onBindViewHolder: SAF error", e)
            holder.fileIcon.setImageResource(R.drawable.ic_file)
        }
    }

    override fun onViewRecycled(holder: ViewHolder) {
        Glide.with(holder.fileIcon).clear(holder.fileIcon)
        holder.fileItem = null
        super.onViewRecycled(holder)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it === selectionPayload }) {
            bindSelection(holder, files[position])
        } else {
            onBindViewHolder(holder, position)
        }
    }

    private fun bindSelection(holder: ViewHolder, item: FileItem) {
        if (inSelectMode) {
            if (selection.contains(item)) {
                holder.view.setBackgroundColor(getSelectionBackgroundColor())
            } else {
                holder.view.setBackgroundColor(Color.TRANSPARENT)
            }
        } else {
            holder.view.setBackgroundColor(Color.TRANSPARENT)
        }

        if (inMoveMode) {
            if (item.isDir) {
                holder.view.setAlpha(1f)
            } else {
                holder.view.setAlpha(.5f)
            }
        } else if (holder.view.getAlpha() == .5f) {
            holder.view.setAlpha(1f)
        }

        if ((inSelectMode || inMoveMode) && !optionsDisabled) {
            holder.fileOptions.setVisibility(View.INVISIBLE)
        } else if (optionsDisabled) {
            holder.fileOptions.setVisibility(View.GONE)
        } else {
            holder.fileOptions.setVisibility(View.VISIBLE)
            holder.fileOptions.setOnClickListener { v -> listener.onFileOptionsClicked(v, item) }
        }
    }

    override fun getItemCount(): Int {
        return files.size
    }

    fun disableFileOptions() {
        optionsDisabled = true
    }

    fun showThumbnails(showThumbnails: Boolean) {
        thumbnailsVisible = showThumbnails
    }

    fun getCurrentContent(): List<FileItem> {
        return ArrayList(files)
    }

    fun clear() {
        if (selection.isNotEmpty()) cancelSelection()
        differ.submitList(emptyList())
    }

    fun newData(data: List<FileItem>) {
        if (selection.isNotEmpty()) cancelSelection()
        updateSortedData(data)
    }

    fun updateData(data: List<FileItem>) {
        if (selection.isNotEmpty()) {
            val current = data.associateBy(::identity)
            val updated = selection.mapNotNull { current[identity(it)] }.toMutableList()
            val removed = selection.size - updated.size
            selection = updated
            inSelectMode = selection.isNotEmpty()
            repeat(removed) { listener.onFileDeselected() }
            if (removed > 0) notifyItemRangeChanged(0, files.size, selectionPayload)
        }
        updateSortedData(data)
    }

    fun updateSortedData(data: List<FileItem>) {
        differ.submitList(ArrayList(data)) { showEmptyState(data.isEmpty()) }
    }

    fun refreshData() {
        notifyDataSetChanged()
    }

    fun setMoveMode(mode: Boolean) {
        inMoveMode = mode
    }

    fun setSearchMode(mode: Boolean) {
        inSearchMode = mode
    }

    fun setSelectedItems(selectedItems: List<FileItem>) {
        selection = ArrayList(selectedItems)
        inSelectMode = true
        notifyItemRangeChanged(0, files.size, selectionPayload)
    }

    fun isInSelectMode(): Boolean {
        return inSelectMode
    }

    fun getSelectedItems(): List<FileItem> {
        return ArrayList(selection)
    }

    fun getNumberOfSelectedItems(): Int {
        return selection.size
    }

    fun isInMoveMode(): Boolean {
        return inMoveMode
    }

    fun setWrapFileNames(wrapFileNames: Boolean) {
        this.wrapFileNames = wrapFileNames
        refreshData()
    }

    private fun showEmptyState(show: Boolean) {
        if (inSearchMode) {
            if (show) {
                noSearchResultsView.setVisibility(View.VISIBLE)
            } else {
                noSearchResultsView.setVisibility(View.INVISIBLE)
            }
        } else {
            if (show) {
                emptyView.setVisibility(View.VISIBLE)
            } else {
                emptyView.setVisibility(View.INVISIBLE)
            }
        }
    }

    private fun onClickAction(item: FileItem, position: Int) {
        if (item.isDir) {
            listener.onDirectoryClicked(item, position)
        } else if (!item.isDir && !inMoveMode) {
            listener.onFileClicked(item)
        }
    }

    fun toggleSelectAll() {
        if (selection.size == files.size) {
            inSelectMode = false
            selection.clear()
            listener.onFileDeselected()
        } else {
            inSelectMode = true
            selection.clear()
            selection.addAll(files)
            listener.onFilesSelected()
        }
        notifyItemRangeChanged(0, files.size, selectionPayload)
    }

    fun cancelSelection() {
        inSelectMode = false
        selection.clear()
        listener.onFileDeselected()
        notifyItemRangeChanged(0, files.size, selectionPayload)
    }

    fun setCanSelect(canSelect: Boolean) {
        this.canSelect = canSelect
    }

    private fun getSelectionBackgroundColor(): Int {
        return context.getColor(R.color.selectedItem)
    }

    private fun onLongClickAction(item: FileItem, holder: ViewHolder) {
        if (selection.contains(item)) {
            selection.remove(item)
            holder.view.setBackgroundColor(Color.TRANSPARENT)
            if (selection.size == 0) {
                inSelectMode = false
            }
            listener.onFileDeselected()
        } else {
            selection.add(item)
            inSelectMode = true
            holder.view.setBackgroundColor(getSelectionBackgroundColor())
            listener.onFilesSelected()
        }
        notifyItemRangeChanged(0, files.size, selectionPayload)
    }

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        @JvmField
        val view: View = itemView

        @JvmField
        val icons: View = itemView.findViewById(R.id.icons)

        @JvmField
        val fileIcon: ImageView = itemView.findViewById(R.id.file_icon)

        @JvmField
        val dirIcon: ImageView = itemView.findViewById(R.id.dir_icon)

        @JvmField
        val fileName: TextView = itemView.findViewById(R.id.file_name)

        @JvmField
        val fileModTime: TextView = itemView.findViewById(R.id.file_modtime)

        @JvmField
        val fileSize: TextView = itemView.findViewById(R.id.file_size)

        @JvmField
        val interpunct: TextView = itemView.findViewById(R.id.interpunct)

        @JvmField
        val fileOptions: ImageButton = itemView.findViewById(R.id.file_options)

        @JvmField
        var fileItem: FileItem? = null
    }

    private companion object {
        const val TAG = "FileExplorerRVA"
    }
}
