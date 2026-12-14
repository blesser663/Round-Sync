package ca.pkay.rcloneexplorer.Fragments

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.Uri
import android.os.AsyncTask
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
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.FilePropertiesDialog
import ca.pkay.rcloneexplorer.Dialogs.GoToDialog
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.LinkDialog
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Dialogs.OpenAsDialog
import ca.pkay.rcloneexplorer.Dialogs.ServeDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.FileComparators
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
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivity
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivityForResult
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartService
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.LargeParcel
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import com.leinardi.android.speeddial.SpeedDialActionItem
import com.leinardi.android.speeddial.SpeedDialOverlayLayout
import com.leinardi.android.speeddial.SpeedDialView
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.ArrayList
import java.util.Collections
import java.util.HashMap
import java.util.Locale
import java.util.Stack
import java9.util.stream.Collectors
import java9.util.stream.StreamSupport
import jp.wasabeef.recyclerview.animators.LandingAnimator
import okhttp3.OkHttpClient
import okhttp3.Request

class FileExplorerFragment : Fragment(),
    FileExplorerRecyclerViewAdapter.OnClickListener,
    SwipeRefreshLayout.OnRefreshListener,
    BreadcrumbView.OnClickListener,
    OpenAsDialog.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks,
    SortDialog.OnClickListener,
    ServeDialog.Callback {

    private val SAVED_PATH = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_PATH"
    private val SAVED_CONTENT = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_CONTENT"
    private val SAVED_SEARCH_MODE = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_MODE"
    private val SAVED_SEARCH_STRING = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_STRING"
    private val SAVED_RENAME_ITEM = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_RENAME_ITEM"
    private val SAVED_SELECTED_ITEMS = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SELECTED_ITEMS"
    private val SAVED_IS_IN_MOVE_MODE = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_IS_IN_MOVE_MODE"
    private val SAVED_START_AT_BOOT = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_START_AT_BOOT"
    private val SAVED_DOWNLOAD_LIST = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_DOWNLOAD_LIST"
    private val SAVED_MOVE_START_PATH = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_MOVE_START_PATH"
    private val SAVED_SYNC_DIRECTION = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SYNC_DIRECTION"
    private val SAVED_SYNC_REMOTE_PATH = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SYNC_REMOTE_PATH"
    private var originalToolbarTitle: String? = null
    private lateinit var pathStack: Stack<String?>
    private lateinit var directoryPosition: HashMap<String?, Int>
    private lateinit var directoryObject: DirectoryObject
    private var moveList: MutableList<FileItem>? = null
    private var moveStartPath: String? = null
    private var downloadList: MutableList<FileItem>? = null
    private var renameItem: FileItem? = null
    private lateinit var breadcrumbView: BreadcrumbView
    private lateinit var rclone: Rclone
    private lateinit var remote: RemoteItem
    private lateinit var remoteName: String
    private var recyclerViewAdapter: FileExplorerRecyclerViewAdapter? = null
    private lateinit var recyclerViewLinearLayoutManager: LinearLayoutManager
    private var swipeRefreshLayout: SwipeRefreshLayout? = null
    private lateinit var searchBar: View
    private lateinit var searchButton: View
    private lateinit var searchClear: View
    private var fetchDirectoryTask: AsyncTask<*, *, *>? = null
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
    private var prefChangeListener: SharedPreferences.OnSharedPreferenceChangeListener? = null


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = arguments ?: return
        val ctx = context ?: return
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
            path = savedInstanceState.getString(SAVED_PATH) ?: return
            directoryObject.setPath(path)
            val savedContent = savedInstanceState.getParcelableArrayList<FileItem>(SAVED_CONTENT)
            if (null == savedContent) {
                directoryObject.clear()
            } else {
                directoryObject.setContent(savedContent)
            }

            buildStackFromPath(remoteName, path)
            renameItem = savedInstanceState.getParcelable<FileItem>(SAVED_RENAME_ITEM)
        }

        originalToolbarTitle = (ctx as FragmentActivity).title.toString()
        setTitle()

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        sortOrder = sharedPreferences.getInt(
            SHARED_PREFS_SORT_ORDER,
            SortDialog.ALPHA_ASCENDING
        )
        showThumbnails =
            sharedPreferences.getBoolean(getString(R.string.pref_key_show_thumbnails), false)
        isDarkTheme = ActivityHelper.isDarkTheme(ctx)
        goToDefaultSet =
            sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)
        val wrapFilenamesKey = getString(R.string.pref_key_wrap_filenames)
        prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { pref, key ->
            if (key == wrapFilenamesKey && recyclerViewAdapter != null) {
                recyclerViewAdapter!!.setWrapFileNames(pref.getBoolean(wrapFilenamesKey, true))
            }
        }
        sharedPreferences.registerOnSharedPreferenceChangeListener(prefChangeListener)
        wrapFilenames = sharedPreferences.getBoolean(getString(R.string.pref_key_wrap_filenames), true)

        if (goToDefaultSet) {
            startAtRoot = sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }

        rclone = Rclone(ctx)

        isSearchMode = false
        isInMoveMode = false
        is720dp = resources.getBoolean(R.bool.is720dp)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_file_explorer_list, container, false)
        if (savedInstanceState != null) {
            startAtRoot = savedInstanceState.getBoolean(SAVED_START_AT_BOOT)
        }

        if (showThumbnails) {
            initializeThumbnailParams()
            startThumbnailService()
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

        if (remote.isRemoteType(RemoteItem.SFTP) && !goToDefaultSet && savedInstanceState == null) {
            showSFTPgoToDialog()
        } else {
            if (directoryObject.isDirectoryContentEmpty()) {
                fetchDirectoryTask = FetchDirectoryContent().execute()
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
            SpeedDialActionItem.Builder(R.id.fab_upload, R.drawable.ic_file_upload)
                .setFabImageTintColor(
                    ResourcesCompat.getColor(resources, R.color.colorAccent, context.theme)
                )
                .setLabel(getString(R.string.fab_upload_files))
                .create()
        )
        fab.addActionItem(
            SpeedDialActionItem.Builder(R.id.fab_add_folder, R.drawable.ic_create_new_folder)
                .setFabImageTintColor(
                    ResourcesCompat.getColor(resources, R.color.colorAccent, context.theme)
                )
                .setLabel(getString(R.string.fab_new_folder))
                .create()
        )

        breadcrumbView = (context as FragmentActivity).findViewById(R.id.breadcrumb_view)
        breadcrumbView.setOnClickListener(this)
        breadcrumbView.visibility = View.VISIBLE
        breadcrumbView.addCrumb(remote.displayName, "//" + remoteName)
        if (savedInstanceState != null) {
            if (directoryObject.currentPath != "//" + remoteName) {
                breadcrumbView.buildBreadCrumbsFromPath(directoryObject.currentPath!!)
            }
        }

        searchBar = (context as FragmentActivity).findViewById(R.id.search_bar)
        searchButton = (context as FragmentActivity).findViewById(R.id.searchButton)
        searchButton.setOnClickListener { searchClicked() }
        searchButton.visibility = View.VISIBLE

        searchClear = (context as FragmentActivity).findViewById(R.id.search_clear)
        searchClear.setOnClickListener {
            val searchField = searchBar.findViewById<EditText>(R.id.search_field)
            if (searchField.text.toString().isEmpty()) {
                searchClicked()
            } else {
                searchDirContent("")
                searchField.setText("")
                val keyboard =
                    requireActivity().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                keyboard.hideSoftInputFromWindow(
                    requireActivity().currentFocus!!.windowToken,
                    InputMethodManager.HIDE_IMPLICIT_ONLY
                )
            }
        }

        view.findViewById<View>(R.id.background)?.setOnClickListener { onClickOutsideOfView() }

        setBottomBarClickListeners(view)

        if (savedInstanceState != null && savedInstanceState.getBoolean(SAVED_SEARCH_MODE, false)) {
            searchString = savedInstanceState.getString(SAVED_SEARCH_STRING)
            searchClicked()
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
        fetchDirectoryTask?.cancel(true)
        swipeRefreshLayout!!.isRefreshing = true
        fetchDirectoryTask = FetchDirectoryContent(true).execute()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_PATH, directoryObject.currentPath)
        val content = ArrayList(directoryObject.directoryContent)
        outState.putParcelableArrayList(SAVED_CONTENT, content)
        outState.putBoolean(SAVED_SEARCH_MODE, isSearchMode)
        outState.putParcelable(SAVED_RENAME_ITEM, renameItem)
        outState.putBoolean(SAVED_START_AT_BOOT, startAtRoot)
        outState.putInt(SAVED_SYNC_DIRECTION, syncDirection)
        if (isSearchMode) {
            outState.putString(SAVED_SEARCH_STRING, searchString)
        }
        if (recyclerViewAdapter!!.isInSelectMode()) {
            outState.putParcelableArrayList(
                SAVED_SELECTED_ITEMS,
                ArrayList(recyclerViewAdapter!!.getSelectedItems())
            )
        }
        if (isInMoveMode) {
            outState.putBoolean(SAVED_IS_IN_MOVE_MODE, true)
            outState.putParcelableArrayList(SAVED_SELECTED_ITEMS, ArrayList(moveList!!))
        }
        if (downloadList != null && downloadList!!.isNotEmpty()) {
            outState.putParcelableArrayList(SAVED_DOWNLOAD_LIST, ArrayList(downloadList!!))
        }
        if (moveStartPath != null) {
            outState.putString(SAVED_MOVE_START_PATH, moveStartPath)
        }
        if (syncRemotePath != null) {
            outState.putString(SAVED_SYNC_REMOTE_PATH, syncRemotePath)
        }
        if (LargeParcel.calculateBundleSize(outState) > 250 * 1024) {
            outState.remove(SAVED_CONTENT)
        }
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        if (savedInstanceState == null) {
            return
        }

        val selectedItems = savedInstanceState.getParcelableArrayList<FileItem>(SAVED_SELECTED_ITEMS)
        val moveMode = savedInstanceState.getBoolean(SAVED_IS_IN_MOVE_MODE, false)
        if (selectedItems != null && selectedItems.isNotEmpty() && !moveMode) {
            recyclerViewAdapter!!.setSelectedItems(selectedItems)
            handleFilesSelected()
        }

        if (moveMode) {
            isInMoveMode = true
            moveList = savedInstanceState.getParcelableArrayList<FileItem>(SAVED_SELECTED_ITEMS)
            recyclerViewAdapter!!.setMoveMode(true)
            (context as FragmentActivity).title = getString(R.string.select_destination)
            (context as FragmentActivity).findViewById<View>(R.id.move_bar).visibility =
                View.VISIBLE
            fab.hide()
            fab.visibility = View.INVISIBLE
            setFabBehaviour(false)
        }
        downloadList = savedInstanceState.getParcelableArrayList<FileItem>(SAVED_DOWNLOAD_LIST)
        moveStartPath = savedInstanceState.getString(SAVED_MOVE_START_PATH)
        syncDirection = savedInstanceState.getInt(SAVED_SYNC_DIRECTION, -1)
        syncRemotePath = savedInstanceState.getString(SAVED_SYNC_REMOTE_PATH)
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
        (context as FragmentActivity).title = title
    }

    private fun buildStackFromPath(remote: String, path: String) {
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
        LocalBroadcastManager.getInstance(requireContext())
            .registerReceiver(backgroundTaskBroadcastReceiver, intentFilter)
    }

    private val backgroundTaskBroadcastReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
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
                fetchDirectoryTask?.cancel(true)
                if (directoryObject.isPathInCache(broadcastPath)) {
                    directoryObject.removePathFromCache(broadcastPath)
                }
                fetchDirectoryTask = FetchDirectoryContent(true).execute()
            } else if (directoryObject.isPathInCache(broadcastPath)) {
                directoryObject.removePathFromCache(broadcastPath)
            }

            if (broadcastPath2 == null) {
                return
            }

            if (path == broadcastPath2) {
                fetchDirectoryTask?.cancel(true)
                swipeRefreshLayout!!.isRefreshing = false
                if (directoryObject.isPathInCache(broadcastPath2)) {
                    directoryObject.removePathFromCache(broadcastPath2)
                }
                fetchDirectoryTask = FetchDirectoryContent(true).execute()
            } else if (directoryObject.isPathInCache(broadcastPath2)) {
                directoryObject.removePathFromCache(broadcastPath2)
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_PICKER_UPLOAD_RESULT && resultCode == Activity.RESULT_OK) {
            @Suppress("UNCHECKED_CAST")
            val result = data!!.getSerializableExtra(FilePicker.FILE_PICKER_RESULT) as ArrayList<File>
            val uploadList = ArrayList<String>()
            for (file in result) {
                uploadList.add(file.path)
            }

            for (uploadFile in uploadList) {
                EphemeralTaskManager.queueUpload(
                    requireContext(),
                    remote,
                    uploadFile,
                    directoryObject.currentPath!!
                )
            }
        } else if (requestCode == FILE_PICKER_DOWNLOAD_RESULT) {
            if (resultCode != Activity.RESULT_OK) {
                downloadList!!.clear()
                return
            }
            val selectedPath = data!!.getStringExtra(FilePicker.FILE_PICKER_RESULT)!!
            recyclerViewAdapter!!.cancelSelection()

            val downloads = downloadList!!
            for (downloadItem in downloads) {
                EphemeralTaskManager.queueDownload(requireContext(), remote, downloadItem, selectedPath)
            }
            downloads.clear()
        } else if (requestCode == FILE_PICKER_SYNC_RESULT &&
            resultCode == Activity.RESULT_OK
        ) {
            val path = data!!.getStringExtra(FilePicker.FILE_PICKER_RESULT)!!

            val ephemeralTask = Task(-1)
            ephemeralTask.remoteId = remote.name
            ephemeralTask.localPath = path
            ephemeralTask.direction = syncDirection
            ephemeralTask.remotePath = syncRemotePath!!
            SyncManager(requireContext()).queueEphemeral(ephemeralTask)
        } else if (requestCode == STREAMING_INTENT_RESULT) {
            val serveIntent = Intent(requireContext(), StreamingService::class.java)
            requireContext().stopService(serveIntent)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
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

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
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
                LinkTask().execute(directoryObject.currentPath!!)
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
                    (context as MainActivity).openNavigationDrawer()
                }
                true
            }
            else -> super.onOptionsItemSelected(item)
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
        password: String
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
            Rclone.SERVE_PROTOCOL_HTTP -> // HTTP
                intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_HTTP)
            Rclone.SERVE_PROTOCOL_FTP -> // FTP
                intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_FTP)
            Rclone.SERVE_PROTOCOL_DLNA -> // DLNA
                intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_DLNA)
            Rclone.SERVE_PROTOCOL_WEBDAV -> // Webdav
                intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_WEBDAV)
            else -> return
        }
        tryStartService(requireContext(), intent)
    }

    private fun emptyTrash() {
        val builder = AlertDialog.Builder(requireContext())
        builder.setMessage(R.string.empty_trash_confirmation)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ -> EmptyTrashTask().execute() }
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
        fetchDirectoryTask?.cancel(true)
        fetchDirectoryTask = FetchDirectoryContent(true).execute()
    }

    private fun startThumbnailService() {
        if (RemoteItem.SAFW == remote.type) {
            // safdav also serves files for thumbnails
            return
        }
        val serveIntent = Intent(requireContext(), ThumbnailsLoadingService::class.java)
        serveIntent.putExtra(ThumbnailsLoadingService.REMOTE_ARG, remote)
        serveIntent.putExtra(ThumbnailsLoadingService.HIDDEN_PATH, thumbnailServerAuth)
        serveIntent.putExtra(ThumbnailsLoadingService.SERVER_PORT, thumbnailServerPort)
        tryStartService(requireContext(), serveIntent)
        isThumbnailsServiceRunning = true
    }

    private fun initializeThumbnailParams() {
        val random = SecureRandom()
        val values = ByteArray(16)
        random.nextBytes(values)
        thumbnailServerAuth = Base64.encodeToString(
            values,
            Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE
        )
        thumbnailServerPort = allocatePort(29179, true)
    }

    private fun allocatePort(port: Int, allocateFallback: Boolean): Int {
        try {
            ServerSocket(port).use { serverSocket ->
                serverSocket.reuseAddress = true
                return serverSocket.localPort
            }
        } catch (e: IOException) {
            if (allocateFallback) {
                return allocatePort(0, false)
            }
        }
        throw IllegalStateException("No port available")
    }

    private fun searchClicked() {
        val keyboard =
            requireActivity().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

        if (isSearchMode) {
            searchBar.visibility = View.INVISIBLE
            searchButton.visibility = View.VISIBLE
            searchDirContent("")
            searchBar.findViewById<EditText>(R.id.search_field).setText("")
            recyclerViewAdapter!!.setSearchMode(false)
            isSearchMode = false
        } else {
            searchBar.visibility = View.VISIBLE
            searchButton.visibility = View.INVISIBLE
            recyclerViewAdapter!!.setSearchMode(true)
            isSearchMode = true
            val search = searchBar.findViewById<EditText>(R.id.search_field)
            search.requestFocus()
            keyboard.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT)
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
        DownloadAndOpen(OPEN_AS_TEXT).execute(fileItem)
    }

    override fun onClickAudio(fileItem: FileItem) {
        StreamTask(OPEN_AS_AUDIO).execute(fileItem)
    }

    override fun onClickVideo(fileItem: FileItem) {
        StreamTask(OPEN_AS_VIDEO).execute(fileItem)
    }

    override fun onClickImage(fileItem: FileItem) {
        DownloadAndOpen(OPEN_AS_IMAGE).execute(fileItem)
    }

    private fun showFileProperties(fileItem: FileItem) {
        val filePropertiesDialog = FilePropertiesDialog()
            .setFile(fileItem)
            .setRemote(remote)
        if (remote.isCrypt) {
            filePropertiesDialog.withHashCalculations(false)
        }
        if (fragmentManager != null) {
            filePropertiesDialog.show(childFragmentManager, "file properties")
        }
    }

    private fun setBottomBarClickListeners(view: View) {
        view.findViewById<View>(R.id.file_download).setOnClickListener {
            downloadList = ArrayList(recyclerViewAdapter!!.getSelectedItems())
            downloadFiles()
        }

        view.findViewById<View>(R.id.file_move).setOnClickListener {
            moveFiles(recyclerViewAdapter!!.getSelectedItems())
        }

        view.findViewById<View>(R.id.file_rename).setOnClickListener {
            renameItem = recyclerViewAdapter!!.getSelectedItems()[0]
            renameFiles()
        }

        view.findViewById<View>(R.id.file_delete).setOnClickListener {
            deleteFiles(recyclerViewAdapter!!.getSelectedItems())
        }
        view.findViewById<View>(R.id.cancel_move).setOnClickListener { cancelMoveClicked() }
        view.findViewById<View>(R.id.select_move).setOnClickListener { moveLocationSelected() }
        view.findViewById<View>(R.id.new_folder).setOnClickListener { onCreateNewDirectory() }

        searchBar.findViewById<EditText>(R.id.search_field).addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence,
                    start: Int,
                    count: Int,
                    after: Int
                ) {
                }

                override fun onTextChanged(
                    s: CharSequence,
                    start: Int,
                    before: Int,
                    count: Int
                ) {
                    searchDirContent(s.toString())
                }

                override fun afterTextChanged(s: Editable) {
                }
            }
        )
    }

    private fun searchDirContent(search: String) {
        val content = directoryObject.directoryContent
        val currentShown = recyclerViewAdapter!!.getCurrentContent()
        val results = ArrayList<FileItem>()

        searchString = search

        if (search.isEmpty()) {
            if (currentShown == content) {
                return
            } else {
                recyclerViewAdapter!!.newData(content)
            }
        }

        for (item in content) {
            val fileName = item.name.lowercase(Locale.getDefault())
            if (fileName.contains(search.lowercase(Locale.getDefault()))) {
                results.add(item)
            }
        }

        if (currentShown == results) {
            return
        }
        recyclerViewAdapter!!.newData(results)
    }

    private fun cancelMoveClicked() {
        setTitle()
        recyclerViewAdapter!!.setMoveMode(false)
        isInMoveMode = false
        hideMoveBar()
        fab.show()
        fab.visibility = View.VISIBLE
        setFabBehaviour(true)
        showNavDrawerButtonInToolbar()
        setOptionsMenuVisibility(true)
        recyclerViewAdapter!!.refreshData()

        if (moveStartPath != null && moveStartPath != directoryObject.currentPath) {
            fetchDirectoryTask?.cancel(true)
            if (directoryObject.isPathInCache(moveStartPath)) {
                directoryObject.restoreFromCache(moveStartPath)
                recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            } else {
                directoryObject.setPath(moveStartPath)
                recyclerViewAdapter!!.clear()
                fetchDirectoryTask = FetchDirectoryContent(true).execute()
            }
            buildStackFromPath(remoteName, moveStartPath!!)
            breadcrumbView.clearCrumbs()
            if (moveStartPath != "//" + remoteName) {
                breadcrumbView.buildBreadCrumbsFromPath(directoryObject.currentPath!!)
            }
            breadcrumbView.addCrumb(remote.displayName, "//" + remoteName)
            moveStartPath = null
        }
    }

    private fun moveLocationSelected() {
        setTitle()
        hideMoveBar()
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
            Toasty.error(
                requireContext(),
                getString(R.string.error_moving_file),
                Toast.LENGTH_SHORT,
                true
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
                path2
            )
        }
        Toasty.info(requireContext(), getString(R.string.moving_info), Toast.LENGTH_SHORT, true).show()
        items.clear()
        moveStartPath = null
    }

    private fun showCancelButtonInToolbar() {
        val actionbar = (context as AppCompatActivity).supportActionBar
        if (actionbar != null) {
            actionbar.setDisplayHomeAsUpEnabled(true)
            actionbar.setHomeAsUpIndicator(R.drawable.ic_cancel_white)
        }
    }

    private fun showNavDrawerButtonInToolbar() {
        val actionbar = (context as AppCompatActivity).supportActionBar
        if (actionbar != null) {
            actionbar.setDisplayHomeAsUpEnabled(true)
            actionbar.setHomeAsUpIndicator(R.drawable.ic_menu)
        }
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
    override fun onPositiveButtonClick(sortById: Int, sortOrderId: Int) {
        if (!directoryObject.isDirectoryContentEmpty()) {
            sortSelected(sortById, sortOrderId)
        }
    }

    private fun sortSelected(sortById: Int, sortOrderId: Int) {
        val directoryContent = directoryObject.directoryContent

        when (sortById) {
            R.id.radio_sort_name -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(directoryContent, FileComparators.SortAlphaAscending())
                    sortOrder = SortDialog.ALPHA_ASCENDING
                } else {
                    Collections.sort(directoryContent, FileComparators.SortAlphaDescending())
                    sortOrder = SortDialog.ALPHA_DESCENDING
                }
            }
            R.id.radio_sort_date -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(directoryContent, FileComparators.SortModTimeAscending())
                    sortOrder = SortDialog.MOD_TIME_ASCENDING
                } else {
                    Collections.sort(directoryContent, FileComparators.SortModTimeDescending())
                    sortOrder = SortDialog.MOD_TIME_DESCENDING
                }
            }
            R.id.radio_sort_size -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(directoryContent, FileComparators.SortSizeAscending())
                    sortOrder = SortDialog.SIZE_ASCENDING
                } else {
                    Collections.sort(directoryContent, FileComparators.SortSizeDescending())
                    sortOrder = SortDialog.SIZE_DESCENDING
                }
            }
        }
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
        when (sortOrder) {
            SortDialog.MOD_TIME_DESCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortModTimeDescending())
                sortOrder = SortDialog.MOD_TIME_ASCENDING
            }
            SortDialog.MOD_TIME_ASCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortModTimeAscending())
                sortOrder = SortDialog.MOD_TIME_DESCENDING
            }
            SortDialog.SIZE_DESCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortSizeDescending())
                sortOrder = SortDialog.SIZE_ASCENDING
            }
            SortDialog.SIZE_ASCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortSizeAscending())
                sortOrder = SortDialog.SIZE_DESCENDING
            }
            SortDialog.ALPHA_ASCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortAlphaAscending())
                sortOrder = SortDialog.ALPHA_ASCENDING
            }
            else -> {
                Collections.sort(directoryContent, FileComparators.SortAlphaDescending())
                sortOrder = SortDialog.ALPHA_DESCENDING
            }
        }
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

        LocalBroadcastManager.getInstance(requireContext())
            .unregisterReceiver(backgroundTaskBroadcastReceiver)
    }

    override fun onDetach() {
        super.onDetach()
        fetchDirectoryTask?.cancel(true)
        breadcrumbView.clearCrumbs()
        breadcrumbView.visibility = View.GONE
        searchBar.visibility = View.INVISIBLE
        (requireContext() as FragmentActivity).title = originalToolbarTitle
        showNavDrawerButtonInToolbar()
        prefChangeListener = null
        isRunning = false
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
        fetchDirectoryTask?.cancel(true)
        swipeRefreshLayout!!.isRefreshing = false
        fetchDirectoryTask?.cancel(true)
        breadcrumbView.removeLastCrumb()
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
            fetchDirectoryTask = FetchDirectoryContent(true).execute()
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
            fetchDirectoryTask = FetchDirectoryContent().execute()
        }
        return true
    }

    override fun onFileClicked(fileItem: FileItem) {
        val type = fileItem.mimeType
        if (type.startsWith("video/") || type.startsWith("audio/")) {
            // stream video or audio
            StreamTask().execute(fileItem)
        } else {
            // download and open
            DownloadAndOpen().execute(fileItem)
        }
    }

    override fun onDirectoryClicked(fileItem: FileItem, position: Int) {
        directoryPosition[directoryObject.currentPath] = position
        breadcrumbView.addCrumb(fileItem.name, fileItem.path)
        swipeRefreshLayout!!.isRefreshing = true
        pathStack.push(directoryObject.currentPath)
        if (!isInMoveMode && !recyclerViewAdapter!!.isInSelectMode()) {
            fab.show()
        }

        if (isSearchMode) {
            searchClicked()
        }

        fetchDirectoryTask?.cancel(true)

        if (!directoryObject.isContentValid(fileItem.path)) {
            swipeRefreshLayout!!.isRefreshing = true
            directoryObject.restoreFromCache(fileItem.path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            fetchDirectoryTask = FetchDirectoryContent(true).execute()
        } else if (directoryObject.isPathInCache(fileItem.path)) {
            directoryObject.restoreFromCache(fileItem.path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            swipeRefreshLayout!!.isRefreshing = false
        } else {
            directoryObject.setPath(fileItem.path)
            recyclerViewAdapter!!.clear()
            fetchDirectoryTask = FetchDirectoryContent().execute()
        }
    }

    override fun onFilesSelected() {
        handleFilesSelected()
    }

    private fun handleFilesSelected() {
        val numOfSelected = recyclerViewAdapter!!.getNumberOfSelectedItems()

        if (numOfSelected > 0) { // something is selected
            (context as FragmentActivity).title = numOfSelected.toString() + " " +
                getString(R.string.selected)
            showBottomBar()
            fab.hide()
            fab.visibility = View.INVISIBLE
            setFabBehaviour(false)
            setOptionsMenuVisibility(false)
            showCancelButtonInToolbar()
            if (numOfSelected > 1) {
                (context as FragmentActivity).findViewById<View>(R.id.file_rename).alpha = .5f
                (context as FragmentActivity).findViewById<View>(R.id.file_rename).isClickable =
                    false
            } else {
                (context as FragmentActivity).findViewById<View>(R.id.file_rename).alpha = 1f
                (context as FragmentActivity).findViewById<View>(R.id.file_rename).isClickable =
                    true
            }
        }
    }

    override fun onFileDeselected() {
        if (!isInMoveMode && !recyclerViewAdapter!!.isInSelectMode()) {
            setTitle()
            hideBottomBar()
            fab.show()
            fab.visibility = View.VISIBLE
            setFabBehaviour(true)
            setOptionsMenuVisibility(true)
            showNavDrawerButtonInToolbar()
        } else {
            handleFilesSelected()
        }
    }

    override fun onFileOptionsClicked(view: View, fileItem: FileItem) {
        showFileMenu(view, fileItem)
    }

    override fun getThumbnailServerParams(): Array<String> {
        return arrayOf(
            thumbnailServerAuth + "/" + remote.name,
            thumbnailServerPort.toString()
        )
    }

    private fun showFileMenu(view: View, fileItem: FileItem) {
        val popupMenu = PopupMenu(requireContext(), view)
        popupMenu.menuInflater.inflate(R.menu.file_explorer_menu, popupMenu.menu)
        popupMenu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_file_properties -> showFileProperties(fileItem)
                R.id.action_open_as -> showOpenAsDialog(fileItem)
                R.id.action_serve -> {
                    val serveOptions = resources.getStringArray(R.array.serve_options)
                    val builder = AlertDialog.Builder(requireContext())
                    builder.setItems(serveOptions) { _, which ->
                        val intent = Intent(requireContext(), StreamingService::class.java)
                        when (which) {
                            0 -> { // HTTP
                                intent.putExtra(
                                    StreamingService.SERVE_PATH_ARG,
                                    fileItem.path
                                )
                                intent.putExtra(StreamingService.REMOTE_ARG, remote)
                                intent.putExtra(
                                    StreamingService.SERVE_PROTOCOL,
                                    StreamingService.SERVE_HTTP
                                )
                                intent.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
                            }
                            1 -> { // Webdav
                                intent.putExtra(
                                    StreamingService.SERVE_PATH_ARG,
                                    fileItem.path
                                )
                                intent.putExtra(StreamingService.REMOTE_ARG, remote)
                                intent.putExtra(
                                    StreamingService.SERVE_PROTOCOL,
                                    StreamingService.SERVE_WEBDAV
                                )
                                intent.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
                            }
                            else -> return@setItems
                        }
                        // GH-87: Release old server
                        requireContext().stopService(
                            Intent(requireContext(), StreamingService::class.java)
                        )
                        tryStartService(requireContext(), intent)
                    }
                    builder.setTitle(R.string.pick_a_protocol)
                    builder.show()
                }
                R.id.action_download -> {
                    downloadList = ArrayList()
                    downloadList!!.add(fileItem)
                    downloadFiles()
                }
                R.id.action_move -> moveFiles(Collections.singletonList(fileItem))
                R.id.action_rename -> {
                    renameItem = fileItem
                    renameFiles()
                }
                R.id.action_delete -> deleteFiles(Collections.singletonList(fileItem))
                R.id.action_link -> LinkTask().execute(fileItem.path)
                R.id.action_sync -> showSyncDialog(fileItem.path)
                else -> return@setOnMenuItemClickListener false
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

    override fun onBreadCrumbClicked(path: String?) {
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
        fetchDirectoryTask?.cancel(true)
        directoryObject.setPath(path)
        //noinspection StatementWithEmptyBody
        while (!pathStack.isEmpty() && pathStack.pop() != path) {
            // pop stack until we find path
        }
        breadcrumbView.removeCrumbsUpTo(path!!)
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
            fetchDirectoryTask = FetchDirectoryContent(true).execute()
        } else if (directoryObject.isPathInCache(path)) {
            directoryObject.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            if (directoryPosition.containsKey(directoryObject.currentPath)) {
                val position = directoryPosition[directoryObject.currentPath]!!
                recyclerViewLinearLayoutManager.scrollToPositionWithOffset(position, 10)
            }
        } else {
            fetchDirectoryTask = FetchDirectoryContent().execute()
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
                SyncDirectionObject.SYNC_REMOTE_TO_LOCAL ->
                    syncDirection = SyncDirectionObject.SYNC_REMOTE_TO_LOCAL
                SyncDirectionObject.COPY_LOCAL_TO_REMOTE ->
                    syncDirection = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
                SyncDirectionObject.COPY_REMOTE_TO_LOCAL ->
                    syncDirection = SyncDirectionObject.COPY_REMOTE_TO_LOCAL
                else -> syncDirection = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
            }

            val intent = Intent(requireContext(), FilePicker::class.java)
            intent.putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
            startActivityForResult(intent, FILE_PICKER_SYNC_RESULT)
        }
        builder.show()
    }

    private fun showBottomBar() {
        val bottomBar = (context as FragmentActivity).findViewById<View>(R.id.bottom_bar)
        if (bottomBar.visibility == View.VISIBLE) {
            return
        }
        bottomBar.visibility = View.VISIBLE
        val animation = AnimationUtils.loadAnimation(requireContext(), R.anim.fade_in_animation)
        bottomBar.startAnimation(animation)
    }

    private fun hideBottomBar() {
        val bottomBar = (context as FragmentActivity).findViewById<View>(R.id.bottom_bar)
        if (bottomBar.visibility != View.VISIBLE) {
            return
        }
        val animation = AnimationUtils.loadAnimation(requireContext(), R.anim.fade_out_animation)
        bottomBar.animation = animation
        bottomBar.visibility = View.GONE
    }

    private fun hideMoveBar() {
        val moveBar = (context as FragmentActivity).findViewById<View>(R.id.move_bar)
        val animation = AnimationUtils.loadAnimation(requireContext(), R.anim.fade_out_animation)
        moveBar.animation = animation
        moveBar.visibility = View.GONE
    }

    private fun deleteFiles(deleteList: List<FileItem>) {
        val title = resources.getQuantityString(
            R.plurals.delete_x_items,
            deleteList.size,
            deleteList.size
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
                        directoryObject.currentPath!!
                    )
                }
                Toasty.info(
                    requireContext(),
                    getString(R.string.deleting_info),
                    Toast.LENGTH_SHORT,
                    true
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
        startActivityForResult(intent, FILE_PICKER_DOWNLOAD_RESULT)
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
        (context as FragmentActivity).title = getString(R.string.select_destination)
        (context as FragmentActivity).findViewById<View>(R.id.move_bar).visibility = View.VISIBLE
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
    override fun onPositive(tag: String?, input: String) {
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
                MakeDirectoryTask().execute(newDir)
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
                RenameFileTask().execute(item.path, newFilePath)
                renameItem = null
            }
        }
    }

    private fun onUploadFiles() {
        val intent = Intent(requireContext(), FilePicker::class.java)
        startActivityForResult(intent, FILE_PICKER_UPLOAD_RESULT)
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
        fetchDirectoryTask = FetchDirectoryContent().execute()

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
        fetchDirectoryTask = FetchDirectoryContent().execute()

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
     * AsyncTask classes
     ***********************************************************************************************/
    @SuppressLint("StaticFieldLeak")
    private inner class FetchDirectoryContent(private val silentFetch: Boolean = false) :
        AsyncTask<Void, Void, List<FileItem>>() {

        override fun onPreExecute() {
            super.onPreExecute()

            swipeRefreshLayout?.isRefreshing = true
        }

        override fun doInBackground(vararg voids: Void?): List<FileItem>? {
            return rclone.getDirectoryContent(remote, directoryObject.currentPath, startAtRoot)
        }

        override fun onPostExecute(fileItems: List<FileItem>?) {
            super.onPostExecute(fileItems)
            swipeRefreshLayout?.isRefreshing = false
            if (null == context) {
                FLog.w(TAG, "FetchDirectoryContent/onPostExecute: discarding refresh")
                return
            }
            var items = fileItems
            if (items == null) {
                if (silentFetch) {
                    return
                }
                Toasty.error(
                    context!!,
                    getString(R.string.error_getting_dir_content),
                    Toast.LENGTH_SHORT,
                    true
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

        override fun onCancelled() {
            super.onCancelled()
            swipeRefreshLayout?.isRefreshing = false
        }
    }

    @SuppressLint("StaticFieldLeak")
    private inner class RenameFileTask : AsyncTask<String, Void, Boolean>() {

        private var pathWhenTaskStarted: String? = null

        override fun onPreExecute() {
            super.onPreExecute()
            pathWhenTaskStarted = directoryObject.currentPath
            swipeRefreshLayout!!.isRefreshing = true
        }

        override fun doInBackground(vararg strings: String): Boolean {
            val oldFileName = strings[0]
            val newFileName = strings[1]

            return rclone.moveTo(remote, oldFileName, newFileName)
        }

        override fun onPostExecute(result: Boolean) {
            super.onPostExecute(result)
            if (!isRunning) {
                return
            }
            if (result) {
                Toasty.success(
                    context!!,
                    getString(R.string.file_renamed_success),
                    Toast.LENGTH_SHORT,
                    true
                ).show()
            } else {
                Toasty.error(
                    context!!,
                    getString(R.string.error_moving_file),
                    Toast.LENGTH_SHORT,
                    true
                ).show()
            }
            if (pathWhenTaskStarted != directoryObject.currentPath) {
                directoryObject.removePathFromCache(pathWhenTaskStarted)
                return
            }
            fetchDirectoryTask?.cancel(true)
            swipeRefreshLayout!!.isRefreshing = false

            fetchDirectoryTask = FetchDirectoryContent(true).execute()
        }
    }

    @SuppressLint("StaticFieldLeak")
    private inner class MakeDirectoryTask : AsyncTask<String, Void, Boolean>() {

        private var pathWhenTaskStarted: String? = null

        override fun onPreExecute() {
            super.onPreExecute()
            pathWhenTaskStarted = directoryObject.currentPath
            swipeRefreshLayout!!.isRefreshing = true
        }

        override fun doInBackground(vararg strings: String): Boolean {
            val newDir = strings[0]
            return rclone.makeDirectory(remote, newDir)
        }

        override fun onPostExecute(result: Boolean) {
            super.onPostExecute(result)
            if (!isRunning) {
                return
            }
            if (result) {
                Toasty.success(
                    context!!,
                    getString(R.string.make_directory_success),
                    Toast.LENGTH_SHORT,
                    true
                ).show()
            } else {
                Toasty.error(
                    context!!,
                    getString(R.string.error_mkdir),
                    Toast.LENGTH_SHORT,
                    true
                ).show()
            }
            if (pathWhenTaskStarted != directoryObject.currentPath) {
                directoryObject.removePathFromCache(pathWhenTaskStarted)
                return
            }
            swipeRefreshLayout!!.isRefreshing = false
            fetchDirectoryTask?.cancel(true)
            fetchDirectoryTask = FetchDirectoryContent(true).execute()
        }
    }

    @SuppressLint("StaticFieldLeak")
    private inner class DownloadAndOpen(private val openAs: Int = -1) :
        AsyncTask<FileItem, Void, Boolean>() {

        private var loadingDialog: LoadingDialog? = null
        private var fileLocation: String? = null
        private var process: Process? = null

        @Volatile
        private var downloadCancelled = false
        private var mimeType: String? = null

        private fun cancelProcess() {
            downloadCancelled = true
            process?.destroy()
        }

        override fun onPreExecute() {
            super.onPreExecute()

            loadingDialog = LoadingDialog()
                .setCanCancel(false)
                .setTitle(getString(R.string.loading_file))
                .setNegativeButton(getString(R.string.cancel))
                .setOnNegativeListener {
                    cancelProcess()
                    cancel(true)
                }
            if (fragmentManager != null) {
                loadingDialog!!.show(childFragmentManager, "loading dialog")
            }
        }

        override fun doInBackground(vararg fileItems: FileItem): Boolean {
            val fileItem = fileItems[0]
            mimeType = fileItem.mimeType
            val extCacheDirs = ContextCompat.getExternalCacheDirs(requireContext())!!
            if (extCacheDirs.size < 1) {
                return false
            }
            val saveLocation = extCacheDirs[0].absolutePath

            val location = saveLocation + "/" + fileItem.name
            fileLocation = location

            process = rclone.downloadFile(remote, fileItem, saveLocation)

            val currentProcess = process
            if (currentProcess != null) {
                try {
                    currentProcess.waitFor()
                } catch (e: InterruptedException) {
                    if (!downloadCancelled) {
                        FLog.e(TAG, "DownloadAndOpen/doInBackground: error waiting for process", e)
                    }
                    return false
                }
            }

            if (currentProcess != null && currentProcess.exitValue() == 0) {
                val savedFile = File(location)
                savedFile.setReadOnly()
            }

            if (currentProcess != null && currentProcess.exitValue() != 0) {
                rclone.logErrorOutput(currentProcess)
            }

            return currentProcess != null && currentProcess.exitValue() == 0
        }

        override fun onPostExecute(status: Boolean) {
            super.onPostExecute(status)
            Dialogs.dismissSilently(loadingDialog)
            if (!status) {
                return
            }
            if (null == context) {
                FLog.e(TAG, "Cannot provide file %s using dead context", fileLocation)
                return
            }
            val sharedFileUri = FileProvider.getUriForFile(
                context!!,
                BuildConfig.APPLICATION_ID + ".fileprovider",
                File(fileLocation!!)
            )
            val intent = Intent(Intent.ACTION_VIEW, sharedFileUri)

            if (openAs == OPEN_AS_TEXT) {
                intent.setDataAndType(sharedFileUri, "text/*")
            } else if (openAs == OPEN_AS_IMAGE) {
                intent.setDataAndType(sharedFileUri, "image/*")
            } else {
                val currentMimeType = mimeType
                if (currentMimeType != null && "application/octet-stream" != currentMimeType) {
                    intent.setDataAndTypeAndNormalize(sharedFileUri, currentMimeType)
                } else {
                    intent.setDataAndType(sharedFileUri, "*/*")
                }
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            tryStartActivity(context!!, intent)
        }
    }

    @SuppressLint("StaticFieldLeak")
    private inner class StreamTask(private val openAs: Int = -1) :
        AsyncTask<FileItem, Void, Boolean>() {

        private var loadingDialog: LoadingDialog? = null
        private var serveIntent: Intent? = null
        private var fileItem: FileItem? = null
        private var intent: Intent? = null

        override fun onPreExecute() {
            super.onPreExecute()
            loadingDialog = LoadingDialog()
                .setCanCancel(false)
                .setTitle(R.string.loading)

            if (fragmentManager != null) {
                loadingDialog!!.show(childFragmentManager, "loading dialog")
            }
        }

        override fun doInBackground(vararg fileItems: FileItem): Boolean {
            if (context == null) {
                FLog.w(STREAM_TASK_TAG, "doInBackground: could not start stream, context is invalid")
                return false
            }
            fileItem = fileItems[0]
            val port = allocatePort(8080, true)
            val serve = Intent(context, StreamingService::class.java)
            serveIntent = serve
            serve.putExtra(StreamingService.SERVE_PATH_ARG, fileItem!!.path)
            serve.putExtra(StreamingService.REMOTE_ARG, remote)
            serve.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, false)
            serve.putExtra(StreamingService.SERVE_PORT, port)
            // GH-87: Release old stream
            context!!.stopService(Intent(context, StreamingService::class.java))
            tryStartService(context!!, serve)

            val uri = Uri.parse("http://127.0.0.1:" + port)
                .buildUpon()
                .appendPath(fileItem!!.name)
                .build()

            val viewIntent = Intent(Intent.ACTION_VIEW)
            intent = viewIntent

            // open as takes precedence
            if (openAs == OPEN_AS_VIDEO) {
                viewIntent.setDataAndType(uri, "video/*")
            } else if (openAs == OPEN_AS_AUDIO) {
                viewIntent.setDataAndType(uri, "audio/*")
            } else {
                val type = fileItem!!.mimeType
                if (type.startsWith("audio/")) {
                    viewIntent.setDataAndType(uri, "audio/*")
                } else if (type.startsWith("video/")) {
                    viewIntent.setDataAndType(uri, "video/*")
                } else {
                    viewIntent.data = uri
                }
            }

            val client = OkHttpClient.Builder().build()
            val request = Request.Builder().url(uri.toString()).head().build()
            var code = -1

            var waitTime = 30 * 1000L
            var available = false
            while (waitTime > 0) {
                val waitStart = System.nanoTime()
                try {
                    FLog.v(STREAM_TASK_TAG, "doInBackground: HEAD %s", uri.toString())
                    val response = client.newCall(request).execute()
                    code = response.code

                    if (BuildConfig.DEBUG) {
                        val headerFields = response.headers.toMultimap()
                        val headers = StreamSupport.stream(headerFields.keys)
                            .map { k -> k + '=' + headerFields[k] }
                            .collect(Collectors.joining(",", "{", "}"))
                        FLog.v(STREAM_TASK_TAG, "doInBackground: Response %s", headers)
                    }
                } catch (e: IOException) {
                    FLog.v(STREAM_TASK_TAG, "doInBackground: Server not (yet) online")
                }

                if (code == 200) {
                    available = true
                    break
                }
                try {
                    Thread.sleep(250)
                } catch (e: InterruptedException) {
                    // ignored
                }
                val waitEnd = System.nanoTime()
                val actualWait = (waitEnd - waitStart) / 1000000
                waitTime -= actualWait
            }
            return available
        }

        override fun onPostExecute(success: Boolean) {
            if (!isRunning) {
                // TODO: restructure user flow
                //       1) Start the host service and display a notification
                //          "Loading file for streaming"
                //       2) If the stream becomes available, set notification
                //          intent to start stream
                //          a) The user has not navigated away -> invoke Intent
                //          b) The user has navigated away -> Send an intent to
                //             the service to update its notification
                FLog.w(STREAM_TASK_TAG, "Streaming failed: user navigated away before stream could load")
                return
            }
            Dialogs.dismissSilently(loadingDialog)
            if (success) {
                val activity = activity
                if (null == activity) {
                    return
                }
                tryStartActivityForResult(activity, intent!!, STREAMING_INTENT_RESULT)
            } else {
                Toasty.error(
                    context!!,
                    getString(R.string.streaming_task_failed),
                    Toast.LENGTH_LONG,
                    true
                ).show()
                context!!.stopService(serveIntent!!)
            }
        }
    }

    @SuppressLint("StaticFieldLeak")
    private inner class EmptyTrashTask : AsyncTask<Void, Void, Boolean>() {

        override fun doInBackground(vararg voids: Void?): Boolean {
            return rclone.emptyTrashCan(remoteName)
        }

        override fun onPostExecute(result: Boolean) {
            super.onPostExecute(result)
            if (isRunning) {
                if (result) {
                    Toasty.success(
                        context!!,
                        getString(R.string.trash_emptied),
                        Toast.LENGTH_SHORT,
                        true
                    ).show()
                } else {
                    Toasty.error(
                        context!!,
                        getString(R.string.error_emptying_trash),
                        Toast.LENGTH_SHORT,
                        true
                    ).show()
                }
            }
        }
    }

    @SuppressLint("StaticFieldLeak")
    private inner class LinkTask : AsyncTask<String, Void, String?>() {

        private var loadingDialog: LoadingDialog? = null

        override fun onPreExecute() {
            super.onPreExecute()
            loadingDialog = LoadingDialog()
                .setTitle(R.string.generating_public_link)
            if (fragmentManager != null) {
                loadingDialog!!.show(childFragmentManager, "loading dialog")
            }
        }

        override fun doInBackground(vararg strings: String): String? {
            val linkPath = strings[0]
            return rclone.link(remote, linkPath)
        }

        override fun onPostExecute(link: String?) {
            Dialogs.dismissSilently(loadingDialog)
            if (null == context) {
                return
            }

            if (link == null) {
                Toasty.error(
                    context!!,
                    getString(R.string.error_generating_link),
                    Toast.LENGTH_SHORT,
                    true
                ).show()
                return
            }

            val linkDialog = LinkDialog()
                .setLinkUrl(link)
            if (fragmentManager != null && !childFragmentManager.isStateSaved) {
                linkDialog.show(childFragmentManager, "link dialog")
            }

            val clipboardManager =
                context!!.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
            val clipData = ClipData.newPlainText("Copied link", link)
            if (clipboardManager == null) {
                return
            }
            clipboardManager.setPrimaryClip(clipData)
            Toasty.info(
                context!!,
                getString(R.string.link_copied_to_clipboard),
                Toast.LENGTH_SHORT,
                true
            ).show()
        }

        override fun onCancelled() {
            super.onCancelled()
            Dialogs.dismissSilently(loadingDialog)
        }
    }

    companion object {
        const val STREAMING_INTENT_RESULT = 468
        private const val TAG = "FileExplorerFragment"
        private const val STREAM_TASK_TAG = "StreamTask"
        private const val ARG_REMOTE = "remote_param"
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
        private const val FILE_PICKER_UPLOAD_RESULT = 186
        private const val FILE_PICKER_DOWNLOAD_RESULT = 204
        private const val FILE_PICKER_SYNC_RESULT = 45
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
