@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.Fragments

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Base64
import android.util.Log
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
import androidx.fragment.app.FragmentManager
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
import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteFolderPickerViewModel
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.feature.explorer.FileComparators
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEvent
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerScreen
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.LargeParcel
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.ArrayList
import java.util.Collections
import java.util.HashMap
import java.util.Locale
import java.util.Stack

class RemoteFolderPickerFragment :
    Fragment(),
    SwipeRefreshLayout.OnRefreshListener,
    BreadcrumbView.OnClickListener,
    SortDialog.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks {
    private val savedPath = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_PATH"
    private val savedContent = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_CONTENT"
    private val savedSearchMode = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_MODE"
    private val savedSearchString = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_STRING"
    private val savedSelectedItems = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SELECTED_ITEMS"
    private val savedStartAtBoot = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_START_AT_BOOT"

    private var pathStack: Stack<String?>? = null
    private var directoryPosition: HashMap<String?, Int>? = null
    private var directoryObject: DirectoryObject? = null

    private var breadcrumbView: BreadcrumbView? = null
    private var rclone: Rclone? = null
    private var remote: RemoteItem? = null
    private var remoteName: String? = null
    private var swipeRefreshLayout: SwipeRefreshLayout? = null
    private var isListAtTop = true

    private val listing by lazy { ViewModelProvider(this)[DirectoryViewModel::class.java] }
    private val pickerViewModel by lazy { ViewModelProvider(this)[RemoteFolderPickerViewModel::class.java] }
    private var uiState by mutableStateOf(RemoteFolderPickerViewModel.UiState())

    private var originalToolbarTitle: String? = null
    private var sortOrder = 0
    private var isSearchMode = false
    private var searchString: String? = null
    private var showThumbnails = false
    private var isThumbnailsServiceRunning = false
    private var startAtRoot = false
    private var goToDefaultSet = false
    private var hostContext: Context? = null
    private var thumbnailServerAuth: String? = null
    private var thumbnailServerPort = 0
    private var wrapFilenames = false
    private var prefChangeListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var listenerPreferences: SharedPreferences? = null
    private var pendingRestoredSelection: List<FileItem>? = null

    private var mInitialPath = ""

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
        pathStack = Stack()
        directoryPosition = HashMap()
        directoryObject = DirectoryObject()

        if (savedInstanceState == null) {
            val path = "//" + remoteName
            directoryObject!!.setPath(path)
        } else {
            val path = savedInstanceState.getString(savedPath) ?: return
            directoryObject!!.setPath(path)
            val restoredContent = savedInstanceState.getParcelableArrayList<FileItem>(savedContent)
            if (null == restoredContent) {
                directoryObject!!.clear()
            } else {
                directoryObject!!.setContent(restoredContent)
            }

            buildStackFromPath(remoteName!!, path)
        }

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext!!)
        sortOrder = sharedPreferences.getInt(SHARED_PREFS_SORT_ORDER, SortDialog.ALPHA_ASCENDING)
        showThumbnails = sharedPreferences.getBoolean(getString(R.string.pref_key_show_thumbnails), false)
        goToDefaultSet = sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)
        val wrapFilenamesKey = getString(R.string.pref_key_wrap_filenames)
        prefChangeListener =
            SharedPreferences.OnSharedPreferenceChangeListener { pref, key ->
                if (key == wrapFilenamesKey) {
                    pickerViewModel.setWrapFileNames(pref.getBoolean(wrapFilenamesKey, true))
                }
            }
        listenerPreferences = sharedPreferences
        sharedPreferences.registerOnSharedPreferenceChangeListener(prefChangeListener)
        wrapFilenames = sharedPreferences.getBoolean(getString(R.string.pref_key_wrap_filenames), true)

        if (goToDefaultSet) {
            startAtRoot = sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }

        rclone = requireContext().appContainer.rclone

        isSearchMode = false
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        val view = inflater.inflate(R.layout.fragment_remote_folder_picker_list, container, false)
        if (savedInstanceState != null) {
            startAtRoot = savedInstanceState.getBoolean(savedStartAtBoot)
        }

        if (showThumbnails) {
            initializeThumbnailParams()
            startThumbnailService()
        }

        swipeRefreshLayout = view.findViewById(R.id.file_explorer_srl)
        swipeRefreshLayout!!.setOnRefreshListener(this)
        swipeRefreshLayout!!.setOnChildScrollUpCallback { _, _ -> !isListAtTop }

        val context = view.context
        pickerViewModel.setThumbnailsVisible(showThumbnails)
        pickerViewModel.setWrapFileNames(wrapFilenames)
        if (savedInstanceState != null) {
            pendingRestoredSelection =
                savedInstanceState.getParcelableArrayList<FileItem>(savedSelectedItems)
        }
        uiState = pickerViewModel.state.value

        configurePickerCompose(view)
        if (remote!!.isRemoteType(RemoteItem.SFTP) && !goToDefaultSet && savedInstanceState == null) {
            showSFTPgoToDialog()
        } else if (directoryObject!!.isDirectoryContentEmpty()) {
            loadDirectory()
            swipeRefreshLayout!!.setRefreshing(true)
        } else {
            pickerViewModel.setDirectory(directoryObject!!.directoryContent)
            restorePendingSelection()
        }
        configureToolbarAndBreadcrumbs(context)
        if (savedInstanceState != null && savedInstanceState.getBoolean(savedSearchMode, false)) {
            searchString = savedInstanceState.getString(savedSearchString)
            searchClicked()
        }
        restorePendingSelection()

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
        originalToolbarTitle = (context as FragmentActivity).title.toString()
        setTitle()
        breadcrumbView = (context as FragmentActivity).findViewById(R.id.breadcrumb_view)
        breadcrumbView!!.setOnClickListener(this)
        breadcrumbView!!.visibility = View.VISIBLE
        // this will be called twice for an unknown reason. Therefore we need to clear the Crumbs.
        breadcrumbView!!.clearCrumbs()
        if (mInitialPath.isNotEmpty()) {
            directoryObject!!.setPath(mInitialPath)
            breadcrumbView!!.buildBreadCrumbsFromPath(remote!!.displayName + directoryObject!!.currentPath)
        } else {
            breadcrumbView!!.addCrumb(remote!!.displayName, "//")
        }
    }

    private fun onPickerEvent(event: RemoteFolderPickerEvent) {
        when (event) {
            is RemoteFolderPickerEvent.ItemClicked -> {
                if (pickerViewModel.hasSelection) {
                    pickerViewModel.toggleSelection(event.item)
                } else if (event.item.isDir) {
                    onDirectoryClicked(event.item, event.position)
                }
            }

            is RemoteFolderPickerEvent.ItemLongClicked -> {
                pickerViewModel.toggleSelection(event.item)
            }

            RemoteFolderPickerEvent.Confirm -> {
                confirmSelection()
            }
        }
    }

    private fun confirmSelection() {
        var target = "/" + directoryObject!!.currentPath
        if (target.startsWith("///")) {
            target = target.replace("//", "")
        }
        parentFragmentManager.setFragmentResult(
            REQUEST_KEY,
            Bundle().apply { putString(RESULT_PATH, target) },
        )
        exitFragment()
    }

    override fun onStart() {
        super.onStart()
        registerReceivers()

        if (showThumbnails) {
            startThumbnailService()
        }

        if (directoryObject!!.isContentValid()) {
            return
        }
        listing.cancel()
        swipeRefreshLayout!!.setRefreshing(true)
        loadDirectory(true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(savedPath, directoryObject!!.currentPath)
        val content = ArrayList(directoryObject!!.directoryContent)
        outState.putParcelableArrayList(savedContent, content)
        outState.putBoolean(savedStartAtBoot, startAtRoot)
        if (isSearchMode) {
            outState.putString(savedSearchString, searchString)
        }
        val selectedItems = pickerViewModel.state.value.selectedItems
        if (selectedItems.isNotEmpty()) {
            outState.putParcelableArrayList(savedSelectedItems, ArrayList(selectedItems))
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
    }

    private fun setTitle() {
        (hostContext as FragmentActivity).setTitle(getString(R.string.remote_folder_picker_title))
    }

    private fun buildStackFromPath(
        remote: String,
        path: String,
    ) {
        val root = "//" + remote
        if (root == path) {
            return
        }
        pathStack!!.clear()
        pathStack!!.push(root)

        var index = 0

        while (path.indexOf("/", index).also { index = it } > 0) {
            val p = path.substring(0, index)
            pathStack!!.push(p)
            index++
        }
    }

    private fun registerReceivers() {
        val intentFilter = IntentFilter()
        intentFilter.addAction(getString(R.string.background_service_broadcast))
        LocalBroadcastManager
            .getInstance(hostContext!!)
            .registerReceiver(backgroundTaskBroadcastReceiver, intentFilter)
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
                val broadcastPath = intent.getStringExtra(getString(R.string.background_service_broadcast_data_path))
                val broadcastPath2 = intent.getStringExtra(getString(R.string.background_service_broadcast_data_path2))
                val path = directoryObject!!.currentPath
                if (remoteName!! != broadcastRemote) {
                    return
                }

                if (path == broadcastPath) {
                    listing.cancel()
                    if (directoryObject!!.isPathInCache(broadcastPath)) {
                        directoryObject!!.removePathFromCache(broadcastPath)
                    }
                    loadDirectory(true)
                } else if (directoryObject!!.isPathInCache(broadcastPath)) {
                    directoryObject!!.removePathFromCache(broadcastPath)
                }

                if (broadcastPath2 == null) {
                    return
                }

                if (path == broadcastPath2) {
                    listing.cancel()
                    swipeRefreshLayout!!.setRefreshing(false)
                    if (directoryObject!!.isPathInCache(broadcastPath2)) {
                        directoryObject!!.removePathFromCache(broadcastPath2)
                    }
                    loadDirectory(true)
                } else if (directoryObject!!.isPathInCache(broadcastPath2)) {
                    directoryObject!!.removePathFromCache(broadcastPath2)
                }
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
                searchClicked()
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
                onCreateNewDirectory()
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
        breadcrumbView!!.clearCrumbs()
        (hostContext as FragmentActivity).setTitle(originalToolbarTitle)
        val fm: FragmentManager = requireActivity().supportFragmentManager
        fm.beginTransaction().remove(this).commit()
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
        if (RemoteItem.SAFW == remote!!.type) {
            // safdav also serves files for thumbnails
            return
        }
        val serveIntent = Intent(requireContext(), ThumbnailsLoadingService::class.java)
        serveIntent.putExtra(ThumbnailsLoadingService.REMOTE_ARG, remote)
        serveIntent.putExtra(ThumbnailsLoadingService.HIDDEN_PATH, thumbnailServerAuth)
        serveIntent.putExtra(ThumbnailsLoadingService.SERVER_PORT, thumbnailServerPort)
        ActivityHelper.tryStartForegroundService(hostContext!!, serveIntent)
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
        thumbnailServerPort = allocatePort(29179, true)
    }

    private fun allocatePort(
        port: Int,
        allocateFallback: Boolean,
    ): Int {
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
        if (isSearchMode) {
            searchDirContent("")
            pickerViewModel.setSearchMode(false)
            isSearchMode = false
        } else {
            pickerViewModel.setSearchMode(true)
            isSearchMode = true
        }
    }

    private fun searchDirContent(search: String) {
        val content = directoryObject!!.directoryContent
        val currentShown = pickerViewModel.state.value.items
        val results = ArrayList<FileItem>()

        searchString = search

        if (search.isEmpty()) {
            if (currentShown == content) {
                return
            } else {
                pickerViewModel.setDirectory(content)
                restorePendingSelection()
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
        pickerViewModel.setDirectory(results)
        restorePendingSelection()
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

    private fun onCreateNewDirectory() {
        InputDialog()
            .setTitle(R.string.create_new_folder)
            .setMessage(R.string.type_new_folder_name)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.okay_confirmation)
            .setHint(R.string.hint_new_folder)
            .show(childFragmentManager, "input dialog")
    }

    /*
     * Input Dialog callback
     */
    override fun onPositive(
        tag: String?,
        input: String,
    ) {
        if (input.trim().isEmpty()) {
            return
        }
        val newDir: String
        if (directoryObject!!.currentPath == "//" + remote!!.name) {
            newDir = input
        } else {
            newDir = directoryObject!!.currentPath + "/" + input
        }
        rclone!!.makeDirectory(remote!!, newDir)
    }

    /*
     * Sort Dialog callback
     */
    override fun onPositiveButtonClick(
        sortById: Int,
        sortOrderId: Int,
    ) {
        if (!directoryObject!!.isDirectoryContentEmpty()) {
            sortSelected(sortById, sortOrderId)
        }
    }

    private fun sortSelected(
        sortById: Int,
        sortOrderId: Int,
    ) {
        val directoryContent = directoryObject!!.directoryContent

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
        directoryObject!!.setContent(directoryContent)

        if (isSearchMode) {
            val sortedSearch = ArrayList<FileItem>()
            val searchResult = pickerViewModel.state.value.items
            for (item in directoryContent) {
                if (searchResult.contains(item)) {
                    sortedSearch.add(item)
                }
            }
            pickerViewModel.setSortedItems(sortedSearch)
        } else {
            pickerViewModel.setSortedItems(directoryContent)
        }
        if (sortOrder > 0) {
            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext!!)
            sharedPreferences.edit().putInt(SHARED_PREFS_SORT_ORDER, sortOrder).apply()
        }
    }

    private fun sortDirectory() {
        val directoryContent = directoryObject!!.directoryContent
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

            SortDialog.ALPHA_DESCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortAlphaDescending())
                sortOrder = SortDialog.ALPHA_DESCENDING
            }

            else -> {
                Collections.sort(directoryContent, FileComparators.SortAlphaDescending())
                sortOrder = SortDialog.ALPHA_DESCENDING
            }
        }
        directoryObject!!.setContent(directoryContent)
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }

    override fun onStop() {
        super.onStop()
        if (isThumbnailsServiceRunning) {
            val intent = Intent(hostContext!!, ThumbnailsLoadingService::class.java)
            hostContext!!.stopService(intent)
            isThumbnailsServiceRunning = false
        }
        (hostContext as FragmentActivity).setTitle(originalToolbarTitle)
        LocalBroadcastManager.getInstance(hostContext!!).unregisterReceiver(backgroundTaskBroadcastReceiver)
    }

    override fun onDestroy() {
        super.onDestroy()
        listenerPreferences?.unregisterOnSharedPreferenceChangeListener(prefChangeListener)
        listenerPreferences = null
        prefChangeListener = null
    }

    override fun onDetach() {
        super.onDetach()
        listing.cancel()
        (hostContext as FragmentActivity).setTitle(originalToolbarTitle)
        breadcrumbView!!.clearCrumbs()
        breadcrumbView!!.visibility = View.GONE
        hostContext = null
    }

    private fun onDirectoryClicked(
        fileItem: FileItem,
        position: Int,
    ) {
        directoryPosition!![directoryObject!!.currentPath] = position
        breadcrumbView!!.addCrumb(fileItem.name, fileItem.path)
        swipeRefreshLayout!!.setRefreshing(true)
        pathStack!!.push(directoryObject!!.currentPath)

        if (isSearchMode) {
            searchClicked()
        }

        listing.cancel()

        if (!directoryObject!!.isContentValid(fileItem.path)) {
            swipeRefreshLayout!!.setRefreshing(true)
            directoryObject!!.restoreFromCache(fileItem.path)
            sortDirectory()
            pickerViewModel.setDirectory(directoryObject!!.directoryContent)
            loadDirectory(true)
        } else if (directoryObject!!.isPathInCache(fileItem.path)) {
            directoryObject!!.restoreFromCache(fileItem.path)
            sortDirectory()
            pickerViewModel.setDirectory(directoryObject!!.directoryContent)
            swipeRefreshLayout!!.setRefreshing(false)
        } else {
            directoryObject!!.setPath(fileItem.path)
            pickerViewModel.clearDirectory()
            loadDirectory()
        }
    }

    fun getThumbnailServerParams(): Array<String> =
        arrayOf(
            thumbnailServerAuth + "/" + remote!!.name,
            thumbnailServerPort.toString(),
        )

    override fun onBreadCrumbClicked(path: String?) {
        Log.e("TAG", path ?: "")
        if (isSearchMode) {
            searchClicked()
        }
        if (directoryObject!!.currentPath == path) {
            return
        }
        swipeRefreshLayout!!.setRefreshing(false)
        listing.cancel()
        directoryObject!!.setPath(path)
        //noinspection StatementWithEmptyBody
        while (!pathStack!!.isEmpty() && pathStack!!.pop() != path) {
            // pop stack until we find path
        }
        breadcrumbView!!.removeCrumbsUpTo(path!!)
        pickerViewModel.clearDirectory()

        if (!directoryObject!!.isContentValid(path)) {
            swipeRefreshLayout!!.setRefreshing(true)
            directoryObject!!.restoreFromCache(path)
            sortDirectory()
            pickerViewModel.setDirectory(directoryObject!!.directoryContent)
            directoryPosition!![directoryObject!!.currentPath]?.let {
                pickerViewModel.requestScroll(it)
            }
            loadDirectory(true)
        } else if (directoryObject!!.isPathInCache(path)) {
            directoryObject!!.restoreFromCache(path)
            sortDirectory()
            pickerViewModel.setDirectory(directoryObject!!.directoryContent)
            directoryPosition!![directoryObject!!.currentPath]?.let {
                pickerViewModel.requestScroll(it)
            }
        } else {
            loadDirectory()
        }
    }

    /*
     * Go To Dialog Callback
     */
    override fun onRootClicked(isSetAsDefault: Boolean) {
        startAtRoot = true
        directoryObject!!.clear()
        val path = "//" + remoteName
        directoryObject!!.setPath(path)
        swipeRefreshLayout!!.setRefreshing(true)
        loadDirectory()

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext!!)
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
        directoryObject!!.clear()
        val path = "//" + remoteName
        directoryObject!!.setPath(path)
        swipeRefreshLayout!!.setRefreshing(true)
        loadDirectory()

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext!!)
        val editor = sharedPreferences.edit()
        if (isSetAsDefault) {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), true)
            editor.putBoolean(getString(R.string.pref_key_start_at_root), false)
        } else {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), false)
        }
        editor.apply()
    }

    fun setInitialPath(initialPath: String) {
        mInitialPath = initialPath
    }

    /***********************************************************************************************
     * Directory listing
     ***********************************************************************************************/
    private fun loadDirectory(silent: Boolean = false) {
        val path = directoryObject!!.currentPath ?: return
        listing.load(rclone!!, remote!!, path, startAtRoot, silent)
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    pickerViewModel.state.collect { uiState = it }
                }
                observeDirectory()
            }
        }
    }

    override fun onDestroyView() {
        listing.cancel()
        super.onDestroyView()
    }

    private suspend fun observeDirectory() {
        listing.state.collect { result ->
            swipeRefreshLayout?.isRefreshing = result?.loading == true
            if (result == null || result.loading) return@collect
            if (result.remote != remote!!.name || result.path != directoryObject!!.currentPath) return@collect
            displayDirectory(result.items, result.silent)
        }
    }

    private fun displayDirectory(
        fileItems: List<FileItem>?,
        silentFetch: Boolean,
    ) {
        if (swipeRefreshLayout != null) {
            swipeRefreshLayout!!.setRefreshing(false)
        }
        if (null == context) {
            FLog.w(TAG, "displayDirectory: discarding refresh")
            return
        }
        val items: List<FileItem> =
            fileItems ?: run {
                if (silentFetch) {
                    return
                }
                FLog.w(TAG, "displayDirectory: " + getString(R.string.error_getting_dir_content))
                Toasty
                    .error(
                        requireContext(),
                        getString(R.string.error_getting_dir_content),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
                ArrayList()
            }

        directoryObject!!.setContent(items)
        sortDirectory()

        if (isSearchMode && searchString != null) {
            searchDirContent(searchString!!)
        } else if (silentFetch) {
            pickerViewModel.updateDirectory(directoryObject!!.directoryContent)
            restorePendingSelection()
        } else {
            pickerViewModel.setDirectory(directoryObject!!.directoryContent)
            restorePendingSelection()
        }
    }

    private fun restorePendingSelection() {
        val pending = pendingRestoredSelection ?: return
        pendingRestoredSelection = null
        val available = pickerViewModel.state.value.items
        pickerViewModel.setSelection(pending.filter { it in available })
    }

    companion object {
        private const val TAG = "FileExplorerFragment"
        const val REQUEST_KEY = "remote_folder_picker_request"
        const val RESULT_PATH = "remote_folder_picker_path"
        private const val ARG_REMOTE = "remote_param"
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"

        @JvmStatic
        fun newInstance(
            remoteItem: RemoteItem,
            initialPath: String,
        ): RemoteFolderPickerFragment {
            val fragment = RemoteFolderPickerFragment()
            val args = Bundle()
            args.putParcelable(ARG_REMOTE, remoteItem)
            fragment.arguments = args
            fragment.setInitialPath(initialPath)
            return fragment
        }
    }
}
