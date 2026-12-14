package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Activities.ShortcutServiceActivity
import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import ca.pkay.rcloneexplorer.workmanager.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import es.dmoral.toasty.Toasty
import java.util.ArrayList

class TasksRecyclerViewAdapter(
    tasks: List<Task>,
    private val context: Context,
    private val scope: CoroutineScope,
    private val onCopyTask: suspend (Task) -> Task,
    private val onDeleteTask: suspend (Task) -> Unit
) : RecyclerView.Adapter<TasksRecyclerViewAdapter.ViewHolder>() {

    private var tasks: MutableList<Task> = tasks.toMutableList()
    private lateinit var view: View

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        view = LayoutInflater.from(parent.context)
            .inflate(R.layout.fragment_tasks_item, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val selectedTask = tasks[position]
        val remoteName = selectedTask.title

        holder.taskName.setText(remoteName)

        val remote = RemoteItem(selectedTask.remoteId, selectedTask.remoteType.toString())

        holder.taskIcon.setImageDrawable(
            AppCompatResources.getDrawable(
                context,
                remote.getRemoteIcon(selectedTask.remoteType)
            )
        )

        val direction = selectedTask.direction

        if (direction == SyncDirectionObject.SYNC_LOCAL_TO_REMOTE || direction == SyncDirectionObject.COPY_LOCAL_TO_REMOTE) {
            holder.fromID.setVisibility(View.GONE)
            holder.fromPath.setText(selectedTask.localPath)

            holder.toID.setText(String.format("%s:", selectedTask.remoteId))
            holder.toPath.setText(selectedTask.remotePath)
        }

        if (direction == SyncDirectionObject.SYNC_REMOTE_TO_LOCAL || direction == SyncDirectionObject.COPY_REMOTE_TO_LOCAL) {
            holder.fromID.setText(String.format("%s:", selectedTask.remoteId))
            holder.fromPath.setText(selectedTask.remotePath)

            holder.toID.setVisibility(View.GONE)
            holder.toPath.setText(selectedTask.localPath)
        }

        if (direction == SyncDirectionObject.SYNC_BIDIRECTIONAL || direction == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL) {
            holder.fromID.setText(String.format("%s:", selectedTask.remoteId))
            holder.fromPath.setText(selectedTask.remotePath)

            holder.toID.setVisibility(View.GONE)
            holder.toPath.setText(selectedTask.localPath)

            holder.to.setText(context.getString(R.string.task_item_label_to_bisync))
            holder.from.setText(context.getString(R.string.task_item_label_from_bisync))
        }

        when (direction) {
            SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
            SyncDirectionObject.COPY_REMOTE_TO_LOCAL ->
                holder.taskSyncDirection.setText(view.resources.getString(R.string.copy))

            SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
            SyncDirectionObject.SYNC_BIDIRECTIONAL ->
                holder.taskSyncDirection.setText(view.resources.getString(R.string.bisync))

            else ->
                holder.taskSyncDirection.setText(view.resources.getString(R.string.sync))
        }

        holder.fileOptions.setOnClickListener { v ->
            showFileMenu(v, selectedTask)
        }
    }

    fun addTask(data: Task) {
        tasks.add(data)
        notifyItemInserted(tasks.size)
    }

    fun setList(data: ArrayList<Task>) {
        tasks = data
        notifyDataSetChanged()
    }

    private fun startTask(task: Task) {
        val sm = SyncManager(context)
        sm.queue(task)
    }

    private fun editTask(task: Task) {
        val intent = Intent(context, TaskActivity::class.java)
        intent.putExtra(TaskActivity.ID_EXTRA, task.id)
        context.startActivity(intent)
    }

    private fun copyTask(task: Task) {
        val copy = task.copy(id = 0)
        copy.title = copy.title + context.getString(R.string.task_copy_suffix)
        scope.launch {
            val newTask = onCopyTask(copy)
            tasks.add(newTask)
            notifyItemInserted(tasks.size - 1)
        }
    }

    fun removeItem(task: Task) {
        val index = tasks.indexOf(task)
        if (index >= 0) {
            tasks.removeAt(index)
            notifyItemRemoved(index)
        }
    }

    override fun getItemCount(): Int {
        return tasks.size
    }

    private fun showFileMenu(view: View, task: Task) {
        val popupMenu = PopupMenu(context, view)
        popupMenu.menuInflater.inflate(R.menu.task_item_menu, popupMenu.menu)
        popupMenu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_start_task -> {
                    startTask(task)
                    true
                }
                R.id.action_edit_task -> {
                    editTask(task)
                    true
                }
                R.id.action_copy_task -> {
                    copyTask(task)
                    true
                }
                R.id.action_delete_task -> {
                    scope.launch {
                        onDeleteTask(task)
                        removeItem(task)
                    }
                    true
                }
                R.id.action_copy_id_task -> {
                    val id = task.id.toString()
                    val clipboard =
                        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = ClipData.newPlainText(clipboardID, id)
                    clipboard.setPrimaryClip(clip)
                    Toasty.info(
                        context,
                        context.resources.getString(R.string.task_copied_id_to_clipboard, id),
                        Toast.LENGTH_SHORT,
                        true
                    ).show()
                    true
                }
                R.id.action_add_to_home_screen -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        createShortcut(context, task)
                    }
                    true
                }
                else -> false
            }
        }
        popupMenu.show()
    }

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        @JvmField
        val view: View = itemView

        @JvmField
        val taskIcon: ImageView = itemView.findViewById(R.id.taskIcon)

        @JvmField
        val taskName: TextView = itemView.findViewById(R.id.taskName)

        @JvmField
        val to: TextView = itemView.findViewById(R.id.toLabel)

        @JvmField
        val from: TextView = itemView.findViewById(R.id.fromLabel)

        @JvmField
        val toID: TextView = itemView.findViewById(R.id.toID)

        @JvmField
        val fromID: TextView = itemView.findViewById(R.id.fromID)

        @JvmField
        val toPath: TextView = itemView.findViewById(R.id.toPath)

        @JvmField
        val fromPath: TextView = itemView.findViewById(R.id.fromPath)

        @JvmField
        val fileOptions: ImageButton = itemView.findViewById(R.id.file_options)

        @JvmField
        val taskSyncDirection: TextView = itemView.findViewById(R.id.task_sync_direction)
    }

    private fun createShortcut(c: Context, task: Task) {
        val intent = Intent(SyncWorker.TASK_SYNC_ACTION, Uri.EMPTY, c, ShortcutServiceActivity::class.java)
        intent.action = SyncWorker.TASK_SYNC_ACTION
        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TASK
        intent.putExtra(SyncWorker.EXTRA_TASK_ID, task.id)

        val id = (task.title + task.localPath + task.remotePath + task.direction)
        val shortcut = ShortcutInfoCompat.Builder(c, id)
            .setShortLabel(task.title)
            .setLongLabel(task.remotePath)
            .setIcon(IconCompat.createWithResource(c, R.drawable.ic_twotone_rounded_cloud_sync_24))
            .setIntent(intent)
            .build()

        ShortcutManagerCompat.requestPinShortcut(c, shortcut, null)
    }

    private companion object {
        const val clipboardID = "rclone_explorer_task_id"
    }
}
