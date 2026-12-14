package ca.pkay.rcloneexplorer.Fragments

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.AsyncTask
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
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import ca.pkay.rcloneexplorer.Dialogs.GoToDialog
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.FileComparators
import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FileExplorerRecyclerViewAdapter
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.LargeParcel
import com.google.android.material.floatingactionbutton.FloatingActionButton
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
import java.io.IOException
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.ArrayList
import java.util.Collections
import java.util.HashMap
import java.util.Locale
import java.util.Stack
import jp.wasabeef.recyclerview.animators.LandingAnimator

class RemoteFolderPickerFragment : Fragment(),
    FileExplorerRecyclerViewAdapter.OnClickListener,
    SwipeRefreshLayout.OnRefreshListener,
    BreadcrumbView.OnClickListener,
    SortDialog.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks {

    private val SAVED_PATH = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_PATH"
    private val SAVED_CONTENT = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_CONTENT"
    private val SAVED_SEARCH_MODE = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_MODE"
    private val SAVED_SEARCH_STRING = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_STRING"
    private val SAVED_RENAME_ITEM = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_RENAME_ITEM"
    private val SAVED_SELECTED_ITEMS = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SELECTED_ITEMS"
    private val SAVED_START_AT_BOOT = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_START_AT_BOOT"

    private var pathStack: Stack<String?>? = null
    private var directoryPosition: HashMap<String?, Int>? = null
    private var directoryObject: DirectoryObject? = null

    private var breadcrumbView: BreadcrumbView? = null
    private var rclone: Rclone? = null
    private var remote: RemoteItem? = null
    private var remoteName: String? = null
    private var recyclerViewAdapter: FileExplorerRecyclerViewAdapter? = null
    private var recyclerViewLinearLayoutManager: LinearLayoutManager? = null
    private var swipeRefreshLayout: SwipeRefreshLayout? = null

    private var fetchDirectoryTask: AsyncTask<Void, Void, List<FileItem>>? = null

    private var originalToolbarTitle: String? = null
    private var sortOrder = 0
    private var fab: FloatingActionButton? = null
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

    private var mSelectedFolderCallback: FolderSelectorCallback? = null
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
            val path = savedInstanceState.getString(SAVED_PATH) ?: return
            directoryObject!!.setPath(path)
            val savedContent = savedInstanceState.getParcelableArrayList<FileItem>(SAVED_CONTENT)
            if (null == savedContent) {
                directoryObject!!.clear()
            } else {
                directoryObject!!.setContent(savedContent)
            }

            buildStackFromPath(remoteName!!, path)
        }

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext!!)
        sortOrder = sharedPreferences.getInt(SHARED_PREFS_SORT_ORDER, SortDialog.ALPHA_ASCENDING)
        showThumbnails = sharedPreferences.getBoolean(getString(R.string.pref_key_show_thumbnails), false)
        goToDefaultSet = sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)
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

        rclone = Rclone(requireContext())

        isSearchMode = false
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_remote_folder_picker_list, container, false)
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
        recyclerView.setItemAnimator(LandingAnimator())
        recyclerView.layoutManager = recyclerViewLinearLayoutManager
        val emptyFolderView = view.findViewById<View>(R.id.empty_folder_view)
        val noSearchResultsView = view.findViewById<View>(R.id.no_search_results_view)
        recyclerViewAdapter = FileExplorerRecyclerViewAdapter(context, emptyFolderView, noSearchResultsView, this)
        recyclerViewAdapter!!.showThumbnails(showThumbnails)
        recyclerViewAdapter!!.setWrapFileNames(wrapFilenames)
        recyclerViewAdapter!!.disableFileOptions()
        recyclerView.adapter = recyclerViewAdapter

        if (remote!!.isRemoteType(RemoteItem.SFTP) && !goToDefaultSet && savedInstanceState == null) {
            showSFTPgoToDialog()
        } else {
            if (directoryObject!!.isDirectoryContentEmpty()) {
                fetchDirectoryTask = FetchDirectoryContent().execute()
                swipeRefreshLayout!!.setRefreshing(true)
            } else {
                recyclerViewAdapter!!.newData(directoryObject!!.directoryContent)
            }
        }

        fab = view.findViewById(R.id.selectFloatingButton)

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

        if (savedInstanceState != null && savedInstanceState.getBoolean(SAVED_SEARCH_MODE, false)) {
            searchString = savedInstanceState.getString(SAVED_SEARCH_STRING)
            searchClicked()
        }

        if (mSelectedFolderCallback != null) {
            fab!!.setOnClickListener {
                var target = "/" + directoryObject!!.currentPath
                if (target.startsWith("///")) {
                    target = target.replace("//", "")
                }
                mSelectedFolderCallback!!.selectFolder(target)
                exitFragment()
            }
        }

        return view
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
        if (fetchDirectoryTask != null) {
            fetchDirectoryTask!!.cancel(true)
        }
        swipeRefreshLayout!!.setRefreshing(true)
        fetchDirectoryTask = FetchDirectoryContent(true).execute()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_PATH, directoryObject!!.currentPath)
        val content = ArrayList(directoryObject!!.directoryContent)
        outState.putParcelableArrayList(SAVED_CONTENT, content)
        outState.putBoolean(SAVED_START_AT_BOOT, startAtRoot)
        if (isSearchMode) {
            outState.putString(SAVED_SEARCH_STRING, searchString)
        }
        if (recyclerViewAdapter!!.isInSelectMode()) {
            outState.putParcelableArrayList(SAVED_SELECTED_ITEMS, ArrayList(recyclerViewAdapter!!.getSelectedItems()))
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
    }

    private fun setTitle() {
        (hostContext as FragmentActivity).setTitle(getString(R.string.remote_folder_picker_title))
    }

    private fun buildStackFromPath(remote: String, path: String) {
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
        LocalBroadcastManager.getInstance(hostContext!!)
            .registerReceiver(backgroundTaskBroadcastReceiver, intentFilter)
    }

    private val backgroundTaskBroadcastReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val broadcastRemote = intent.getStringExtra(getString(R.string.background_service_broadcast_data_remote))
            val broadcastPath = intent.getStringExtra(getString(R.string.background_service_broadcast_data_path))
            val broadcastPath2 = intent.getStringExtra(getString(R.string.background_service_broadcast_data_path2))
            val path = directoryObject!!.currentPath
            if (remoteName!! != broadcastRemote) {
                return
            }

            if (path == broadcastPath) {
                if (fetchDirectoryTask != null) {
                    fetchDirectoryTask!!.cancel(true)
                }
                if (directoryObject!!.isPathInCache(broadcastPath)) {
                    directoryObject!!.removePathFromCache(broadcastPath)
                }
                fetchDirectoryTask = FetchDirectoryContent(true).execute()
            } else if (directoryObject!!.isPathInCache(broadcastPath)) {
                directoryObject!!.removePathFromCache(broadcastPath)
            }

            if (broadcastPath2 == null) {
                return
            }

            if (path == broadcastPath2) {
                if (fetchDirectoryTask != null) {
                    fetchDirectoryTask!!.cancel(true)
                }
                swipeRefreshLayout!!.setRefreshing(false)
                if (directoryObject!!.isPathInCache(broadcastPath2)) {
                    directoryObject!!.removePathFromCache(broadcastPath2)
                }
                fetchDirectoryTask = FetchDirectoryContent(true).execute()
            } else if (directoryObject!!.isPathInCache(broadcastPath2)) {
                directoryObject!!.removePathFromCache(broadcastPath2)
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.remote_folder_picker_menu, menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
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
            else -> super.onOptionsItemSelected(item)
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
        if (fetchDirectoryTask != null) {
            fetchDirectoryTask!!.cancel(true)
        }
        fetchDirectoryTask = FetchDirectoryContent(true).execute()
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
        ActivityHelper.tryStartService(hostContext!!, serveIntent)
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
        if (isSearchMode) {
            //breadcrumbView.setVisibility(View.VISIBLE);
            searchDirContent("")
            recyclerViewAdapter!!.setSearchMode(false)
            isSearchMode = false
        } else {
            //breadcrumbView.setVisibility(View.GONE);
            recyclerViewAdapter!!.setSearchMode(true)
            isSearchMode = true
        }
    }

    private fun searchDirContent(search: String) {
        val content = directoryObject!!.directoryContent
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
    override fun onPositive(tag: String?, input: String) {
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
    override fun onPositiveButtonClick(sortById: Int, sortOrderId: Int) {
        if (!directoryObject!!.isDirectoryContentEmpty()) {
            sortSelected(sortById, sortOrderId)
        }
    }

    private fun sortSelected(sortById: Int, sortOrderId: Int) {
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

    override fun onDetach() {
        super.onDetach()
        if (fetchDirectoryTask != null) {
            fetchDirectoryTask!!.cancel(true)
        }
        (hostContext as FragmentActivity).setTitle(originalToolbarTitle)
        breadcrumbView!!.clearCrumbs()
        breadcrumbView!!.visibility = View.GONE
        prefChangeListener = null
        hostContext = null
    }

    override fun onFileClicked(fileItem: FileItem) {}

    override fun onDirectoryClicked(fileItem: FileItem, position: Int) {
        directoryPosition!![directoryObject!!.currentPath] = position
        breadcrumbView!!.addCrumb(fileItem.name, fileItem.path)
        swipeRefreshLayout!!.setRefreshing(true)
        pathStack!!.push(directoryObject!!.currentPath)

        if (isSearchMode) {
            searchClicked()
        }

        if (fetchDirectoryTask != null) {
            fetchDirectoryTask!!.cancel(true)
        }

        if (!directoryObject!!.isContentValid(fileItem.path)) {
            swipeRefreshLayout!!.setRefreshing(true)
            directoryObject!!.restoreFromCache(fileItem.path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject!!.directoryContent)
            fetchDirectoryTask = FetchDirectoryContent(true).execute()
        } else if (directoryObject!!.isPathInCache(fileItem.path)) {
            directoryObject!!.restoreFromCache(fileItem.path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject!!.directoryContent)
            swipeRefreshLayout!!.setRefreshing(false)
        } else {
            directoryObject!!.setPath(fileItem.path)
            recyclerViewAdapter!!.clear()
            fetchDirectoryTask = FetchDirectoryContent().execute()
        }
    }

    override fun onFilesSelected() {}
    override fun onFileDeselected() {}
    override fun onFileOptionsClicked(view: View, fileItem: FileItem) {}

    override fun getThumbnailServerParams(): Array<String> {
        return arrayOf(
            thumbnailServerAuth + "/" + remote!!.name,
            thumbnailServerPort.toString()
        )
    }

    override fun onBreadCrumbClicked(path: String?) {
        Log.e("TAG", path ?: "")
        if (isSearchMode) {
            searchClicked()
        }
        if (directoryObject!!.currentPath == path) {
            return
        }
        swipeRefreshLayout!!.setRefreshing(false)
        if (fetchDirectoryTask != null) {
            fetchDirectoryTask!!.cancel(true)
        }
        directoryObject!!.setPath(path)
        //noinspection StatementWithEmptyBody
        while (!pathStack!!.isEmpty() && pathStack!!.pop() != path) {
            // pop stack until we find path
        }
        breadcrumbView!!.removeCrumbsUpTo(path!!)
        recyclerViewAdapter!!.clear()

        if (!directoryObject!!.isContentValid(path)) {
            swipeRefreshLayout!!.setRefreshing(true)
            directoryObject!!.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject!!.directoryContent)
            if (directoryPosition!!.containsKey(directoryObject!!.currentPath)) {
                val position = directoryPosition!![directoryObject!!.currentPath]
                recyclerViewLinearLayoutManager!!.scrollToPositionWithOffset(position!!, 10)
            }
            fetchDirectoryTask = FetchDirectoryContent(true).execute()
        } else if (directoryObject!!.isPathInCache(path)) {
            directoryObject!!.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject!!.directoryContent)
            if (directoryPosition!!.containsKey(directoryObject!!.currentPath)) {
                val position = directoryPosition!![directoryObject!!.currentPath]
                recyclerViewLinearLayoutManager!!.scrollToPositionWithOffset(position!!, 10)
            }
        } else {
            fetchDirectoryTask = FetchDirectoryContent().execute()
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
        fetchDirectoryTask = FetchDirectoryContent().execute()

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
        fetchDirectoryTask = FetchDirectoryContent().execute()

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

    fun setSelectedFolderCallback(fsc: FolderSelectorCallback?) {
        mSelectedFolderCallback = fsc
    }

    /***********************************************************************************************
     * AsyncTask classes
     ***********************************************************************************************/
    @SuppressLint("StaticFieldLeak")
    private inner class FetchDirectoryContent(private val silentFetch: Boolean = false) :
        AsyncTask<Void, Void, List<FileItem>>() {

        override fun onPreExecute() {
            super.onPreExecute()

            if (swipeRefreshLayout != null) {
                swipeRefreshLayout!!.setRefreshing(true)
            }
        }

        override fun doInBackground(vararg voids: Void?): List<FileItem>? {
            val fileItemList: List<FileItem>? =
                rclone!!.getDirectoryContent(remote!!, directoryObject!!.currentPath, startAtRoot)
            return fileItemList
        }

        override fun onPostExecute(fileItems: List<FileItem>?) {
            super.onPostExecute(fileItems)
            if (swipeRefreshLayout != null) {
                swipeRefreshLayout!!.setRefreshing(false)
            }
            if (null == context) {
                FLog.w(TAG, "FetchDirectoryContent/onPostExecute: discarding refresh")
                return
            }
            val items: List<FileItem> = fileItems ?: run {
                if (silentFetch) {
                    return
                }
                FLog.w(TAG, "FetchDirectoryContent/onPostExecute: " + getString(R.string.error_getting_dir_content))
                Toasty.error(requireContext(), getString(R.string.error_getting_dir_content), Toast.LENGTH_SHORT, true).show()
                ArrayList()
            }

            directoryObject!!.setContent(items)
            sortDirectory()

            if (isSearchMode && searchString != null) {
                searchDirContent(searchString!!)
            } else {
                if (recyclerViewAdapter != null) {
                    if (silentFetch) {
                        recyclerViewAdapter!!.updateData(directoryObject!!.directoryContent)
                    } else {
                        recyclerViewAdapter!!.newData(directoryObject!!.directoryContent)
                    }
                }
            }
        }

        override fun onCancelled() {
            super.onCancelled()
            if (swipeRefreshLayout != null) {
                swipeRefreshLayout!!.setRefreshing(false)
            }
        }
    }

    companion object {
        private const val TAG = "FileExplorerFragment"
        private const val ARG_REMOTE = "remote_param"
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"

        @JvmStatic
        fun newInstance(
            remoteItem: RemoteItem,
            fsc: FolderSelectorCallback,
            initialPath: String
        ): RemoteFolderPickerFragment {
            val fragment = RemoteFolderPickerFragment()
            val args = Bundle()
            args.putParcelable(ARG_REMOTE, remoteItem)
            fragment.arguments = args
            fragment.setSelectedFolderCallback(fsc)
            fragment.setInitialPath(initialPath)
            return fragment
        }
    }
}
