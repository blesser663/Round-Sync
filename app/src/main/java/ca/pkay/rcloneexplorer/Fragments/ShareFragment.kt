package ca.pkay.rcloneexplorer.Fragments

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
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
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FileExplorerRecyclerViewAdapter
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.feature.explorer.FileComparators
import ca.pkay.rcloneexplorer.ui.ShareDestinationBar
import ca.pkay.rcloneexplorer.util.ActivityHelper
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
import jp.wasabeef.recyclerview.animators.LandingAnimator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.ArrayList
import java.util.Collections
import java.util.Stack

class ShareFragment :
    Fragment(),
    SwipeRefreshLayout.OnRefreshListener,
    FileExplorerRecyclerViewAdapter.OnClickListener,
    BreadcrumbView.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks,
    SortDialog.OnClickListener {
    interface OnShareDestinationSelected {
        fun onShareDestinationSelected(
            remote: RemoteItem,
            path: String?,
        )
    }

    private var listener: OnShareDestinationSelected? = null
    private var remote: RemoteItem? = null
    private var originalToolbarTitle: String? = null
    private var sortOrder = 0
    private lateinit var rclone: Rclone
    private val pathStack = Stack<String>()
    private val directoryObject = DirectoryObject()
    private var swipeRefreshLayout: SwipeRefreshLayout? = null
    private val listing by lazy { ViewModelProvider(this)[DirectoryViewModel::class.java] }
    private var isDarkTheme = false
    private var recyclerViewAdapter: FileExplorerRecyclerViewAdapter? = null
    private var breadcrumbView: BreadcrumbView? = null
    private var isRunning = false
    private var startAtRoot = false
    private var goToDefaultSet = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = arguments ?: return
        val remoteItem = args.getParcelable<RemoteItem>(ARG_REMOTE) ?: return
        remote = remoteItem
        val path = "//" + remoteItem.name

        val fragmentContext = context ?: return

        originalToolbarTitle = (fragmentContext as FragmentActivity).title.toString()
        (fragmentContext as FragmentActivity).setTitle(R.string.select_destination)
        setHasOptionsMenu(true)

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(fragmentContext)
        sortOrder = sharedPreferences.getInt(SHARED_PREFS_SORT_ORDER, SortDialog.ALPHA_ASCENDING)
        goToDefaultSet = sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)

        if (goToDefaultSet) {
            startAtRoot = sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }

        rclone = fragmentContext.appContainer.rclone
        directoryObject.setPath(path)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val view = inflater.inflate(R.layout.fragment_share_list, container, false)

        val swipeRefresh = view.findViewById<SwipeRefreshLayout>(R.id.swipe_refresh_layout)
        swipeRefreshLayout = swipeRefresh
        swipeRefresh.setOnRefreshListener(this)

        if (remote!!.isRemoteType(RemoteItem.SFTP) && !goToDefaultSet && savedInstanceState == null) {
            showSFTPgoToDialog()
        } else {
            if (directoryObject.isDirectoryContentEmpty()) {
                swipeRefresh.isRefreshing = true
                loadDirectory()
                swipeRefresh.isRefreshing = true
            } else {
                recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            }
        }

        isDarkTheme = ActivityHelper.isDarkTheme(requireActivity())

        val recyclerView = view.findViewById<RecyclerView>(R.id.recycler_view)
        recyclerView.itemAnimator = LandingAnimator()
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        val emptyFolderView = view.findViewById<View>(R.id.empty_folder_view)
        val noSearchResultsView = view.findViewById<View>(R.id.no_search_results_view)
        val adapter =
            FileExplorerRecyclerViewAdapter(requireContext(), emptyFolderView, noSearchResultsView, this)
        adapter.disableFileOptions()
        recyclerView.adapter = adapter
        adapter.setMoveMode(true)
        adapter.setCanSelect(false)
        recyclerViewAdapter = adapter

        breadcrumbView = (context as FragmentActivity).findViewById<BreadcrumbView>(R.id.breadcrumb_view)
        breadcrumbView!!.setOnClickListener(this)
        breadcrumbView!!.visibility = View.VISIBLE
        breadcrumbView!!.addCrumb(remote!!.name, "//" + remote!!.name)

        val moveBar = view.findViewById<ComposeView>(R.id.share_move_bar)
        moveBar.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        moveBar.setContent {
            RoundSyncTheme {
                ShareDestinationBar(
                    onNewFolder = { onCreateNewDirectory() },
                    onCancel = { (context as FragmentActivity).finish() },
                    onSelect = {
                        listener!!.onShareDestinationSelected(remote!!, directoryObject.currentPath)
                    },
                )
            }
        }
        moveBar.visibility = View.VISIBLE

        val currentOrientation = resources.configuration.orientation
        if (currentOrientation == Configuration.ORIENTATION_LANDSCAPE) {
            (context as FragmentActivity).requestedOrientation =
                ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        } else {
            (context as FragmentActivity).requestedOrientation =
                ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        }

        isRunning = true
        return view
    }

    override fun onCreateOptionsMenu(
        menu: Menu,
        inflater: MenuInflater,
    ) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.fragment_share_menu, menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_sort -> {
                showSortMenu()
                true
            }

            else -> {
                super.onOptionsItemSelected(item)
            }
        }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        if (context is OnShareDestinationSelected) {
            listener = context
        } else {
            throw RuntimeException(context.toString() + " must implement OnShareDestinationSelected")
        }
    }

    override fun onDetach() {
        super.onDetach()
        if (isRunning) {
            listing.cancel()
            breadcrumbView!!.clearCrumbs()
            breadcrumbView!!.visibility = View.GONE
            (context as FragmentActivity).title = originalToolbarTitle
            isRunning = false
        }
    }

    override fun onRefresh() {
        listing.cancel()
        loadDirectory()
    }

    override fun onFileClicked(fileItem: FileItem) {
        // Don't do anything
    }

    override fun onDirectoryClicked(
        fileItem: FileItem,
        position: Int,
    ) {
        breadcrumbView!!.addCrumb(fileItem.name, fileItem.path)
        swipeRefreshLayout!!.isRefreshing = true
        pathStack.push(directoryObject.currentPath!!)

        listing.cancel()
        if (directoryObject.isPathInCache(fileItem.path) &&
            directoryObject.isContentValid(fileItem.path)
        ) {
            val path = fileItem.path
            directoryObject.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
            swipeRefreshLayout!!.isRefreshing = false
            return
        }
        directoryObject.setPath(fileItem.path)
        recyclerViewAdapter!!.clear()
        loadDirectory()
    }

    override fun onFilesSelected() {
        // Don't do anything
    }

    override fun onFileDeselected() {
        // Don't do anything
    }

    override fun onFileOptionsClicked(
        view: View,
        fileItem: FileItem,
    ) {
        // Don't do anything
    }

    override fun getThumbnailServerParams(): Array<String> = emptyArray()

    override fun onBreadCrumbClicked(path: String?) {
        if (directoryObject.currentPath == path) {
            return
        }
        swipeRefreshLayout!!.isRefreshing = false
        listing.cancel()
        directoryObject.setPath(path)
        // pop stack until we find path
        while (pathStack.pop() != path) {
        }
        breadcrumbView!!.removeCrumbsUpTo(path!!)
        recyclerViewAdapter!!.clear()
        if (directoryObject.isPathInCache(path) && directoryObject.isContentValid(path)) {
            directoryObject.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
        } else {
            loadDirectory()
        }
    }

    /*
     * Go To Dialog Callback
     */
    override fun onRootClicked(isSetAsDefault: Boolean) {
        startAtRoot = true
        directoryObject.clear()
        val path = "//" + remote!!.name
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
        val path = "//" + remote!!.name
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

    private fun showSFTPgoToDialog() {
        GoToDialog().show(childFragmentManager, "go to dialog")
    }

    private fun showSortMenu() {
        val sortDialog =
            SortDialog()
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
        recyclerViewAdapter!!.updateSortedData(directoryContent)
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

    fun onBackButtonPressed(): Boolean {
        if (pathStack.isEmpty()) {
            return false
        }
        swipeRefreshLayout!!.isRefreshing = false
        listing.cancel()
        breadcrumbView!!.removeLastCrumb()
        val path = pathStack.pop()
        recyclerViewAdapter!!.clear()

        listing.cancel()

        if (directoryObject.isPathInCache(path) && directoryObject.isContentValid(path)) {
            directoryObject.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
        } else {
            directoryObject.setPath(path)
            loadDirectory()
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun onCreateNewDirectory() {
        if (fragmentManager != null) {
            InputDialog()
                .setTitle(R.string.create_new_folder)
                .setMessage(R.string.type_new_folder_name)
                .setNegativeButton(R.string.cancel)
                .setPositiveButton(R.string.okay_confirmation)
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
        if (input.trim().isEmpty()) {
            return
        }
        val newDir: String
        if (directoryObject.currentPath == "//" + remote!!.name) {
            newDir = input
        } else {
            newDir = directoryObject.currentPath + "/" + input
        }
        makeDirectory(newDir)
    }

    private fun makeDirectory(newDir: String) {
        val pathWhenTaskStarted = directoryObject.currentPath
        swipeRefreshLayout?.isRefreshing = true
        viewLifecycleOwner.lifecycleScope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    rclone.makeDirectory(remote!!, newDir)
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
            loadDirectory()
        }
    }

    private fun loadDirectory(silent: Boolean = false) {
        val path = directoryObject.currentPath ?: return
        listing.load(rclone, remote!!, path, startAtRoot, silent)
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
        super.onDestroyView()
    }

    private suspend fun observeDirectory() {
        listing.state.collect { result ->
            swipeRefreshLayout?.isRefreshing = result?.loading == true
            if (result == null || result.loading) return@collect
            if (result.remote != remote!!.name || result.path != directoryObject.currentPath) return@collect
            displayDirectory(result.items, result.silent)
        }
    }

    private fun displayDirectory(
        fileItems: List<FileItem>?,
        silentFetch: Boolean,
    ) {
        val items: List<FileItem>
        if (fileItems == null) {
            Toasty
                .error(
                    requireContext(),
                    getString(R.string.error_getting_dir_content),
                    Toast.LENGTH_SHORT,
                    true,
                ).show()
            items = ArrayList()
        } else {
            items = fileItems
        }
        directoryObject.setContent(items)
        sortDirectory()

        recyclerViewAdapter?.newData(directoryObject.directoryContent)

        swipeRefreshLayout?.isRefreshing = false
    }

    companion object {
        private const val ARG_REMOTE = "remote_param"
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"

        @JvmStatic
        fun newInstance(remoteItem: RemoteItem): ShareFragment {
            val fragment = ShareFragment()
            val args = Bundle()
            args.putParcelable(ARG_REMOTE, remoteItem)
            fragment.arguments = args
            return fragment
        }
    }
}
