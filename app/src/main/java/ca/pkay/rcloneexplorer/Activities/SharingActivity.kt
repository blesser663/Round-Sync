package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Menu
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Fragments.ShareFragment
import ca.pkay.rcloneexplorer.Fragments.ShareRemotesFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.rclone.RemoteCatalogResult
import ca.pkay.rcloneexplorer.shell.ShellActionItem
import ca.pkay.rcloneexplorer.shell.applyShellContentInsetsWithIme
import ca.pkay.rcloneexplorer.ui.HostTopAppBar
import ca.pkay.rcloneexplorer.ui.HostTopBarMenu
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import ca.pkay.rcloneexplorer.workmanager.SharedUploadStaging
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.ArrayList

@Suppress("LargeClass")
class SharingActivity :
    AppCompatActivity(),
    ShareRemotesFragment.OnRemoteClickListener,
    ShareFragment.OnShareDestinationSelected {
    companion object {
        private const val TAG = "SharingActivity"
        private const val LOADING_DIALOG_TAG = "loading dialog"
        private const val STATE_UPLOAD_NAMES =
            "ca.pkay.rcexplorer.SharingActivity.UPLOAD_NAMES"
        private const val STATE_PREFLIGHT_READY =
            "ca.pkay.rcexplorer.SharingActivity.PREFLIGHT_READY"
    }

    private sealed interface SharePreflightResult {
        data object Ready : SharePreflightResult

        data object NotConfigured : SharePreflightResult

        data object Failure : SharePreflightResult
    }

    private lateinit var toolbar: Toolbar
    private var hostTitle by mutableStateOf("")
    private var hostActions by mutableStateOf<List<ShellActionItem>>(emptyList())
    private var loadingVisible by mutableStateOf(false)

    private var fragment: Fragment? = null
    private var uploadList = ArrayList<String>()
    private var uploadNames = ArrayList<String>()
    private val stagedLock = Any()
    private val stagedPaths = LinkedHashSet<String>()

    @Volatile
    private var isDataReady = false
    private var copyJob: Job? = null
    private var uploadJob: Job? = null
    private var preflightJob: Job? = null
    private var preflightGeneration = 0L
    private var preflightReady = false
    private var pendingPreflightResult: SharePreflightResult? = null
    private var pendingUploadResume = false
    private var pendingUploadRemote: RemoteItem? = null
    private var pendingUploadPath: String? = null
    private var pendingUploadRootMode = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hostTitle = title?.toString().orEmpty()
        setContentView(createContentView())
        setSupportActionBar(toolbar)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val currentFragment = currentFragment()
                    if (currentFragment is ShareFragment && currentFragment.onBackButtonPressed()) {
                        return
                    }
                    stopUnqueuedWork()
                    uploadList.clear()
                    uploadNames.clear()
                    isDataReady = true
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            },
        )

        val rclone = appContainer.rclone
        restoreUploadState(savedInstanceState)
        if (!handleShareIntent()) return

        if (!rclone.isConfigFileCreated()) {
            showNotConfiguredDialog()
        } else if (savedInstanceState?.getBoolean(STATE_PREFLIGHT_READY, false) == true) {
            preflightReady = true
            setSharingLoading(false)
            restoreOrStartRemotesFragment()
            resumePendingUploadIfAllowed()
        } else {
            startPreflight(rclone)
        }
    }

    private fun createContentView(): View {
        val root = FrameLayout(this)
        val column =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
            }
        column.addView(createTopBar())
        column.addView(createContent())
        toolbar = createHiddenToolbar()
        root.addView(column)
        root.addView(toolbar)
        return root
    }

    private fun createTopBar(): ComposeView =
        ComposeView(this).apply {
            layoutParams =
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncHostTheme(
                    darkTheme = ActivityHelper.isDarkTheme(this@SharingActivity),
                ) {
                    HostTopAppBar(
                        title = hostTitle,
                        onBack = { onBackPressedDispatcher.onBackPressed() },
                        menu =
                            HostTopBarMenu(
                                items = hostActions,
                                onSelected = ::onHostTopBarAction,
                            ),
                    )
                }
            }
        }

    private fun createContent(): FrameLayout {
        val content =
            FrameLayout(this).apply {
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        0,
                        1f,
                    )
            }
        val fragmentContainer =
            FrameLayout(this).apply {
                id = R.id.flFragment
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
            }
        content.addView(fragmentContainer)
        content.addView(createLoadingView())
        applyShellContentInsetsWithIme(content)
        return content
    }

    private fun createLoadingView(): ComposeView =
        ComposeView(this).apply {
            id = R.id.sharing_loading
            visibility = View.GONE
            layoutParams =
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                )
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncHostTheme(
                    darkTheme = ActivityHelper.isDarkTheme(this@SharingActivity),
                ) {
                    // Keep the indeterminate progress animation out of the composition while hidden.
                    if (loadingVisible) {
                        RoundSyncLoadingState(label = stringResource(R.string.loading))
                    }
                }
            }
        }

    private fun createHiddenToolbar(): Toolbar =
        Toolbar(this).apply {
            id = R.id.toolbar
            visibility = View.GONE
            layoutParams =
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                )
        }

    override fun onCreatePanelMenu(
        featureId: Int,
        menu: Menu,
    ): Boolean {
        val created = super.onCreatePanelMenu(featureId, menu)
        if (featureId == Window.FEATURE_OPTIONS_PANEL) {
            syncHostActions(menu)
        }
        return created
    }

    override fun onPreparePanel(
        featureId: Int,
        view: View?,
        menu: Menu,
    ): Boolean {
        val prepared = super.onPreparePanel(featureId, view, menu)
        if (featureId == Window.FEATURE_OPTIONS_PANEL) {
            syncHostActions(menu)
        }
        return prepared
    }

    private fun syncHostActions(menu: Menu) {
        hostActions =
            (0 until menu.size()).mapNotNull { index ->
                val item = menu.getItem(index)
                if (!item.isVisible || item.hasSubMenu()) return@mapNotNull null
                val title = item.title?.toString().orEmpty()
                if (title.isEmpty() && item.icon == null) return@mapNotNull null
                val iconRes =
                    when (item.itemId) {
                        R.id.action_search -> R.drawable.ic_search
                        R.id.action_sort -> R.drawable.ic_sort
                        R.id.action_new_folder -> R.drawable.ic_create_new_folder
                        else -> null
                    }
                ShellActionItem(
                    itemId = item.itemId,
                    title = title,
                    iconRes = iconRes,
                    primary = iconRes != null,
                )
            }
    }

    private fun onHostTopBarAction(itemId: Int) {
        val item = toolbar.menu.findItem(itemId) ?: return
        onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, item)
    }

    override fun setTitle(title: CharSequence?) {
        super.setTitle(title)
        hostTitle = title?.toString().orEmpty()
    }

    override fun setTitle(titleRes: Int) {
        super.setTitle(titleRes)
        hostTitle = getString(titleRes)
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    override fun onStart() {
        super.onStart()
        deliverPendingPreflightResult()
        if (pendingUploadResume) resumePendingUploadIfAllowed()
    }

    override fun onResume() {
        super.onResume()
        deliverPendingPreflightResult()
        if (pendingUploadResume) resumePendingUploadIfAllowed()
    }

    private fun canDeliverLifecycleResult(): Boolean =
        !isFinishing &&
            !isDestroyed &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            !supportFragmentManager.isStateSaved

    private fun deliverPendingPreflightResult() {
        val result = pendingPreflightResult ?: return
        if (!canDeliverLifecycleResult()) return
        pendingPreflightResult = null
        setSharingLoading(false)
        applyPreflightResult(result)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun startPreflight(rclone: Rclone) {
        preflightJob?.cancel()
        preflightReady = false
        pendingPreflightResult = null
        pendingUploadResume = false
        val generation = ++preflightGeneration
        setSharingLoading(true)
        preflightJob =
            lifecycleScope.launch {
                val result =
                    try {
                        loadPreflight(rclone)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        FLog.e(TAG, "Unable to check share configuration", e)
                        SharePreflightResult.Failure
                    }
                if (generation != preflightGeneration || isFinishing || isDestroyed) return@launch
                preflightJob = null
                pendingPreflightResult = result
                deliverPendingPreflightResult()
            }
    }

    private suspend fun loadPreflight(rclone: Rclone): SharePreflightResult =
        withContext(Dispatchers.IO) {
            if (!rclone.isConfigFileCreated()) {
                return@withContext SharePreflightResult.NotConfigured
            }
            if (rclone.isConfigEncryptedCancellable()) {
                return@withContext SharePreflightResult.NotConfigured
            }
            when (val catalog = rclone.loadRemotesCancellable()) {
                is RemoteCatalogResult.Success -> {
                    if (catalog.remotes.isEmpty()) {
                        SharePreflightResult.NotConfigured
                    } else {
                        SharePreflightResult.Ready
                    }
                }

                is RemoteCatalogResult.Failure -> {
                    FLog.w(TAG, "Share preflight could not load remotes: ${catalog.reason}")
                    SharePreflightResult.Failure
                }
            }
        }

    private fun applyPreflightResult(result: SharePreflightResult) {
        when (result) {
            SharePreflightResult.Ready -> {
                preflightReady = true
                restoreOrStartRemotesFragment()
                resumePendingUploadIfAllowed()
            }

            SharePreflightResult.NotConfigured -> {
                preflightReady = false
                showNotConfiguredDialog()
            }

            SharePreflightResult.Failure -> {
                preflightReady = false
                showPreflightFailureDialog()
            }
        }
    }

    private fun restoreOrStartRemotesFragment() {
        val existing = supportFragmentManager.findFragmentById(R.id.flFragment)
        if (existing == null) {
            startRemotesFragment()
        } else {
            fragment = existing
        }
    }

    private fun setSharingLoading(loading: Boolean) {
        loadingVisible = loading
        findViewById<View>(R.id.sharing_loading)?.visibility =
            if (loading) View.VISIBLE else View.GONE
    }

    private fun showNotConfiguredDialog() {
        AlertDialog
            .Builder(this)
            .setTitle(R.string.app_not_configured)
            .setMessage(R.string.open_app_to_configure)
            .setPositiveButton(R.string.ok) { _, _ -> finish() }
            .show()
    }

    private fun showPreflightFailureDialog() {
        AlertDialog
            .Builder(this)
            .setTitle(R.string.error_getting_remotes)
            .setMessage(R.string.error_getting_config)
            .setPositiveButton(R.string.retry_failed_sync) { _, _ ->
                startPreflight(appContainer.rclone)
            }.setNegativeButton(R.string.cancel) { _, _ -> finish() }
            .show()
    }

    private fun restoreUploadState(savedInstanceState: Bundle?) {
        val restored = SharingUploadStateStore.restore(savedInstanceState)
        uploadList = ArrayList(restored.uploadList)
        val restoredNames = savedInstanceState?.getStringArrayList(STATE_UPLOAD_NAMES)
        uploadNames =
            ArrayList(
                uploadList.indices.map { index ->
                    restoredNames
                        ?.getOrNull(index)
                        ?.takeIf { it.isNotEmpty() }
                        ?: File(uploadList[index]).name
                },
            )
        synchronized(stagedLock) {
            stagedPaths.clear()
            uploadList.forEach { stagedPaths.add(it) }
        }
        uploadList.forEach { SharedUploadStaging.markActive(this, File(it)) }
        isDataReady = restored.isDataReady
        pendingUploadRemote = restored.pendingRemote
        pendingUploadPath = restored.pendingTargetPath
        pendingUploadRootMode = restored.pendingTargetRootMode
    }

    private fun handleShareIntent(): Boolean {
        val shareIntent = intent
        val action = shareIntent.action
        val type = shareIntent.type
        if (Intent.ACTION_SEND == action && type != null) {
            if (!isDataReady) {
                copyFile(shareIntent)
            }
        } else if (Intent.ACTION_SEND_MULTIPLE == action && type != null) {
            if (!isDataReady) {
                copyFiles(shareIntent)
            }
        } else {
            finish()
            return false
        }
        return true
    }

    private fun currentFragment(): Fragment? = supportFragmentManager.findFragmentById(R.id.flFragment) ?: fragment

    private fun startRemotesFragment() {
        val remotesFragment = ShareRemotesFragment.newInstance()
        fragment = remotesFragment
        val fragmentManager = supportFragmentManager

        for (i in 0 until fragmentManager.backStackEntryCount) {
            fragmentManager.popBackStack()
        }

        fragmentManager.beginTransaction().replace(R.id.flFragment, remotesFragment).commitAllowingStateLoss()
    }

    override fun onRemoteClick(remote: RemoteItem) {
        startRemote(remote)
    }

    private fun startRemote(remoteItem: RemoteItem) {
        val shareFragment = ShareFragment.newInstance(remoteItem)
        fragment = shareFragment
        val transaction = supportFragmentManager.beginTransaction()
        transaction.replace(R.id.flFragment, shareFragment)
        transaction.addToBackStack(null)
        transaction.commit()
    }

    override fun onShareDestinationSelected(
        remote: RemoteItem,
        path: String?,
    ) {
        onShareDestinationSelected(remote, path, false)
    }

    override fun onShareDestinationSelected(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
    ) {
        uploadJob?.cancel()
        val targetPath = path ?: return
        pendingUploadRemote = remote
        pendingUploadPath = targetPath
        pendingUploadRootMode = startAtRoot
        startUpload(remote, targetPath, startAtRoot)
    }

    private fun resumePendingUploadIfAllowed() {
        if (!canDeliverLifecycleResult()) {
            pendingUploadResume = true
            return
        }
        pendingUploadResume = false
        resumePendingUpload()
    }

    private fun resumePendingUpload() {
        val remote = pendingUploadRemote
        val path = pendingUploadPath
        if (remote != null && path != null) {
            startUpload(remote, path, pendingUploadRootMode)
        } else {
            val restoredDialog =
                supportFragmentManager.findFragmentByTag(LOADING_DIALOG_TAG) as? DialogFragment
            dismissLoadingDialog(restoredDialog)
        }
    }

    private fun startUpload(
        remote: RemoteItem,
        targetPath: String,
        startAtRoot: Boolean,
    ) {
        uploadJob?.cancel()
        val restoredDialog =
            supportFragmentManager.findFragmentByTag(LOADING_DIALOG_TAG) as? LoadingDialog
        val dialog =
            restoredDialog?.apply {
                setOnNegativeListener { cancelPendingUpload() }
            } ?: LoadingDialog()
                .setTitle(R.string.loading)
                .setNegativeButton(R.string.cancel)
                .setOnNegativeListener { cancelPendingUpload() }
        uploadJob =
            lifecycleScope.launch {
                yield()
                if (isFinishing || isDestroyed) return@launch
                if (!canDeliverLifecycleResult()) {
                    uploadJob = null
                    pendingUploadResume = true
                    return@launch
                }
                showLoadingDialogIfAllowed(dialog)
                try {
                    while (!isDataReady) {
                        delay(100)
                    }
                    val queueFailed = queueUploads(remote, targetPath, startAtRoot)
                    pendingUploadRemote = null
                    pendingUploadPath = null
                    pendingUploadRootMode = false
                    uploadJob = null
                    if (queueFailed) {
                        uploadList.clear()
                        uploadNames.clear()
                        isDataReady = true
                        discardUnqueuedStagedFiles()
                    }
                    finish()
                } finally {
                    dismissLoadingDialog(dialog)
                }
            }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun queueUploads(
        remote: RemoteItem,
        targetPath: String,
        startAtRoot: Boolean,
    ): Boolean {
        val queuedFiles = buildUploadQueue()
        var queueFailed = false
        for ((uploadFile, uploadName) in queuedFiles) {
            // Claim before enqueueing so finish/cancel/destroy cannot delete a
            // staged file that a worker now owns.
            if (!claimStagedForQueue(uploadFile)) {
                queueFailed = true
                break
            }
            try {
                EphemeralTaskManager.queueUpload(
                    this,
                    remote,
                    uploadFile,
                    targetPath,
                    uploadName,
                    sharedStaging = true,
                    startAtRoot = startAtRoot,
                )
            } catch (e: Exception) {
                trackStagedFile(File(uploadFile))
                FLog.e(TAG, "Unable to queue shared upload", e)
                queueFailed = true
                break
            }
        }
        return queueFailed
    }

    private fun buildUploadQueue(): List<Pair<String, String>> {
        val queuedFiles = ArrayList<Pair<String, String>>(uploadList.size)
        for (index in uploadList.indices) {
            val uploadFile = uploadList[index]
            val uploadName = uploadNames.getOrNull(index) ?: File(uploadFile).name
            queuedFiles.add(uploadFile to uploadName)
        }
        return queuedFiles
    }

    private fun showLoadingDialogIfAllowed(dialog: LoadingDialog) {
        if (!dialog.isAdded && !supportFragmentManager.isStateSaved) {
            dialog.show(supportFragmentManager, LOADING_DIALOG_TAG)
        }
    }

    private fun dismissLoadingDialog(dialog: DialogFragment?) {
        if (dialog == null) return
        if (dialog.isAdded || dialog.isStateSaved) {
            Dialogs.dismissSilently(dialog)
        } else {
            // DialogFragment.show() commits asynchronously; cancel a pending show when the
            // upload finishes or is cancelled before the fragment attaches.
            dialog.dismissAllowingStateLoss()
        }
    }

    private fun cancelPendingUpload() {
        stopUnqueuedWork()
        uploadList.clear()
        uploadNames.clear()
        isDataReady = true
        val dialog =
            supportFragmentManager.findFragmentByTag(LOADING_DIALOG_TAG) as? DialogFragment
        dismissLoadingDialog(dialog)
    }

    private fun trackStagedFile(file: File) {
        synchronized(stagedLock) { stagedPaths.add(file.absolutePath) }
        SharedUploadStaging.markActive(this, file)
    }

    private fun claimStagedForQueue(path: String): Boolean = synchronized(stagedLock) { stagedPaths.remove(path) }

    private fun discardUnqueuedStagedFiles() {
        val files =
            synchronized(stagedLock) {
                val snapshot = stagedPaths.toList()
                stagedPaths.clear()
                snapshot
            }
        files.forEach { path ->
            val file = File(path)
            if (!SharedUploadStaging.deleteOwned(this, file)) {
                SharedUploadStaging.deleteLegacyStaged(this, file)
            }
            SharedUploadStaging.markInactive(this, file)
        }
    }

    private fun stopUnqueuedWork() {
        copyJob?.cancel()
        copyJob = null
        uploadJob?.cancel()
        uploadJob = null
        pendingUploadRemote = null
        pendingUploadPath = null
        pendingUploadResume = false
        pendingUploadRootMode = false
        discardUnqueuedStagedFiles()
    }

    override fun finish() {
        if (!isChangingConfigurations) {
            stopUnqueuedWork()
        }
        super.finish()
    }

    override fun onDestroy() {
        preflightJob?.cancel()
        preflightJob = null
        preflightGeneration += 1
        pendingPreflightResult = null
        pendingUploadResume = false
        if (!isChangingConfigurations) {
            stopUnqueuedWork()
        }
        super.onDestroy()
    }

    private fun copyFile(intent: Intent) {
        val uri: Uri? = intent.getParcelableExtra(Intent.EXTRA_STREAM)
        if (uri == null) {
            finish()
            return
        }
        copyUris(listOf(uri))
    }

    private fun copyFiles(intent: Intent) {
        val uris: ArrayList<Uri>? = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
        if (uris == null) {
            finish()
            return
        }
        copyUris(uris)
    }

    private data class StagedCopy(
        val path: String,
        val name: String,
    )

    private data class CopyResult(
        val success: Boolean,
        val files: List<StagedCopy>,
    )

    private fun copyUris(uris: List<Uri>) {
        copyJob?.cancel()
        copyJob = null
        uploadList.clear()
        uploadNames.clear()
        isDataReady = false
        val job =
            lifecycleScope.launch(start = CoroutineStart.LAZY) {
                try {
                    val result = withContext(Dispatchers.IO) { copyToCache(uris) }
                    currentCoroutineContext().ensureActive()
                    if (!result.success) {
                        pendingUploadRemote = null
                        pendingUploadPath = null
                        pendingUploadRootMode = false
                        uploadJob?.cancel()
                        uploadJob = null
                        uploadList.clear()
                        uploadNames.clear()
                        discardUnqueuedStagedFiles()
                        isDataReady = true
                        copyJob = null
                        Toasty
                            .error(
                                this@SharingActivity,
                                getString(R.string.error_retrieving_files),
                                Toast.LENGTH_LONG,
                                true,
                            ).show()
                        finish()
                        return@launch
                    }
                    for (file in result.files) {
                        uploadList.add(file.path)
                        uploadNames.add(file.name)
                    }
                    isDataReady = true
                } catch (e: CancellationException) {
                    discardUnqueuedStagedFiles()
                    throw e
                } finally {
                    if (copyJob === currentCoroutineContext()[Job]) copyJob = null
                }
            }
        copyJob = job
        job.start()
    }

    @Suppress("TooGenericExceptionCaught", "ReturnCount", "ThrowsCount")
    private suspend fun copyToCache(uris: List<Uri>): CopyResult {
        val stagedFiles = ArrayList<File>()
        val staged = ArrayList<StagedCopy>()
        try {
            val requested = ArrayList<Pair<Uri, String>>(uris.size)
            for (uri in uris) {
                currentCoroutineContext().ensureActive()
                val displayName =
                    resolveDisplayName(uri) ?: throw IOException("Unable to resolve shared file")
                requested.add(uri to displayName)
            }
            val destinationNames =
                requested.map { (_, displayName) ->
                    SharedUploadStaging.sanitizeDisplayName(displayName)
                }
            // Reject a whole batch atomically when two inputs would target the same
            // remote file name; otherwise the final content would depend on queue order.
            if (destinationNames.size != destinationNames.toSet().size) {
                FLog.w(TAG, "Rejecting shared upload batch with colliding destination names")
                return CopyResult(false, emptyList())
            }
            for (index in requested.indices) {
                currentCoroutineContext().ensureActive()
                val (uri, _) = requested[index]
                val destinationName = destinationNames[index]
                val outFile = SharedUploadStaging.createStagingFile(this, destinationName)
                if (outFile == null) {
                    FLog.w(TAG, "Unable to create shared upload staging file")
                    throw IOException("Unable to create staging file")
                }
                trackStagedFile(outFile)
                stagedFiles.add(outFile)
                if (!copyUriToFile(uri, outFile)) {
                    throw IOException("Unable to copy shared file")
                }
                currentCoroutineContext().ensureActive()
                staged.add(StagedCopy(outFile.absolutePath, destinationName))
            }
            return CopyResult(true, staged)
        } catch (e: CancellationException) {
            cleanupStagedFiles(stagedFiles)
            throw e
        } catch (e: Exception) {
            FLog.e(TAG, "Copy error: ", e)
            cleanupStagedFiles(stagedFiles)
            return CopyResult(false, emptyList())
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == null || uri.path == null) {
            FLog.w(TAG, "Can't copy invalid shared uri")
            return null
        }
        return try {
            resolveName(uri)
        } catch (e: SecurityException) {
            FLog.e(TAG, "Copy permission error: ", e)
            null
        }
    }

    private fun cleanupStagedFiles(files: List<File>) {
        files.forEach { file ->
            synchronized(stagedLock) { stagedPaths.remove(file.absolutePath) }
            if (!SharedUploadStaging.deleteOwned(this, file)) {
                SharedUploadStaging.deleteLegacyStaged(this, file)
            }
            SharedUploadStaging.markInactive(this, file)
        }
    }

    private suspend fun copyUriToFile(
        uri: Uri,
        outFile: File,
    ): Boolean =
        try {
            val input = contentResolver.openInputStream(uri) ?: return false
            input.use { stream ->
                writeCacheFile(stream, outFile)
            }
            true
        } catch (e: IOException) {
            FLog.e(TAG, "Copy error: ", e)
            false
        } catch (e: SecurityException) {
            FLog.e(TAG, "Copy permission error: ", e)
            false
        }

    private suspend fun writeCacheFile(
        input: InputStream,
        outFile: File,
    ) {
        currentCoroutineContext().ensureActive()
        FileOutputStream(outFile).use { output ->
            val buf = ByteArray(4096)
            var len = input.read(buf)
            while (len > 0) {
                currentCoroutineContext().ensureActive()
                output.write(buf, 0, len)
                len = input.read(buf)
            }
            output.flush()
        }
    }

    private fun resolveName(uri: Uri): String {
        val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
        contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) {
                    val name = cursor.getString(index)
                    if (null != name) {
                        return name
                    }
                }
            }
        }
        val segments = uri.pathSegments
        if (segments.size >= 1) {
            return segments[segments.size - 1]
        }
        return "unnamed"
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Persist active ownership so stale cleanup cannot reclaim staged files
        // while this saved-state share is waiting to be restored and queued.
        uploadList.forEach { SharedUploadStaging.markActive(this, File(it)) }
        SharingUploadStateStore.save(
            outState,
            SharingUploadState(
                uploadList = uploadList.toList(),
                isDataReady = isDataReady,
                pendingRemote = pendingUploadRemote,
                pendingTargetPath = pendingUploadPath,
                pendingTargetRootMode = pendingUploadRootMode,
            ),
        )
        outState.putStringArrayList(STATE_UPLOAD_NAMES, ArrayList(uploadNames))
        outState.putBoolean(STATE_PREFLIGHT_READY, preflightReady)
    }
}
