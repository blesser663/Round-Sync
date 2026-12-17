@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.Fragments

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import ca.pkay.rcloneexplorer.Dialogs.GoToDialog
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.DirectoryViewModel
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteFolderPickerViewModel
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.file.FileOpenCoordinator
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerBreadcrumb
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEffect
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEvent
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerLogic
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerRestoredState
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerScreen
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerStartState
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerStateBundle
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerThumbnailParams
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.ExplorerSorting
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.LargeParcel
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RemoteFolderPickerFragment :
    Fragment(),
    SwipeRefreshLayout.OnRefreshListener,
    BreadcrumbView.OnClickListener,
    SortDialog.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks {
    private var breadcrumbView: BreadcrumbView? = null
    private var rclone: Rclone? = null
    private var remote: RemoteItem? = null
    private var remoteName: String? = null
    private var swipeRefreshLayout: SwipeRefreshLayout? = null
    private var isListAtTop = true

    private val listing by lazy { ViewModelProvider(this)[DirectoryViewModel::class.java] }
    private val pickerViewModel by lazy { ViewModelProvider(this)[RemoteFolderPickerViewModel::class.java] }
    private var uiState by mutableStateOf(RemoteFolderPickerViewModel.UiState())
    private var lastRenderedBreadcrumbs: List<RemoteFolderPickerBreadcrumb>? = null

    private var originalToolbarTitle: String? = null
    private var showThumbnails = false
    private var isThumbnailsServiceRunning = false
    private var goToDefaultSet = false
    private var hostContext: Context? = null
    private var thumbnailServerAuth: String? = null
    private var thumbnailServerPort = 0
    private var thumbnailInitJob: Job? = null
    private var displaySettings: SettingsSnapshot? = null
    private var showGoToDialogOnCreate = false
    private var receiverRegistered = false
    private var newFolderJob: Job? = null
    private var activeMakeDirectoryPath: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = arguments ?: return
        if (context == null) {
            return
        }
        setHasOptionsMenu(true)

        val remoteItem = args.getParcelable<RemoteItem>(ARG_REMOTE) ?: return
        remote = remoteItem
        remoteName = remoteItem.name

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext ?: requireContext())
        val sortOrder = ExplorerSorting.readSortOrder(sharedPreferences)
        val isSftp = remoteItem.isRemoteType(RemoteItem.SFTP)
        goToDefaultSet =
            isSftp &&
            sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)
        var startAtRoot = false
        if (goToDefaultSet) {
            startAtRoot = sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }
        val explicitStartAtRoot = resolveExplicitStartAtRoot(isSftp, args)

        rclone = requireContext().appContainer.rclone
        val restored = restorePickerState(savedInstanceState, isSftp)
        showGoToDialogOnCreate =
            isSftp &&
            !goToDefaultSet &&
            explicitStartAtRoot == null &&
            savedInstanceState == null
        pickerViewModel.initialize(
            RemoteFolderPickerStartState(
                remoteName = remoteItem.name,
                remoteDisplayName = remoteItem.displayName,
                initialPath = args.getString(ARG_INITIAL_PATH).orEmpty(),
                sortOrder = sortOrder,
                startAtRoot = if (isSftp) explicitStartAtRoot ?: startAtRoot else false,
                restored = restored,
                loadDirectory = !showGoToDialogOnCreate,
            ),
        )
        uiState = pickerViewModel.state.value
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val view = inflater.inflate(R.layout.fragment_remote_folder_picker_list, container, false)
        val swipeRefresh = view.findViewById<SwipeRefreshLayout>(R.id.file_explorer_srl)
        swipeRefreshLayout = swipeRefresh
        swipeRefresh.setOnRefreshListener(this)
        swipeRefresh.setOnChildScrollUpCallback { _, _ -> !isListAtTop }
        swipeRefresh.isRefreshing = uiState.loading || uiState.creatingFolder

        configurePickerCompose(view)
        configureToolbarAndBreadcrumbs(view.context)
        if (showGoToDialogOnCreate) {
            showGoToDialogOnCreate = false
            showSFTPgoToDialog()
        }
        return view
    }

    private fun configurePickerCompose(view: View) {
        val composeView = view.findViewById<ComposeView>(R.id.remote_folder_picker_compose)
        composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        composeView.setContent {
            RoundSyncTheme {
                RemoteFolderPickerScreen(
                    state = uiState,
                    onEvent = ::onPickerEvent,
                    thumbnailParamsProvider = ::getThumbnailServerParams,
                    onAtTopChanged = { isListAtTop = it },
                )
            }
        }
    }

    private fun configureToolbarAndBreadcrumbs(context: Context) {
        val activity = context as? FragmentActivity ?: return
        if (originalToolbarTitle == null) {
            val currentTitle = activity.title?.toString()
            originalToolbarTitle =
                if (currentTitle.isNullOrBlank() || currentTitle == getString(R.string.remote_folder_picker_title)) {
                    getString(R.string.title_activity_task)
                } else {
                    currentTitle
                }
        }
        setTitle()
        val crumbs = activity.findViewById<BreadcrumbView?>(R.id.breadcrumb_view) ?: return
        breadcrumbView = crumbs
        crumbs.setOnClickListener(this)
        crumbs.visibility = View.VISIBLE
        crumbs.clearCrumbs()
        lastRenderedBreadcrumbs = null
        renderBreadcrumbs(uiState.breadcrumbs)
    }

    private fun renderBreadcrumbs(crumbs: List<RemoteFolderPickerBreadcrumb>) {
        val view = breadcrumbView ?: return
        if (lastRenderedBreadcrumbs == crumbs) return
        view.clearCrumbs()
        if (crumbs.isEmpty()) {
            val name = remote?.displayName ?: remoteName
            val path = remoteName?.let { "//$it" }
            if (name != null && path != null) {
                view.addCrumb(name, path)
            }
        } else {
            crumbs.forEach { view.addCrumb(it.title, it.path) }
        }
        lastRenderedBreadcrumbs = crumbs
    }

    private fun onPickerEvent(event: RemoteFolderPickerEvent) {
        when (event) {
            is RemoteFolderPickerEvent.ItemClicked -> {
                pickerViewModel.onItemClicked(event.item, event.position)
            }

            is RemoteFolderPickerEvent.ItemLongClicked -> {
                pickerViewModel.onItemLongClicked(event.item)
            }

            RemoteFolderPickerEvent.Confirm -> {
                pickerViewModel.confirm()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        registerReceivers()
        if (view != null) {
            setTitle()
        }
        if (showThumbnails) {
            if (thumbnailParamsAvailable()) {
                startThumbnailService()
            } else {
                ensureThumbnailParams()
            }
        }
        pickerViewModel.onStart()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        RemoteFolderPickerStateBundle.write(outState, pickerViewModel.snapshotForSave())
        if (LargeParcel.calculateBundleSize(outState) > 250 * 1024) {
            RemoteFolderPickerStateBundle.removeContent(outState)
        }
    }

    private fun setTitle() {
        val activity = hostContext as? FragmentActivity ?: return
        activity.setTitle(getString(R.string.remote_folder_picker_title))
    }

    private fun restoreHostTitle() {
        val activity = hostContext as? FragmentActivity ?: return
        val title = originalToolbarTitle ?: return
        activity.setTitle(title)
    }

    private fun registerReceivers() {
        if (receiverRegistered) return
        val context = hostContext ?: return
        val intentFilter = IntentFilter()
        intentFilter.addAction(getString(R.string.background_service_broadcast))
        LocalBroadcastManager
            .getInstance(context)
            .registerReceiver(backgroundTaskBroadcastReceiver, intentFilter)
        receiverRegistered = true
    }

    private fun unregisterReceivers() {
        if (!receiverRegistered) return
        val context = hostContext ?: return
        LocalBroadcastManager
            .getInstance(context)
            .unregisterReceiver(backgroundTaskBroadcastReceiver)
        receiverRegistered = false
    }

    private val backgroundTaskBroadcastReceiver: BroadcastReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                val broadcastRemote =
                    intent.getStringExtra(
                        getString(R.string.background_service_broadcast_data_remote),
                    )
                if (remoteName == null || remoteName != broadcastRemote) {
                    return
                }
                val broadcastPath =
                    intent.getStringExtra(getString(R.string.background_service_broadcast_data_path))
                val broadcastPath2 =
                    intent.getStringExtra(getString(R.string.background_service_broadcast_data_path2))
                pickerViewModel.onContentChanged(broadcastPath, broadcastPath2)
            }
        }

    override fun onCreateOptionsMenu(
        menu: Menu,
        inflater: MenuInflater,
    ) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.remote_folder_picker_menu, menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_search -> {
                pickerViewModel.toggleSearch()
                true
            }

            R.id.action_sort -> {
                showSortMenu()
                true
            }

            R.id.action_go_to -> {
                showSFTPgoToDialog()
                true
            }

            R.id.action_new_folder -> {
                pickerViewModel.requestNewFolder()
                true
            }

            android.R.id.home -> {
                exitFragment()
                true
            }

            else -> {
                super.onOptionsItemSelected(item)
            }
        }

    private fun exitFragment() {
        breadcrumbView?.clearCrumbs()
        breadcrumbView?.visibility = View.GONE
        restoreHostTitle()
        if (!isAdded) return
        parentFragmentManager.beginTransaction().remove(this).commit()
    }

    private fun showSFTPgoToDialog() {
        GoToDialog().show(childFragmentManager, "go to dialog")
    }

    private fun showNewFolderDialog() {
        InputDialog()
            .setTitle(R.string.create_new_folder)
            .setMessage(R.string.type_new_folder_name)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.okay_confirmation)
            .setHint(R.string.hint_new_folder)
            .show(childFragmentManager, "input dialog")
    }

    private fun showSortMenu() {
        SortDialog()
            .setTitle(R.string.sort)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.ok)
            .setSortOrder(uiState.sortOrder)
            .show(childFragmentManager, "sort dialog")
    }

    /*
     * Swipe to refresh
     */
    override fun onRefresh() {
        pickerViewModel.onRefresh()
    }

    private fun startThumbnailService() {
        val context = hostContext
        if (
            context == null ||
            isThumbnailsServiceRunning ||
            remote?.isRemoteType(RemoteItem.SAFW) == true
        ) {
            // safdav also serves files for thumbnails
            return
        }
        if (!thumbnailParamsAvailable()) {
            ensureThumbnailParams()
            return
        }
        val serveIntent = Intent(context, ThumbnailsLoadingService::class.java)
        serveIntent.putExtra(ThumbnailsLoadingService.REMOTE_ARG, remote)
        serveIntent.putExtra(ThumbnailsLoadingService.HIDDEN_PATH, thumbnailServerAuth)
        serveIntent.putExtra(ThumbnailsLoadingService.SERVER_PORT, thumbnailServerPort)
        ActivityHelper.tryStartForegroundService(context, serveIntent)
        isThumbnailsServiceRunning = true
    }

    private fun stopThumbnailService() {
        if (!isThumbnailsServiceRunning) {
            return
        }
        val context = hostContext
        if (context != null) {
            context.stopService(Intent(context, ThumbnailsLoadingService::class.java))
        }
        isThumbnailsServiceRunning = false
    }

    private fun applySettings(snapshot: SettingsSnapshot) {
        displaySettings = snapshot
        showThumbnails = snapshot.showThumbnails
        syncThumbnailDisplaySettings(snapshot)
        if (!snapshot.showThumbnails) {
            stopThumbnailService()
        } else if (thumbnailParamsAvailable()) {
            maybeStartThumbnailService()
        } else {
            ensureThumbnailParams()
        }
    }

    private fun syncThumbnailDisplaySettings(snapshot: SettingsSnapshot) {
        pickerViewModel.setDisplaySettings(
            wrapFileNames = snapshot.wrapFilenames,
            thumbnailsVisible = snapshot.showThumbnails && thumbnailParamsAvailable(),
            thumbnailSizeLimit = snapshot.thumbnailSizeLimit,
        )
    }

    private fun thumbnailParamsAvailable(): Boolean =
        remote?.isRemoteType(RemoteItem.SAFW) == true ||
            (thumbnailServerAuth != null && thumbnailServerPort > 0)

    private fun maybeStartThumbnailService() {
        if (
            showThumbnails &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            !isThumbnailsServiceRunning
        ) {
            startThumbnailService()
        }
    }

    private fun ensureThumbnailParams() {
        if (thumbnailParamsAvailable() || thumbnailInitJob?.isActive == true || !isAdded) return
        thumbnailInitJob =
            viewLifecycleOwner.lifecycleScope.launch {
                val params =
                    try {
                        withContext(Dispatchers.IO) {
                            RemoteFolderPickerThumbnailParams.create(
                                allocatePort = { port, allocateFallback ->
                                    FileOpenCoordinator.allocatePort(port, allocateFallback)
                                },
                            )
                        }
                    } catch (e: IllegalStateException) {
                        FLog.e(TAG, "Unable to allocate thumbnail server port", e)
                        null
                    }
                thumbnailInitJob = null
                if (!isAdded || params == null) return@launch
                thumbnailServerAuth = params.auth
                thumbnailServerPort = params.port
                val snapshot = displaySettings ?: return@launch
                syncThumbnailDisplaySettings(snapshot)
                if (snapshot.showThumbnails) {
                    maybeStartThumbnailService()
                }
            }
    }

    /*
     * Input Dialog callback
     */
    override fun onPositive(
        tag: String?,
        input: String,
    ) {
        pickerViewModel.createFolder(input)
    }

    /*
     * Sort Dialog callback
     */
    override fun onPositiveButtonClick(
        sortById: Int,
        sortOrderId: Int,
    ) {
        pickerViewModel.sortBySelection(sortById, sortOrderId)
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }

    override fun onStop() {
        super.onStop()
        stopThumbnailService()
        restoreHostTitle()
        unregisterReceivers()
    }

    override fun onDestroyView() {
        thumbnailInitJob?.cancel()
        thumbnailInitJob = null
        val pendingMakeDirectoryPath = activeMakeDirectoryPath
        newFolderJob?.cancel()
        newFolderJob = null
        activeMakeDirectoryPath = null
        if (pendingMakeDirectoryPath != null) {
            pickerViewModel.onMakeDirectoryCancelled(pendingMakeDirectoryPath)
        }
        swipeRefreshLayout = null
        breadcrumbView = null
        lastRenderedBreadcrumbs = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        if (activity?.isChangingConfigurations != true) {
            listing.cancel()
        }
        newFolderJob?.cancel()
        newFolderJob = null
        activeMakeDirectoryPath = null
        super.onDestroy()
    }

    override fun onDetach() {
        unregisterReceivers()
        if (activity?.isChangingConfigurations != true) {
            listing.cancel()
            newFolderJob?.cancel()
            activeMakeDirectoryPath = null
        }
        restoreHostTitle()
        breadcrumbView?.clearCrumbs()
        breadcrumbView?.visibility = View.GONE
        breadcrumbView = null
        super.onDetach()
        hostContext = null
    }

    fun getThumbnailServerParams(): Array<String> =
        arrayOf(
            (thumbnailServerAuth ?: "") + "/" + (remoteName ?: ""),
            thumbnailServerPort.toString(),
        )

    override fun onBreadCrumbClicked(path: String?) {
        pickerViewModel.onBreadcrumbClicked(path)
    }

    /*
     * Go To Dialog Callback
     */
    override fun onRootClicked(isSetAsDefault: Boolean) {
        pickerViewModel.goToRoot(isSetAsDefault)
    }

    /*
     * Go To Dialog Callback
     */
    override fun onHomeClicked(isSetAsDefault: Boolean) {
        pickerViewModel.goToHome(isSetAsDefault)
    }

    fun setInitialPath(initialPath: String) {
        val args = arguments ?: Bundle()
        args.putString(ARG_INITIAL_PATH, initialPath)
        arguments = args
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        val settingsStore = requireContext().appContainer.settingsStore
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    pickerViewModel.state.collect { state ->
                        uiState = state
                        swipeRefreshLayout?.isRefreshing = state.loading || state.creatingFolder
                        renderBreadcrumbs(state.breadcrumbs)
                    }
                }
                launch {
                    pickerViewModel.effects.collect(::handleEffect)
                }
                launch {
                    settingsStore.settings.collect { applySettings(it) }
                }
                observeDirectory()
            }
        }
    }

    private fun handleEffect(effect: RemoteFolderPickerEffect) {
        when (effect) {
            RemoteFolderPickerEffect.CancelListing -> {
                listing.cancel()
            }

            is RemoteFolderPickerEffect.LoadDirectory -> {
                handleLoadDirectory(effect)
            }

            is RemoteFolderPickerEffect.DirectorySelected -> {
                handleDirectorySelected(effect)
            }

            RemoteFolderPickerEffect.ShowDirectoryError -> {
                showToast(R.string.error_getting_dir_content, isError = true)
            }

            RemoteFolderPickerEffect.ShowNewFolderDialog -> {
                showNewFolderDialog()
            }

            is RemoteFolderPickerEffect.MakeDirectory -> {
                makeDirectory(effect)
            }

            RemoteFolderPickerEffect.FolderCreated -> {
                showToast(R.string.make_directory_success, isError = false)
            }

            RemoteFolderPickerEffect.FolderCreationFailed -> {
                showToast(R.string.error_mkdir, isError = true)
            }

            is RemoteFolderPickerEffect.SaveSortOrder -> {
                handleSaveSortOrder(effect)
            }

            is RemoteFolderPickerEffect.SaveGoToPreference -> {
                saveGoToPreference(effect)
            }
        }
    }

    private fun handleLoadDirectory(effect: RemoteFolderPickerEffect.LoadDirectory) {
        val remoteItem = remote
        val rcloneInstance = rclone
        if (remoteItem != null && rcloneInstance != null && effect.remoteName == remoteItem.name) {
            val listingPath = RemoteFolderPickerLogic.listingPath(remoteItem.name, effect.path)
            listing.load(rcloneInstance, remoteItem, listingPath, effect.startAtRoot, effect.silent)
        }
    }

    private fun handleDirectorySelected(effect: RemoteFolderPickerEffect.DirectorySelected) {
        parentFragmentManager.setFragmentResult(
            REQUEST_KEY,
            Bundle().apply {
                putString(RESULT_PATH, effect.path)
                putString(RESULT_REMOTE, remoteName ?: remote?.name)
                putBoolean(RESULT_ROOT_MODE, pickerViewModel.state.value.startAtRoot)
            },
        )
        exitFragment()
    }

    private fun handleSaveSortOrder(effect: RemoteFolderPickerEffect.SaveSortOrder) {
        val context = hostContext ?: return
        ExplorerSorting.writeSortOrder(context, effect.sortOrder)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun makeDirectory(effect: RemoteFolderPickerEffect.MakeDirectory) {
        val remoteItem = remote
        val rcloneInstance = rclone
        if (remoteItem == null || rcloneInstance == null) {
            pickerViewModel.onMakeDirectoryFinished(effect.pathWhenStarted, success = false)
            return
        }
        val directoryPath =
            RemoteFolderPickerLogic.makeDirectoryPath(
                remoteItem.name,
                effect.newPath,
                pickerViewModel.state.value.startAtRoot,
            )
        newFolderJob?.cancel()
        activeMakeDirectoryPath = effect.pathWhenStarted
        newFolderJob =
            viewLifecycleOwner.lifecycleScope.launch {
                val result =
                    try {
                        rcloneInstance.makeDirectoryCancellable(
                            remoteItem,
                            directoryPath,
                            pickerViewModel.state.value.startAtRoot,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        FLog.e(TAG, "makeDirectory: unable to create folder", e)
                        false
                    }
                if (!isAdded || activeMakeDirectoryPath != effect.pathWhenStarted) {
                    return@launch
                }
                activeMakeDirectoryPath = null
                pickerViewModel.onMakeDirectoryFinished(effect.pathWhenStarted, result)
            }
    }

    private fun saveGoToPreference(effect: RemoteFolderPickerEffect.SaveGoToPreference) {
        val context = hostContext ?: return
        if (remote?.isRemoteType(RemoteItem.SFTP) != true) return
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val editor = sharedPreferences.edit()
        if (effect.isSetAsDefault) {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), true)
            editor.putBoolean(getString(R.string.pref_key_start_at_root), effect.startAtRoot)
        } else {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), false)
        }
        editor.apply()
    }

    private fun resolveExplicitStartAtRoot(
        isSftp: Boolean,
        args: Bundle,
    ): Boolean? =
        if (isSftp && args.containsKey(ARG_START_AT_ROOT)) {
            args.getBoolean(ARG_START_AT_ROOT)
        } else {
            null
        }

    private fun restorePickerState(
        savedInstanceState: Bundle?,
        isSftp: Boolean,
    ): RemoteFolderPickerRestoredState? {
        val restored = RemoteFolderPickerStateBundle.read(savedInstanceState)
        return if (isSftp) restored else restored?.copy(startAtRoot = null)
    }

    private fun showToast(
        messageRes: Int,
        isError: Boolean,
    ) {
        if (!isAdded) return
        val context = context ?: return
        if (isError) {
            Toasty
                .error(
                    context,
                    getString(messageRes),
                    Toast.LENGTH_SHORT,
                    true,
                ).show()
        } else {
            Toasty
                .success(
                    context,
                    getString(messageRes),
                    Toast.LENGTH_SHORT,
                    true,
                ).show()
        }
    }

    private suspend fun observeDirectory() {
        listing.state.collect { result ->
            if (result == null || result.loading) return@collect
            if (remoteName != result.remote) return@collect
            if (!pickerViewModel.claimListing(result)) return@collect
            pickerViewModel.onDirectoryLoaded(result.path, result.items, result.silent)
        }
    }

    companion object {
        private const val TAG = "RemoteFolderPickerFragment"
        const val REQUEST_KEY = "remote_folder_picker_request"
        const val RESULT_PATH = "remote_folder_picker_path"
        const val RESULT_REMOTE = "remote_folder_picker_remote"
        const val RESULT_ROOT_MODE = "remote_folder_picker_root_mode"
        internal const val ARG_REMOTE = "remote_param"
        internal const val ARG_INITIAL_PATH = "initial_path"
        internal const val ARG_START_AT_ROOT = "start_at_root"

        @JvmStatic
        fun newInstance(
            remoteItem: RemoteItem,
            initialPath: String,
        ): RemoteFolderPickerFragment = newInstance(remoteItem, initialPath, null)

        @JvmStatic
        fun newInstance(
            remoteItem: RemoteItem,
            initialPath: String,
            startAtRoot: Boolean?,
        ): RemoteFolderPickerFragment {
            val fragment = RemoteFolderPickerFragment()
            val args = Bundle()
            args.putParcelable(ARG_REMOTE, remoteItem)
            args.putString(ARG_INITIAL_PATH, initialPath)
            if (startAtRoot != null) {
                args.putBoolean(ARG_START_AT_ROOT, startAtRoot)
            }
            fragment.arguments = args
            return fragment
        }
    }
}
