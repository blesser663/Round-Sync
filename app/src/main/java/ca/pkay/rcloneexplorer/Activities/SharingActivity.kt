package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.View
import android.view.Window
import android.widget.Toast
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
import ca.pkay.rcloneexplorer.sharing.ShareFileStager
import ca.pkay.rcloneexplorer.sharing.SharePreflightCheck
import ca.pkay.rcloneexplorer.sharing.SharePreflightController
import ca.pkay.rcloneexplorer.sharing.SharePreflightOperations
import ca.pkay.rcloneexplorer.sharing.ShareUploadOperations
import ca.pkay.rcloneexplorer.sharing.SharingHostChrome
import ca.pkay.rcloneexplorer.sharing.SharingSession
import ca.pkay.rcloneexplorer.sharing.SharingStateKeys
import ca.pkay.rcloneexplorer.sharing.SharingUploadCoordinator
import ca.pkay.rcloneexplorer.sharing.StagedFileRegistry
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import es.dmoral.toasty.Toasty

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
            )
        chrome.updateTitle(title?.toString().orEmpty())
        setContentView(chrome.createContentView())
        setSupportActionBar(chrome.hiddenToolbar)
        initializeCollaborators()
        registerBackCallback()

        val rclone = appContainer.rclone
        session.restore(savedInstanceState)
        stagedFiles.restore(session.uploadList)
        if (!handleShareIntent()) return

        if (!rclone.isConfigFileCreated()) {
            showNotConfiguredDialog()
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
                    onCopyFailed = ::showCopyFailureAndFinish,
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
                    enqueuer = { remote, file, targetPath, uploadName, startAtRoot ->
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
                    onFailure = ::showPreflightFailureDialog,
                ),
        )

    private fun registerBackCallback() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val currentFragment = currentFragment()
                    if (currentFragment is ShareFragment && currentFragment.onBackButtonPressed()) {
                        return
                    }
                    stopUnqueuedWork()
                    session.clearUploads()
                    session.isDataReady = true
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

    private fun showPreflightFailureDialog() {
        AlertDialog
            .Builder(this)
            .setTitle(R.string.error_getting_remotes)
            .setMessage(R.string.error_getting_config)
            .setPositiveButton(R.string.retry_failed_sync) { _, _ ->
                startPreflight()
            }.setNegativeButton(R.string.cancel) { _, _ -> finish() }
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
        uploadCoordinator.selectDestination(remote, path, startAtRoot)
    }

    private fun showCopyFailureAndFinish() {
        Toasty
            .error(
                this,
                getString(R.string.error_retrieving_files),
                Toast.LENGTH_LONG,
                true,
            ).show()
        finish()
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
        copyCoordinator.copyUris(listOf(uri))
    }

    private fun copyFiles(intent: Intent) {
        val uris: ArrayList<Uri>? = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
        if (uris == null) {
            finish()
            return
        }
        copyCoordinator.copyUris(uris)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Persist active ownership so stale cleanup cannot reclaim staged files
        // while this saved-state share is waiting to be restored and queued.
        stagedFiles.markActive(session.uploadList)
        session.saveInstanceState(outState)
        outState.putBoolean(SharingStateKeys.PREFLIGHT_READY, preflightController.isReady)
    }
}
