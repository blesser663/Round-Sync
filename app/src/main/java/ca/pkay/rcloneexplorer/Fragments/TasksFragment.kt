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
import androidx.compose.runtime.neverEqualPolicy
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
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.ui.FirstTransferReviewDialog
import ca.pkay.rcloneexplorer.ui.ManualTransferStaleDialog
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.ui.TaskListEvent
import ca.pkay.rcloneexplorer.ui.TaskListScreen
import ca.pkay.rcloneexplorer.ui.firstTransferUi
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.workmanager.ApprovalChange
import ca.pkay.rcloneexplorer.workmanager.ApprovalValidationError
import ca.pkay.rcloneexplorer.workmanager.ManualApprovalCapture
import ca.pkay.rcloneexplorer.workmanager.ManualRunOutcome
import ca.pkay.rcloneexplorer.workmanager.ManualRunPhase
import ca.pkay.rcloneexplorer.workmanager.ManualRunStatus
import ca.pkay.rcloneexplorer.workmanager.ManualRunStatusStore
import ca.pkay.rcloneexplorer.workmanager.ManualTransferApproval
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import ca.pkay.rcloneexplorer.workmanager.SyncWorker
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch

class TasksFragment : Fragment() {
    companion object {
        private const val CLIPBOARD_ID = "rclone_explorer_task_id"
        private const val STATE_REMOTE_FILTER_ID = "STATE_REMOTE_FILTER_ID"
        private const val STATE_REVIEW_TASK_JSON = "STATE_REVIEW_TASK_JSON"
        private const val STATE_REVIEW_APPROVAL_JSON = "STATE_REVIEW_APPROVAL_JSON"
        private const val STATE_REVIEW_STALE_MESSAGE = "STATE_REVIEW_STALE_MESSAGE"
        private const val STATE_REVIEW_VALIDATION_ERROR = "STATE_REVIEW_VALIDATION_ERROR"
        private const val STATE_START_FAILED = "STATE_START_FAILED"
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

    private var activeApprovalForQueue: ManualTransferApproval? = null
    internal var startTransfer: (Task) -> Unit = { task ->
        val approval = activeApprovalForQueue
        if (approval == null) {
            SyncManager(requireContext()).queue(task)
        } else {
            SyncManager(requireContext()).queueReviewed(task, approval)
        }
    }

    private var uiState by mutableStateOf(TasksViewModel.UiState())
    private var remoteFilterId: String? = null
    private var reviewTask by mutableStateOf<Task?>(null, neverEqualPolicy())
    private var reviewApproval by mutableStateOf<ManualTransferApproval?>(null)
    private var reviewValidationError by mutableStateOf<ApprovalValidationError?>(null)
    private var reviewStaleMessageRes by mutableStateOf<Int?>(null)
    private var staleRunStatus by mutableStateOf<ManualRunStatus?>(null)
    private var reviewGeneration = 0L
    private var confirmInProgress = false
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
                beginReview(event.task)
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
            startFailed = savedInstanceState.getBoolean(STATE_START_FAILED, false)
            reviewStaleMessageRes =
                savedInstanceState
                    .getInt(STATE_REVIEW_STALE_MESSAGE, 0)
                    .takeIf { it != 0 }
            reviewValidationError =
                savedInstanceState
                    .getString(STATE_REVIEW_VALIDATION_ERROR)
                    ?.let { name ->
                        runCatching { ApprovalValidationError.valueOf(name) }.getOrNull()
                    }
            reviewApproval =
                ManualTransferApproval.decode(
                    savedInstanceState.getString(STATE_REVIEW_APPROVAL_JSON),
                )
            reviewTask =
                savedInstanceState
                    .getString(STATE_REVIEW_TASK_JSON)
                    ?.let { json -> runCatching { Task.fromString(json) }.getOrNull() }
            val restoredTask = reviewTask
            if (restoredTask != null && reviewApproval == null) {
                reviewGeneration += 1
                scheduleApprovalCapture(reviewGeneration, restoredTask)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_REMOTE_FILTER_ID, remoteFilterId)
        outState.putString(STATE_REVIEW_TASK_JSON, reviewTask?.asJSON()?.toString())
        outState.putString(STATE_REVIEW_APPROVAL_JSON, reviewApproval?.encode())
        outState.putInt(STATE_REVIEW_STALE_MESSAGE, reviewStaleMessageRes ?: 0)
        outState.putString(STATE_REVIEW_VALIDATION_ERROR, reviewValidationError?.name)
        outState.putBoolean(STATE_START_FAILED, startFailed)
    }

    private fun beginReview(task: Task) {
        reviewGeneration += 1
        val generation = reviewGeneration
        val snapshot = task.duplicate()
        reviewTask = snapshot
        reviewApproval = null
        reviewValidationError = null
        reviewStaleMessageRes = null
        startFailed = false
        confirmInProgress = false
        scheduleApprovalCapture(generation, snapshot)
    }

    private fun scheduleApprovalCapture(
        generation: Long,
        snapshot: Task,
    ) {
        val appContext = context ?: return
        val repository = appContext.appContainer.dataRepository
        lifecycleScope.launch {
            val filter = snapshot.filterId?.let { repository.getFilter(it) }
            val result = ManualTransferApproval.capture(snapshot, filter)
            if (generation != reviewGeneration || reviewTask?.id != snapshot.id) return@launch
            when (result) {
                is ManualApprovalCapture.Valid -> {
                    reviewApproval = result.approval
                    reviewValidationError = null
                }

                is ManualApprovalCapture.Invalid -> {
                    reviewApproval = null
                    reviewValidationError = result.error
                }
            }
        }
    }

    private fun clearReview() {
        reviewGeneration += 1
        reviewTask = null
        reviewApproval = null
        reviewValidationError = null
        reviewStaleMessageRes = null
        startFailed = false
        confirmInProgress = false
    }

    private fun confirmReview() {
        if (confirmInProgress) return
        val snapshot = reviewTask
        val appContext = context
        if (snapshot == null || appContext == null) return
        val generation = reviewGeneration
        confirmInProgress = true
        val repository = appContext.appContainer.dataRepository
        lifecycleScope.launch {
            try {
                val capture =
                    reviewApproval?.let { ManualApprovalCapture.Valid(it) }
                        ?: captureReviewApproval(snapshot, repository)
                if (generation == reviewGeneration) {
                    val approval = acceptCapturedApproval(capture)
                    if (approval != null) {
                        completeConfirm(generation, snapshot, approval, repository)
                    }
                }
            } finally {
                confirmInProgress = false
            }
        }
    }

    private suspend fun captureReviewApproval(
        snapshot: Task,
        repository: DataRepository,
    ): ManualApprovalCapture {
        val filter = snapshot.filterId?.let { repository.getFilter(it) }
        return ManualTransferApproval.capture(snapshot, filter)
    }

    private fun acceptCapturedApproval(capture: ManualApprovalCapture): ManualTransferApproval? =
        when (capture) {
            is ManualApprovalCapture.Valid -> {
                reviewApproval = capture.approval
                reviewValidationError = null
                capture.approval
            }

            is ManualApprovalCapture.Invalid -> {
                reviewApproval = null
                reviewValidationError = capture.error
                null
            }
        }

    private suspend fun completeConfirm(
        generation: Long,
        snapshot: Task,
        approval: ManualTransferApproval,
        repository: DataRepository,
    ) {
        val currentTask = repository.getTask(snapshot.id)
        val currentFilter = currentTask?.filterId?.let { repository.getFilter(it) }
        val comparison = approval.compare(currentTask, currentFilter)
        if (generation != reviewGeneration) return
        if (comparison.matches) {
            val queued = enqueueReviewedTransfer(snapshot, approval)
            if (generation == reviewGeneration) {
                if (queued) {
                    clearReview()
                } else {
                    startFailed = true
                }
            }
        } else {
            reviewStaleMessageRes =
                if (comparison.taskDeleted) {
                    R.string.first_transfer_review_deleted
                } else {
                    R.string.first_transfer_review_stale
                }
            startFailed = false
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun enqueueReviewedTransfer(
        snapshot: Task,
        approval: ManualTransferApproval,
    ): Boolean {
        activeApprovalForQueue = approval
        return try {
            startTransfer(snapshot)
            true
        } catch (e: RuntimeException) {
            FLog.e(TAG, "Failed to start reviewed transfer", e)
            false
        } finally {
            activeApprovalForQueue = null
        }
    }

    private fun reopenReviewFromCurrentTask(taskId: Long) {
        val appContext = context ?: return
        val repository = appContext.appContainer.dataRepository
        val generation = ++reviewGeneration
        lifecycleScope.launch {
            val current = repository.getTask(taskId)
            if (generation != reviewGeneration) return@launch
            if (current == null) {
                reviewStaleMessageRes = R.string.first_transfer_review_deleted
            } else {
                beginReview(current)
            }
        }
    }

    private fun clearStaleRunStatus(taskId: Long) {
        val currentContext = context ?: return
        ManualRunStatusStore.get(currentContext).clear(taskId)
        staleRunStatus = null
    }

    private fun reviewAgainFromStaleRun(status: ManualRunStatus) {
        val appContext = context ?: return
        val repository = appContext.appContainer.dataRepository
        ManualRunStatusStore.get(appContext).clear(status.taskId)
        staleRunStatus = null
        val generation = ++reviewGeneration
        lifecycleScope.launch {
            val current = repository.getTask(status.taskId)
            if (generation != reviewGeneration) return@launch
            if (current != null) {
                beginReview(current)
            } else {
                Toasty
                    .info(
                        appContext,
                        appContext.getString(R.string.first_transfer_review_deleted),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            }
        }
    }

    private fun approvalValidationErrorRes(error: ApprovalValidationError?): Int? =
        when (error) {
            null -> {
                null
            }

            ApprovalValidationError.MISSING_FILTER -> {
                R.string.first_transfer_validation_missing_filter
            }

            ApprovalValidationError.REMOTE_PATH_RESELECTION_REQUIRED -> {
                R.string.task_data_validation_error_reselect_remote_path
            }

            ApprovalValidationError.INVALID_REMOTE_TARGET -> {
                R.string.first_transfer_validation_invalid_remote_path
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
                        val review = firstTransferUi(task)
                        val approvalError = approvalValidationErrorRes(reviewValidationError)
                        FirstTransferReviewDialog(
                            review =
                                if (approvalError != null && review.validationErrorRes == null) {
                                    review.copy(validationErrorRes = approvalError)
                                } else {
                                    review
                                },
                            startFailed = startFailed,
                            staleMessageRes = reviewStaleMessageRes,
                            onDismiss = { clearReview() },
                            onConfirm = { confirmReview() },
                            onReviewAgain = { reopenReviewFromCurrentTask(task.id) },
                            onEdit = {
                                clearReview()
                                openTaskEditor(task.id)
                            },
                        )
                    }
                    staleRunStatus?.takeIf { reviewTask == null }?.let { status ->
                        val deleted =
                            ApprovalChange.TASK_DELETED.name in status.changedFields
                        ManualTransferStaleDialog(
                            messageRes =
                                if (deleted) {
                                    R.string.first_transfer_review_deleted
                                } else {
                                    R.string.first_transfer_review_stale
                                },
                            onDismiss = { clearStaleRunStatus(status.taskId) },
                            onReviewAgain = { reviewAgainFromStaleRun(status) },
                            onEdit = {
                                clearStaleRunStatus(status.taskId)
                                openTaskEditor(status.taskId)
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
                }
            }
        }
        val statusStore = ManualRunStatusStore.get(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                statusStore.statuses.collect { statuses ->
                    staleRunStatus =
                        statuses.values
                            .filter {
                                it.phase == ManualRunPhase.TERMINAL &&
                                    it.outcome == ManualRunOutcome.STALE_APPROVAL
                            }.maxByOrNull { it.updatedAt }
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
