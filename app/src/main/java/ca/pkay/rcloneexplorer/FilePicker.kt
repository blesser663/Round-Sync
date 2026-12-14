package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.feature.explorer.FileComparators
import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.text.TextUtils
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FilePickerAdapter
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FLog
import com.leinardi.android.speeddial.SpeedDialView
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
import java.io.File
import java.io.IOException
import java.util.ArrayList
import java.util.Collections
import java.util.regex.Pattern

class FilePicker : AppCompatActivity(), FilePickerAdapter.OnClickListener,
    InputDialog.OnPositive,
    BreadcrumbView.OnClickListener,
    SortDialog.OnClickListener {

    private var filePickerAdapter: FilePickerAdapter? = null
    private var actionBar: ActionBar? = null
    private var availableStorage: ArrayList<String>? = null
    private var root: File? = null
    private var current: File? = null
    private var fileList: ArrayList<File> = ArrayList()
    private var sortOrder = 0
    private var speedDialView: SpeedDialView? = null
    private var destinationPickerType = false
    private var breadcrumbView: BreadcrumbView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        setContentView(R.layout.activity_file_picker)
        onBackPressedDispatcher.addCallback(this, backCallback)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        val bar = supportActionBar
        if (bar != null) {
            bar.setDisplayHomeAsUpEnabled(true)
            bar.setDisplayShowHomeEnabled(true)
            bar.setTitle(R.string.file_picker_root_title)
        }
        actionBar = bar

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)
        sortOrder = sharedPreferences.getInt(SHARED_PREFS_SORT_ORDER, SortDialog.ALPHA_ASCENDING)

        if (savedInstanceState != null) {
            destinationPickerType = savedInstanceState.getBoolean(SAVED_DESTINATION_PICKER_TYPE)
            availableStorage = ArrayList(getStorageDirectories())
            val path = savedInstanceState.getString(SAVED_PATH)
            if (path == null) {
                val initial = File(availableStorage!![0])
                root = initial
                current = initial
            } else {
                current = File(path)
                for (s in availableStorage!!) {
                    if (path.startsWith(s) || path == s) {
                        root = File(s)
                        break
                    }
                }
                actionBar!!.title = current!!.name
            }
        } else {
            destinationPickerType = intent.getBooleanExtra(FILE_PICKER_PICK_DESTINATION_TYPE, false)
            availableStorage = ArrayList(getStorageDirectories())
            val initial = File(availableStorage!![0])
            root = initial
            current = initial
        }

        val files = current!!.listFiles()
        fileList = ArrayList()
        if (null != files) {
            fileList.addAll(files.asList())
        }
        sortDirectory()

        val recyclerView = findViewById<RecyclerView>(R.id.file_picker_list)
        recyclerView.setHasFixedSize(true)
        val layoutManager: RecyclerView.LayoutManager = LinearLayoutManager(this)
        recyclerView.layoutManager = layoutManager
        filePickerAdapter = FilePickerAdapter(
            this,
            fileList,
            destinationPickerType,
            findViewById<View>(R.id.empty_folder_view)
        )
        recyclerView.adapter = filePickerAdapter

        speedDialView = findViewById<SpeedDialView>(R.id.fab_activity_file_picker)
        if (!destinationPickerType) {
            speedDialView!!.visibility = View.INVISIBLE
        }
        speedDialView!!.setOnChangeListener(object : SpeedDialView.OnChangeListener {
            override fun onMainActionSelected(): Boolean {
                fabClicked()
                return false
            }

            override fun onToggleChanged(isOpen: Boolean) {
            }
        })

        breadcrumbView = findViewById<BreadcrumbView>(R.id.breadcrumb_view)
        breadcrumbView!!.setOnClickListener(this)
        breadcrumbView!!.visibility = View.VISIBLE
        buildCrumbsFromCurrent()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_PATH, current!!.path)
        outState.putBoolean(SAVED_DESTINATION_PICKER_TYPE, destinationPickerType)
        if (filePickerAdapter!!.isDataSelected()) {
            val selectedItems = filePickerAdapter!!.getSelectedFiles()
            val savedSelectedPaths = ArrayList<String>()

            for (file in selectedItems) {
                savedSelectedPaths.add(file.absolutePath)
            }
            outState.putStringArrayList(SAVED_SELECTED_ITEMS, savedSelectedPaths)
        }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        val savedSelectedFilePaths = savedInstanceState.getStringArrayList(SAVED_SELECTED_ITEMS)
        if (savedSelectedFilePaths != null && savedSelectedFilePaths.isNotEmpty()) {
            val selectedFiles = ArrayList<File>()
            for (path in savedSelectedFilePaths) {
                selectedFiles.add(File(path))
            }
            filePickerAdapter!!.setSelectedFiles(selectedFiles)
            buildCrumbsFromCurrent()
        }
    }

    private fun fabClicked() {
        if (destinationPickerType) {
            setResultData()
        } else if (filePickerAdapter!!.isDataSelected()) {
            setResultData(filePickerAdapter!!.getSelectedFiles())
        } else {
            Toasty.info(this, getString(R.string.nothing_selected), Toast.LENGTH_SHORT, true).show()
            finish()
        }
    }

    private fun setResultData(result: ArrayList<File>) {
        val intent = Intent()
        intent.putExtra(FILE_PICKER_RESULT, result)
        setResult(RESULT_OK, intent)
        finish()
    }

    private fun setResultData() {
        val intent = Intent()
        intent.putExtra(FILE_PICKER_RESULT, current!!.path)
        setResult(RESULT_OK, intent)
        finish()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val menuInflater = menuInflater
        menuInflater.inflate(R.menu.file_picker_menu, menu)
        if (destinationPickerType) {
            menu.removeItem(R.id.action_select_all)
        } else {
            menu.removeItem(R.id.action_new_folder)
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_select_all -> {
                filePickerAdapter!!.toggleSelectAll()
                true
            }
            R.id.action_sort -> {
                showSortMenu()
                true
            }
            R.id.action_new_folder -> {
                newFolderDialog()
                true
            }
            R.id.action_storage -> {
                showStorageMenu()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (current == root) {
                if (filePickerAdapter!!.isDataSelected()) {
                    setResultData(filePickerAdapter!!.getSelectedFiles())
                } else {
                    finish()
                }
            } else {
                current = current!!.parentFile
                if (current == root) {
                    actionBar!!.setTitle(R.string.file_picker_root_title)
                } else {
                    actionBar!!.title = current!!.name
                }
                fileList.clear()
                val files = current!!.listFiles()
                if (null != files) {
                    fileList.addAll(files.asList())
                }
                sortDirectory()
                filePickerAdapter!!.setNewData(fileList)

                if (destinationPickerType) {
                    speedDialView!!.show()
                }
                breadcrumbView!!.removeLastCrumb()
            }
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    override fun onDirectoryClicked(file: File) {
        actionBar!!.title = file.name
        current = file
        fileList.clear()
        val files = file.listFiles()
        if (null != files) {
            fileList.addAll(files.asList())
        }
        sortDirectory()
        filePickerAdapter!!.setNewData(fileList)

        if (destinationPickerType) {
            speedDialView!!.show()
        }
        buildCrumbsFromCurrent()
    }

    override fun onFileClicked(file: File) {
        setResultData(ArrayList(Collections.singletonList(file)))
    }

    override fun onSelectionChanged(isSelected: Boolean) {
        if (isSelected && speedDialView!!.visibility == View.INVISIBLE) {
            speedDialView!!.visibility = View.VISIBLE
            speedDialView!!.show()
        } else if (!isSelected && speedDialView!!.visibility == View.VISIBLE) {
            speedDialView!!.hide()
            speedDialView!!.visibility = View.INVISIBLE
        }
    }

    private fun newFolderDialog() {
        InputDialog()
            .setTitle(R.string.create_new_folder)
            .setMessage(R.string.type_new_folder_name)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.okay_confirmation)
            .setHint(R.string.hint_new_folder)
            .show(supportFragmentManager, "input dialog")
    }

    /*
     * Input Dialog callback
     */
    override fun onPositive(tag: String?, input: String) {
        if (input.trim().isEmpty()) {
            return
        }

        val newDir = File(current!!.absolutePath + "/" + input)
        if (newDir.mkdir()) {
            fileList.clear()
            val files = current!!.listFiles()
            if (null != files) {
                fileList.addAll(files.asList())
            }
            sortDirectory()
            filePickerAdapter!!.setNewData(fileList)
        }
    }

    private fun showStorageMenu() {
        val builder = AlertDialog.Builder(this)
        builder.setTitle(R.string.select_storage)

        val userSelected = intArrayOf(0)
        val selected = availableStorage!!.indexOf(root!!.absolutePath)
        val options = availableStorage!!.toTypedArray()
        builder.setSingleChoiceItems(options, selected) { _, which -> userSelected[0] = which }
        builder.setNegativeButton(R.string.cancel, null)
        builder.setPositiveButton(R.string.select) { _, _ ->
            try {
                switchStorage(userSelected[0])
            } catch (e: IOException) {
                FLog.e(TAG, "Path not accessible", e)
            }
        }

        builder.show()
    }

    private fun switchStorage(which: Int) {
        val newStorage = File(availableStorage!![which])
        if (!newStorage.canRead()) {
            throw IOException("Location not accessible")
        }
        root = newStorage
        current = newStorage
        val files = current!!.listFiles()
        fileList = ArrayList()
        if (null != files) {
            fileList.addAll(files.asList())
        }
        sortDirectory()
        filePickerAdapter!!.setNewData(fileList)
        breadcrumbView!!.clearCrumbs()
        buildCrumbsFromCurrent()
    }

    private fun showSortMenu() {
        val sortDialog = SortDialog()
            .setTitle(R.string.sort)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.ok)
            .setSortOrder(sortOrder)
        if (fragmentManager != null) {
            sortDialog.show(supportFragmentManager, "sort dialog")
        }
    }

    /*
     * Sort Dialog callback
     */
    override fun onPositiveButtonClick(sortById: Int, sortOrderId: Int) {
        sortSelected(sortById, sortOrderId)
    }

    private fun sortDirectory() {
        when (sortOrder) {
            SortDialog.MOD_TIME_DESCENDING -> {
                Collections.sort(fileList, FileComparators.SortFileModTimeDescending())
                sortOrder = SortDialog.MOD_TIME_ASCENDING
            }
            SortDialog.MOD_TIME_ASCENDING -> {
                Collections.sort(fileList, FileComparators.SortFileModTimeAscending())
                sortOrder = SortDialog.MOD_TIME_DESCENDING
            }
            SortDialog.SIZE_DESCENDING -> {
                Collections.sort(fileList, FileComparators.SortFileSizeDescending())
                sortOrder = SortDialog.SIZE_ASCENDING
            }
            SortDialog.SIZE_ASCENDING -> {
                Collections.sort(fileList, FileComparators.SortFileSizeAscending())
                sortOrder = SortDialog.SIZE_DESCENDING
            }
            SortDialog.ALPHA_ASCENDING -> {
                Collections.sort(fileList, FileComparators.SortFileAlphaAscending())
                sortOrder = SortDialog.ALPHA_ASCENDING
            }
            else -> {
                Collections.sort(fileList, FileComparators.SortFileAlphaDescending())
                sortOrder = SortDialog.ALPHA_DESCENDING
            }
        }
    }

    private fun sortSelected(sortById: Int, sortOrderId: Int) {
        when (sortById) {
            R.id.radio_sort_name -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(fileList, FileComparators.SortFileAlphaAscending())
                    sortOrder = SortDialog.ALPHA_ASCENDING
                } else {
                    Collections.sort(fileList, FileComparators.SortFileAlphaDescending())
                    sortOrder = SortDialog.ALPHA_DESCENDING
                }
            }
            R.id.radio_sort_date -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(fileList, FileComparators.SortFileModTimeAscending())
                    sortOrder = SortDialog.MOD_TIME_ASCENDING
                } else {
                    Collections.sort(fileList, FileComparators.SortFileModTimeDescending())
                    sortOrder = SortDialog.MOD_TIME_DESCENDING
                }
            }
            R.id.radio_sort_size -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(fileList, FileComparators.SortFileSizeAscending())
                    sortOrder = SortDialog.SIZE_ASCENDING
                } else {
                    Collections.sort(fileList, FileComparators.SortFileSizeDescending())
                    sortOrder = SortDialog.SIZE_DESCENDING
                }
            }
        }
        filePickerAdapter!!.updateData(fileList)

        if (sortOrder > 0) {
            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)
            sharedPreferences.edit().putInt(SHARED_PREFS_SORT_ORDER, sortOrder).apply()
        }
    }


    // TODO: Evaluate on Android R
    /*
     * based on the answer from https://stackoverflow.com/questions/11281010/how-can-i-get-external-sd-card-path-for-android-4-0/18871043#18871043
     */
    private fun getStorageDirectories(): ArrayList<String> {
        // Final set of paths
        val storageDirectories = ArrayList<String>()
        // Primary physical SD-CARD (not emulated)
        val rawExternalStorage = System.getenv("EXTERNAL_STORAGE")
        // All Secondary SD-CARDs (all exclude primary) separated by ":"
        val rawSecondaryStoragesStr = System.getenv("SECONDARY_STORAGE")
        // Primary emulated SD-CARD
        val rawEmulatedStorageTarget = System.getenv("EMULATED_STORAGE_TARGET")
        if (TextUtils.isEmpty(rawEmulatedStorageTarget)) {
            // Device has physical external storage; use plain paths.
            if (TextUtils.isEmpty(rawExternalStorage)) {
                // EXTERNAL_STORAGE undefined; falling back to default.
                // Check for actual existence of the directory before adding to list
                if (File("/storage/sdcard0").exists()) {
                    storageDirectories.add("/storage/sdcard0")
                } else {
                    //We know nothing else, use Environment's fallback
                    storageDirectories.add(Environment.getExternalStorageDirectory().absolutePath)
                }
            } else {
                storageDirectories.add(canonicalizePath(rawExternalStorage!!))
            }
        } else {
            // Device has emulated storage; external storage paths should have
            // userId burned into them.
            val path = Environment.getExternalStorageDirectory().absolutePath
            val dirSeparator = Pattern.compile("/")
            val folders = dirSeparator.split(path)
            val lastFolder = folders[folders.size - 1]
            var isDigit = false
            try {
                lastFolder.toInt()
                isDigit = true
            } catch (ignored: NumberFormatException) {
            }
            val rawUserId = if (isDigit) lastFolder else ""
            // /storage/emulated/0[1,2,...]
            if (TextUtils.isEmpty(rawUserId)) {
                storageDirectories.add(rawEmulatedStorageTarget!!)
            } else {
                storageDirectories.add(rawEmulatedStorageTarget + File.separator + rawUserId)
            }
        }

        if (destinationPickerType) {
            val extFiles = getExternalMediaDirs()
            val internalStorage = storageDirectories[0]
            for (f in extFiles) {
                if (f == null) {
                    continue
                }

                if (!f.absolutePath.startsWith(internalStorage)) {
                    storageDirectories.add(f.absolutePath)
                }
            }
        }

        // Add all secondary storages
        if (!destinationPickerType) {
            if (!TextUtils.isEmpty(rawSecondaryStoragesStr)) {
                // All Secondary SD-CARDs splited into array
                val rawSecondaryStorages =
                    rawSecondaryStoragesStr!!.split(File.pathSeparator.toRegex())
                storageDirectories.addAll(rawSecondaryStorages)
            }
        }

        // Retrieve by trial & error
        val directories = getExternalFilesDirs(null)
        for (directory in directories) {
            try {
                val target = directory.parentFile.parentFile.parentFile.parentFile
                if (target.canRead()) {
                    val targetPath = target.canonicalPath
                    if (storageDirectories.contains(targetPath)) {
                        continue
                    } else {
                        storageDirectories.add(targetPath)
                    }
                } else if (directory.canRead()) {
                    storageDirectories.add(directory.canonicalPath)
                }
            } catch (e: IOException) {
                FLog.i(TAG, "File discovery exception ", e)
            } catch (e: SecurityException) {
                FLog.i(TAG, "File discovery exception ", e)
            } catch (e: NullPointerException) {
                FLog.i(TAG, "File discovery exception ", e)
            }
        }

        val iterator = storageDirectories.iterator()
        while (iterator.hasNext()) {
            val location = File(iterator.next())
            if (!location.canRead()) {
                iterator.remove()
            }
        }

        return storageDirectories
    }

    /**
     * Returns the canonical path, if there is any
     * @param path maybe not canonical path
     * @return canonical path if known
     */
    private fun canonicalizePath(path: String): String {
        return try {
            File(path).canonicalPath
        } catch (e: IOException) {
            path
        }
    }

    private fun buildCrumbsFromCurrent() {
        breadcrumbView!!.buildBreadCrumbsFromPath(current!!.path)
    }

    override fun onBreadCrumbClicked(path: String?) {
        // todo: implement switching path
        //breadcrumbView.removeCrumbsUpTo(path);
    }

    companion object {
        const val FILE_PICKER_PICK_DESTINATION_TYPE = "ca.pkay.rcexplorer.FILE_PICKER_PICK_DEST_TYPE"
        const val FILE_PICKER_RESULT = "ca.pkay.rcexplorer.FILE_PICKER_RESULT"
        private const val TAG = "FilePicker"
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
        private const val SAVED_PATH = "ca.pkay.rcexplorer.FilePicker.PATH"
        private const val SAVED_DESTINATION_PICKER_TYPE =
            "ca.pkay.rcexplorer.FilePicker.DESTINATION_PICKER_TYPE"
        private const val SAVED_SELECTED_ITEMS = "ca.pkay.rcexplorer.FilePicker.SELECTED_ITEMS"
    }
}
