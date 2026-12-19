package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.view.Menu
import android.view.View
import android.view.Window
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.Fragments.ShareFragment
import ca.pkay.rcloneexplorer.Fragments.ShareRemotesFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.sharing.ContentResolverShareSource
import ca.pkay.rcloneexplorer.sharing.ContextShareStagingStorage
import ca.pkay.rcloneexplorer.sharing.FragmentShareUploadProgressPresenter
import ca.pkay.rcloneexplorer.sharing.ShareCopyCoordinator
import ca.pkay.rcloneexplorer.sharing.ShareCopyOperations
import ca.pkay.rcloneexplorer.sharing.ShareDestinationSummary
import ca.pkay.rcloneexplorer.sharing.ShareFailure
import ca.pkay.rcloneexplorer.sharing.ShareFileStager
import ca.pkay.rcloneexplorer.sharing.SharePreflightCheck
import ca.pkay.rcloneexplorer.sharing.SharePreflightController
import ca.pkay.rcloneexplorer.sharing.SharePreflightOperations
import ca.pkay.rcloneexplorer.sharing.ShareStagingProgress
import ca.pkay.rcloneexplorer.sharing.ShareUploadEnqueuer
import ca.pkay.rcloneexplorer.sharing.ShareUploadOperations
import ca.pkay.rcloneexplorer.sharing.SharingHostChrome
import ca.pkay.rcloneexplorer.sharing.SharingSession
import ca.pkay.rcloneexplorer.sharing.SharingStateKeys
import ca.pkay.rcloneexplorer.sharing.SharingStatusStateStore
import ca.pkay.rcloneexplorer.sharing.SharingStatusUiState
import ca.pkay.rcloneexplorer.sharing.SharingUploadCoordinator
import ca.pkay.rcloneexplorer.sharing.StagedFileRegistry
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager

class SharingActivity :
    AppCompatActivity(),
    ShareRemotesFragment.OnRemoteClickListener,
    ShareFragment.OnShareDestinationSelected {
    private lateinit var chrome: SharingHostChrome
    private lateinit var session: SharingSession
    private lateinit var stagedFiles: StagedFileRegistry
    private lateinit var copyCoordinator: ShareCopyCoordinator
    private lateinit var uploadCoordinator: SharingUploadCoordinator
    private lateinit var preflightController: SharePreflightController
    private var fragment: Fragment? = null
    private var sharingStatus = SharingStatusUiState()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        chrome =
            SharingHostChrome(
                activity = this,
                onBack = { onBackPressedDispatcher.onBackPressed() },
                onMenuAction = { item -> onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, item) },
                onCancelStatus = ::cancelPendingShare,
                onCloseError = ::closeSharingError,
                onRetryPreflight = ::retryPreflight,
            )
        chrome.updateTitle(title?.toString().orEmpty())
        setContentView(chrome.createContentView())
        setSupportActionBar(chrome.hiddenToolbar)
        initializeCollaborators()
        registerBackCallback()

        val rclone = appContainer.rclone
        session.restore(savedInstanceState)
        stagedFiles.restore(session.uploadList)
        val restoredFailure = restoreStatus(savedInstanceState)
        if (!handleShareIntent()) return

        if (!rclone.isConfigFileCreated()) {
            showNotConfiguredDialog()
        } else if (restoredFailure == ShareFailure.PreflightFailed) {
            chrome.setLoading(false)
        } else if (savedInstanceState?.getBoolean(SharingStateKeys.PREFLIGHT_READY, false) == true) {
            preflightController.restoreReady()
        } else {
            startPreflight()
        }
    }

    private fun initializeCollaborators() {
        val storage = ContextShareStagingStorage(this)
        session = SharingSession()
        stagedFiles = StagedFileRegistry(storage)
        val stager =
            ShareFileStager(
                source = ContentResolverShareSource(contentResolver),
                storage = storage,
                ledger = stagedFiles,
            )
        copyCoordinator = createCopyCoordinator(stager)
        uploadCoordinator = createUploadCoordinator()
        preflightController = createPreflightController()
    }

    private fun createCopyCoordinator(stager: ShareFileStager): ShareCopyCoordinator =
        ShareCopyCoordinator(
            scope = lifecycleScope,
            session = session,
            stagedFiles = stagedFiles,
            stager = stager,
            operations =
                ShareCopyOperations(
                    cancelInFlightUpload = {
                        if (::uploadCoordinator.isInitialized) {
                            uploadCoordinator.cancelJobAndPendingState()
                        }
                    },
                    onCopyFailed = ::onCopyFailed,
                    onStagingProgress = ::onStagingProgress,
                ),
        )

    private fun createUploadCoordinator(): SharingUploadCoordinator =
        SharingUploadCoordinator(
            scope = lifecycleScope,
            session = session,
            stagedFiles = stagedFiles,
            progress = FragmentShareUploadProgressPresenter(supportFragmentManager),
            operations =
                ShareUploadOperations(
                    enqueuer =
                        ShareUploadEnqueuer { remote, file, targetPath, uploadName, startAtRoot, onEnqueueSideEffect ->
                            onEnqueueSideEffect()
                            EphemeralTaskManager.queueUpload(
                                this,
                                remote,
                                file,
                                targetPath,
                                uploadName,
                                sharedStaging = true,
                                startAtRoot = startAtRoot,
                            )
                        },
                    canDeliver = ::canDeliverLifecycleResult,
                    isHostDead = { isFinishing || isDestroyed },
                    cancelCopyJob = {
                        if (::copyCoordinator.isInitialized) copyCoordinator.cancel()
                    },
                    onFinish = ::finish,
                    onUploadStarted = ::onUploadStarted,
                    onQueueFailed = ::onQueueFailed,
                    onCancelled = ::clearSharingStatus,
                ),
        )

    private fun createPreflightController(): SharePreflightController =
        SharePreflightController(
            scope = lifecycleScope,
            operations =
                SharePreflightOperations(
                    load = { SharePreflightCheck.load(appContainer.rclone) },
                    isHostDead = { isFinishing || isDestroyed },
                    canDeliver = ::canDeliverLifecycleResult,
                    onLoadingChanged = chrome::setLoading,
                    onReady = {
                        restoreOrStartRemotesFragment()
                        uploadCoordinator.resumePendingIfAllowed()
                    },
                    onNotConfigured = ::showNotConfiguredDialog,
                    onFailure = ::onPreflightFailed,
                ),
        )

    private fun registerBackCallback() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val currentFragment = currentFragment()
                    if (
                        sharingStatus.failure == null &&
                        currentFragment is ShareFragment &&
                        currentFragment.onBackButtonPressed()
                    ) {
                        return
                    }
                    stopUnqueuedWork()
                    session.clearUploads()
                    session.isDataReady = true
                    clearSharingStatus()
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            },
        )
    }

    override fun onCreatePanelMenu(
        featureId: Int,
        menu: Menu,
    ): Boolean {
        val created = super.onCreatePanelMenu(featureId, menu)
        if (featureId == Window.FEATURE_OPTIONS_PANEL) {
            chrome.syncHostActions(menu)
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
            chrome.syncHostActions(menu)
        }
        return prepared
    }

    override fun setTitle(title: CharSequence?) {
        super.setTitle(title)
        if (::chrome.isInitialized) chrome.updateTitle(title)
    }

    override fun setTitle(titleRes: Int) {
        super.setTitle(titleRes)
        if (::chrome.isInitialized) chrome.updateTitle(titleRes)
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    override fun onStart() {
        super.onStart()
        preflightController.deliverPendingResult()
        uploadCoordinator.resumePendingIfRequested()
    }

    override fun onResume() {
        super.onResume()
        preflightController.deliverPendingResult()
        uploadCoordinator.resumePendingIfRequested()
    }

    private fun canDeliverLifecycleResult(): Boolean =
        !isFinishing &&
            !isDestroyed &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            !supportFragmentManager.isStateSaved

    private fun startPreflight() {
        uploadCoordinator.clearPendingResume()
        preflightController.start()
    }

    private fun restoreOrStartRemotesFragment() {
        val existing = supportFragmentManager.findFragmentById(R.id.flFragment)
        if (existing == null) {
            startRemotesFragment()
        } else {
            fragment = existing
        }
    }

    private fun showNotConfiguredDialog() {
        AlertDialog
            .Builder(this)
            .setTitle(R.string.app_not_configured)
            .setMessage(R.string.open_app_to_configure)
            .setPositiveButton(R.string.ok) { _, _ -> finish() }
            .show()
    }

    private fun handleShareIntent(): Boolean {
        val shareIntent = intent
        val action = shareIntent.action
        val type = shareIntent.type
        if (Intent.ACTION_SEND == action && type != null) {
            if (!session.isDataReady) {
                copyFile(shareIntent)
            }
        } else if (Intent.ACTION_SEND_MULTIPLE == action && type != null) {
            if (!session.isDataReady) {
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
        if (sharingStatus.failure != null) return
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
        if (sharingStatus.failure != null) return
        if (path != null) {
            updateStatus { state ->
                state.copy(destination = destinationSummary(remote, path))
            }
        }
        uploadCoordinator.selectDestination(remote, path, startAtRoot)
    }

    private fun destinationSummary(
        remote: RemoteItem,
        path: String,
    ): ShareDestinationSummary =
        ShareDestinationSummary(
            remoteName = remote.name,
            remoteDisplayName = remote.displayName,
            path = path,
        )

    private fun restoreStatus(savedInstanceState: Bundle?): ShareFailure? {
        val persisted = SharingStatusStateStore.restore(savedInstanceState)
        val pendingDestination =
            session.pendingUploadRemote?.let { remote ->
                session.pendingUploadPath?.let { path -> destinationSummary(remote, path) }
            }
        sharingStatus = persisted.copy(destination = persisted.destination ?: pendingDestination)
        chrome.updateStatus(sharingStatus)
        return persisted.failure
    }

    private fun updateStatus(transform: (SharingStatusUiState) -> SharingStatusUiState) {
        val apply = {
            if (::chrome.isInitialized && !isDestroyed) {
                sharingStatus = transform(sharingStatus)
                chrome.updateStatus(sharingStatus)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply()
        } else {
            runOnUiThread(apply)
        }
    }

    private fun clearSharingStatus() {
        updateStatus { SharingStatusUiState() }
    }

    private fun onStagingProgress(progress: ShareStagingProgress) {
        updateStatus { state ->
            // Ignore delayed progress callbacks after cancellation, failure or after the
            // preparation phase has already handed off to queueing/finishing.
            if (!state.isPreparing) {
                state
            } else {
                state.copy(
                    totalFiles = progress.totalFiles,
                    preparedFiles = progress.preparedFiles,
                    currentFileName = progress.currentFileName,
                    isPreparing = progress.active,
                )
            }
        }
    }

    private fun onCopyFailed(
        failure: ShareFailure,
        failedFileName: String?,
    ) {
        updateStatus { state ->
            state.copy(
                isPreparing = false,
                isQueuing = false,
                currentFileName = null,
                failure = failure,
                failedFileName = failedFileName ?: state.currentFileName,
            )
        }
    }

    private fun onUploadStarted() {
        updateStatus { state ->
            if (state.failure != null) {
                state
            } else {
                state.copy(isQueuing = true)
            }
        }
    }

    private fun onQueueFailed() {
        updateStatus { state ->
            state.copy(
                isPreparing = false,
                isQueuing = false,
                failure = ShareFailure.EnqueueFailed,
            )
        }
    }

    private fun onPreflightFailed() {
        updateStatus { state ->
            state.copy(
                isPreparing = false,
                isQueuing = false,
                failure = ShareFailure.PreflightFailed,
            )
        }
    }

    private fun cancelPendingShare() {
        if (::uploadCoordinator.isInitialized) {
            uploadCoordinator.cancelPendingUpload()
        } else {
            clearSharingStatus()
        }
    }

    private fun closeSharingError() {
        finish()
    }

    private fun retryPreflight() {
        updateStatus { state -> state.copy(failure = null, failedFileName = null) }
        startPreflight()
    }

    private fun stopUnqueuedWork() {
        if (::copyCoordinator.isInitialized) copyCoordinator.cancel()
        if (::uploadCoordinator.isInitialized) uploadCoordinator.cancelJobAndPendingState()
        if (::stagedFiles.isInitialized) stagedFiles.discardUnqueued()
    }

    override fun finish() {
        if (!isChangingConfigurations) {
            stopUnqueuedWork()
        }
        super.finish()
    }

    override fun onDestroy() {
        if (::preflightController.isInitialized) preflightController.onDestroy()
        if (::uploadCoordinator.isInitialized) uploadCoordinator.clearPendingResume()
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
        startCopy(listOf(uri))
    }

    private fun copyFiles(intent: Intent) {
        val uris: ArrayList<Uri>? = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
        if (uris == null) {
            finish()
            return
        }
        startCopy(uris)
    }

    private fun startCopy(uris: List<Uri>) {
        updateStatus { state ->
            state.copy(
                totalFiles = uris.size,
                preparedFiles = 0,
                currentFileName = null,
                isPreparing = true,
                isQueuing = false,
            )
        }
        copyCoordinator.copyUris(uris)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Persist active ownership so stale cleanup cannot reclaim staged files
        // while this saved-state share is waiting to be restored and queued.
        stagedFiles.markActive(session.uploadList)
        session.saveInstanceState(outState)
        SharingStatusStateStore.save(outState, sharingStatus)
        outState.putBoolean(SharingStateKeys.PREFLIGHT_READY, preflightController.isReady)
    }
}
