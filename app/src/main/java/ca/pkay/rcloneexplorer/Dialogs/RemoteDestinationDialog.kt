package ca.pkay.rcloneexplorer.Dialogs

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.os.AsyncTask
import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ca.pkay.rcloneexplorer.DirectoryViewModel
import kotlinx.coroutines.launch
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import ca.pkay.rcloneexplorer.FileComparators
import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FileExplorerRecyclerViewAdapter
import ca.pkay.rcloneexplorer.util.LargeParcel
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import es.dmoral.toasty.Toasty
import jp.wasabeef.recyclerview.animators.LandingAnimator
import java.util.ArrayList
import java.util.Collections
import java.util.Stack

class RemoteDestinationDialog : DialogFragment(), SwipeRefreshLayout.OnRefreshListener,
    FileExplorerRecyclerViewAdapter.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks {

    interface OnDestinationSelectedListener {
        fun onDestinationSelected(path: String)
    }

    private val SAVED_REMOTE = "ca.pkay.rcexplorer.RemoteDestinationDialog.REMOTE"
    private val SAVED_PATH = "ca.pkay.rcexplorer.RemoteDestinationDialog.PATH"
    private val SAVED_CONTENT = "ca.pkay.rcexplorer.RemoteDestinationDialog.CONTENT"
    private val SAVED_PREVIOUS_DIR_TEXT = "ca.pkay.rcexplorer.RemoteDestinationDialog.PREVIOUS_DIR_TEXT"
    private val SAVED_TITLE = "ca.pkay.rcexplorer.RemoteDestinationDialog.TITLE"

    private var swipeRefreshLayout: SwipeRefreshLayout? = null
    private lateinit var remote: RemoteItem
    private var recyclerViewAdapter: FileExplorerRecyclerViewAdapter? = null
    private lateinit var rclone: Rclone
    private val pathStack = Stack<String>()
    private val directoryObject = DirectoryObject()
    private val listing by lazy { ViewModelProvider(this)[DirectoryViewModel::class.java] }
    private var newDirTask: AsyncTask<*, *, *>? = null
    private var sortOrder = 0
    private lateinit var previousDirView: View
    private lateinit var previousDirLabel: TextView
    private var title = 0
    private var startAtRoot = false
    private var listener: OnDestinationSelectedListener? = null

    @Suppress("DEPRECATION")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        if (parentFragment != null) {
            listener = parentFragment as OnDestinationSelectedListener
        }

        if (savedInstanceState != null) {
            remote = savedInstanceState.getParcelable<RemoteItem>(SAVED_REMOTE)!!
            directoryObject.setPath(savedInstanceState.getString(SAVED_PATH))
            if (savedInstanceState.containsKey(SAVED_CONTENT)) {
                directoryObject.setContent(
                    savedInstanceState.getParcelableArrayList<FileItem>(SAVED_CONTENT)!!
                )
            }
            buildStackFromPath(remote.name, directoryObject.currentPath!!)
            title = savedInstanceState.getInt(SAVED_TITLE)
        } else {
            val path = "//" + remote.name
            directoryObject.setPath(path)
        }

        rclone = Rclone(requireContext())

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        sortOrder = sharedPreferences.getInt(SHARED_PREFS_SORT_ORDER, SortDialog.ALPHA_ASCENDING)
        val goToDefaultSet =
            sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)

        if (goToDefaultSet) {
            startAtRoot = sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }

        val view = requireActivity().layoutInflater.inflate(R.layout.dialog_remote_dest, null)

        val swipeRefresh = view.findViewById<SwipeRefreshLayout>(R.id.swipe_refresh_layout)
        swipeRefreshLayout = swipeRefresh
        swipeRefresh.setOnRefreshListener(this)

        val recyclerView = view.findViewById<RecyclerView>(R.id.recycler_view)
        recyclerView.itemAnimator = LandingAnimator()
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        val emptyFolderView = view.findViewById<View>(R.id.empty_folder_view)
        val noSearchResultsView = view.findViewById<View>(R.id.no_search_results_view)
        val adapter = FileExplorerRecyclerViewAdapter(
            requireContext(), emptyFolderView, noSearchResultsView, this
        )
        adapter.disableFileOptions()
        recyclerView.adapter = adapter
        adapter.setMoveMode(true)
        adapter.setCanSelect(false)
        recyclerViewAdapter = adapter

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

        val accentColorValue = TypedValue()
        requireContext().theme.resolveAttribute(R.attr.colorAccent, accentColorValue, true)
        view.findViewById<View>(R.id.move_bar).visibility = View.VISIBLE
        view.findViewById<View>(R.id.cancel_move).setOnClickListener { dismiss() }
        view.findViewById<View>(R.id.select_move).setOnClickListener {
            listener!!.onDestinationSelected(directoryObject.currentPath!!)
            dismiss()
        }
        view.findViewById<View>(R.id.new_folder).setOnClickListener { onCreateNewDirectory() }
        view.findViewById<View>(R.id.previous_dir).setOnClickListener { goUp() }
        previousDirView = view.findViewById(R.id.previous_dir)
        previousDirView.visibility = View.GONE
        previousDirLabel = view.findViewById(R.id.previous_dir_label)

        if (savedInstanceState != null) {
            val restoredPreviousDirLabel = savedInstanceState.getString(SAVED_PREVIOUS_DIR_TEXT)
            if (restoredPreviousDirLabel != null && restoredPreviousDirLabel.trim().isNotEmpty()) {
                previousDirLabel.text = restoredPreviousDirLabel
                previousDirView.visibility = View.VISIBLE
            }
        }

        // ((TextView)view.findViewById(R.id.dialog_title)).setText(title);

        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.DialogThemeFullScreen)
        builder.setView(view)
        builder.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                goUp()
                true
            } else {
                false
            }
        }
        return builder.create()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(SAVED_REMOTE, remote)
        outState.putString(SAVED_PATH, directoryObject.currentPath)
        val content = ArrayList(directoryObject.directoryContent)
        outState.putParcelableArrayList(SAVED_CONTENT, content)
        outState.putString(SAVED_PREVIOUS_DIR_TEXT, previousDirLabel.text.toString())
        outState.putInt(SAVED_TITLE, title)
        if (LargeParcel.calculateBundleSize(outState) > 250 * 1024) {
            outState.remove(SAVED_CONTENT)
        }
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)

        if (context is OnDestinationSelectedListener) {
            listener = context
        }
    }

    private fun buildStackFromPath(remote: String, path: String) {
        val root = "//" + remote
        if (root == path) {
            return
        }
        pathStack.push(root)

        var index = path.indexOf("/", 0)

        while (index > 0) {
            val p = path.substring(0, index)
            pathStack.push(p)
            index++
            index = path.indexOf("/", index)
        }
    }

    fun setTitle(title: Int): RemoteDestinationDialog {
        this.title = title
        return this
    }

    fun setRemote(remote: RemoteItem): RemoteDestinationDialog {
        this.remote = remote
        return this
    }

    override fun onRefresh() {
        listing.cancel()
        loadDirectory()
    }

    override fun onFileClicked(fileItem: FileItem) {
        // don't do anything
    }

    override fun onDirectoryClicked(fileItem: FileItem, position: Int) {
        swipeRefreshLayout!!.isRefreshing = true
        pathStack.push(directoryObject.currentPath!!)
        var prev = directoryObject.currentPath!!
        if (prev.startsWith("//")) {
            prev = prev.substring(2)
        }
        previousDirView.visibility = View.VISIBLE
        previousDirLabel.text = prev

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
        // don't do anything
    }

    override fun onFileDeselected() {
        // don't do anything
    }

    override fun onFileOptionsClicked(view: View, fileItem: FileItem) {
        // don't do anything
    }

    override fun getThumbnailServerParams(): Array<String> {
        return emptyArray()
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
    override fun onPositive(tag: String?, input: String) {
        if (input.trim().isEmpty()) {
            return
        }
        val newDir: String
        if (directoryObject.currentPath == "//" + remote.name) {
            newDir = input
        } else {
            newDir = directoryObject.currentPath + "/" + input
        }
        newDirTask = MakeDirectoryTask().execute(newDir)
    }

    /*
     * Go To Dialog Callback
     */
    override fun onRootClicked(isSetAsDefault: Boolean) {
        startAtRoot = true
        directoryObject.clear()
        val path = "//" + remote.name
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
        val path = "//" + remote.name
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

    private fun goUp() {
        if (pathStack.isEmpty()) {
            dismiss()
            return
        }
        swipeRefreshLayout!!.isRefreshing = false
        listing.cancel()
        val path = pathStack.pop()
        recyclerViewAdapter!!.clear()

        if (pathStack.isNotEmpty()) {
            var prev = pathStack.peek()
            if (prev.startsWith("//")) {
                prev = prev.substring(2)
            }
            previousDirView.visibility = View.VISIBLE
            previousDirLabel.text = prev
        } else {
            previousDirView.visibility = View.GONE
        }

        listing.cancel()

        if (directoryObject.isPathInCache(path) && directoryObject.isContentValid(path)) {
            directoryObject.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter!!.newData(directoryObject.directoryContent)
        } else {
            directoryObject.setPath(path)
            loadDirectory()
        }
    }

    private fun sortDirectory() {
        val directoryContent = directoryObject.directoryContent
        when (sortOrder) {
            SortDialog.MOD_TIME_DESCENDING ->
                Collections.sort(directoryContent, FileComparators.SortModTimeDescending())
            SortDialog.MOD_TIME_ASCENDING ->
                Collections.sort(directoryContent, FileComparators.SortModTimeAscending())
            SortDialog.SIZE_DESCENDING ->
                Collections.sort(directoryContent, FileComparators.SortSizeDescending())
            SortDialog.SIZE_ASCENDING ->
                Collections.sort(directoryContent, FileComparators.SortSizeAscending())
            SortDialog.ALPHA_ASCENDING ->
                Collections.sort(directoryContent, FileComparators.SortAlphaAscending())
            else ->
                Collections.sort(directoryContent, FileComparators.SortAlphaDescending())
        }
        directoryObject.setContent(directoryContent)
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        listing.cancel()
        newDirTask?.cancel(true)
    }

    private fun loadDirectory(silent: Boolean = false) {
        val path = directoryObject.currentPath ?: return
        listing.load(rclone, remote, path, startAtRoot, silent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { observeDirectory() }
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
            if (result.remote != remote.name || result.path != directoryObject.currentPath) return@collect
            displayDirectory(result.items, result.silent)
        }
    }

    private fun displayDirectory(fileItems: List<FileItem>?, silentFetch: Boolean) {
        val fileItemList = fileItems ?: run {
            Toasty.error(
                requireContext(),
                getString(R.string.error_getting_dir_content),
                Toast.LENGTH_SHORT,
                true
            ).show()
            ArrayList<FileItem>()
        }
        directoryObject.setContent(fileItemList)
        sortDirectory()

        recyclerViewAdapter?.newData(directoryObject.directoryContent)

        swipeRefreshLayout?.isRefreshing = false
    }

    @SuppressLint("StaticFieldLeak")
    private inner class MakeDirectoryTask : AsyncTask<String?, Void?, Boolean>() {

        private var pathWhenTaskStarted: String? = null

        override fun onPreExecute() {
            super.onPreExecute()
            pathWhenTaskStarted = directoryObject.currentPath
            swipeRefreshLayout!!.isRefreshing = true
        }

        override fun doInBackground(vararg strings: String?): Boolean {
            val newDir = strings[0]
            return rclone.makeDirectory(remote, newDir)
        }

        override fun onPostExecute(result: Boolean) {
            super.onPostExecute(result)
            if (result) {
                Toasty.success(
                    requireContext(),
                    getString(R.string.make_directory_success),
                    Toast.LENGTH_SHORT,
                    true
                ).show()
            } else {
                Toasty.error(
                    requireContext(),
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
            listing.cancel()
            loadDirectory()
        }
    }

    companion object {
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
    }
}
