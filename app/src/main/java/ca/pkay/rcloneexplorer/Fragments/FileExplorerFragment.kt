@file:Suppress("LargeClass", "TooManyFunctions", "LongMethod")

package ca.pkay.rcloneexplorer.Fragments

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.res.ResourcesCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.FilePropertiesDialog
import ca.pkay.rcloneexplorer.Dialogs.GoToDialog
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.LinkDialog
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Dialogs.OpenAsDialog
import ca.pkay.rcloneexplorer.Dialogs.ServeDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.DirectoryViewModel
import ca.pkay.rcloneexplorer.FilePicker
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FileExplorerRecyclerViewAdapter
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.file.FileOpenCoordinator
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.shell.ExplorerChrome
import ca.pkay.rcloneexplorer.shell.ExplorerChromeHost
import ca.pkay.rcloneexplorer.shell.ExplorerChromeListener
import ca.pkay.rcloneexplorer.shell.ExplorerNavigationIcon
import ca.pkay.rcloneexplorer.shell.SearchClearAction
import ca.pkay.rcloneexplorer.shell.nextSearchClearAction
import ca.pkay.rcloneexplorer.ui.ExplorerBreadcrumb
import ca.pkay.rcloneexplorer.ui.ExplorerChromeMode
import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerEvent
import ca.pkay.rcloneexplorer.ui.ExplorerLogic
import ca.pkay.rcloneexplorer.ui.ExplorerMutation
import ca.pkay.rcloneexplorer.ui.ExplorerOpenMode
import ca.pkay.rcloneexplorer.ui.ExplorerSavedState
import ca.pkay.rcloneexplorer.ui.ExplorerStartState
import ca.pkay.rcloneexplorer.ui.ExplorerThumbnailParams
import ca.pkay.rcloneexplorer.ui.ExplorerToast
import ca.pkay.rcloneexplorer.ui.ExplorerUiState
import ca.pkay.rcloneexplorer.ui.ExplorerViewModel
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivity
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartForegroundService
import ca.pkay.rcloneexplorer.util.ExplorerSorting
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import com.leinardi.android.speeddial.SpeedDialActionItem
import com.leinardi.android.speeddial.SpeedDialOverlayLayout
import com.leinardi.android.speeddial.SpeedDialView
import es.dmoral.toasty.Toasty
import jp.wasabeef.recyclerview.animators.LandingAnimator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.ArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@Suppress("LargeClass", "TooManyFunctions")
class FileExplorerFragment :
    Fragment(),
    FileExplorerRecyclerViewAdapter.OnClickListener,
    SwipeRefreshLayout.OnRefreshListener,
    OpenAsDialog.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks,
    SortDialog.OnClickListener,
    ServeDialog.Callback {
    private var originalToolbarTitle: String? = null
    private lateinit var chrome: ExplorerChrome
    private lateinit var rclone: Rclone
    private lateinit var remote: RemoteItem
    private lateinit var remoteName: String
    private var hostContext: Context? = null
    private var recyclerViewAdapter: FileExplorerRecyclerViewAdapter? = null
    private lateinit var recyclerViewLinearLayoutManager: LinearLayoutManager
    private var swipeRefreshLayout: SwipeRefreshLayout? = null
    private val listing by lazy { ViewModelProvider(this)[DirectoryViewModel::class.java] }
    private val explorerViewModel by lazy { ViewModelProvider(this)[ExplorerViewModel::class.java] }
    private var currentState = ExplorerUiState()
    private var isRunning = false
    private var fab: SpeedDialView? = null
    private var menuSort: MenuItem? = null
    private var menuSelectAll: MenuItem? = null
    private var menuGoTo: MenuItem? = null
    private var menuLink: MenuItem? = null
    private var menuHttpServe: MenuItem? = null
    private var menuSync: MenuItem? = null
    private var menuEmptyTrash: MenuItem? = null
    private var isThumbnailsServiceRunning = false
    private var goToDefaultSet = false
    private var showGoToDialogOnCreate = false
    private var showThumbnails = false
    private var displaySettings: SettingsSnapshot? = null
    private var thumbnailServerAuth: String? = null
    private var thumbnailServerPort = 0
    private var thumbnailInitJob: Job? = null
    private var receiverRegistered = false
    private var fileMenuAnchor: View? = null
    private var suppressSearchQueryCallback = false
    private var searchChromeShown = false
    private var lastChromeMode: ExplorerChromeMode? = null
    private var lastRenderedTitle: String? = null
    private var lastNavigationIcon: ExplorerNavigationIcon? = null
    private var lastRenderedBreadcrumbs: List<ExplorerBreadcrumb>? = null
    private var lastScrollToken: Int = -1

    private val explorerChromeListener =
        object : ExplorerChromeListener {
            override fun onSearchButtonClicked() {
                explorerViewModel.onEvent(
                    ExplorerEvent.SearchToggled(queryEmpty = chrome.isSearchQueryEmpty()),
                )
            }

            override fun onSearchQueryChanged(query: String) {
                if (suppressSearchQueryCallback) return
                explorerViewModel.onEvent(ExplorerEvent.SearchQueryChanged(query))
            }

            override fun onSearchClearClicked() {
                val event =
                    when (nextSearchClearAction(chrome.isSearchQueryEmpty())) {
                        SearchClearAction.EXIT_SEARCH -> {
                            ExplorerEvent.SearchToggled(queryEmpty = true)
                        }

                        SearchClearAction.CLEAR_QUERY -> {
                            ExplorerEvent.SearchClearClicked(queryEmpty = false)
                        }
                    }
                explorerViewModel.onEvent(event)
            }

            override fun onBreadcrumbClicked(path: String?) {
                val target = path ?: return
                explorerViewModel.onEvent(ExplorerEvent.BreadcrumbClicked(target))
            }

            override fun onDownloadClicked() {
                explorerViewModel.onEvent(ExplorerEvent.DownloadSelected)
            }

            override fun onMoveClicked() {
                explorerViewModel.onEvent(ExplorerEvent.MoveSelected)
            }

            override fun onRenameClicked() {
                explorerViewModel.onEvent(ExplorerEvent.RenameSelected)
            }

            override fun onDeleteClicked() {
                explorerViewModel.onEvent(ExplorerEvent.DeleteSelected)
            }

            override fun onMoveCancelClicked() {
                explorerViewModel.onEvent(ExplorerEvent.CancelMove)
            }

            override fun onMoveConfirmClicked() {
                explorerViewModel.onEvent(ExplorerEvent.ConfirmMove)
            }

            override fun onNewFolderClicked() {
                explorerViewModel.onEvent(ExplorerEvent.NewFolderDialogRequested)
            }
        }

    private val uploadLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val data = result.data ?: return@registerForActivityResult

                @Suppress("UNCHECKED_CAST")
                val files =
                    data.getSerializableExtra(FilePicker.FILE_PICKER_RESULT) as? ArrayList<File>
                        ?: return@registerForActivityResult
                if (files.isNotEmpty()) {
                    explorerViewModel.onEvent(
                        ExplorerEvent.UploadFilesSelected(files.map { it.path }),
                    )
                }
            }
        }

    private val downloadLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode != Activity.RESULT_OK) {
                explorerViewModel.onEvent(ExplorerEvent.DownloadCancelled)
                return@registerForActivityResult
            }
            val selectedPath =
                result.data?.getStringExtra(FilePicker.FILE_PICKER_RESULT)
                    ?: return@registerForActivityResult
            explorerViewModel.onEvent(ExplorerEvent.DownloadDestinationSelected(selectedPath))
        }

    private val syncLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val path =
                    result.data?.getStringExtra(FilePicker.FILE_PICKER_RESULT)
                        ?: return@registerForActivityResult
                explorerViewModel.onEvent(ExplorerEvent.SyncDestinationSelected(path))
            }
        }

    private val streamLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) {
            val ctx = context ?: return@registerForActivityResult
            ctx.stopService(Intent(ctx, StreamingService::class.java))
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = arguments ?: return
        val ctx = context ?: return
        chrome = (ctx as ExplorerChromeHost).explorerChrome()
        setHasOptionsMenu(true)

        val remoteItem = args.getParcelable<RemoteItem>(ARG_REMOTE) ?: return
        remote = remoteItem
        remoteName = remoteItem.name
        hostContext = ctx
        rclone = ctx.appContainer.rclone

        originalToolbarTitle = chrome.currentTitle()?.toString() ?: ""

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        val sortOrder = ExplorerSorting.readSortOrder(sharedPreferences)
        goToDefaultSet =
            remoteItem.isRemoteType(RemoteItem.SFTP) &&
            sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)
        var startAtRoot = false
        if (goToDefaultSet) {
            startAtRoot =
                sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }
        val settings = ctx.appContainer.settingsStore.current()
        displaySettings = settings
        showThumbnails = settings.showThumbnails
        val rawRestored = ExplorerSavedState.read(savedInstanceState)
        val restored =
            if (remoteItem.isRemoteType(RemoteItem.SFTP)) {
                rawRestored
            } else {
                rawRestored?.copy(startAtRoot = false)
            }
        showGoToDialogOnCreate =
            remoteItem.isRemoteType(RemoteItem.SFTP) &&
            !goToDefaultSet &&
            savedInstanceState == null
        explorerViewModel.initialize(
            ExplorerStartState(
                remoteName = remoteItem.name,
                remoteDisplayName = remoteItem.displayName,
                sortOrder = sortOrder,
                startAtRoot = startAtRoot,
                restored = restored,
                loadDirectory = !showGoToDialogOnCreate,
                wrapFileNames = settings.wrapFilenames,
                thumbnailsVisible =
                    settings.showThumbnails && remoteItem.isRemoteType(RemoteItem.SAFW),
                thumbnailSizeLimit = settings.thumbnailSizeLimit,
            ),
        )
        currentState = explorerViewModel.state.value
        setTitleForCurrentMode()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        if (!::chrome.isInitialized || !::remote.isInitialized) return null
        val view = inflater.inflate(R.layout.fragment_file_explorer_list, container, false)
        chrome.bind(explorerChromeListener, view)
        lastChromeMode = null
        searchChromeShown = false
        lastRenderedTitle = null
        lastNavigationIcon = null
        lastRenderedBreadcrumbs = null
        lastScrollToken = -1
        fileMenuAnchor = null

        swipeRefreshLayout = view.findViewById(R.id.file_explorer_srl)
        swipeRefreshLayout?.setOnRefreshListener(this)

        val context = view.context
        val recyclerView = view.findViewById<RecyclerView>(R.id.file_explorer_list)
        recyclerViewLinearLayoutManager = LinearLayoutManager(context)
        recyclerView.itemAnimator = LandingAnimator()
        recyclerView.layoutManager = recyclerViewLinearLayoutManager
        val emptyFolderView = view.findViewById<View>(R.id.empty_folder_view)
        val noSearchResultsView = view.findViewById<View>(R.id.no_search_results_view)
        recyclerViewAdapter =
            FileExplorerRecyclerViewAdapter(context, emptyFolderView, noSearchResultsView, this)
        recyclerView.adapter = recyclerViewAdapter

        val speedDial = view.findViewById<SpeedDialView>(R.id.fab_fragment_file_explorer_list)
        fab = speedDial
        speedDial.setOverlayLayout(view.findViewById<SpeedDialOverlayLayout>(R.id.fab_overlay))
        speedDial.setOnActionSelectedListener { actionItem ->
            when (actionItem.id) {
                R.id.fab_add_folder -> {
                    explorerViewModel.onEvent(ExplorerEvent.NewFolderDialogRequested)
                }

                R.id.fab_upload -> {
                    explorerViewModel.onEvent(ExplorerEvent.UploadRequested)
                }
            }
            false
        }
        speedDial.addActionItem(
            SpeedDialActionItem
                .Builder(R.id.fab_upload, R.drawable.ic_file_upload)
                .setFabImageTintColor(
                    ResourcesCompat.getColor(resources, R.color.colorAccent, context.theme),
                ).setLabel(getString(R.string.fab_upload_files))
                .create(),
        )
        speedDial.addActionItem(
            SpeedDialActionItem
                .Builder(R.id.fab_add_folder, R.drawable.ic_create_new_folder)
                .setFabImageTintColor(
                    ResourcesCompat.getColor(resources, R.color.colorAccent, context.theme),
                ).setLabel(getString(R.string.fab_new_folder))
                .create(),
        )

        chrome.setBreadcrumbsVisible(true)
        chrome.setSearchButtonVisible(true)
        view.findViewById<View>(R.id.background)?.setOnClickListener {
            explorerViewModel.onEvent(ExplorerEvent.BackgroundClicked)
        }

        if (showGoToDialogOnCreate) {
            showGoToDialogOnCreate = false
            showSFTPgoToDialog()
        }
        isRunning = true
        return view
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        renderState(explorerViewModel.state.value)
        val settingsStore = requireContext().appContainer.settingsStore
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    explorerViewModel.state.collect { state -> renderState(state) }
                }
                launch {
                    explorerViewModel.effects.collect { effect -> handleEffect(effect) }
                }
                launch {
                    settingsStore.settings.collect { settings -> applySettings(settings) }
                }
                observeDirectory()
            }
        }
        explorerViewModel.onViewAvailable()
    }

    override fun onStart() {
        super.onStart()
        registerReceivers()
        if (showThumbnails) {
            if (thumbnailParamsAvailable()) {
                startThumbnailService()
            } else {
                ensureThumbnailParams()
            }
        }
        explorerViewModel.onStart()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::remote.isInitialized) return
        ExplorerSavedState.write(outState, explorerViewModel.snapshotForSave())
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
        isRunning = true
    }

    override fun onStop() {
        super.onStop()
        stopThumbnailService()
        unregisterReceivers()
    }

    override fun onDestroyView() {
        explorerViewModel.onViewDestroyed()
        listing.cancel()
        unregisterReceivers()
        thumbnailInitJob?.cancel()
        thumbnailInitJob = null
        releaseExplorerChrome()
        recyclerViewAdapter = null
        swipeRefreshLayout = null
        fileMenuAnchor = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        if (activity?.isChangingConfigurations != true) {
            listing.cancel()
        }
        super.onDestroy()
    }

    override fun onDetach() {
        unregisterReceivers()
        listing.cancel()
        releaseExplorerChrome()
        hostContext = null
        isRunning = false
        super.onDetach()
    }

    private fun setFabBehaviour(enableSnackBarBehaviour: Boolean) {
        val speedDial = fab ?: return
        val params = speedDial.layoutParams as? CoordinatorLayout.LayoutParams ?: return
        if (enableSnackBarBehaviour) {
            params.behavior = SpeedDialView.ScrollingViewSnackbarBehavior()
        } else {
            params.behavior = SpeedDialView.NoBehavior()
        }
        speedDial.requestLayout()
    }

    private fun remoteTitle(): String =
        if (remote.isCrypt) {
            "crypt (${remote.typeReadable})"
        } else {
            remote.typeReadable
        }

    private fun desiredTitle(state: ExplorerUiState): String =
        when (state.chromeMode) {
            ExplorerChromeMode.MOVE -> {
                getString(R.string.select_destination)
            }

            ExplorerChromeMode.SELECTION -> {
                "${state.selectedItems.size} ${getString(R.string.selected)}"
            }

            ExplorerChromeMode.NORMAL -> {
                remoteTitle()
            }
        }

    private fun setTitleForCurrentMode() {
        if (!::remote.isInitialized) return
        val title = desiredTitle(explorerViewModel.state.value)
        chrome.setTitle(title)
        lastRenderedTitle = title
    }

    private fun renderState(state: ExplorerUiState) {
        currentState = state
        swipeRefreshLayout?.isRefreshing = state.loading
        recyclerViewAdapter?.renderState(state)
        updateChromeMode(state)
        updateTitle(state)
        updateOptionsMenuVisibility(state)
        ensureSearchChrome(state)
        renderBreadcrumbs(state.breadcrumbs)
        restoreScrollIfNeeded(state)
    }

    private fun updateChromeMode(state: ExplorerUiState) {
        val mode = state.chromeMode
        val previous = lastChromeMode
        when (mode) {
            ExplorerChromeMode.NORMAL -> applyNormalChrome(previous)
            ExplorerChromeMode.SELECTION -> applySelectionChrome(previous, state)
            ExplorerChromeMode.MOVE -> applyMoveChrome(previous)
        }
        val navIcon =
            if (mode == ExplorerChromeMode.NORMAL) {
                ExplorerNavigationIcon.MENU
            } else {
                ExplorerNavigationIcon.CANCEL
            }
        if (lastNavigationIcon != navIcon) {
            chrome.setNavigationIcon(navIcon)
            lastNavigationIcon = navIcon
        }
        lastChromeMode = mode
    }

    private fun applyNormalChrome(previous: ExplorerChromeMode?) {
        if (previous == ExplorerChromeMode.NORMAL) return
        chrome.hideSelectionBar()
        chrome.hideMoveBar()
        val speedDial = fab ?: return
        if (previous == ExplorerChromeMode.SELECTION || previous == ExplorerChromeMode.MOVE) {
            speedDial.show()
        }
        speedDial.visibility = View.VISIBLE
        setFabBehaviour(true)
    }

    private fun applySelectionChrome(
        previous: ExplorerChromeMode?,
        state: ExplorerUiState,
    ) {
        if (previous != ExplorerChromeMode.SELECTION) {
            chrome.showSelectionBar()
            chrome.hideMoveBar()
            fab?.hide()
            fab?.visibility = View.INVISIBLE
            setFabBehaviour(false)
        }
        chrome.setRenameEnabled(state.renameEnabled)
    }

    private fun applyMoveChrome(previous: ExplorerChromeMode?) {
        if (previous == ExplorerChromeMode.MOVE) return
        chrome.hideSelectionBar()
        chrome.showMoveBar()
        fab?.hide()
        fab?.visibility = View.INVISIBLE
        setFabBehaviour(false)
    }

    private fun updateTitle(state: ExplorerUiState) {
        val title = desiredTitle(state)
        if (lastRenderedTitle == title) return
        chrome.setTitle(title)
        lastRenderedTitle = title
    }

    private fun updateOptionsMenuVisibility(state: ExplorerUiState) {
        if (!::remote.isInitialized) return
        val capabilities = ExplorerLogic.folderMenuCapabilities(remote, state.chromeMode)
        menuSort?.isVisible = capabilities.sortVisible
        menuSelectAll?.isVisible = capabilities.selectAllVisible
        menuGoTo?.isVisible = capabilities.goToVisible
        menuLink?.isVisible = capabilities.linkVisible
        menuHttpServe?.isVisible = capabilities.serveVisible
        menuSync?.isVisible = capabilities.syncVisible
        menuEmptyTrash?.isVisible = capabilities.emptyTrashVisible
    }

    private fun ensureSearchChrome(state: ExplorerUiState) {
        if (state.searchMode) {
            if (!searchChromeShown) {
                restoreSearchChrome(state.searchString.orEmpty(), requestFocus = true)
                searchChromeShown = true
            }
        } else if (searchChromeShown) {
            chrome.hideSearch()
            searchChromeShown = false
        }
    }

    private fun restoreSearchChrome(
        query: String,
        requestFocus: Boolean,
    ) = chrome.restoreSearch(query, requestFocus)

    private fun setSearchQuerySilently(query: String) {
        suppressSearchQueryCallback = true
        try {
            chrome.setSearchQuery(query)
        } finally {
            suppressSearchQueryCallback = false
        }
    }

    private fun renderBreadcrumbs(breadcrumbs: List<ExplorerBreadcrumb>) {
        if (lastRenderedBreadcrumbs == breadcrumbs) return
        chrome.clearBreadcrumbs()
        breadcrumbs.forEach { crumb -> chrome.addBreadcrumb(crumb.title, crumb.path) }
        lastRenderedBreadcrumbs = breadcrumbs
    }

    private fun restoreScrollIfNeeded(state: ExplorerUiState) {
        if (state.scrollToken == lastScrollToken) return
        lastScrollToken = state.scrollToken
        val position = state.scrollPosition
        if (position != null && ::recyclerViewLinearLayoutManager.isInitialized) {
            recyclerViewLinearLayoutManager.scrollToPositionWithOffset(position, state.scrollOffset)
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
                if (!::remoteName.isInitialized || remoteName != broadcastRemote) {
                    return
                }
                val broadcastPath =
                    intent.getStringExtra(getString(R.string.background_service_broadcast_data_path))
                val broadcastPath2 =
                    intent.getStringExtra(getString(R.string.background_service_broadcast_data_path2))
                val paths = listOfNotNull(broadcastPath, broadcastPath2)
                if (paths.isEmpty()) return
                explorerViewModel.onEvent(
                    ExplorerEvent.ContentChanged(paths = paths, remoteName = remoteName),
                )
            }
        }

    override fun onCreateOptionsMenu(
        menu: Menu,
        inflater: MenuInflater,
    ) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.file_explorer_folder_menu, menu)
        menuSort = menu.findItem(R.id.action_sort)
        menuSelectAll = menu.findItem(R.id.action_select_all)
        menuGoTo = menu.findItem(R.id.action_go_to)
        menuLink = menu.findItem(R.id.action_link)
        menuHttpServe = menu.findItem(R.id.action_serve)
        menuSync = menu.findItem(R.id.action_sync)
        menuEmptyTrash = menu.findItem(R.id.action_empty_trash)
        updateOptionsMenuVisibility(explorerViewModel.state.value)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_sort -> {
                explorerViewModel.onEvent(ExplorerEvent.SortDialogRequested)
                true
            }

            R.id.action_select_all -> {
                explorerViewModel.onEvent(ExplorerEvent.SelectAll)
                true
            }

            R.id.action_serve -> {
                explorerViewModel.onEvent(ExplorerEvent.ServeDialogRequested)
                true
            }

            R.id.action_empty_trash -> {
                explorerViewModel.onEvent(ExplorerEvent.EmptyTrashRequested)
                true
            }

            R.id.action_link -> {
                explorerViewModel.onEvent(ExplorerEvent.LinkRequested(currentState.currentPath))
                true
            }

            R.id.action_sync -> {
                explorerViewModel.onEvent(ExplorerEvent.SyncRequested(currentState.currentPath))
                true
            }

            R.id.action_go_to -> {
                explorerViewModel.onEvent(ExplorerEvent.GoToDialogRequested)
                true
            }

            android.R.id.home -> {
                when {
                    currentState.moveMode -> {
                        explorerViewModel.onEvent(ExplorerEvent.CancelMove)
                    }

                    currentState.selectedItems.isNotEmpty() -> {
                        explorerViewModel.onEvent(ExplorerEvent.CancelSelection)
                    }

                    else -> {
                        chrome.openNavigationDrawer()
                    }
                }
                true
            }

            else -> {
                super.onOptionsItemSelected(item)
            }
        }

    override fun onRefresh() {
        explorerViewModel.onEvent(ExplorerEvent.Refresh)
    }

    private fun startThumbnailService() {
        val context = hostContext ?: return
        if (!remote.isRemoteType(RemoteItem.SAFW) && !isThumbnailsServiceRunning) {
            if (thumbnailParamsAvailable()) {
                val serveIntent = Intent(context, ThumbnailsLoadingService::class.java)
                serveIntent.putExtra(ThumbnailsLoadingService.REMOTE_ARG, remote)
                serveIntent.putExtra(ThumbnailsLoadingService.HIDDEN_PATH, thumbnailServerAuth)
                serveIntent.putExtra(ThumbnailsLoadingService.SERVER_PORT, thumbnailServerPort)
                serveIntent.putExtra(
                    ThumbnailsLoadingService.SERVE_ROOT_MODE,
                    currentState.startAtRoot,
                )
                tryStartForegroundService(context, serveIntent)
                isThumbnailsServiceRunning = true
            } else {
                // safdav also serves files for thumbnails
                ensureThumbnailParams()
            }
        }
    }

    private fun stopThumbnailService() {
        if (!isThumbnailsServiceRunning) return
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
        explorerViewModel.onEvent(
            ExplorerEvent.SetDisplaySettings(
                wrapFileNames = snapshot.wrapFilenames,
                thumbnailsVisible = snapshot.showThumbnails && thumbnailParamsAvailable(),
                thumbnailSizeLimit = snapshot.thumbnailSizeLimit,
            ),
        )
    }

    private fun thumbnailParamsAvailable(): Boolean =
        remote.isRemoteType(RemoteItem.SAFW) ||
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
                            ExplorerThumbnailParams.create(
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

    private fun showSFTPgoToDialog() {
        if (fragmentManager == null) return
        GoToDialog().show(childFragmentManager, "go to dialog")
    }

    override fun onRootClicked(isSetAsDefault: Boolean) {
        explorerViewModel.onEvent(ExplorerEvent.GoToRoot(isSetAsDefault))
    }

    override fun onHomeClicked(isSetAsDefault: Boolean) {
        explorerViewModel.onEvent(ExplorerEvent.GoToHome(isSetAsDefault))
    }

    override fun onPositive(
        tag: String?,
        input: String,
    ) {
        when (tag) {
            "new dir" -> explorerViewModel.onEvent(ExplorerEvent.CreateFolderSubmitted(input))
            "rename file" -> explorerViewModel.onEvent(ExplorerEvent.RenameSubmitted(input))
        }
    }

    override fun onPositiveButtonClick(
        sortById: Int,
        sortOrderId: Int,
    ) {
        explorerViewModel.onEvent(ExplorerEvent.SortSelected(sortById, sortOrderId))
    }

    override fun onServeOptionsSelected(
        protocol: Int,
        allowRemoteAccess: Boolean,
        user: String,
        password: String,
    ) {
        val context = context ?: return
        // GH-87: Release old stream
        context.stopService(Intent(context, StreamingService::class.java))

        val intent = Intent(context, StreamingService::class.java)
        intent.putExtra(StreamingService.SERVE_PATH_ARG, currentState.currentPath)
        intent.putExtra(StreamingService.REMOTE_ARG, remote)
        intent.putExtra(StreamingService.SERVE_ROOT_MODE, currentState.startAtRoot)
        intent.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
        intent.putExtra(StreamingService.ALLOW_REMOTE_ACCESS, allowRemoteAccess)
        intent.putExtra(StreamingService.AUTHENTICATION_USERNAME, user)
        intent.putExtra(StreamingService.AUTHENTICATION_PASSWORD, password)

        when (protocol) {
            Rclone.SERVE_PROTOCOL_HTTP -> {
                intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_HTTP)
            }

            Rclone.SERVE_PROTOCOL_FTP -> {
                intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_FTP)
            }

            Rclone.SERVE_PROTOCOL_DLNA -> {
                intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_DLNA)
            }

            Rclone.SERVE_PROTOCOL_WEBDAV -> {
                intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_WEBDAV)
            }

            else -> {
                return
            }
        }
        tryStartForegroundService(context, intent)
    }

    override fun onFileClicked(fileItem: FileItem) {
        onItemClicked(fileItem, currentState.items.indexOf(fileItem))
    }

    override fun onDirectoryClicked(
        fileItem: FileItem,
        position: Int,
    ) {
        onItemClicked(fileItem, position)
    }

    override fun onFilesSelected() = Unit

    override fun onFileDeselected() = Unit

    override fun onFileOptionsClicked(
        view: View,
        fileItem: FileItem,
    ) {
        onItemOptionsClicked(view, fileItem)
    }

    override fun onItemClicked(
        fileItem: FileItem,
        position: Int,
    ) {
        explorerViewModel.onEvent(ExplorerEvent.ItemClicked(fileItem, position))
    }

    override fun onItemLongClicked(fileItem: FileItem) {
        explorerViewModel.onEvent(ExplorerEvent.ItemLongClicked(fileItem))
    }

    override fun onItemIconClicked(fileItem: FileItem) {
        explorerViewModel.onEvent(ExplorerEvent.ItemIconClicked(fileItem))
    }

    override fun onItemOptionsClicked(
        view: View,
        fileItem: FileItem,
    ) {
        fileMenuAnchor = view
        explorerViewModel.onEvent(ExplorerEvent.ItemOptionsClicked(fileItem))
    }

    override fun getThumbnailServerParams(): Array<String> =
        arrayOf(
            (thumbnailServerAuth ?: "") + "/" + remote.name,
            thumbnailServerPort.toString(),
        )

    override fun onClickText(fileItem: FileItem) {
        explorerViewModel.onEvent(
            ExplorerEvent.OpenAsOptionSelected(fileItem, ExplorerOpenMode.TEXT),
        )
    }

    override fun onClickAudio(fileItem: FileItem) {
        explorerViewModel.onEvent(
            ExplorerEvent.OpenAsOptionSelected(fileItem, ExplorerOpenMode.AUDIO),
        )
    }

    override fun onClickVideo(fileItem: FileItem) {
        explorerViewModel.onEvent(
            ExplorerEvent.OpenAsOptionSelected(fileItem, ExplorerOpenMode.VIDEO),
        )
    }

    override fun onClickImage(fileItem: FileItem) {
        explorerViewModel.onEvent(
            ExplorerEvent.OpenAsOptionSelected(fileItem, ExplorerOpenMode.IMAGE),
        )
    }

    fun onBackButtonPressed(): Boolean =
        explorerViewModel.onBackPressed(
            fabOpen = fab?.isOpen == true,
            searchQueryEmpty = chrome.isSearchQueryEmpty(),
        )

    private fun handleEffect(effect: ExplorerEffect) {
        handleNavigationEffect(effect)
        handleDialogEffect(effect)
        handleItemEffect(effect)
        handleTransferEffect(effect)
    }

    private fun handleNavigationEffect(effect: ExplorerEffect) {
        when (effect) {
            ExplorerEffect.CancelListing -> {
                listing.cancel()
            }

            is ExplorerEffect.LoadDirectory -> {
                handleLoadDirectory(effect)
            }

            ExplorerEffect.CloseFab -> {
                fab?.close(true)
            }

            is ExplorerEffect.ReplaceBreadcrumbs -> {
                renderBreadcrumbs(effect.breadcrumbs)
            }

            is ExplorerEffect.SaveSortOrder -> {
                val ctx = hostContext
                if (ctx != null) {
                    ExplorerSorting.writeSortOrder(ctx, effect.sortOrder)
                }
            }

            is ExplorerEffect.SaveGoToPreference -> {
                saveGoToPreference(effect)
            }

            ExplorerEffect.ShowSearch -> {
                if (!searchChromeShown) {
                    chrome.showSearch(requestFocus = true)
                    searchChromeShown = true
                }
            }

            ExplorerEffect.HideSearch -> {
                chrome.hideSearch()
                searchChromeShown = false
            }

            is ExplorerEffect.SetSearchQuery -> {
                setSearchQuerySilently(effect.query)
            }

            ExplorerEffect.HideSearchKeyboard -> {
                chrome.hideSearchKeyboard()
            }

            else -> {
                Unit
            }
        }
    }

    private fun handleDialogEffect(effect: ExplorerEffect) {
        when (effect) {
            ExplorerEffect.ShowDirectoryError -> {
                showToast(R.string.error_getting_dir_content, ToastKind.ERROR)
            }

            ExplorerEffect.ShowLocalStorageUnavailable -> {
                showToast(R.string.local_storage_unavailable, ToastKind.ERROR)
            }

            ExplorerEffect.ShowNewFolderDialog -> {
                showNewFolderDialog()
            }

            is ExplorerEffect.ShowSortDialog -> {
                showSortDialog(effect.sortOrder)
            }

            is ExplorerEffect.ShowRenameDialog -> {
                showRenameDialog(effect.itemName)
            }

            ExplorerEffect.ShowServeDialog -> {
                if (fragmentManager != null) {
                    ServeDialog().show(childFragmentManager, "serve dialog")
                }
            }

            ExplorerEffect.ShowGoToDialog -> {
                showSFTPgoToDialog()
            }

            ExplorerEffect.ShowEmptyTrashDialog -> {
                showEmptyTrashDialog()
            }

            ExplorerEffect.EmptyTrash -> {
                emptyTrashConfirmed()
            }

            is ExplorerEffect.GenerateLink -> {
                generateLink(effect.path, effect.startAtRoot)
            }

            is ExplorerEffect.ShowLinkResult -> {
                showLinkResult(effect.link)
            }

            else -> {
                Unit
            }
        }
    }

    private fun handleItemEffect(effect: ExplorerEffect) {
        when (effect) {
            is ExplorerEffect.ShowDeleteDialog -> {
                showDeleteDialog(effect.items)
            }

            is ExplorerEffect.ShowFileProperties -> {
                showFileProperties(effect.item)
            }

            is ExplorerEffect.ShowOpenAsDialog -> {
                showOpenAsDialog(effect.item)
            }

            is ExplorerEffect.ShowFileServeDialog -> {
                showFileServeDialog(effect.item, effect.startAtRoot)
            }

            is ExplorerEffect.ShowFileMenu -> {
                showFileMenu(effect.item)
            }

            is ExplorerEffect.MakeDirectory -> {
                makeDirectory(effect)
            }

            is ExplorerEffect.RenameFile -> {
                renameFile(effect)
            }

            is ExplorerEffect.OpenFile -> {
                openFile(effect.item, effect.mode)
            }

            is ExplorerEffect.ShowToast -> {
                showExplorerToast(effect.toast)
            }

            else -> {
                Unit
            }
        }
    }

    private fun handleTransferEffect(effect: ExplorerEffect) {
        when (effect) {
            is ExplorerEffect.QueueDelete -> {
                queueDelete(effect)
            }

            ExplorerEffect.LaunchDownloadPicker -> {
                launchDownloadPicker()
            }

            is ExplorerEffect.QueueDownloads -> {
                queueDownloads(effect)
            }

            ExplorerEffect.LaunchUploadPicker -> {
                launchUploadPicker()
            }

            is ExplorerEffect.QueueUploads -> {
                queueUploads(effect)
            }

            is ExplorerEffect.ShowSyncDialog -> {
                showSyncDialog()
            }

            ExplorerEffect.LaunchSyncPicker -> {
                launchSyncPicker()
            }

            is ExplorerEffect.QueueSync -> {
                queueSync(effect)
            }

            is ExplorerEffect.QueueMove -> {
                queueMove(effect)
            }

            else -> {
                Unit
            }
        }
    }

    private fun handleLoadDirectory(effect: ExplorerEffect.LoadDirectory) {
        if (!::remote.isInitialized || !::rclone.isInitialized) return
        if (effect.remoteName != remote.name) return
        listing.load(rclone, remote, effect.path, effect.startAtRoot, effect.silent)
    }

    private fun saveGoToPreference(effect: ExplorerEffect.SaveGoToPreference) {
        val context = hostContext ?: return
        if (!::remote.isInitialized || !remote.isRemoteType(RemoteItem.SFTP)) return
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

    private enum class ToastKind {
        SUCCESS,
        ERROR,
        INFO,
    }

    private fun showToast(
        messageRes: Int,
        kind: ToastKind,
    ) {
        if (!isAdded) return
        val ctx = context ?: return
        val message = ctx.getString(messageRes)
        val toast =
            when (kind) {
                ToastKind.SUCCESS -> Toasty.success(ctx, message, Toast.LENGTH_SHORT, true)
                ToastKind.ERROR -> Toasty.error(ctx, message, Toast.LENGTH_SHORT, true)
                ToastKind.INFO -> Toasty.info(ctx, message, Toast.LENGTH_SHORT, true)
            }
        toast.show()
    }

    private fun showExplorerToast(toast: ExplorerToast) {
        when (toast) {
            ExplorerToast.FILE_RENAMED -> {
                showToast(R.string.file_renamed_success, ToastKind.SUCCESS)
            }

            ExplorerToast.RENAME_FAILED -> {
                showToast(R.string.error_moving_file, ToastKind.ERROR)
            }

            ExplorerToast.FOLDER_CREATED -> {
                showToast(R.string.make_directory_success, ToastKind.SUCCESS)
            }

            ExplorerToast.FOLDER_CREATION_FAILED -> {
                showToast(R.string.error_mkdir, ToastKind.ERROR)
            }

            ExplorerToast.DELETING_INFO -> {
                showToast(R.string.deleting_info, ToastKind.INFO)
            }

            ExplorerToast.MOVING_INFO -> {
                showToast(R.string.moving_info, ToastKind.INFO)
            }

            ExplorerToast.MOVE_FAILED -> {
                showToast(R.string.error_moving_file, ToastKind.ERROR)
            }

            ExplorerToast.TRASH_EMPTIED -> {
                showToast(R.string.trash_emptied, ToastKind.SUCCESS)
            }

            ExplorerToast.TRASH_EMPTY_FAILED -> {
                showToast(R.string.error_emptying_trash, ToastKind.ERROR)
            }
        }
    }

    private fun showNewFolderDialog() {
        if (fragmentManager == null) return
        InputDialog()
            .setTitle(R.string.create_new_folder)
            .setMessage(R.string.type_new_folder_name)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.okay_confirmation)
            .setTag("new dir")
            .setHint(R.string.hint_new_folder)
            .show(childFragmentManager, "input dialog")
    }

    private fun showRenameDialog(itemName: String) {
        if (fragmentManager == null) return
        InputDialog()
            .setTitle(R.string.rename_file)
            .setMessage(R.string.type_new_file_name)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.okay_confirmation)
            .setFilledText(itemName)
            .setTag("rename file")
            .show(childFragmentManager, "input dialog")
    }

    private fun showSortDialog(sortOrder: Int) {
        if (fragmentManager == null) return
        SortDialog()
            .setTitle(R.string.sort)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.ok)
            .setSortOrder(sortOrder)
            .show(childFragmentManager, "sort dialog")
    }

    private fun showEmptyTrashDialog() {
        if (!isAdded) return
        val ctx = context ?: return
        AlertDialog
            .Builder(ctx)
            .setMessage(R.string.empty_trash_confirmation)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                explorerViewModel.onEvent(ExplorerEvent.EmptyTrashConfirmed)
            }.show()
    }

    private fun showDeleteDialog(deleteList: List<FileItem>) {
        if (!isAdded) return
        val ctx = context ?: return
        val title =
            resources.getQuantityString(
                R.plurals.delete_x_items,
                deleteList.size,
                deleteList.size,
            )
        val builder = AlertDialog.Builder(ctx)
        builder
            .setTitle(title)
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.delete)) { _, _ ->
                explorerViewModel.onEvent(ExplorerEvent.DeleteConfirmed(deleteList))
            }
        if (deleteList.size == 1) {
            builder.setMessage(getString(R.string.name_will_be_deleted, deleteList[0].name))
        }
        builder.create().show()
    }

    private fun showOpenAsDialog(fileItem: FileItem) {
        if (fragmentManager == null) return
        OpenAsDialog()
            .setFileItem(fileItem)
            .show(childFragmentManager, "open as")
    }

    private fun showFileProperties(fileItem: FileItem) {
        if (fragmentManager == null) return
        val filePropertiesDialog =
            FilePropertiesDialog()
                .setFile(fileItem)
                .setRemote(remote)
        if (remote.isCrypt) {
            filePropertiesDialog.withHashCalculations(false)
        }
        filePropertiesDialog.show(childFragmentManager, "file properties")
    }

    private fun showFileServeDialog(
        fileItem: FileItem,
        startAtRoot: Boolean,
    ) {
        if (!isAdded) return
        val ctx = context ?: return
        val serveOptions = resources.getStringArray(R.array.serve_options)
        AlertDialog.Builder(ctx).apply {
            setTitle(R.string.pick_a_protocol)
            setItems(serveOptions) { _, which ->
                val intent = Intent(ctx, StreamingService::class.java)
                when (which) {
                    0 -> {
                        intent.putExtra(StreamingService.SERVE_PATH_ARG, fileItem.path)
                        intent.putExtra(StreamingService.REMOTE_ARG, remote)
                        intent.putExtra(StreamingService.SERVE_ROOT_MODE, startAtRoot)
                        intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_HTTP)
                        intent.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
                    }

                    1 -> {
                        intent.putExtra(StreamingService.SERVE_PATH_ARG, fileItem.path)
                        intent.putExtra(StreamingService.REMOTE_ARG, remote)
                        intent.putExtra(StreamingService.SERVE_ROOT_MODE, startAtRoot)
                        intent.putExtra(
                            StreamingService.SERVE_PROTOCOL,
                            StreamingService.SERVE_WEBDAV,
                        )
                        intent.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
                    }

                    else -> {
                        return@setItems
                    }
                }
                // GH-87: Release old server
                ctx.stopService(Intent(ctx, StreamingService::class.java))
                tryStartForegroundService(ctx, intent)
            }
            show()
        }
    }

    private fun showFileMenu(fileItem: FileItem) {
        val ctx = context ?: return
        val anchor = fileMenuAnchor?.takeIf { it.isAttachedToWindow } ?: view ?: return
        fileMenuAnchor = null
        val popupMenu = PopupMenu(ctx, anchor)
        popupMenu.menuInflater.inflate(R.menu.file_explorer_menu, popupMenu.menu)
        popupMenu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_file_properties -> {
                    explorerViewModel.onEvent(ExplorerEvent.PropertiesRequested(fileItem))
                }

                R.id.action_open_as -> {
                    explorerViewModel.onEvent(ExplorerEvent.OpenAsDialogRequested(fileItem))
                }

                R.id.action_serve -> {
                    explorerViewModel.onEvent(ExplorerEvent.FileServeRequested(fileItem))
                }

                R.id.action_download -> {
                    explorerViewModel.onEvent(ExplorerEvent.DownloadRequested(listOf(fileItem)))
                }

                R.id.action_move -> {
                    explorerViewModel.onEvent(ExplorerEvent.MoveRequested(listOf(fileItem)))
                }

                R.id.action_rename -> {
                    explorerViewModel.onEvent(ExplorerEvent.RenameRequested(fileItem))
                }

                R.id.action_delete -> {
                    explorerViewModel.onEvent(ExplorerEvent.DeleteRequested(listOf(fileItem)))
                }

                R.id.action_link -> {
                    explorerViewModel.onEvent(ExplorerEvent.LinkRequested(fileItem.path))
                }

                R.id.action_sync -> {
                    explorerViewModel.onEvent(ExplorerEvent.SyncRequested(fileItem.path))
                }

                else -> {
                    return@setOnMenuItemClickListener false
                }
            }
            true
        }
        popupMenu.show()
        val capabilities = ExplorerLogic.fileMenuCapabilities(fileItem, remote)
        popupMenu.menu.findItem(R.id.action_open_as).isVisible = capabilities.showOpenAs
        popupMenu.menu.findItem(R.id.action_sync).isVisible = capabilities.showSync
        popupMenu.menu.findItem(R.id.action_link).isVisible = capabilities.showLink
        popupMenu.menu.findItem(R.id.action_download).isVisible = capabilities.showDownload
    }

    private fun launchDownloadPicker() {
        val ctx = context ?: return
        val intent = Intent(ctx, FilePicker::class.java)
        intent.putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
        ActivityHelper.launchSafely(downloadLauncher, ctx, intent)
    }

    private fun queueDownloads(effect: ExplorerEffect.QueueDownloads) {
        val ctx = context ?: return
        for (downloadItem in effect.items) {
            EphemeralTaskManager.queueDownload(ctx, remote, downloadItem, effect.selectedPath)
        }
    }

    private fun launchUploadPicker() {
        val ctx = context ?: return
        val intent = Intent(ctx, FilePicker::class.java)
        ActivityHelper.launchSafely(uploadLauncher, ctx, intent)
    }

    private fun queueUploads(effect: ExplorerEffect.QueueUploads) {
        val ctx = context ?: return
        for (uploadFile in effect.paths) {
            EphemeralTaskManager.queueUpload(
                ctx,
                remote,
                uploadFile,
                effect.path,
                startAtRoot = effect.startAtRoot,
            )
        }
    }

    private fun showSyncDialog() {
        if (!isAdded) return
        val ctx = context ?: return
        val options = resources.getStringArray(R.array.sync_direction_options)
        AlertDialog
            .Builder(ctx)
            .setTitle(R.string.select_sync_direction)
            .setItems(options) { _, which ->
                val direction = ExplorerLogic.syncDirectionForOption(which)
                explorerViewModel.onEvent(ExplorerEvent.SyncDirectionSelected(direction))
            }.show()
    }

    private fun launchSyncPicker() {
        val ctx = context ?: return
        val intent = Intent(ctx, FilePicker::class.java)
        intent.putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
        ActivityHelper.launchSafely(syncLauncher, ctx, intent)
    }

    private fun queueSync(effect: ExplorerEffect.QueueSync) {
        val ctx = context ?: return
        val ephemeralTask = Task(-1)
        ephemeralTask.remoteId = effect.remoteName
        ephemeralTask.remoteType = remote.type
        ephemeralTask.localPath = effect.localPath
        ephemeralTask.direction = effect.direction
        ephemeralTask.remotePath = effect.remotePath
        ephemeralTask.syncTarget = effect.syncTarget
        SyncManager(ctx).queueEphemeral(ephemeralTask)
    }

    private fun queueDelete(effect: ExplorerEffect.QueueDelete) {
        val ctx = context ?: return
        for (deleteItem in effect.items) {
            EphemeralTaskManager.queueDelete(
                ctx,
                remote,
                deleteItem,
                effect.path,
                startAtRoot = effect.startAtRoot,
            )
        }
    }

    private fun queueMove(effect: ExplorerEffect.QueueMove) {
        val ctx = context ?: return
        for (moveItem in effect.items) {
            EphemeralTaskManager.queueMove(
                ctx,
                remote,
                effect.destinationPath,
                moveItem,
                effect.sourceParentPath,
                startAtRoot = effect.startAtRoot,
            )
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun makeDirectory(effect: ExplorerEffect.MakeDirectory) {
        if (!::remote.isInitialized || !::rclone.isInitialized) {
            explorerViewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = effect.pathWhenStarted,
                    requestId = effect.requestId,
                    mutation = ExplorerMutation.MAKE_DIRECTORY,
                    success = false,
                ),
            )
            return
        }
        val remoteItem = remote
        val rcloneInstance = rclone
        explorerViewModel.launchMutationWork {
            val result =
                try {
                    rcloneInstance.makeDirectoryCancellable(
                        remoteItem,
                        effect.newPath,
                        effect.startAtRoot,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FLog.e(TAG, "makeDirectory: unable to create folder", e)
                    false
                }
            explorerViewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = effect.pathWhenStarted,
                    requestId = effect.requestId,
                    mutation = ExplorerMutation.MAKE_DIRECTORY,
                    success = result,
                ),
            )
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun renameFile(effect: ExplorerEffect.RenameFile) {
        if (!::remote.isInitialized || !::rclone.isInitialized) {
            explorerViewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = effect.pathWhenStarted,
                    requestId = effect.requestId,
                    mutation = ExplorerMutation.RENAME,
                    success = false,
                ),
            )
            return
        }
        val remoteItem = remote
        val rcloneInstance = rclone
        explorerViewModel.launchMutationWork {
            val result =
                try {
                    withContext(Dispatchers.IO) {
                        rcloneInstance.moveTo(
                            remoteItem,
                            effect.oldPath,
                            effect.newPath,
                            effect.startAtRoot,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FLog.e(TAG, "renameFile: unable to rename file", e)
                    false
                }
            explorerViewModel.onEvent(
                ExplorerEvent.MutationFinished(
                    pathWhenStarted = effect.pathWhenStarted,
                    requestId = effect.requestId,
                    mutation = ExplorerMutation.RENAME,
                    success = result,
                ),
            )
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun emptyTrashConfirmed() {
        if (!::rclone.isInitialized) {
            explorerViewModel.onEvent(ExplorerEvent.EmptyTrashFinished(success = false))
            return
        }
        val rcloneInstance = rclone
        val name = remoteName
        explorerViewModel.launchMutationWork {
            val result =
                try {
                    withContext(Dispatchers.IO) {
                        rcloneInstance.emptyTrashCan(name)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FLog.e(TAG, "emptyTrash: unable to empty trash", e)
                    false
                }
            explorerViewModel.onEvent(ExplorerEvent.EmptyTrashFinished(result))
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun generateLink(
        linkPath: String,
        startAtRoot: Boolean,
    ) {
        val dialog =
            LoadingDialog()
                .setTitle(R.string.generating_public_link)
        if (fragmentManager != null) {
            dialog.show(childFragmentManager, "loading dialog")
        }
        val remoteItem = remote
        val rcloneInstance = rclone
        explorerViewModel.launchMutationWork {
            val link =
                try {
                    withContext(Dispatchers.IO) {
                        rcloneInstance.link(remoteItem, linkPath, startAtRoot)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FLog.e(TAG, "generateLink: unable to generate link", e)
                    null
                }
            explorerViewModel.onEvent(ExplorerEvent.LinkFinished(link))
        }
    }

    private fun showLinkResult(link: String?) {
        val ctx = context ?: return
        if (fragmentManager != null) {
            val loadingDialog =
                childFragmentManager.findFragmentByTag("loading dialog") as? DialogFragment
            Dialogs.dismissSilently(loadingDialog)
        }
        if (link == null) {
            Toasty
                .error(
                    ctx,
                    getString(R.string.error_generating_link),
                    Toast.LENGTH_SHORT,
                    true,
                ).show()
        } else {
            val linkDialog =
                LinkDialog()
                    .setLinkUrl(link)
            if (fragmentManager != null && !childFragmentManager.isStateSaved) {
                linkDialog.show(childFragmentManager, "link dialog")
            }

            val clipboardManager =
                ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (clipboardManager != null) {
                val clipData = ClipData.newPlainText("Copied link", link)
                clipboardManager.setPrimaryClip(clipData)
                Toasty
                    .info(
                        ctx,
                        getString(R.string.link_copied_to_clipboard),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            }
        }
    }

    private fun openFile(
        fileItem: FileItem,
        mode: ExplorerOpenMode,
    ) {
        when (mode) {
            ExplorerOpenMode.DEFAULT -> {
                val type = fileItem.mimeType
                if (type.startsWith("video/") || type.startsWith("audio/")) {
                    streamFile(fileItem)
                } else {
                    downloadAndOpen(fileItem)
                }
            }

            ExplorerOpenMode.TEXT -> {
                downloadAndOpen(fileItem, OPEN_AS_TEXT)
            }

            ExplorerOpenMode.IMAGE -> {
                downloadAndOpen(fileItem, OPEN_AS_IMAGE)
            }

            ExplorerOpenMode.AUDIO -> {
                streamFile(fileItem, OPEN_AS_AUDIO)
            }

            ExplorerOpenMode.VIDEO -> {
                streamFile(fileItem, OPEN_AS_VIDEO)
            }
        }
    }

    private fun downloadAndOpen(
        fileItem: FileItem,
        openAs: Int = -1,
    ) {
        val ctx =
            context ?: run {
                FLog.e(TAG, "downloadAndOpen: could not start download, context is invalid")
                return
            }
        val dialog =
            LoadingDialog()
                .setCanCancel(false)
                .setTitle(getString(R.string.loading_file))
                .setNegativeButton(getString(R.string.cancel))
        val coordinator = FileOpenCoordinator(ctx, rclone)
        val processRef = AtomicReference<Process?>()
        val downloadCancelled = AtomicBoolean(false)
        var job: Job? = null
        job =
            viewLifecycleOwner.lifecycleScope.launch {
                val file =
                    try {
                        coordinator.downloadToCache(
                            remote,
                            fileItem,
                            onProcess = { processRef.set(it) },
                            isCancelled = { downloadCancelled.get() },
                        )
                    } catch (e: CancellationException) {
                        Dialogs.dismissSilently(dialog)
                        throw e
                    }
                Dialogs.dismissSilently(dialog)
                if (file == null) return@launch
                val currentContext =
                    context ?: run {
                        FLog.e(
                            TAG,
                            "Cannot provide file %s using dead context",
                            file.absolutePath,
                        )
                        return@launch
                    }
                val intent =
                    FileOpenCoordinator(currentContext, rclone)
                        .createOpenIntent(file, fileItem.mimeType, openAs)
                tryStartActivity(currentContext, intent)
            }
        dialog.setOnNegativeListener {
            downloadCancelled.set(true)
            processRef.get()?.destroy()
            job?.cancel()
        }
        if (fragmentManager != null) {
            dialog.show(childFragmentManager, "loading dialog")
        }
    }

    private fun streamFile(
        fileItem: FileItem,
        openAs: Int = -1,
    ) {
        val ctx =
            context ?: run {
                FLog.w(STREAM_TASK_TAG, "streamFile: could not start stream, context is invalid")
                return
            }
        val dialog =
            LoadingDialog()
                .setCanCancel(false)
                .setTitle(R.string.loading)
        val serveRef = AtomicReference<Intent?>()
        if (fragmentManager != null) {
            dialog.show(childFragmentManager, "loading dialog")
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val coordinator = FileOpenCoordinator(ctx, rclone)
            val viewIntent =
                try {
                    coordinator.startStream(remote, fileItem, openAs) { serveRef.set(it) }
                } catch (e: CancellationException) {
                    serveRef.get()?.let { ctx.stopService(it) }
                    Dialogs.dismissSilently(dialog)
                    throw e
                }
            Dialogs.dismissSilently(dialog)
            if (!isRunning) {
                FLog.w(
                    STREAM_TASK_TAG,
                    "Streaming failed: user navigated away before stream could load",
                )
                serveRef.get()?.let { ctx.stopService(it) }
                return@launch
            }
            if (viewIntent != null) {
                ActivityHelper.launchSafely(streamLauncher, context, viewIntent)
            } else {
                val currentContext = context ?: return@launch
                Toasty
                    .error(
                        currentContext,
                        getString(R.string.streaming_task_failed),
                        Toast.LENGTH_LONG,
                        true,
                    ).show()
                serveRef.get()?.let { ctx.stopService(it) }
            }
        }
    }

    private suspend fun observeDirectory() {
        listing.state.collect { result ->
            if (result == null || result.loading) return@collect
            if (result.remote != remoteName) return@collect
            if (result.path != explorerViewModel.state.value.currentPath) return@collect
            if (!explorerViewModel.claimListing(result)) return@collect
            explorerViewModel.onDirectoryLoaded(result.path, result.items, result.silent, result.error)
        }
    }

    private fun releaseExplorerChrome() {
        if (!::chrome.isInitialized) return
        if (chrome.unbind(explorerChromeListener)) {
            chrome.clearBreadcrumbs()
            chrome.setBreadcrumbsVisible(false)
            chrome.hideSearchBar()
            chrome.setTitle(originalToolbarTitle ?: "")
            chrome.setNavigationIcon(ExplorerNavigationIcon.MENU)
        }
    }

    companion object {
        private const val TAG = "FileExplorerFragment"
        private const val STREAM_TASK_TAG = "StreamTask"
        private const val ARG_REMOTE = "remote_param"
        private const val OPEN_AS_TEXT = 1
        private const val OPEN_AS_IMAGE = 2
        private const val OPEN_AS_VIDEO = 0
        private const val OPEN_AS_AUDIO = 1

        @JvmStatic
        fun newInstance(remoteItem: RemoteItem): FileExplorerFragment {
            val fragment = FileExplorerFragment()
            val args = Bundle()
            args.putParcelable(ARG_REMOTE, remoteItem)
            fragment.arguments = args
            return fragment
        }
    }
}
