package ca.pkay.rcloneexplorer.ui.explorer

import android.content.Context
import android.content.Intent
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.file.FileOpenCoordinator
import ca.pkay.rcloneexplorer.ui.ExplorerOpenMode
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import java.io.File
import java.util.concurrent.atomic.AtomicReference

internal data class ExplorerLoadingDialogSpec(
    val titleRes: Int,
    val negativeButtonRes: Int? = null,
)

internal interface ExplorerLoadingDialogHandle {
    fun setNegativeListener(action: () -> Unit)

    fun show()

    fun dismiss()
}

internal data class ExplorerFileOpenPlan(
    val stream: Boolean,
    val openAs: Int,
)

internal fun explorerFileOpenPlan(
    mode: ExplorerOpenMode,
    mimeType: String,
): ExplorerFileOpenPlan =
    when (mode) {
        ExplorerOpenMode.DEFAULT -> {
            val stream = mimeType.startsWith("video/") || mimeType.startsWith("audio/")
            ExplorerFileOpenPlan(stream = stream, openAs = OPEN_AS_DEFAULT)
        }

        ExplorerOpenMode.TEXT -> {
            ExplorerFileOpenPlan(stream = false, openAs = FileOpenCoordinator.OPEN_AS_TEXT)
        }

        ExplorerOpenMode.IMAGE -> {
            ExplorerFileOpenPlan(stream = false, openAs = FileOpenCoordinator.OPEN_AS_IMAGE)
        }

        ExplorerOpenMode.AUDIO -> {
            ExplorerFileOpenPlan(stream = true, openAs = FileOpenCoordinator.OPEN_AS_AUDIO)
        }

        ExplorerOpenMode.VIDEO -> {
            ExplorerFileOpenPlan(stream = true, openAs = FileOpenCoordinator.OPEN_AS_VIDEO)
        }
    }

internal data class ExplorerFileOpenEnvironment(
    val context: Context,
    val rclone: Rclone,
    val remote: RemoteItem,
)

internal interface ExplorerFileOpenOperations {
    suspend fun downloadToCache(
        environment: ExplorerFileOpenEnvironment,
        fileItem: FileItem,
        onProcess: (Process?) -> Unit,
        isCancelled: () -> Boolean,
    ): File?

    fun createOpenIntent(
        environment: ExplorerFileOpenEnvironment,
        file: File,
        mimeType: String,
        openAs: Int,
    ): Intent

    suspend fun startStream(
        environment: ExplorerFileOpenEnvironment,
        fileItem: FileItem,
        openAs: Int,
        onServeIntent: (Intent) -> Unit,
    ): Intent?
}

internal class RcloneFileOpenOperations(
    private val createCoordinator: (Context, Rclone) -> FileOpenCoordinator = { context, rclone ->
        FileOpenCoordinator(context, rclone)
    },
) : ExplorerFileOpenOperations {
    override suspend fun downloadToCache(
        environment: ExplorerFileOpenEnvironment,
        fileItem: FileItem,
        onProcess: (Process?) -> Unit,
        isCancelled: () -> Boolean,
    ): File? =
        createCoordinator(environment.context, environment.rclone).downloadToCache(
            remote = environment.remote,
            fileItem = fileItem,
            onProcess = onProcess,
            isCancelled = isCancelled,
        )

    override fun createOpenIntent(
        environment: ExplorerFileOpenEnvironment,
        file: File,
        mimeType: String,
        openAs: Int,
    ): Intent =
        createCoordinator(environment.context, environment.rclone)
            .createOpenIntent(file, mimeType, openAs)

    override suspend fun startStream(
        environment: ExplorerFileOpenEnvironment,
        fileItem: FileItem,
        openAs: Int,
        onServeIntent: (Intent) -> Unit,
    ): Intent? =
        createCoordinator(environment.context, environment.rclone).startStream(
            remote = environment.remote,
            fileItem = fileItem,
            openAs = openAs,
            onServeIntent = onServeIntent,
        )
}

/**
 * Owns the explorer's file open pipeline: mode routing, cancellable downloads,
 * streaming service startup/probing and intent launching. Platform UI effects are
 * supplied by the host so lifecycle and cancellation behavior stay testable.
 */
@Suppress("LongParameterList", "ReturnCount")
internal class ExplorerFileOpenCoordinator(
    private val contextProvider: () -> Context?,
    private val remoteProvider: () -> RemoteItem?,
    private val rcloneProvider: () -> Rclone?,
    private val isRunningProvider: () -> Boolean,
    private val launchInViewScope: (suspend () -> Unit) -> Job,
    private val createLoadingDialog: (ExplorerLoadingDialogSpec) -> ExplorerLoadingDialogHandle,
    private val launchStreamIntent: (Intent) -> Unit,
    private val showStreamingFailed: (Context) -> Unit,
    private val launchOpenIntent: (Context, Intent) -> Unit = { context, intent ->
        ActivityHelper.tryStartActivity(context, intent)
    },
    private val stopStreamingService: (Context, Intent) -> Unit = { context, intent ->
        context.stopService(intent)
    },
    private val operations: ExplorerFileOpenOperations = RcloneFileOpenOperations(),
) {
    fun openFile(
        fileItem: FileItem,
        mode: ExplorerOpenMode,
    ) {
        val plan = explorerFileOpenPlan(mode, fileItem.mimeType)
        if (plan.stream) {
            streamFile(fileItem, plan.openAs)
        } else {
            downloadAndOpen(fileItem, plan.openAs)
        }
    }

    private fun downloadAndOpen(
        fileItem: FileItem,
        openAs: Int,
    ) {
        val context =
            contextProvider()
                ?: run {
                    FLog.e(TAG, "downloadAndOpen: could not start download, context is invalid")
                    return
                }
        val remote = remoteProvider() ?: return
        val rclone = rcloneProvider() ?: return
        val environment = ExplorerFileOpenEnvironment(context, rclone, remote)
        val dialog =
            createLoadingDialog(
                ExplorerLoadingDialogSpec(
                    titleRes = R.string.loading_file,
                    negativeButtonRes = R.string.cancel,
                ),
            )
        val processRef = AtomicReference<Process?>()
        var job: Job? = null
        job =
            launchInViewScope {
                val file = downloadForOpen(environment, fileItem, dialog, processRef)
                dialog.dismiss()
                if (file == null) return@launchInViewScope
                val currentContext =
                    contextProvider()
                        ?: run {
                            FLog.e(
                                TAG,
                                "Cannot provide file %s using dead context",
                                file.absolutePath,
                            )
                            return@launchInViewScope
                        }
                val intent =
                    operations.createOpenIntent(
                        environment = ExplorerFileOpenEnvironment(currentContext, rclone, remote),
                        file = file,
                        mimeType = fileItem.mimeType,
                        openAs = openAs,
                    )
                launchOpenIntent(currentContext, intent)
            }
        dialog.setNegativeListener {
            processRef.get()?.destroy()
            job?.cancel()
        }
        dialog.show()
    }

    private suspend fun downloadForOpen(
        environment: ExplorerFileOpenEnvironment,
        fileItem: FileItem,
        dialog: ExplorerLoadingDialogHandle,
        processRef: AtomicReference<Process?>,
    ): File? =
        try {
            operations.downloadToCache(
                environment = environment,
                fileItem = fileItem,
                onProcess = { processRef.set(it) },
                isCancelled = { false },
            )
        } catch (e: CancellationException) {
            dialog.dismiss()
            throw e
        }

    private fun streamFile(
        fileItem: FileItem,
        openAs: Int,
    ) {
        val context =
            contextProvider()
                ?: run {
                    FLog.w(STREAM_TASK_TAG, "streamFile: could not start stream, context is invalid")
                    return
                }
        val remote = remoteProvider() ?: return
        val rclone = rcloneProvider() ?: return
        val environment = ExplorerFileOpenEnvironment(context, rclone, remote)
        val dialog = createLoadingDialog(ExplorerLoadingDialogSpec(titleRes = R.string.loading))
        val serveRef = AtomicReference<Intent?>()
        dialog.show()
        launchInViewScope {
            val viewIntent =
                try {
                    operations.startStream(
                        environment = environment,
                        fileItem = fileItem,
                        openAs = openAs,
                        onServeIntent = { serveRef.set(it) },
                    )
                } catch (e: CancellationException) {
                    serveRef.get()?.let { stopStreamingService(context, it) }
                    dialog.dismiss()
                    throw e
                }
            dialog.dismiss()
            handleStreamResult(context, viewIntent, serveRef)
        }
    }

    private fun handleStreamResult(
        context: Context,
        viewIntent: Intent?,
        serveRef: AtomicReference<Intent?>,
    ) {
        if (!isRunningProvider()) {
            FLog.w(
                STREAM_TASK_TAG,
                "Streaming failed: user navigated away before stream could load",
            )
            serveRef.get()?.let { stopStreamingService(context, it) }
            return
        }
        if (viewIntent != null) {
            launchStreamIntent(viewIntent)
        } else {
            val currentContext = contextProvider() ?: return
            showStreamingFailed(currentContext)
            serveRef.get()?.let { stopStreamingService(context, it) }
        }
    }

    companion object {
        private const val TAG = "FileExplorerFragment"
        private const val STREAM_TASK_TAG = "StreamTask"
        private const val OPEN_AS_DEFAULT = -1
    }
}
