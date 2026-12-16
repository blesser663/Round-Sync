package ca.pkay.rcloneexplorer.Fragments

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.res.ResourcesCompat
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
import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FileExplorerRecyclerViewAdapter
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizer
import ca.pkay.rcloneexplorer.feature.explorer.SortField
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.file.FileOpenCoordinator
import ca.pkay.rcloneexplorer.shell.ExplorerChrome
import ca.pkay.rcloneexplorer.shell.ExplorerChromeHost
import ca.pkay.rcloneexplorer.shell.ExplorerChromeListener
import ca.pkay.rcloneexplorer.shell.ExplorerNavigationIcon
import ca.pkay.rcloneexplorer.shell.ExplorerPreferenceObserver
import ca.pkay.rcloneexplorer.shell.SearchClearAction
import ca.pkay.rcloneexplorer.shell.nextDirectorySearchContent
import ca.pkay.rcloneexplorer.shell.nextSearchClearAction
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivity
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartForegroundService
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.LargeParcel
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
import java.security.SecureRandom
import java.util.ArrayList
import java.util.Collections
import java.util.HashMap
import java.util.Stack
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
    private val savedPath = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_PATH"
    private val savedContent = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_CONTENT"
    private val savedSearchMode = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_MODE"
    private val savedSearchString = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_STRING"
    private val savedRenameItem = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_RENAME_ITEM"
    private val savedSelectedItems = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SELECTED_ITEMS"
    private val savedIsInMoveMode = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_IS_IN_MOVE_MODE"
    private val savedStartAtBoot = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_START_AT_BOOT"
    private val savedDownloadList = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_DOWNLOAD_LIST"
    private val savedMoveStartPath = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_MOVE_START_PATH"
    private val savedSyncDirection = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SYNC_DIRECTION"
    private val savedSyncRemotePath = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SYNC_REMOTE_PATH"
    private var originalToolbarTitle: String? = null
    private lateinit var pathStack: Stack<String?>
    private lateinit var directoryPosition: HashMap<String?, Int>
    private lateinit var directoryObject: DirectoryObject
    private var moveList: MutableList<FileItem>? = null
    private var moveStartPath: String? = null
    private var downloadList: MutableList<FileItem>? = null
    private var renameItem: FileItem? = null
    private lateinit var chrome: ExplorerChrome
    private lateinit var rclone: Rclone
    private lateinit var remote: RemoteItem
    private lateinit var remoteName: String
    private var recyclerViewAdapter: FileExplorerRecyclerViewAdapter? = null
    private lateinit var recyclerViewLinearLayoutManager: LinearLayoutManager
    private var swipeRefreshLayout: SwipeRefreshLayout? = null
    private val listing by lazy { ViewModelProvider(this)[DirectoryViewModel::class.java] }
    private var isRunning = false
    private var sortOrder = 0
    private var isInMoveMode = false
    private lateinit var fab: SpeedDialView
    private var menuSelectAll: MenuItem? = null
    private var menuGoTo: MenuItem? = null
    private var menuLink: MenuItem? = null
    private var menuHttpServe: MenuItem? = null
    private var menuEmptyTrash: MenuItem? = null
    private var isDarkTheme: Boolean? = null
    private var isSearchMode = false
    private var searchString: String? = null
    private var syncRemotePath: String? = null
    private var syncDirection = 0
    private var is720dp = false
    private var showThumbnails = false
    private var isThumbnailsServiceRunning = false
    private var startAtRoot = false
    private var goToDefaultSet = false
    private var thumbnailServerAuth: String? = null
    private var thumbnailServerPort = 0
    private var wrapFilenames = false
    private var preferenceObserver: ExplorerPreferenceObserver? = null

    private val explorerChromeListener =
        @Suppress("TooManyFunctions")
        object : ExplorerChromeListener {
            override fun onSearchButtonClicked() = searchClicked()

            override fun onSearchQueryChanged(query: String) = searchDirContent(query)

            override fun onSearchClearClicked() {
                when (nextSearchClearAction(chrome.isSearchQueryEmpty())) {
                    SearchClearAction.EXIT_SEARCH -> searchClicked()
                    SearchClearAction.CLEAR_QUERY -> {
                        chrome.setSearchQuery("")
                        chrome.hideSearchKeyboard()
                    }
                }
            }

            override fun onBreadcrumbClicked(path: String?) = onBreadCrumbClicked(path)

            override fun onDownloadClicked() {
                downloadList = ArrayList(recyclerViewAdapter!!.getSelectedItems())
                downloadFiles()
            }

            override fun onMoveClicked() {
                moveFiles(recyclerViewAdapter!!.getSelectedItems())
            }

            override fun onRenameClicked() {
                renameItem = recyclerViewAdapter!!.getSelectedItems()[0]
                renameFiles()
            }

            override fun onDeleteClicked() {
                deleteFiles(recyclerViewAdapter!!.getSelectedItems())
            }

            override fun onMoveCancelClicked() = cancelMoveClicked()

            override fun onMoveConfirmClicked() = moveLocationSelected()

            override fun onNewFolderClicked() = onCreateNewDirectory()
        }

    private val uploadLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val data = result.data
                if (data != null) {
                    @Suppress("UNCHECKED_CAST")
                    val files = data.getSerializableExtra(FilePicker.FILE_PICKER_RESULT) as ArrayList<File>
                    val uploadList = ArrayList<String>()
                    for (file in files) {
                        uploadList.add(file.path)
                    }
                    for (uploadFile in uploadList) {
                        EphemeralTaskManager.queueUpload(
                            requireContext(),
                            remote,
                            uploadFile,
                            directoryObject.currentPath!!,
                        )
                    }
                }
            }
        }

    private val downloadLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode != Activity.RESULT_OK) {
                downloadList?.clear()
                return@registerForActivityResult
            }
            val data = result.data
            if (data != null) {
                val selectedPath = data.getStringExtra(FilePicker.FILE_PICKER_RESULT)!!
                recyclerViewAdapter?.cancelSelection()

                val downloads = downloadList ?: return@registerForActivityResult
                for (downloadItem in downloads) {
                    EphemeralTaskManager.queueDownload(requireContext(), remote, downloadItem, selectedPath)
                }
                downloads.clear()
            }
        }

    private val syncLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val data = result.data
                if (data != null) {
                    val path = data.getStringExtra(FilePicker.FILE_PICKER_RESULT)!!

                    val ephemeralTask = Task(-1)
                    ephemeralTask.remoteId = remote.name
                    ephemeralTask.localPath = path
                    ephemeralTask.direction = syncDirection
                    ephemeralTask.remotePath = syncRemotePath!!
                    SyncManager(requireContext()).queueEphemeral(ephemeralTask)
                }
            }
        }

    private val streamLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) {
            requireContext().stopService(Intent(requireContext(), StreamingService::class.java))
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
        pathStack = Stack()
        directoryPosition = HashMap()
        directoryObject = DirectoryObject()

        val path: String
        if (savedInstanceState == null) {
            path = "//" + remoteName
            directoryObject.setPath(path)
        } else {
            path = savedInstanceState.getString(savedPath) ?: return
            directoryObject.setPath(path)
            val restoredContent = savedInstanceState.getParcelableArrayList<FileItem>(savedContent)
            if (null == restoredContent) {
                directoryObject.clear()
            } else {
                directoryObject.setContent(restoredContent)
            }

            buildStackFromPath(remoteName, path)
            renameItem = savedInstanceState.getParcelable<FileItem>(savedRenameItem)
        }

        originalToolbarTitle = chrome.currentTitle()?.toString() ?: ""
        setTitle()

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        sortOrder =
            sharedPreferences.getInt(
                SHARED_PREFS_SORT_ORDER,
                SortDialog.ALPHA_ASCENDING,
            )
        showThumbnails =
            sharedPreferences.getBoolean(getString(R.string.pref_key_show_thumbnails), false)
        isDarkTheme = ActivityHelper.isDarkTheme(ctx)
        goToDefaultSet =
            sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)
        val wrapFilenamesKey = getString(R.string.pref_key_wrap_filenames)
        preferenceObserver =
            ExplorerPreferenceObserver(sharedPreferences, wrapFilenamesKey) { wrap ->
                recyclerViewAdapter?.setWrapFileNames(wrap)
            }
        wrapFilenames = sharedPreferences.getBoolean(getString(R.string.pref_key_wrap_filenames), true)

        if (goToDefaultSet) {
            startAtRoot = sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }

        rclone = ctx.appContainer.rclone

        isSearchMode = false
        isInMoveMode = false
        is720dp = resources.getBoolean(R.bool.is720dp)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        val view = inflater.inflate(R.layout.fragment_file_explorer_list, container, false)
        chrome.bind(explorerChromeListener, view)
        if (savedInstanceState != null) {
            startAtRoot = savedInstanceState.getBoolean(savedStartAtBoot)
        }

        if (showThumbnails) {
            initializeThumbnailParams()
        }

        swipeRefreshLayout = view.findViewById(R.id.file_explorer_srl)
        swipeRefreshLayout!!.setOnRefreshListener(this)

        val context = view.context

        val recyclerView = view.findViewById<RecyclerView>(R.id.file_explorer_list)
        recyclerViewLinearLayoutManager = LinearLayoutManager(context)
        recyclerView.itemAnimator = LandingAnimator()
        recyclerView.layoutManager = recyclerViewLinearLayoutManager
        val emptyFolderView = view.findViewById<View>(R.id.empty_folder_view)
        val noSearchResultsView = view.findViewById<View>(R.id.no_search_results_view)
        recyclerViewAdapter =
            FileExplorerRecyclerViewAdapter(context, emptyFolderView, noSearchResultsView, this)
        recyclerViewAdapter!!.showThumbnails(showThumbnails)
        recyclerViewAdapter!!.setWrapFileNames(wrapFilenames)
        recyclerView.adapter = recyclerViewAdapter
        preferenceObserver?.register()

        if (remote.isRemoteType(RemoteItem.SFTP) && !goToDefaultSet && savedInstanceState == null) {
            showSFTPgoToDialog()
        } else {
            if (directoryObject.isDirectoryContentEmpty()) {
                loadDirectory()
                swipeRefreshLayout!!.isRefreshing = true
            } else {
                recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            }
        }

        fab = view.findViewById(R.id.fab_fragment_file_explorer_list)
        fab.setOverlayLayout(view.findViewById<SpeedDialOverlayLayout>(R.id.fab_overlay))
        fab.setOnActionSelectedListener { actionItem ->
            when (actionItem.id) {
                R.id.fab_add_folder -> onCreateNewDirectory()
                R.id.fab_upload -> onUploadFiles()
            }
            false
        }
        fab.addActionItem(
            SpeedDialActionItem
                .Builder(R.id.fab_upload, R.drawable.ic_file_upload)
                .setFabImageTintColor(
                    ResourcesCompat.getColor(resources, R.color.colorAccent, context.theme),
                ).setLabel(getString(R.string.fab_upload_files))
                .create(),
        )
        fab.addActionItem(
            SpeedDialActionItem
                .Builder(R.id.fab_add_folder, R.drawable.ic_create_new_folder)
                .setFabImageTintColor(
                    ResourcesCompat.getColor(resources, R.color.colorAccent, context.theme),
                ).setLabel(getString(R.string.fab_new_folder))
                .create(),
        )

        chrome.setBreadcrumbsVisible(true)
        chrome.addBreadcrumb(remote.displayName, "//" + remoteName)
        if (savedInstanceState != null) {
            if (directoryObject.currentPath != "//" + remoteName) {
                chrome.buildBreadcrumbsFromPath(directoryObject.currentPath!!)
            }
        }

        chrome.setSearchButtonVisible(true)

        view.findViewById<View>(R.id.background)?.setOnClickListener { onClickOutsideOfView() }

        if (savedInstanceState != null && savedInstanceState.getBoolean(savedSearchMode, false)) {
            searchString = savedInstanceState.getString(savedSearchString)
            val restoredQuery = searchString.orEmpty()
            chrome.restoreSearch(restoredQuery, requestFocus = true)
            recyclerViewAdapter!!.setSearchMode(true)
            isSearchMode = true
            searchDirContent(restoredQuery)
        }

        isRunning = true
        return view
    }

    override fun onStart() {
        super.onStart()
        registerReceivers()

        if (showThumbnails) {
            startThumbnailService()
        }

        if (directoryObject.isContentValid()) {
            return
        }
        listing.cancel()
        swipeRefreshLayout!!.isRefreshing = true
        loadDirectory(true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(savedPath, directoryObject.currentPath)
        val content = ArrayList(directoryObject.directoryContent)
        outState.putParcelableArrayList(savedContent, content)
        outState.putBoolean(savedSearchMode, isSearchMode)
        outState.putParcelable(savedRenameItem, renameItem)
        outState.putBoolean(savedStartAtBoot, startAtRoot)
        outState.putInt(savedSyncDirection, syncDirection)
        if (isSearchMode) {
            outState.putString(savedSearchString, searchString)
        }
        if (recyclerViewAdapter!!.isInSelectMode()) {
            outState.putParcelableArrayList(
                savedSelectedItems,
                ArrayList(recyclerViewAdapter!!.getSelectedItems()),
            )
        }
        if (isInMoveMode) {
            outState.putBoolean(savedIsInMoveMode, true)
            outState.putParcelableArrayList(savedSelectedItems, ArrayList(moveList!!))
        }
        if (downloadList != null && downloadList!!.isNotEmpty()) {
            outState.putParcelableArrayList(savedDownloadList, ArrayList(downloadList!!))
        }
        if (moveStartPath != null) {
            outState.putString(savedMoveStartPath, moveStartPath)
        }
        if (syncRemotePath != null) {
            outState.putString(savedSyncRemotePath, syncRemotePath)
        }
        if (LargeParcel.calculateBundleSize(outState) > 250 * 1024) {
            outState.remove(savedContent)
        }
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        if (savedInstanceState == null) {
            return
        }

        val selectedItems = savedInstanceState.getParcelableArrayList<FileItem>(savedSelectedItems)
        val moveMode = savedInstanceState.getBoolean(savedIsInMoveMode, false)
        if (selectedItems != null && selectedItems.isNotEmpty() && !moveMode) {
            recyclerViewAdapter!!.setSelectedItems(selectedItems)
            handleFilesSelected()
        }

        if (moveMode) {
            isInMoveMode = true
            moveList = savedInstanceState.getParcelableArrayList<FileItem>(savedSelectedItems)
            recyclerViewAdapter!!.setMoveMode(true)
            chrome.setTitle(getString(R.string.select_destination))
            chrome.showMoveBar()
            fab.hide()
            fab.visibility = View.INVISIBLE
            setFabBehaviour(false)
        }
        downloadList = savedInstanceState.getParcelableArrayList<FileItem>(savedDownloadList)
        moveStartPath = savedInstanceState.getString(savedMoveStartPath)
        syncDirection = savedInstanceState.getInt(savedSyncDirection, -1)
        syncRemotePath = savedInstanceState.getString(savedSyncRemotePath)
    }

    private fun setFabBehaviour(enableSnackBarBehaviour: Boolean) {
        val params = fab.layoutParams as CoordinatorLayout.LayoutParams

        if (enableSnackBarBehaviour) {
            params.behavior = SpeedDialView.ScrollingViewSnackbarBehavior()
            fab.requestLayout()
        } else {
            params.behavior = SpeedDialView.NoBehavior()
            fab.requestLayout()
        }
    }

    private fun setTitle() {
        val title: String
        if (remote.isCrypt) {
            title = "crypt" + " " + "(" + remote.typeReadable + ")"
        } else {
            title = remote.typeReadable
        }
        chrome.setTitle(title)
    }

    private fun buildStackFromPath(
        remote: String,
        path: String,
    ) {
        val root = "//" + remote
        if (root == path) {
            return
        }
        pathStack.clear()
        pathStack.push(root)

        var index = 0

        while (path.indexOf("/", index).also { index = it } > 0) {
            val p = path.substring(0, index)
            pathStack.push(p)
            index++
        }
    }

    private fun registerReceivers() {
        val intentFilter = IntentFilter()
        intentFilter.addAction(getString(R.string.background_service_broadcast))
        LocalBroadcastManager
            .getInstance(requireContext())
            .registerReceiver(backgroundTaskBroadcastReceiver, intentFilter)
    }

    private val backgroundTaskBroadcastReceiver: BroadcastReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                val broadcastRemote =
                    intent.getStringExtra(getString(R.string.background_service_broadcast_data_remote))
                val broadcastPath =
                    intent.getStringExtra(getString(R.string.background_service_broadcast_data_path))
                val broadcastPath2 =
                    intent.getStringExtra(getString(R.string.background_service_broadcast_data_path2))
                val path = directoryObject.currentPath
                if (remoteName != broadcastRemote) {
                    return
                }

                if (path == broadcastPath) {
                    listing.cancel()
                    if (directoryObject.isPathInCache(broadcastPath)) {
                        directoryObject.removePathFromCache(broadcastPath)
                    }
                    loadDirectory(true)
                } else if (directoryObject.isPathInCache(broadcastPath)) {
                    directoryObject.removePathFromCache(broadcastPath)
                }

                if (broadcastPath2 == null) {
                    return
                }

                if (path == broadcastPath2) {
                    listing.cancel()
                    swipeRefreshLayout!!.isRefreshing = false
                    if (directoryObject.isPathInCache(broadcastPath2)) {
                        directoryObject.removePathFromCache(broadcastPath2)
                    }
                    loadDirectory(true)
                } else if (directoryObject.isPathInCache(broadcastPath2)) {
                    directoryObject.removePathFromCache(broadcastPath2)
                }
            }
        }

    override fun onCreateOptionsMenu(
        menu: Menu,
        inflater: MenuInflater,
    ) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.file_explorer_folder_menu, menu)
        menuSelectAll = menu.findItem(R.id.action_select_all)
        menuGoTo = menu.findItem(R.id.action_go_to)
        menuLink = menu.findItem(R.id.action_link)
        menuHttpServe = menu.findItem(R.id.action_serve)
        menuEmptyTrash = menu.findItem(R.id.action_empty_trash)

        if (!remote.hasTrashCan()) {
            menu.findItem(R.id.action_empty_trash).isVisible = false
        }
        if (!remote.hasLinkSupport()) {
            menu.findItem(R.id.action_link).isVisible = false
        }
        if (!remote.isRemoteType(RemoteItem.SFTP)) {
            menu.findItem(R.id.action_go_to).isVisible = false
        }
        if (!remote.hasSyncSupport()) {
            menu.findItem(R.id.action_sync).isVisible = false
        }

        if (isInMoveMode || recyclerViewAdapter!!.isInSelectMode()) {
            setOptionsMenuVisibility(false)
        }
    }

    private fun setOptionsMenuVisibility(setVisible: Boolean) {
        val selectAll = menuSelectAll ?: return
        val goTo = menuGoTo ?: return
        val link = menuLink ?: return
        val httpServe = menuHttpServe ?: return
        val emptyTrash = menuEmptyTrash ?: return

        httpServe.isVisible = setVisible
        if (!setVisible && isInMoveMode) {
            selectAll.isVisible = false
        } else {
            selectAll.isVisible = true
        }
        if (!remote.isCrypt) {
            link.isVisible = setVisible
        }
        if (remote.hasTrashCan()) {
            emptyTrash.isVisible = setVisible
        }
        if (remote.isRemoteType(RemoteItem.SFTP)) {
            goTo.isVisible = setVisible
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_sort -> {
                showSortMenu()
                true
            }

            R.id.action_select_all -> {
                recyclerViewAdapter!!.toggleSelectAll()
                true
            }

            R.id.action_serve -> {
                serve()
                true
            }

            R.id.action_empty_trash -> {
                emptyTrash()
                true
            }

            R.id.action_link -> {
                generateLink(directoryObject.currentPath!!)
                true
            }

            R.id.action_sync -> {
                showSyncDialog(directoryObject.currentPath)
                true
            }

            R.id.action_go_to -> {
                showSFTPgoToDialog()
                true
            }

            android.R.id.home -> {
                if (isInMoveMode) {
                    cancelMoveClicked()
                } else if (recyclerViewAdapter!!.isInSelectMode()) {
                    recyclerViewAdapter!!.cancelSelection()
                } else {
                    chrome.openNavigationDrawer()
                }
                true
            }

            else -> {
                super.onOptionsItemSelected(item)
            }
        }

    private fun serve() {
        val serveDialog = ServeDialog()
        serveDialog.show(childFragmentManager, "serve dialog")
    }

    // serve callback
    override fun onServeOptionsSelected(
        protocol: Int,
        allowRemoteAccess: Boolean,
        user: String,
        password: String,
    ) {
        // GH-87: Release old stream
        requireContext().stopService(Intent(requireContext(), StreamingService::class.java))

        val intent = Intent(requireContext(), StreamingService::class.java)
        intent.putExtra(StreamingService.SERVE_PATH_ARG, directoryObject.currentPath)
        intent.putExtra(StreamingService.REMOTE_ARG, remote)
        intent.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
        intent.putExtra(StreamingService.ALLOW_REMOTE_ACCESS, allowRemoteAccess)
        intent.putExtra(StreamingService.AUTHENTICATION_USERNAME, user)
        intent.putExtra(StreamingService.AUTHENTICATION_PASSWORD, password)

        when (protocol) {
            Rclone.SERVE_PROTOCOL_HTTP -> {
                // HTTP
                intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_HTTP)
            }

            Rclone.SERVE_PROTOCOL_FTP -> {
                // FTP
                intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_FTP)
            }

            Rclone.SERVE_PROTOCOL_DLNA -> {
                // DLNA
                intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_DLNA)
            }

            Rclone.SERVE_PROTOCOL_WEBDAV -> {
                // Webdav
                intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_WEBDAV)
            }

            else -> {
                return
            }
        }
        tryStartForegroundService(requireContext(), intent)
    }

    private fun emptyTrash() {
        val builder = AlertDialog.Builder(requireContext())
        builder
            .setMessage(R.string.empty_trash_confirmation)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ -> emptyTrashConfirmed() }
            .show()
    }

    private fun showSFTPgoToDialog() {
        val goToDialog = GoToDialog()
        goToDialog.show(childFragmentManager, "go to dialog")
    }

    /*
     * Swipe to refresh
     */
    override fun onRefresh() {
        listing.cancel()
        loadDirectory(true)
    }

    private fun startThumbnailService() {
        if (RemoteItem.SAFW == remote.type || isThumbnailsServiceRunning) {
            // safdav also serves files for thumbnails
            return
        }
        val serveIntent = Intent(requireContext(), ThumbnailsLoadingService::class.java)
        serveIntent.putExtra(ThumbnailsLoadingService.REMOTE_ARG, remote)
        serveIntent.putExtra(ThumbnailsLoadingService.HIDDEN_PATH, thumbnailServerAuth)
        serveIntent.putExtra(ThumbnailsLoadingService.SERVER_PORT, thumbnailServerPort)
        tryStartForegroundService(requireContext(), serveIntent)
        isThumbnailsServiceRunning = true
    }

    private fun initializeThumbnailParams() {
        val random = SecureRandom()
        val values = ByteArray(16)
        random.nextBytes(values)
        thumbnailServerAuth =
            Base64.encodeToString(
                values,
                Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE,
            )
        thumbnailServerPort = FileOpenCoordinator.allocatePort(29179, true)
    }

    private fun searchClicked() {
        if (isSearchMode) {
            chrome.hideSearch()
            if (chrome.isSearchQueryEmpty()) {
                searchDirContent("")
            } else {
                chrome.setSearchQuery("")
            }
            recyclerViewAdapter!!.setSearchMode(false)
            isSearchMode = false
        } else {
            chrome.showSearch(requestFocus = true)
            recyclerViewAdapter!!.setSearchMode(true)
            isSearchMode = true
        }
    }

    private fun showOpenAsDialog(fileItem: FileItem) {
        val openAsDialog = OpenAsDialog()
        openAsDialog
            .setFileItem(fileItem)
        if (fragmentManager != null) {
            openAsDialog.show(childFragmentManager, "open as")
        }
    }

    /*
     * Open As dialog callbacks
     */
    override fun onClickText(fileItem: FileItem) {
        downloadAndOpen(fileItem, OPEN_AS_TEXT)
    }

    override fun onClickAudio(fileItem: FileItem) {
        streamFile(fileItem, OPEN_AS_AUDIO)
    }

    override fun onClickVideo(fileItem: FileItem) {
        streamFile(fileItem, OPEN_AS_VIDEO)
    }

    override fun onClickImage(fileItem: FileItem) {
        downloadAndOpen(fileItem, OPEN_AS_IMAGE)
    }

    private fun showFileProperties(fileItem: FileItem) {
        val filePropertiesDialog =
            FilePropertiesDialog()
                .setFile(fileItem)
                .setRemote(remote)
        if (remote.isCrypt) {
            filePropertiesDialog.withHashCalculations(false)
        }
        if (fragmentManager != null) {
            filePropertiesDialog.show(childFragmentManager, "file properties")
        }
    }

    private fun searchDirContent(search: String) {
        val content = directoryObject.directoryContent
        val currentShown = recyclerViewAdapter!!.getCurrentContent()
        searchString = search
        val next =
            nextDirectorySearchContent(content, currentShown, search) { items, query ->
                DirectoryOrganizer.filter(items, query)
            } ?: return
        recyclerViewAdapter!!.newData(next)
    }

    private fun cancelMoveClicked() {
        setTitle()
        recyclerViewAdapter!!.setMoveMode(false)
        isInMoveMode = false
        chrome.hideMoveBar()
        fab.show()
        fab.visibility = View.VISIBLE
        setFabBehaviour(true)
        showNavDrawerButtonInToolbar()
        setOptionsMenuVisibility(true)
        recyclerViewAdapter!!.refreshData()

        if (moveStartPath != null && moveStartPath != directoryObject.currentPath) {
            listing.cancel()
            if (directoryObject.isPathInCache(moveStartPath)) {
                directoryObject.restoreFromCache(moveStartPath)
                recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            } else {
                directoryObject.setPath(moveStartPath)
                recyclerViewAdapter!!.clear()
                loadDirectory(true)
            }
            buildStackFromPath(remoteName, moveStartPath!!)
            chrome.clearBreadcrumbs()
            if (moveStartPath != "//" + remoteName) {
                chrome.buildBreadcrumbsFromPath(directoryObject.currentPath!!)
            }
            chrome.addBreadcrumb(remote.displayName, "//" + remoteName)
            moveStartPath = null
        }
    }

    private fun moveLocationSelected() {
        setTitle()
        chrome.hideMoveBar()
        fab.show()
        fab.visibility = View.VISIBLE
        setFabBehaviour(true)
        setOptionsMenuVisibility(true)
        recyclerViewAdapter!!.setMoveMode(false)
        recyclerViewAdapter!!.refreshData()
        isInMoveMode = false
        showNavDrawerButtonInToolbar()
        val items = moveList!!
        if (items.size < 1) {
            Toasty
                .error(
                    requireContext(),
                    getString(R.string.error_moving_file),
                    Toast.LENGTH_SHORT,
                    true,
                ).show()
            items.clear()
            moveStartPath = null
            return
        }
        val oldPath = items[0].path
        val index = oldPath.lastIndexOf(items[0].name)
        val path2: String
        if (index > 0) {
            path2 = items[0].path.substring(0, index - 1)
        } else {
            path2 = "//" + remoteName
        }
        for (moveItem in items) {
            EphemeralTaskManager.queueMove(
                requireContext(),
                remote,
                directoryObject.currentPath!!,
                moveItem,
                path2,
            )
        }
        Toasty.info(requireContext(), getString(R.string.moving_info), Toast.LENGTH_SHORT, true).show()
        items.clear()
        moveStartPath = null
    }

    private fun showCancelButtonInToolbar() {
        chrome.setNavigationIcon(ExplorerNavigationIcon.CANCEL)
    }

    private fun showNavDrawerButtonInToolbar() {
        chrome.setNavigationIcon(ExplorerNavigationIcon.MENU)
    }

    private fun showSortMenu() {
        val sortDialog = SortDialog()
        sortDialog
            .setTitle(R.string.sort)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.ok)
            .setSortOrder(sortOrder)
        sortDialog.show(childFragmentManager, "sort dialog")
    }

    /*
     * Sort Dialog callback
     */
    override fun onPositiveButtonClick(
        sortById: Int,
        sortOrderId: Int,
    ) {
        if (!directoryObject.isDirectoryContentEmpty()) {
            sortSelected(sortById, sortOrderId)
        }
    }

    private fun sortSelected(
        sortById: Int,
        sortOrderId: Int,
    ) {
        val directoryContent = directoryObject.directoryContent
        val field =
            when (sortById) {
                R.id.radio_sort_date -> SortField.DATE
                R.id.radio_sort_size -> SortField.SIZE
                else -> SortField.NAME
            }
        val ascending = sortOrderId == R.id.radio_sort_ascending
        sortOrder = DirectoryOrganizer.sortBySelection(directoryContent, field, ascending)
        directoryObject.setContent(directoryContent)

        if (isSearchMode) {
            val sortedSearch = ArrayList<FileItem>()
            val searchResult = recyclerViewAdapter!!.getCurrentContent()
            for (item in directoryContent) {
                if (searchResult.contains(item)) {
                    sortedSearch.add(item)
                }
            }
            recyclerViewAdapter!!.updateSortedData(sortedSearch)
        } else {
            recyclerViewAdapter!!.updateSortedData(directoryContent)
        }
        if (sortOrder > 0) {
            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
            sharedPreferences.edit().putInt(SHARED_PREFS_SORT_ORDER, sortOrder).apply()
        }
    }

    private fun sortDirectory() {
        val directoryContent = directoryObject.directoryContent
        sortOrder = DirectoryOrganizer.sortCurrent(directoryContent, sortOrder)
        directoryObject.setContent(directoryContent)
    }

    private fun onClickOutsideOfView() {
        if (recyclerViewAdapter!!.isInSelectMode()) {
            recyclerViewAdapter!!.cancelSelection()
        } else if (recyclerViewAdapter!!.isInMoveMode()) {
            cancelMoveClicked()
        }
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        isRunning = true
    }

    override fun onStop() {
        super.onStop()
        if (isThumbnailsServiceRunning) {
            val intent = Intent(requireContext(), ThumbnailsLoadingService::class.java)
            requireContext().stopService(intent)
            isThumbnailsServiceRunning = false
        }

        LocalBroadcastManager
            .getInstance(requireContext())
            .unregisterReceiver(backgroundTaskBroadcastReceiver)
    }

    override fun onDetach() {
        super.onDetach()
        listing.cancel()
        releaseExplorerChrome()
        preferenceObserver?.unregister()
        isRunning = false
    }

    private fun releaseExplorerChrome() {
        if (chrome.unbind(explorerChromeListener)) {
            chrome.clearBreadcrumbs()
            chrome.setBreadcrumbsVisible(false)
            chrome.hideSearchBar()
            chrome.setTitle(originalToolbarTitle ?: "")
            showNavDrawerButtonInToolbar()
        }
    }

    fun onBackButtonPressed(): Boolean {
        if (recyclerViewAdapter!!.isInSelectMode()) {
            recyclerViewAdapter!!.cancelSelection()
            showNavDrawerButtonInToolbar()
            return true
        } else if (isSearchMode) {
            searchClicked()
            return true
        } else if (fab.isOpen) {
            fab.close(true)
            return true
        } else if (pathStack.isEmpty()) {
            return false
        }
        if (!isInMoveMode && !recyclerViewAdapter!!.isInSelectMode()) {
            fab.show()
        }
        listing.cancel()
        swipeRefreshLayout!!.isRefreshing = false
        listing.cancel()
        chrome.removeLastBreadcrumb()
        val path = pathStack.pop()
        recyclerViewAdapter!!.clear()
        if (!directoryObject.isContentValid(path)) {
            swipeRefreshLayout!!.isRefreshing = true
            directoryObject.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            if (directoryPosition.containsKey(directoryObject.currentPath)) {
                val position = directoryPosition[directoryObject.currentPath]!!
                recyclerViewLinearLayoutManager.scrollToPositionWithOffset(position, 10)
            }
            loadDirectory(true)
        } else if (directoryObject.isPathInCache(path)) {
            directoryObject.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            if (directoryPosition.containsKey(directoryObject.currentPath)) {
                val position = directoryPosition[directoryObject.currentPath]!!
                recyclerViewLinearLayoutManager.scrollToPositionWithOffset(position, 10)
            }
        } else {
            directoryObject.setPath(path)
            loadDirectory()
        }
        return true
    }

    override fun onFileClicked(fileItem: FileItem) {
        val type = fileItem.mimeType
        if (type.startsWith("video/") || type.startsWith("audio/")) {
            // stream video or audio
            streamFile(fileItem)
        } else {
            // download and open
            downloadAndOpen(fileItem)
        }
    }

    override fun onDirectoryClicked(
        fileItem: FileItem,
        position: Int,
    ) {
        directoryPosition[directoryObject.currentPath] = position
        chrome.addBreadcrumb(fileItem.name, fileItem.path)
        swipeRefreshLayout!!.isRefreshing = true
        pathStack.push(directoryObject.currentPath)
        if (!isInMoveMode && !recyclerViewAdapter!!.isInSelectMode()) {
            fab.show()
        }

        if (isSearchMode) {
            searchClicked()
        }

        listing.cancel()

        if (!directoryObject.isContentValid(fileItem.path)) {
            swipeRefreshLayout!!.isRefreshing = true
            directoryObject.restoreFromCache(fileItem.path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            loadDirectory(true)
        } else if (directoryObject.isPathInCache(fileItem.path)) {
            directoryObject.restoreFromCache(fileItem.path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            swipeRefreshLayout!!.isRefreshing = false
        } else {
            directoryObject.setPath(fileItem.path)
            recyclerViewAdapter!!.clear()
            loadDirectory()
        }
    }

    override fun onFilesSelected() {
        handleFilesSelected()
    }

    private fun handleFilesSelected() {
        val numOfSelected = recyclerViewAdapter!!.getNumberOfSelectedItems()

        if (numOfSelected > 0) { // something is selected
            chrome.setTitle(numOfSelected.toString() + " " + getString(R.string.selected))
            chrome.showSelectionBar()
            fab.hide()
            fab.visibility = View.INVISIBLE
            setFabBehaviour(false)
            setOptionsMenuVisibility(false)
            showCancelButtonInToolbar()
            chrome.setRenameEnabled(numOfSelected <= 1)
        }
    }

    override fun onFileDeselected() {
        if (!isInMoveMode && !recyclerViewAdapter!!.isInSelectMode()) {
            setTitle()
            chrome.hideSelectionBar()
            fab.show()
            fab.visibility = View.VISIBLE
            setFabBehaviour(true)
            setOptionsMenuVisibility(true)
            showNavDrawerButtonInToolbar()
        } else {
            handleFilesSelected()
        }
    }

    override fun onFileOptionsClicked(
        view: View,
        fileItem: FileItem,
    ) {
        showFileMenu(view, fileItem)
    }

    override fun getThumbnailServerParams(): Array<String> =
        arrayOf(
            thumbnailServerAuth + "/" + remote.name,
            thumbnailServerPort.toString(),
        )

    private fun showFileMenu(
        view: View,
        fileItem: FileItem,
    ) {
        val popupMenu = PopupMenu(requireContext(), view)
        popupMenu.menuInflater.inflate(R.menu.file_explorer_menu, popupMenu.menu)
        popupMenu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_file_properties -> {
                    showFileProperties(fileItem)
                }

                R.id.action_open_as -> {
                    showOpenAsDialog(fileItem)
                }

                R.id.action_serve -> {
                    val serveOptions = resources.getStringArray(R.array.serve_options)
                    val builder = AlertDialog.Builder(requireContext())
                    builder.setItems(serveOptions) { _, which ->
                        val intent = Intent(requireContext(), StreamingService::class.java)
                        when (which) {
                            0 -> { // HTTP
                                intent.putExtra(
                                    StreamingService.SERVE_PATH_ARG,
                                    fileItem.path,
                                )
                                intent.putExtra(StreamingService.REMOTE_ARG, remote)
                                intent.putExtra(
                                    StreamingService.SERVE_PROTOCOL,
                                    StreamingService.SERVE_HTTP,
                                )
                                intent.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
                            }

                            1 -> { // Webdav
                                intent.putExtra(
                                    StreamingService.SERVE_PATH_ARG,
                                    fileItem.path,
                                )
                                intent.putExtra(StreamingService.REMOTE_ARG, remote)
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
                        requireContext().stopService(
                            Intent(requireContext(), StreamingService::class.java),
                        )
                        tryStartForegroundService(requireContext(), intent)
                    }
                    builder.setTitle(R.string.pick_a_protocol)
                    builder.show()
                }

                R.id.action_download -> {
                    downloadList = ArrayList()
                    downloadList!!.add(fileItem)
                    downloadFiles()
                }

                R.id.action_move -> {
                    moveFiles(Collections.singletonList(fileItem))
                }

                R.id.action_rename -> {
                    renameItem = fileItem
                    renameFiles()
                }

                R.id.action_delete -> {
                    deleteFiles(Collections.singletonList(fileItem))
                }

                R.id.action_link -> {
                    generateLink(fileItem.path)
                }

                R.id.action_sync -> {
                    showSyncDialog(fileItem.path)
                }

                else -> {
                    return@setOnMenuItemClickListener false
                }
            }
            true
        }
        popupMenu.show()
        if (fileItem.isDir) {
            popupMenu.menu.findItem(R.id.action_open_as).isVisible = false
        } else {
            popupMenu.menu.findItem(R.id.action_sync).isVisible = false
        }
        if (!remote.hasSyncSupport()) {
            // TODO: remove once destination sync is added.
            popupMenu.menu.findItem(R.id.action_sync).isVisible = false
        }
        if (!remote.hasLinkSupport()) {
            popupMenu.menu.findItem(R.id.action_link).isVisible = false
        }
        if (remote.isRemoteType(RemoteItem.LOCAL, RemoteItem.SAFW) || remote.isPathAlias) {
            // TODO: replace with .setTitle(copy) once destination copy is added
            popupMenu.menu.findItem(R.id.action_download).isVisible = false
        }
    }

    private fun onBreadCrumbClicked(path: String?) {
        if (fab.isOpen) {
            fab.close(true)
        }
        if (isSearchMode) {
            searchClicked()
        }
        if (!isInMoveMode && !recyclerViewAdapter!!.isInSelectMode()) {
            fab.show()
        }
        if (directoryObject.currentPath == path) {
            return
        }
        swipeRefreshLayout!!.isRefreshing = false
        listing.cancel()
        directoryObject.setPath(path)
        //noinspection StatementWithEmptyBody
        while (!pathStack.isEmpty() && pathStack.pop() != path) {
            // pop stack until we find path
        }
        chrome.removeBreadcrumbsUpTo(path!!)
        recyclerViewAdapter!!.clear()

        if (!directoryObject.isContentValid(path)) {
            swipeRefreshLayout!!.isRefreshing = true
            directoryObject.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            if (directoryPosition.containsKey(directoryObject.currentPath)) {
                val position = directoryPosition[directoryObject.currentPath]!!
                recyclerViewLinearLayoutManager.scrollToPositionWithOffset(position, 10)
            }
            loadDirectory(true)
        } else if (directoryObject.isPathInCache(path)) {
            directoryObject.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            if (directoryPosition.containsKey(directoryObject.currentPath)) {
                val position = directoryPosition[directoryObject.currentPath]!!
                recyclerViewLinearLayoutManager.scrollToPositionWithOffset(position, 10)
            }
        } else {
            loadDirectory()
        }
    }

    private fun showSyncDialog(path: String?) {
        syncRemotePath = path

        val builder = AlertDialog.Builder(requireContext())

        val options = resources.getStringArray(R.array.sync_direction_options)
        builder.setTitle(R.string.select_sync_direction)
        builder.setItems(options) { _, which ->
            val value = which + 1
            when (value) {
                SyncDirectionObject.SYNC_REMOTE_TO_LOCAL -> {
                    syncDirection = SyncDirectionObject.SYNC_REMOTE_TO_LOCAL
                }

                SyncDirectionObject.COPY_LOCAL_TO_REMOTE -> {
                    syncDirection = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
                }

                SyncDirectionObject.COPY_REMOTE_TO_LOCAL -> {
                    syncDirection = SyncDirectionObject.COPY_REMOTE_TO_LOCAL
                }

                else -> {
                    syncDirection = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
                }
            }

            val intent = Intent(requireContext(), FilePicker::class.java)
            intent.putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
            ActivityHelper.launchSafely(syncLauncher, requireContext(), intent)
        }
        builder.show()
    }

    private fun deleteFiles(deleteList: List<FileItem>) {
        val title =
            resources.getQuantityString(
                R.plurals.delete_x_items,
                deleteList.size,
                deleteList.size,
            )
        val builder = AlertDialog.Builder(requireContext())
        builder
            .setTitle(title)
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.delete)) { _, _ ->
                recyclerViewAdapter!!.cancelSelection()
                for (deleteItem in deleteList) {
                    EphemeralTaskManager.queueDelete(
                        requireContext(),
                        remote,
                        deleteItem,
                        directoryObject.currentPath!!,
                    )
                }
                Toasty
                    .info(
                        requireContext(),
                        getString(R.string.deleting_info),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            }
        if (deleteList.size == 1) {
            builder.setMessage(getString(R.string.name_will_be_deleted, deleteList[0].name))
        }
        builder.create().show()
    }

    private fun renameFiles() {
        if (fragmentManager != null) {
            InputDialog()
                .setTitle(R.string.rename_file)
                .setMessage(R.string.type_new_file_name)
                .setNegativeButton(R.string.cancel)
                .setPositiveButton(R.string.okay_confirmation)
                .setFilledText(renameItem!!.name)
                .setTag("rename file")
                .show(childFragmentManager, "input dialog")
        }
    }

    private fun downloadFiles() {
        val intent = Intent(requireContext(), FilePicker::class.java)
        intent.putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
        ActivityHelper.launchSafely(downloadLauncher, requireContext(), intent)
    }

    private fun moveFiles(moveItems: List<FileItem>) {
        if (moveItems.size < 1) {
            return
        }
        moveStartPath = directoryObject.currentPath
        moveList = ArrayList(moveItems)
        recyclerViewAdapter!!.cancelSelection()
        recyclerViewAdapter!!.setMoveMode(true)
        isInMoveMode = true
        showCancelButtonInToolbar()
        chrome.setTitle(getString(R.string.select_destination))
        chrome.showMoveBar()
        setOptionsMenuVisibility(false)
        fab.hide()
        fab.visibility = View.INVISIBLE
        setFabBehaviour(false)
    }

    private fun onCreateNewDirectory() {
        if (fragmentManager != null) {
            InputDialog()
                .setTitle(R.string.create_new_folder)
                .setMessage(R.string.type_new_folder_name)
                .setNegativeButton(R.string.cancel)
                .setPositiveButton(R.string.okay_confirmation)
                .setTag("new dir")
                .setHint(R.string.hint_new_folder)
                .show(childFragmentManager, "input dialog")
        }
    }

    /*
     * Input Dialog callback
     */
    override fun onPositive(
        tag: String?,
        input: String,
    ) {
        when (tag) {
            "new dir" -> {
                if (input.trim().length == 0) {
                    return
                }
                val newDir: String
                if (directoryObject.currentPath == "//" + remoteName) {
                    newDir = input
                } else {
                    newDir = directoryObject.currentPath + "/" + input
                }
                makeDirectory(newDir)
            }

            "rename file" -> {
                val item = renameItem!!
                if (item.name == input) {
                    return
                }
                recyclerViewAdapter!!.cancelSelection()
                val newFilePath: String
                if (directoryObject.currentPath == "//" + remoteName) {
                    newFilePath = input
                } else {
                    newFilePath = directoryObject.currentPath + "/" + input
                }
                renameFile(item.path, newFilePath)
                renameItem = null
            }
        }
    }

    private fun onUploadFiles() {
        val intent = Intent(requireContext(), FilePicker::class.java)
        ActivityHelper.launchSafely(uploadLauncher, requireContext(), intent)
    }

    /*
     * Go To Dialog Callback
     */
    override fun onRootClicked(isSetAsDefault: Boolean) {
        startAtRoot = true
        directoryObject.clear()
        val path = "//" + remoteName
        directoryObject.setPath(path)
        swipeRefreshLayout!!.isRefreshing = true
        loadDirectory()

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val editor = sharedPreferences.edit()
        if (isSetAsDefault) {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), true)
            editor.putBoolean(getString(R.string.pref_key_start_at_root), true)
        } else {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), false)
        }
        editor.apply()
    }

    /*
     * Go To Dialog Callback
     */
    override fun onHomeClicked(isSetAsDefault: Boolean) {
        startAtRoot = false
        directoryObject.clear()
        val path = "//" + remoteName
        directoryObject.setPath(path)
        swipeRefreshLayout!!.isRefreshing = true
        loadDirectory()

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val editor = sharedPreferences.edit()
        if (isSetAsDefault) {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), true)
            editor.putBoolean(getString(R.string.pref_key_start_at_root), false)
        } else {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), false)
        }
        editor.apply()
    }

    /***********************************************************************************************
     * Directory listing
     ***********************************************************************************************/
    private fun loadDirectory(silent: Boolean = false) {
        val path = directoryObject.currentPath ?: return
        listing.load(rclone, remote, path, startAtRoot, silent)
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { observeDirectory() }
        }
    }

    override fun onDestroyView() {
        listing.cancel()
        preferenceObserver?.unregister()
        releaseExplorerChrome()
        super.onDestroyView()
    }

    override fun onDestroy() {
        preferenceObserver?.unregister()
        super.onDestroy()
    }

    private suspend fun observeDirectory() {
        listing.state.collect { result ->
            swipeRefreshLayout?.isRefreshing = result?.loading == true
            if (result == null || result.loading) return@collect
            if (result.remote != remote.name || result.path != directoryObject.currentPath) return@collect
            displayDirectory(result.items, result.silent)
        }
    }

    private fun displayDirectory(
        fileItems: List<FileItem>?,
        silentFetch: Boolean,
    ) {
        swipeRefreshLayout?.isRefreshing = false
        if (null == context) {
            FLog.w(TAG, "displayDirectory: discarding refresh")
            return
        }
        var items = fileItems
        if (items == null) {
            if (silentFetch) {
                return
            }
            Toasty
                .error(
                    requireContext(),
                    getString(R.string.error_getting_dir_content),
                    Toast.LENGTH_SHORT,
                    true,
                ).show()
            items = ArrayList()
        }

        directoryObject.setContent(items)
        sortDirectory()

        if (isSearchMode && searchString != null) {
            searchDirContent(searchString!!)
        } else {
            if (recyclerViewAdapter != null) {
                if (silentFetch) {
                    recyclerViewAdapter!!.updateData(directoryObject.directoryContent)
                } else {
                    recyclerViewAdapter!!.newData(directoryObject.directoryContent)
                }
            }
        }
    }

    private fun renameFile(
        oldFileName: String,
        newFileName: String,
    ) {
        val pathWhenTaskStarted = directoryObject.currentPath
        swipeRefreshLayout?.isRefreshing = true
        viewLifecycleOwner.lifecycleScope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    rclone.moveTo(remote, oldFileName, newFileName)
                }
            if (!isRunning) {
                return@launch
            }
            val ctx = context ?: return@launch
            if (result) {
                Toasty
                    .success(
                        ctx,
                        getString(R.string.file_renamed_success),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            } else {
                Toasty
                    .error(
                        ctx,
                        getString(R.string.error_moving_file),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            }
            if (pathWhenTaskStarted != directoryObject.currentPath) {
                directoryObject.removePathFromCache(pathWhenTaskStarted)
                return@launch
            }
            listing.cancel()
            swipeRefreshLayout?.isRefreshing = false
            loadDirectory(true)
        }
    }

    private fun makeDirectory(newDir: String) {
        val pathWhenTaskStarted = directoryObject.currentPath
        swipeRefreshLayout?.isRefreshing = true
        viewLifecycleOwner.lifecycleScope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    rclone.makeDirectory(remote, newDir)
                }
            if (!isRunning) {
                return@launch
            }
            val ctx = context ?: return@launch
            if (result) {
                Toasty
                    .success(
                        ctx,
                        getString(R.string.make_directory_success),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            } else {
                Toasty
                    .error(
                        ctx,
                        getString(R.string.error_mkdir),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            }
            if (pathWhenTaskStarted != directoryObject.currentPath) {
                directoryObject.removePathFromCache(pathWhenTaskStarted)
                return@launch
            }
            swipeRefreshLayout?.isRefreshing = false
            listing.cancel()
            loadDirectory(true)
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
                        FLog.e(TAG, "Cannot provide file %s using dead context", file.absolutePath)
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
                FLog.w(STREAM_TASK_TAG, "Streaming failed: user navigated away before stream could load")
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

    private fun emptyTrashConfirmed() {
        viewLifecycleOwner.lifecycleScope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    rclone.emptyTrashCan(remoteName)
                }
            if (isRunning) {
                val ctx = context ?: return@launch
                if (result) {
                    Toasty
                        .success(
                            ctx,
                            getString(R.string.trash_emptied),
                            Toast.LENGTH_SHORT,
                            true,
                        ).show()
                } else {
                    Toasty
                        .error(
                            ctx,
                            getString(R.string.error_emptying_trash),
                            Toast.LENGTH_SHORT,
                            true,
                        ).show()
                }
            }
        }
    }

    private fun generateLink(linkPath: String) {
        val dialog =
            LoadingDialog()
                .setTitle(R.string.generating_public_link)
        if (fragmentManager != null) {
            dialog.show(childFragmentManager, "loading dialog")
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val link =
                try {
                    withContext(Dispatchers.IO) {
                        rclone.link(remote, linkPath)
                    }
                } finally {
                    Dialogs.dismissSilently(dialog)
                }
            val ctx = context ?: return@launch

            if (link == null) {
                Toasty
                    .error(
                        ctx,
                        getString(R.string.error_generating_link),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
                return@launch
            }

            val linkDialog =
                LinkDialog()
                    .setLinkUrl(link)
            if (fragmentManager != null && !childFragmentManager.isStateSaved) {
                linkDialog.show(childFragmentManager, "link dialog")
            }

            val clipboardManager =
                ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
            val clipData = ClipData.newPlainText("Copied link", link)
            if (clipboardManager == null) {
                return@launch
            }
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

    companion object {
        private const val TAG = "FileExplorerFragment"
        private const val STREAM_TASK_TAG = "StreamTask"
        private const val ARG_REMOTE = "remote_param"
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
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
