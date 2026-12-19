@file:Suppress("LargeClass", "TooManyFunctions")

package ca.pkay.rcloneexplorer.Fragments

import android.app.Activity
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Dialogs.GoToDialog
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.OpenAsDialog
import ca.pkay.rcloneexplorer.Dialogs.ServeDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.DirectoryViewModel
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.shell.ExplorerChrome
import ca.pkay.rcloneexplorer.shell.ExplorerChromeHost
import ca.pkay.rcloneexplorer.shell.ExplorerChromeListener
import ca.pkay.rcloneexplorer.shell.ExplorerThumbnailCoordinator
import ca.pkay.rcloneexplorer.shell.SearchClearAction
import ca.pkay.rcloneexplorer.shell.nextSearchClearAction
import ca.pkay.rcloneexplorer.ui.ExplorerBroadcastRegistration
import ca.pkay.rcloneexplorer.ui.ExplorerChromeCoordinator
import ca.pkay.rcloneexplorer.ui.ExplorerChromeLabels
import ca.pkay.rcloneexplorer.ui.ExplorerDialogCoordinator
import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerEvent
import ca.pkay.rcloneexplorer.ui.ExplorerFileMenuRequest
import ca.pkay.rcloneexplorer.ui.ExplorerMutationRunner
import ca.pkay.rcloneexplorer.ui.ExplorerOpenMode
import ca.pkay.rcloneexplorer.ui.ExplorerSavedState
import ca.pkay.rcloneexplorer.ui.ExplorerScreen
import ca.pkay.rcloneexplorer.ui.ExplorerStartState
import ca.pkay.rcloneexplorer.ui.ExplorerToastKind
import ca.pkay.rcloneexplorer.ui.ExplorerToastPresenter
import ca.pkay.rcloneexplorer.ui.ExplorerUiState
import ca.pkay.rcloneexplorer.ui.ExplorerViewModel
import ca.pkay.rcloneexplorer.ui.RcloneExplorerMutationOperations
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerFileOpenCoordinator
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerFolderServeRequest
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerNavigationEffectCoordinator
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerOptionsMenuCoordinator
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerPickerKind
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerTransferCoordinator
import ca.pkay.rcloneexplorer.ui.explorerDownloadResult
import ca.pkay.rcloneexplorer.ui.explorerSyncResult
import ca.pkay.rcloneexplorer.ui.explorerUploadResult
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.ExplorerSorting
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch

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
    private var goToDefaultSet = false
    private var showGoToDialogOnCreate = false
    private var thumbnails: ExplorerThumbnailCoordinator? = null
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
            onLinkStarted = dialogCoordinator::showLinkLoadingDialog,
        )
    }

    private val optionsMenuCoordinator by lazy {
        ExplorerOptionsMenuCoordinator(
            stateProvider = { currentState },
            remoteProvider = { if (::remote.isInitialized) remote else null },
            onEvent = explorerViewModel::onEvent,
            openNavigationDrawer = { chrome.openNavigationDrawer() },
        )
    }

    private val transferCoordinator by lazy {
        ExplorerTransferCoordinator(
            contextProvider = { context },
            remoteProvider = { if (::remote.isInitialized) remote else null },
            launchPickerIntent = { kind, ctx, intent ->
                when (kind) {
                    ExplorerPickerKind.DOWNLOAD -> {
                        ActivityHelper.launchSafely(downloadLauncher, ctx, intent)
                    }

                    ExplorerPickerKind.UPLOAD -> {
                        ActivityHelper.launchSafely(uploadLauncher, ctx, intent)
                    }

                    ExplorerPickerKind.SYNC -> {
                        ActivityHelper.launchSafely(syncLauncher, ctx, intent)
                    }
                }
            },
            enqueueDownload = { ctx, remoteItem, item, path ->
                EphemeralTaskManager.queueDownload(ctx, remoteItem, item, path)
            },
            enqueueUpload = { ctx, remoteItem, path, targetPath, startAtRoot ->
                EphemeralTaskManager.queueUpload(
                    ctx,
                    remoteItem,
                    path,
                    targetPath,
                    startAtRoot = startAtRoot,
                )
            },
            enqueueDelete = { ctx, remoteItem, item, path, startAtRoot ->
                EphemeralTaskManager.queueDelete(
                    ctx,
                    remoteItem,
                    item,
                    path,
                    startAtRoot = startAtRoot,
                )
            },
            enqueueMove = { ctx, remoteItem, destinationPath, item, sourceParentPath, startAtRoot ->
                EphemeralTaskManager.queueMove(
                    ctx,
                    remoteItem,
                    destinationPath,
                    item,
                    sourceParentPath,
                    startAtRoot = startAtRoot,
                )
            },
            enqueueSync = { ctx, task ->
                SyncManager(ctx).queueEphemeral(task)
            },
        )
    }

    private val fileOpener by lazy {
        ExplorerFileOpenCoordinator(
            contextProvider = { context },
            remoteProvider = { if (::remote.isInitialized) remote else null },
            rcloneProvider = { if (::rclone.isInitialized) rclone else null },
            isRunningProvider = { isRunning },
            launchInViewScope = { block ->
                viewLifecycleOwner.lifecycleScope.launch { block() }
            },
            createLoadingDialog = dialogCoordinator::createLoadingDialog,
            launchStreamIntent = { intent ->
                ActivityHelper.launchSafely(streamLauncher, context, intent)
            },
            showStreamingFailed = { ctx ->
                Toasty
                    .error(
                        ctx,
                        getString(R.string.streaming_task_failed),
                        Toast.LENGTH_LONG,
                        true,
                    ).show()
            },
        )
    }

    private val navigationEffects by lazy {
        ExplorerNavigationEffectCoordinator(
            onCancelListing = { listing.cancel() },
            onLoadDirectory = ::handleLoadDirectory,
            onCloseFab = { fabOpen = false },
            onRenderBreadcrumbs = chromeCoordinator::renderBreadcrumbs,
            onSaveSortOrder = { sortOrder ->
                hostContext?.let { ExplorerSorting.writeSortOrder(it, sortOrder) }
            },
            onSaveGoToPreference = ::saveGoToPreference,
            onShowSearch = chromeCoordinator::handleShowSearch,
            onHideSearch = chromeCoordinator::handleHideSearch,
            onSetSearchQuery = chromeCoordinator::setSearchQuerySilently,
            onHideSearchKeyboard = { chrome.hideSearchKeyboard() },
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
        thumbnails =
            ExplorerThumbnailCoordinator(
                remote = remoteItem,
                initialSettings = settings,
                contextProvider = { hostContext },
                isAddedProvider = { isAdded },
                isStartedProvider = { lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) },
                launchInit = { block ->
                    viewLifecycleOwner.lifecycleScope.launch { block() }
                },
                onDisplaySettings = { snapshot, paramsAvailable ->
                    explorerViewModel.onEvent(
                        ExplorerEvent.SetDisplaySettings(
                            wrapFileNames = snapshot.wrapFilenames,
                            thumbnailsVisible = snapshot.showThumbnails && paramsAvailable,
                            thumbnailSizeLimit = snapshot.thumbnailSizeLimit,
                        ),
                    )
                },
                startAtRootProvider = { currentState.startAtRoot },
            )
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
        val composeView =
            ComposeView(inflater.context).apply {
                id = R.id.file_explorer_compose
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
            }
        chrome.bind(explorerChromeListener)
        chromeCoordinator.resetView()
        fabOpen = false
        fileMenuRequest = null
        configureExplorerCompose(composeView)
        chrome.setBreadcrumbsVisible(true)
        chrome.setSearchButtonVisible(true)
        if (showGoToDialogOnCreate) {
            showGoToDialogOnCreate = false
            dialogCoordinator.showGoToDialog()
        }
        isRunning = true
        return composeView
    }

    private fun configureExplorerCompose(composeView: ComposeView) {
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
                    settingsStore.settings.collect { settings -> thumbnails?.applySettings(settings) }
                }
                observeDirectory()
            }
        }
        explorerViewModel.onViewAvailable()
    }

    override fun onStart() {
        super.onStart()
        broadcastRegistration?.register()
        thumbnails?.onStart()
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
        thumbnails?.onStop()
        broadcastRegistration?.unregister()
    }

    override fun onDestroyView() {
        explorerViewModel.onViewDestroyed()
        listing.cancel()
        broadcastRegistration?.unregister()
        thumbnails?.onDestroyView()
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
        optionsMenuCoordinator.updateVisibility(state)
    }

    override fun onCreateOptionsMenu(
        menu: Menu,
        inflater: MenuInflater,
    ) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.file_explorer_folder_menu, menu)
        optionsMenuCoordinator.bind(menu)
        optionsMenuCoordinator.updateVisibility(explorerViewModel.state.value)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        optionsMenuCoordinator.onOptionsItemSelected(item) || super.onOptionsItemSelected(item)

    fun onRefresh() {
        explorerViewModel.onEvent(ExplorerEvent.Refresh)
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
        dialogCoordinator.serveFolder(
            ExplorerFolderServeRequest(
                path = currentState.currentPath,
                startAtRoot = currentState.startAtRoot,
                protocol = protocol,
                allowRemoteAccess = allowRemoteAccess,
                user = user,
                password = password,
            ),
        )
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
        thumbnails?.serverParams()
            ?: arrayOf(
                "/" + if (::remote.isInitialized) remote.name else "",
                "0",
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
        navigationEffects.handle(effect)
        handleDialogEffect(effect)
        handleItemEffect(effect)
        handleTransferEffect(effect)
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
                dialogCoordinator.showLinkResult(
                    link = effect.link,
                    onError = {
                        toastPresenter.showRes(
                            R.string.error_generating_link,
                            ExplorerToastKind.ERROR,
                        )
                    },
                    onCopied = {
                        toastPresenter.showRes(
                            R.string.link_copied_to_clipboard,
                            ExplorerToastKind.INFO,
                        )
                    },
                )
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
                fileOpener.openFile(effect.item, effect.mode)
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
                transferCoordinator.queueDelete(effect)
            }

            ExplorerEffect.LaunchDownloadPicker -> {
                transferCoordinator.launchDownloadPicker()
            }

            is ExplorerEffect.QueueDownloads -> {
                transferCoordinator.queueDownloads(effect)
            }

            ExplorerEffect.LaunchUploadPicker -> {
                transferCoordinator.launchUploadPicker()
            }

            is ExplorerEffect.QueueUploads -> {
                transferCoordinator.queueUploads(effect)
            }

            is ExplorerEffect.ShowSyncDialog -> {
                dialogCoordinator.showSyncDialog()
            }

            ExplorerEffect.LaunchSyncPicker -> {
                transferCoordinator.launchSyncPicker()
            }

            is ExplorerEffect.QueueSync -> {
                transferCoordinator.queueSync(effect)
            }

            is ExplorerEffect.QueueMove -> {
                transferCoordinator.queueMove(effect)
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
        private const val ARG_REMOTE = "remote_param"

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
