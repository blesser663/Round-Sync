@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.Fragments

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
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
import ca.pkay.rcloneexplorer.Dialogs.GoToDialog
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.DirectoryViewModel
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteFolderPickerChromeController
import ca.pkay.rcloneexplorer.RemoteFolderPickerChromeOperations
import ca.pkay.rcloneexplorer.RemoteFolderPickerDirectoryMaker
import ca.pkay.rcloneexplorer.RemoteFolderPickerEffectHandler
import ca.pkay.rcloneexplorer.RemoteFolderPickerEffectOperations
import ca.pkay.rcloneexplorer.RemoteFolderPickerStartupInput
import ca.pkay.rcloneexplorer.RemoteFolderPickerStartupPlanner
import ca.pkay.rcloneexplorer.RemoteFolderPickerStartupResolution
import ca.pkay.rcloneexplorer.RemoteFolderPickerThumbnailCoordinator
import ca.pkay.rcloneexplorer.RemoteFolderPickerThumbnailOperations
import ca.pkay.rcloneexplorer.RemoteFolderPickerViewModel
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerBreadcrumb
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEvent
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerHostState
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerLogic
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerScreen
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerStartState
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerStateBundle
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.ExplorerSorting
import ca.pkay.rcloneexplorer.util.LargeParcel
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch

class RemoteFolderPickerFragment :
    Fragment(),
    SortDialog.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks {
    private var rclone: Rclone? = null
    private var remote: RemoteItem? = null
    private var remoteName: String? = null

    private val listing by lazy { ViewModelProvider(this)[DirectoryViewModel::class.java] }
    private val pickerViewModel by lazy { ViewModelProvider(this)[RemoteFolderPickerViewModel::class.java] }
    private var uiState by mutableStateOf(RemoteFolderPickerViewModel.UiState())

    private var hostContext: Context? = null
    private var showGoToDialogOnCreate = false
    private var receiverRegistered = false
    private var thumbnails: RemoteFolderPickerThumbnailCoordinator? = null
    private var pickerInitialized = false
    private var hostStateListener: ((RemoteFolderPickerHostState) -> Unit)? = null

    private val chromeController by lazy {
        RemoteFolderPickerChromeController(
            RemoteFolderPickerChromeOperations(
                hasHostActivity = { hostContext is FragmentActivity },
                currentHostTitle = { (hostContext as? FragmentActivity)?.title?.toString() },
                setHostTitle = { title ->
                    (hostContext as? FragmentActivity)?.setTitle(title)
                },
                pickerTitle = { getString(R.string.remote_folder_picker_title) },
                defaultHostTitle = { getString(R.string.title_activity_task) },
                sortOrder = { uiState.sortOrder },
                showSortDialog = ::showSortDialog,
                showNewFolderDialog = ::showNewFolderDialog,
                showGoToDialog = ::showSFTPgoToDialog,
                onSearchSelected = {
                    pickerViewModel.toggleSearch()
                    publishHostState()
                },
                onNewFolderRequested = { pickerViewModel.requestNewFolder() },
                removePicker = ::removePicker,
            ),
        )
    }

    private val effectHandler by lazy {
        RemoteFolderPickerEffectHandler(
            RemoteFolderPickerEffectOperations(
                remoteItem = { remote },
                remoteName = { remoteName ?: remote?.name },
                rcloneAvailable = { rclone != null },
                startAtRoot = { pickerViewModel.state.value.startAtRoot },
                cancelListing = listing::cancel,
                loadDirectory = { remoteItem, path, startAtRoot, silent ->
                    rclone?.let { listing.load(it, remoteItem, path, startAtRoot, silent) }
                },
                deliverDirectoryResult = ::deliverDirectoryResult,
                exitPicker = chromeController::exit,
                showNewFolderDialog = chromeController::showNewFolderDialog,
                showToast = ::showToast,
                onMakeDirectoryFinished = pickerViewModel::onMakeDirectoryFinished,
                onMakeDirectoryCancelled = pickerViewModel::onMakeDirectoryCancelled,
                saveSortOrder = ::saveSortOrder,
                saveGoToPreference = ::saveGoToPreference,
                launchMakeDirectory = { block ->
                    viewLifecycleOwner.lifecycleScope.launch { block() }
                },
                isAdded = { isAdded },
                makeDirectoryProvider = ::directoryMaker,
            ),
        )
    }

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
        val startup = resolveStartup(args, remoteItem, sharedPreferences, savedInstanceState)
        showGoToDialogOnCreate = startup.showGoToDialogOnCreate

        rclone = requireContext().appContainer.rclone
        pickerViewModel.initialize(
            RemoteFolderPickerStartState(
                remoteName = remoteItem.name,
                remoteDisplayName = remoteItem.displayName,
                initialPath = args.getString(ARG_INITIAL_PATH).orEmpty(),
                sortOrder = ExplorerSorting.readSortOrder(sharedPreferences),
                startAtRoot = startup.startAtRoot,
                restored = startup.restored,
                loadDirectory = !startup.showGoToDialogOnCreate,
            ),
        )
        pickerInitialized = true
        uiState = pickerViewModel.state.value
        publishHostState()
        thumbnails = createThumbnails(remoteItem)
    }

    fun setHostStateListener(listener: ((RemoteFolderPickerHostState) -> Unit)?) {
        hostStateListener = listener
        if (listener != null && pickerInitialized) {
            publishHostState()
        }
    }

    private fun publishHostState() {
        val state = pickerViewModel.state.value
        hostStateListener?.invoke(
            RemoteFolderPickerHostState(
                searchMode = state.searchMode,
                searchQuery = if (state.searchMode) state.searchString.orEmpty() else "",
            ),
        )
    }

    fun onSearchQueryChanged(query: String) {
        if (!pickerInitialized) return
        pickerViewModel.searchDirContent(query)
        publishHostState()
    }

    fun onSearchClearClicked() {
        if (!pickerInitialized) return
        pickerViewModel.onSearchClearClicked()
        publishHostState()
    }

    /** Collapses active picker search before the host closes the picker. */
    fun handlePickerBackPressed(): Boolean {
        if (!pickerInitialized || !pickerViewModel.state.value.searchMode) return false
        pickerViewModel.toggleSearch()
        publishHostState()
        return true
    }

    private fun resolveStartup(
        args: Bundle,
        remoteItem: RemoteItem,
        sharedPreferences: SharedPreferences,
        savedInstanceState: Bundle?,
    ): RemoteFolderPickerStartupResolution =
        RemoteFolderPickerStartupPlanner.resolve(
            RemoteFolderPickerStartupInput(
                isSftp = remoteItem.isRemoteType(RemoteItem.SFTP),
                goToDefaultSetPreference =
                    sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false),
                startAtRootPreference =
                    sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false),
                hasExplicitStartAtRoot = args.containsKey(ARG_START_AT_ROOT),
                explicitStartAtRoot = args.getBoolean(ARG_START_AT_ROOT, false),
                restored = RemoteFolderPickerStateBundle.read(savedInstanceState),
                hasSavedInstanceState = savedInstanceState != null,
            ),
        )

    private fun createThumbnails(remoteItem: RemoteItem): RemoteFolderPickerThumbnailCoordinator =
        RemoteFolderPickerThumbnailCoordinator(
            remote = remoteItem,
            operations =
                RemoteFolderPickerThumbnailOperations(
                    contextAvailable = { hostContext != null },
                    isAdded = { isAdded },
                    isStarted = { lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) },
                    launchInit = { block ->
                        viewLifecycleOwner.lifecycleScope.launch { block() }
                    },
                    startService = { remoteToServe, auth, port ->
                        val context = hostContext
                        if (context != null) {
                            val serveIntent = Intent(context, ThumbnailsLoadingService::class.java)
                            serveIntent.putExtra(ThumbnailsLoadingService.REMOTE_ARG, remoteToServe)
                            serveIntent.putExtra(ThumbnailsLoadingService.HIDDEN_PATH, auth)
                            serveIntent.putExtra(ThumbnailsLoadingService.SERVER_PORT, port)
                            ActivityHelper.tryStartForegroundService(context, serveIntent)
                        }
                    },
                    stopService = {
                        val context = hostContext
                        if (context != null) {
                            context.stopService(Intent(context, ThumbnailsLoadingService::class.java))
                        }
                    },
                    onDisplaySettings = { snapshot, available ->
                        pickerViewModel.setDisplaySettings(
                            wrapFileNames = snapshot.wrapFilenames,
                            thumbnailsVisible = snapshot.showThumbnails && available,
                            thumbnailSizeLimit = snapshot.thumbnailSizeLimit,
                        )
                    },
                ),
        )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        chromeController.configureToolbar()
        if (showGoToDialogOnCreate) {
            showGoToDialogOnCreate = false
            chromeController.showGoToDialog()
        }
        val fallbackBreadcrumb =
            remoteName?.let { name ->
                RemoteFolderPickerBreadcrumb(
                    title = remote?.displayName ?: name,
                    path = RemoteFolderPickerLogic.rootPath(name),
                )
            }
        return ComposeView(requireContext()).apply {
            layoutParams =
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncHostTheme {
                    RemoteFolderPickerScreen(
                        state = uiState,
                        onEvent = ::onPickerEvent,
                        thumbnailParamsProvider = ::getThumbnailServerParams,
                        fallbackBreadcrumb = fallbackBreadcrumb,
                    )
                }
            }
        }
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

            is RemoteFolderPickerEvent.BreadcrumbClicked -> {
                pickerViewModel.onBreadcrumbClicked(event.path)
            }

            RemoteFolderPickerEvent.Refresh -> {
                pickerViewModel.onRefresh()
            }

            RemoteFolderPickerEvent.ClearSearch -> {
                onSearchClearClicked()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        registerReceivers()
        chromeController.onStart(hasView = view != null)
        thumbnails?.onStart()
        pickerViewModel.onStart()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        RemoteFolderPickerStateBundle.write(outState, pickerViewModel.snapshotForSave())
        if (LargeParcel.calculateBundleSize(outState) > 250 * 1024) {
            RemoteFolderPickerStateBundle.removeContent(outState)
        }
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

    /** Handles an action selected by a Compose host top bar. */
    fun handleHostAction(itemId: Int): Boolean = chromeController.onMenuItemSelected(itemId)

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        if (handleHostAction(item.itemId)) {
            true
        } else {
            super.onOptionsItemSelected(item)
        }

    private fun removePicker() {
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

    private fun showSortDialog(sortOrder: Int) {
        SortDialog()
            .setTitle(R.string.sort)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.ok)
            .setSortOrder(sortOrder)
            .show(childFragmentManager, "sort dialog")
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
        thumbnails?.onStop()
        chromeController.restoreHostTitle()
        unregisterReceivers()
    }

    override fun onDestroyView() {
        thumbnails?.onDestroyView()
        effectHandler.onViewDestroyed()
        super.onDestroyView()
    }

    override fun onDestroy() {
        if (activity?.isChangingConfigurations != true) {
            listing.cancel()
        }
        hostStateListener = null
        effectHandler.onDestroyed()
        super.onDestroy()
    }

    override fun onDetach() {
        unregisterReceivers()
        if (activity?.isChangingConfigurations != true) {
            listing.cancel()
            effectHandler.cancelForDetach()
        }
        chromeController.restoreHostTitle()
        super.onDetach()
        hostContext = null
    }

    fun getThumbnailServerParams(): Array<String> =
        thumbnails?.serverParams()
            ?: arrayOf(
                "/" + (remoteName ?: ""),
                "0",
            )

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
                        publishHostState()
                    }
                }
                launch {
                    pickerViewModel.effects.collect { effect ->
                        effectHandler.handle(effect)
                    }
                }
                launch {
                    settingsStore.settings.collect { applySettings(it) }
                }
                observeDirectory()
            }
        }
    }

    private fun applySettings(snapshot: SettingsSnapshot) {
        val coordinator = thumbnails
        if (coordinator != null) {
            coordinator.applySettings(snapshot)
        } else {
            pickerViewModel.setDisplaySettings(
                wrapFileNames = snapshot.wrapFilenames,
                thumbnailsVisible = false,
                thumbnailSizeLimit = snapshot.thumbnailSizeLimit,
            )
        }
    }

    private fun directoryMaker(): RemoteFolderPickerDirectoryMaker? {
        val instance = rclone ?: return null
        return object : RemoteFolderPickerDirectoryMaker {
            override suspend fun makeDirectory(
                remote: RemoteItem,
                path: String,
                startAtRoot: Boolean,
            ): Boolean = instance.makeDirectoryCancellable(remote, path, startAtRoot)
        }
    }

    private fun deliverDirectoryResult(
        path: String,
        remoteName: String?,
        rootMode: Boolean,
    ) {
        parentFragmentManager.setFragmentResult(
            REQUEST_KEY,
            Bundle().apply {
                putString(RESULT_PATH, path)
                putString(RESULT_REMOTE, remoteName)
                putBoolean(RESULT_ROOT_MODE, rootMode)
            },
        )
    }

    private fun saveSortOrder(sortOrder: Int) {
        val context = hostContext ?: return
        ExplorerSorting.writeSortOrder(context, sortOrder)
    }

    private fun saveGoToPreference(
        startAtRoot: Boolean,
        isSetAsDefault: Boolean,
    ) {
        val context = hostContext ?: return
        if (remote?.isRemoteType(RemoteItem.SFTP) != true) return
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val editor = sharedPreferences.edit()
        if (isSetAsDefault) {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), true)
            editor.putBoolean(getString(R.string.pref_key_start_at_root), startAtRoot)
        } else {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), false)
        }
        editor.apply()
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
