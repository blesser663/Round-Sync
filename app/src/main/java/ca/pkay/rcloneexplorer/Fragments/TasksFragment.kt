@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.Fragments

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ca.pkay.rcloneexplorer.Activities.ShortcutServiceActivity
import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TasksViewModel
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.ui.FirstTransferReviewDialog
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.ui.TaskListEvent
import ca.pkay.rcloneexplorer.ui.TaskListScreen
import ca.pkay.rcloneexplorer.ui.firstTransferUi
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import ca.pkay.rcloneexplorer.workmanager.SyncWorker
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch

class TasksFragment : Fragment() {
    companion object {
        private const val CLIPBOARD_ID = "rclone_explorer_task_id"
        private const val STATE_REMOTE_FILTER_ID = "STATE_REMOTE_FILTER_ID"
        private const val STATE_REVIEW_TASK_ID = "STATE_REVIEW_TASK_ID"
        private const val STATE_START_FAILED = "STATE_START_FAILED"
        private const val NO_REVIEW_TASK_ID = -1L
        private const val TAG = "TasksFragment"
        const val ARG_REMOTE_FILTER_ID = "REMOTE_FILTER_ID"

        @JvmStatic fun newInstance() = newInstance(null)

        @JvmStatic
        fun newInstance(remoteFilterId: String?): TasksFragment =
            TasksFragment().apply {
                if (!remoteFilterId.isNullOrBlank()) {
                    arguments =
                        Bundle().apply {
                            putString(ARG_REMOTE_FILTER_ID, remoteFilterId)
                        }
                }
            }

        internal fun resolveInitialRemoteFilterId(
            savedInstanceState: Bundle?,
            arguments: Bundle?,
        ): String? {
            val filterId =
                if (savedInstanceState != null && savedInstanceState.containsKey(STATE_REMOTE_FILTER_ID)) {
                    savedInstanceState.getString(STATE_REMOTE_FILTER_ID)
                } else {
                    arguments?.getString(ARG_REMOTE_FILTER_ID)
                }
            return filterId?.takeIf { it.isNotBlank() }
        }

        internal fun viewModelFactory(
            context: Context,
            initialRemoteFilterId: String? = null,
        ): ViewModelProvider.Factory {
            val container = context.appContainer
            return TasksViewModel.factory(
                repository = container.dataRepository,
                scheduler = container.triggerService,
                remoteRepository = container.remoteRepository,
                initialRemoteFilterId = initialRemoteFilterId,
            )
        }
    }

    internal var startTransfer: (Task) -> Unit = { task ->
        SyncManager(requireContext()).queue(task)
    }

    private var uiState by mutableStateOf(TasksViewModel.UiState())
    private var remoteFilterId: String? = null
    private var reviewTask by mutableStateOf<Task?>(null)
    private var pendingReviewTaskId: Long? = null
    private var startFailed by mutableStateOf(false)

    private val viewModel: TasksViewModel by lazy {
        ViewModelProvider(
            this,
            viewModelFactory(
                requireContext(),
                remoteFilterId,
            ),
        )[TasksViewModel::class.java]
    }

    private val onEvent: (TaskListEvent) -> Unit = { event ->
        when (event) {
            TaskListEvent.Create -> {
                startActivity(Intent(requireContext(), TaskActivity::class.java))
            }

            is TaskListEvent.Start -> {
                startFailed = false
                pendingReviewTaskId = null
                reviewTask = event.task
            }

            is TaskListEvent.Edit -> {
                openTaskEditor(event.task.id)
            }

            is TaskListEvent.Copy -> {
                val copy = event.task.duplicate(newId = 0)
                copy.title = copy.title + requireContext().getString(R.string.task_copy_suffix)
                viewModel.copyTask(copy)
            }

            is TaskListEvent.Delete -> {
                viewModel.deleteTask(event.task)
            }

            is TaskListEvent.CopyId -> {
                copyIdToClipboard(event.task)
            }

            is TaskListEvent.Pin -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    createShortcut(requireContext(), event.task)
                }
            }

            is TaskListEvent.SetRemoteFilter -> {
                updateRemoteFilter(event.remoteId)
            }

            TaskListEvent.ClearRemoteFilter -> {
                updateRemoteFilter(null)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        remoteFilterId = resolveInitialRemoteFilterId(savedInstanceState, arguments)
        if (savedInstanceState != null) {
            pendingReviewTaskId =
                savedInstanceState
                    .getLong(STATE_REVIEW_TASK_ID, NO_REVIEW_TASK_ID)
                    .takeIf { it != NO_REVIEW_TASK_ID }
            startFailed = savedInstanceState.getBoolean(STATE_START_FAILED, false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_REMOTE_FILTER_ID, remoteFilterId)
        outState.putLong(
            STATE_REVIEW_TASK_ID,
            reviewTask?.id ?: pendingReviewTaskId ?: NO_REVIEW_TASK_ID,
        )
        outState.putBoolean(STATE_START_FAILED, startFailed)
    }

    private fun restoreReviewFromState(state: TasksViewModel.UiState) {
        val taskId = pendingReviewTaskId ?: return
        if (state.loading) return
        val task = state.tasks.firstOrNull { it.id == taskId }
        pendingReviewTaskId = null
        if (task != null) {
            reviewTask = task
        } else {
            startFailed = false
        }
    }

    private fun updateRemoteFilter(remoteId: String?) {
        val normalized = remoteId?.takeIf { it.isNotBlank() }
        remoteFilterId = normalized
        arguments?.let { args ->
            if (normalized == null) {
                args.remove(ARG_REMOTE_FILTER_ID)
            } else {
                args.putString(ARG_REMOTE_FILTER_ID, normalized)
            }
        }
        viewModel.setRemoteFilter(normalized)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        requireActivity().setTitle(R.string.tasks)
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncHostTheme {
                    TaskListScreen(
                        state = uiState,
                        onEvent = onEvent,
                    )
                    reviewTask?.let { task ->
                        FirstTransferReviewDialog(
                            review = firstTransferUi(task),
                            startFailed = startFailed,
                            onDismiss = {
                                pendingReviewTaskId = null
                                reviewTask = null
                                startFailed = false
                            },
                            onConfirm = {
                                if (queueReviewedTask(task)) {
                                    pendingReviewTaskId = null
                                    reviewTask = null
                                    startFailed = false
                                } else {
                                    startFailed = true
                                }
                            },
                            onEdit = {
                                pendingReviewTaskId = null
                                reviewTask = null
                                startFailed = false
                                openTaskEditor(task.id)
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    uiState = state
                    restoreReviewFromState(state)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun openTaskEditor(taskId: Long) {
        startActivity(
            Intent(requireContext(), TaskActivity::class.java)
                .putExtra(TaskActivity.ID_EXTRA, taskId),
        )
    }

    @Suppress("TooGenericExceptionCaught")
    private fun queueReviewedTask(task: Task): Boolean =
        try {
            startTransfer(task)
            true
        } catch (e: RuntimeException) {
            FLog.e(TAG, "Failed to start reviewed transfer", e)
            false
        }

    private fun copyIdToClipboard(task: Task) {
        val context = requireContext()
        val id = task.id.toString()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(CLIPBOARD_ID, id)
        clipboard.setPrimaryClip(clip)
        Toasty
            .info(
                context,
                context.resources.getString(R.string.task_copied_id_to_clipboard, id),
                Toast.LENGTH_SHORT,
                true,
            ).show()
    }

    private fun createShortcut(
        c: Context,
        task: Task,
    ) {
        val intent =
            Intent(SyncWorker.TASK_SYNC_ACTION, Uri.EMPTY, c, ShortcutServiceActivity::class.java)
        intent.action = SyncWorker.TASK_SYNC_ACTION
        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TASK
        intent.putExtra(SyncWorker.EXTRA_TASK_ID, task.id)

        val id = task.title + task.localPath + task.remotePath + task.direction
        val shortcut =
            ShortcutInfoCompat
                .Builder(c, id)
                .setShortLabel(task.title)
                .setLongLabel(task.remotePath)
                .setIcon(
                    IconCompat.createWithResource(
                        c,
                        R.drawable.ic_twotone_rounded_cloud_sync_24,
                    ),
                ).setIntent(intent)
                .build()

        ShortcutManagerCompat.requestPinShortcut(c, shortcut, null)
    }
}
