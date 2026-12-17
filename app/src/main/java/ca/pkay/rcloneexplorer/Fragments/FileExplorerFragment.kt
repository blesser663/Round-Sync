@file:Suppress("LargeClass", "TooManyFunctions")

package ca.pkay.rcloneexplorer.Fragments

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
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
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.file.FileOpenCoordinator
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.shell.ExplorerChrome
import ca.pkay.rcloneexplorer.shell.ExplorerChromeHost
import ca.pkay.rcloneexplorer.shell.ExplorerChromeListener
import ca.pkay.rcloneexplorer.shell.SearchClearAction
import ca.pkay.rcloneexplorer.shell.nextSearchClearAction
import ca.pkay.rcloneexplorer.ui.ExplorerBroadcastRegistration
import ca.pkay.rcloneexplorer.ui.ExplorerChromeCoordinator
import ca.pkay.rcloneexplorer.ui.ExplorerChromeLabels
import ca.pkay.rcloneexplorer.ui.ExplorerDialogCoordinator
import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerEvent
import ca.pkay.rcloneexplorer.ui.ExplorerFileMenuRequest
import ca.pkay.rcloneexplorer.ui.ExplorerLogic
import ca.pkay.rcloneexplorer.ui.ExplorerMutationRunner
import ca.pkay.rcloneexplorer.ui.ExplorerOpenMode
import ca.pkay.rcloneexplorer.ui.ExplorerSavedState
import ca.pkay.rcloneexplorer.ui.ExplorerScreen
import ca.pkay.rcloneexplorer.ui.ExplorerStartState
import ca.pkay.rcloneexplorer.ui.ExplorerThumbnailParams
import ca.pkay.rcloneexplorer.ui.ExplorerToastKind
import ca.pkay.rcloneexplorer.ui.ExplorerToastPresenter
import ca.pkay.rcloneexplorer.ui.ExplorerUiState
import ca.pkay.rcloneexplorer.ui.ExplorerViewModel
import ca.pkay.rcloneexplorer.ui.RcloneExplorerMutationOperations
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.ui.explorerDownloadResult
import ca.pkay.rcloneexplorer.ui.explorerSyncResult
import ca.pkay.rcloneexplorer.ui.explorerUploadResult
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivity
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartForegroundService
import ca.pkay.rcloneexplorer.util.ExplorerSorting
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

class FileExplorerFragment :
    Fragment(),
    OpenAsDialog.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks,
    SortDialog.OnClickListener,
    ServeDialog.Callback {
    private var originalToolbarTitle: String? = null
    private lateinit var chrome: ExplorerChrome
    private lateinit var chromeCoordinator: ExplorerChromeCoordinator
    private lateinit var rclone: Rclone
    private lateinit var remote: RemoteItem
    private lateinit var remoteName: String
    private var hostContext: Context? = null
    private val listing by lazy { ViewModelProvider(this)[DirectoryViewModel::class.java] }
    private val explorerViewModel by lazy { ViewModelProvider(this)[ExplorerViewModel::class.java] }
    private var currentState by mutableStateOf(ExplorerUiState())
    private var fabOpen by mutableStateOf(false)
    private var fileMenuRequest by mutableStateOf<ExplorerFileMenuRequest?>(null)
    private var fileMenuToken = 0L
    private var isRunning = false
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
    private var broadcastRegistration: ExplorerBroadcastRegistration? = null

    private val toastPresenter by lazy {
        ExplorerToastPresenter(contextProvider = { context }, isAddedProvider = { isAdded })
    }

    private val dialogCoordinator by lazy {
        ExplorerDialogCoordinator(
            fragment = this,
            remoteProvider = { if (::remote.isInitialized) remote else null },
            onEvent = explorerViewModel::onEvent,
        )
    }

    private val mutationRunner by lazy {
        ExplorerMutationRunner(
            rcloneAvailable = { ::rclone.isInitialized },
            remoteProvider = { if (::remote.isInitialized) remote else null },
            remoteNameProvider = { if (::remoteName.isInitialized) remoteName else null },
            launchMutation = { explorerViewModel.launchMutationWork(it) },
            onEvent = explorerViewModel::onEvent,
            operations = RcloneExplorerMutationOperations { rclone },
            onLinkStarted = ::showLinkLoadingDialog,
        )
    }

    private val explorerChromeListener =
        object : ExplorerChromeListener {
            override fun onSearchButtonClicked() {
                explorerViewModel.onEvent(
                    ExplorerEvent.SearchToggled(queryEmpty = chrome.isSearchQueryEmpty()),
                )
            }

            override fun onSearchQueryChanged(query: String) {
                chromeCoordinator.dispatchSearchQueryChanged(query) {
                    explorerViewModel.onEvent(ExplorerEvent.SearchQueryChanged(it))
                }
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
            explorerUploadResult(result.resultCode, result.data)?.let(explorerViewModel::onEvent)
        }

    private val downloadLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            explorerDownloadResult(result.resultCode, result.data)?.let(explorerViewModel::onEvent)
        }

    private val syncLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            explorerSyncResult(result.resultCode, result.data)?.let(explorerViewModel::onEvent)
        }

    private val streamLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) {
            val ctx = context ?: return@registerForActivityResult
            ctx.stopService(Intent(ctx, StreamingService::class.java))
        }

    @Suppress("LongMethod", "ReturnCount")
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
        chromeCoordinator =
            ExplorerChromeCoordinator(
                chrome = chrome,
                remoteTitle = ::remoteTitle,
                labels = {
                    ExplorerChromeLabels(
                        selected = getString(R.string.selected),
                        selectDestination = getString(R.string.select_destination),
                    )
                },
            )
        broadcastRegistration =
            ExplorerBroadcastRegistration(
                context = ctx,
                action = getString(R.string.background_service_broadcast),
                remoteExtra = getString(R.string.background_service_broadcast_data_remote),
                pathExtra = getString(R.string.background_service_broadcast_data_path),
                path2Extra = getString(R.string.background_service_broadcast_data_path2),
                remoteNameProvider = { if (::remoteName.isInitialized) remoteName else null },
                onEvent = explorerViewModel::onEvent,
            )
        chromeCoordinator.updateTitle(currentState)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        if (!::chrome.isInitialized || !::remote.isInitialized) return null
        val view = inflater.inflate(R.layout.fragment_file_explorer_list, container, false)
        chrome.bind(explorerChromeListener, view)
        chromeCoordinator.resetView()
        fabOpen = false
        fileMenuRequest = null
        configureExplorerCompose(view)
        chrome.setBreadcrumbsVisible(true)
        chrome.setSearchButtonVisible(true)
        if (showGoToDialogOnCreate) {
            showGoToDialogOnCreate = false
            dialogCoordinator.showGoToDialog()
        }
        isRunning = true
        return view
    }

    private fun configureExplorerCompose(view: View) {
        val composeView = view.findViewById<ComposeView>(R.id.file_explorer_compose)
        composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        composeView.setContent {
            RoundSyncHostTheme {
                ExplorerScreen(
                    state = currentState,
                    onEvent = explorerViewModel::onEvent,
                    thumbnailParamsProvider = ::getThumbnailServerParams,
                    fabOpen = fabOpen,
                    onFabOpenChanged = { fabOpen = it },
                    fileMenuRequest = fileMenuRequest,
                    onDismissFileMenu = { fileMenuRequest = null },
                )
            }
        }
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
        broadcastRegistration?.register()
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
        broadcastRegistration?.unregister()
    }

    override fun onDestroyView() {
        explorerViewModel.onViewDestroyed()
        listing.cancel()
        broadcastRegistration?.unregister()
        thumbnailInitJob?.cancel()
        thumbnailInitJob = null
        releaseExplorerChrome()
        fileMenuRequest = null
        fabOpen = false
        super.onDestroyView()
    }

    override fun onDestroy() {
        if (activity?.isChangingConfigurations != true) {
            listing.cancel()
        }
        super.onDestroy()
    }

    override fun onDetach() {
        broadcastRegistration?.unregister()
        listing.cancel()
        releaseExplorerChrome()
        hostContext = null
        isRunning = false
        super.onDetach()
    }

    private fun remoteTitle(): String =
        if (remote.isCrypt) {
            "crypt (${remote.typeReadable})"
        } else {
            remote.typeReadable
        }

    private fun renderState(state: ExplorerUiState) {
        currentState = state
        chromeCoordinator.renderState(state)
        updateOptionsMenuVisibility(state)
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

    fun onRefresh() {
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

    @Suppress("UNUSED_PARAMETER")
    fun onFileOptionsClicked(
        view: View,
        fileItem: FileItem,
    ) {
        onItemOptionsClicked(view, fileItem)
    }

    fun onItemClicked(
        fileItem: FileItem,
        position: Int,
    ) {
        explorerViewModel.onEvent(ExplorerEvent.ItemClicked(fileItem, position))
    }

    fun onItemLongClicked(fileItem: FileItem) {
        explorerViewModel.onEvent(ExplorerEvent.ItemLongClicked(fileItem))
    }

    fun onItemIconClicked(fileItem: FileItem) {
        explorerViewModel.onEvent(ExplorerEvent.ItemIconClicked(fileItem))
    }

    @Suppress("UNUSED_PARAMETER")
    fun onItemOptionsClicked(
        view: View,
        fileItem: FileItem,
    ) {
        explorerViewModel.onEvent(ExplorerEvent.ItemOptionsClicked(fileItem))
    }

    fun getThumbnailServerParams(): Array<String> =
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

    fun onBackButtonPressed(): Boolean {
        if (fileMenuRequest != null) {
            fileMenuRequest = null
            return true
        }
        return explorerViewModel.onBackPressed(
            fabOpen = fabOpen,
            searchQueryEmpty = chrome.isSearchQueryEmpty(),
        )
    }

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
                fabOpen = false
            }

            is ExplorerEffect.ReplaceBreadcrumbs -> {
                chromeCoordinator.renderBreadcrumbs(effect.breadcrumbs)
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
                chromeCoordinator.handleShowSearch()
            }

            ExplorerEffect.HideSearch -> {
                chromeCoordinator.handleHideSearch()
            }

            is ExplorerEffect.SetSearchQuery -> {
                chromeCoordinator.setSearchQuerySilently(effect.query)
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
                toastPresenter.showRes(R.string.error_getting_dir_content, ExplorerToastKind.ERROR)
            }

            ExplorerEffect.ShowLocalStorageUnavailable -> {
                toastPresenter.showRes(R.string.local_storage_unavailable, ExplorerToastKind.ERROR)
            }

            ExplorerEffect.ShowNewFolderDialog -> {
                dialogCoordinator.showNewFolderDialog()
            }

            is ExplorerEffect.ShowSortDialog -> {
                dialogCoordinator.showSortDialog(effect.sortOrder)
            }

            is ExplorerEffect.ShowRenameDialog -> {
                dialogCoordinator.showRenameDialog(effect.itemName)
            }

            ExplorerEffect.ShowServeDialog -> {
                dialogCoordinator.showServeDialog()
            }

            ExplorerEffect.ShowGoToDialog -> {
                dialogCoordinator.showGoToDialog()
            }

            ExplorerEffect.ShowEmptyTrashDialog -> {
                dialogCoordinator.showEmptyTrashDialog()
            }

            ExplorerEffect.EmptyTrash -> {
                mutationRunner.emptyTrashConfirmed()
            }

            is ExplorerEffect.GenerateLink -> {
                mutationRunner.generateLink(effect)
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
                dialogCoordinator.showDeleteDialog(effect.items)
            }

            is ExplorerEffect.ShowFileProperties -> {
                dialogCoordinator.showFileProperties(effect.item)
            }

            is ExplorerEffect.ShowOpenAsDialog -> {
                dialogCoordinator.showOpenAsDialog(effect.item)
            }

            is ExplorerEffect.ShowFileServeDialog -> {
                dialogCoordinator.showFileServeDialog(effect.item, effect.startAtRoot)
            }

            is ExplorerEffect.ShowFileMenu -> {
                fileMenuRequest = ExplorerFileMenuRequest(effect.item, ++fileMenuToken)
            }

            is ExplorerEffect.MakeDirectory -> {
                mutationRunner.makeDirectory(effect)
            }

            is ExplorerEffect.RenameFile -> {
                mutationRunner.renameFile(effect)
            }

            is ExplorerEffect.OpenFile -> {
                openFile(effect.item, effect.mode)
            }

            is ExplorerEffect.ShowToast -> {
                toastPresenter.showToast(effect.toast)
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
                dialogCoordinator.showSyncDialog()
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

    private fun showLinkLoadingDialog() {
        if (fragmentManager == null) return
        LoadingDialog()
            .setTitle(R.string.generating_public_link)
            .show(childFragmentManager, "loading dialog")
    }

    private fun showLinkResult(link: String?) {
        val ctx = context ?: return
        if (fragmentManager != null) {
            val loadingDialog =
                childFragmentManager.findFragmentByTag("loading dialog") as? DialogFragment
            Dialogs.dismissSilently(loadingDialog)
        }
        if (link == null) {
            toastPresenter.showRes(R.string.error_generating_link, ExplorerToastKind.ERROR)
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
                toastPresenter.showRes(R.string.link_copied_to_clipboard, ExplorerToastKind.INFO)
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
        var job: Job? = null
        job =
            viewLifecycleOwner.lifecycleScope.launch {
                val file =
                    try {
                        coordinator.downloadToCache(
                            remote,
                            fileItem,
                            onProcess = { processRef.set(it) },
                            isCancelled = { false },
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
        if (!::chrome.isInitialized || !::chromeCoordinator.isInitialized) return
        chromeCoordinator.releaseChrome(explorerChromeListener, originalToolbarTitle)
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
