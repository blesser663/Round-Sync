package ca.pkay.rcloneexplorer.Activities

import android.content.Intent
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ca.pkay.rcloneexplorer.FilePicker
import ca.pkay.rcloneexplorer.Fragments.RemoteFolderPickerFragment
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.onFilterSelectedFromEditor
import ca.pkay.rcloneexplorer.setDeleteExcluded
import ca.pkay.rcloneexplorer.setDirection
import ca.pkay.rcloneexplorer.setFilterId
import ca.pkay.rcloneexplorer.setLocalPath
import ca.pkay.rcloneexplorer.setMd5sum
import ca.pkay.rcloneexplorer.setOnFailFollowup
import ca.pkay.rcloneexplorer.setOnSuccessFollowup
import ca.pkay.rcloneexplorer.setTitle
import ca.pkay.rcloneexplorer.setWifiOnly
import ca.pkay.rcloneexplorer.ui.TaskEditorCallbacks
import ca.pkay.rcloneexplorer.ui.TaskEditorScreen
import ca.pkay.rcloneexplorer.util.ActivityHelper
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch

class TaskActivity : AppCompatActivity() {
    private lateinit var viewModel: TaskEditorViewModel
    private var uiState by mutableStateOf(TaskEditorViewModel.UiState())

    private lateinit var pickerChrome: View
    private lateinit var pickerContainer: FrameLayout
    private lateinit var editorContainer: FrameLayout
    private lateinit var toolbar: Toolbar

    private var showingPicker = false
    private var activePickerRemoteId: String? = null

    private val localPathLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            result.data?.let { data ->
                viewModel.setLocalPath(data.getStringExtra(FilePicker.FILE_PICKER_RESULT) ?: "")
            }
        }

    private val filterLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            result.data?.let { data ->
                val filterId = data.getLongExtra(FilterActivity.SAVED_FILTER_ID_EXTRA, -1)
                if (filterId >= 0) {
                    viewModel.onFilterSelectedFromEditor(filterId)
                }
            }
        }

    private val pickerLifecycleCallbacks =
        object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentDetached(
                fm: FragmentManager,
                f: Fragment,
            ) {
                if (f is RemoteFolderPickerFragment) {
                    val current = supportFragmentManager.findFragmentByTag(PICKER_TAG)
                    if (current == null || current == f) {
                        if (activePickerRemoteId == pickerRemoteId(f)) {
                            activePickerRemoteId = null
                        }
                        setPickerVisible(false)
                    }
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_task)
        bindViews()
        registerPickerListeners()
        viewModel = createViewModel()
        editorContainer.addView(createEditorView())
        addBackPressedCallback()
        restorePickerState(savedInstanceState)
        observeViewModel()
    }

    private fun bindViews() {
        toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        pickerChrome = findViewById(R.id.picker_chrome)
        pickerContainer = findViewById(R.id.create_task_layout)
        editorContainer = findViewById(R.id.task_editor_container)
    }

    private fun registerPickerListeners() {
        supportFragmentManager.registerFragmentLifecycleCallbacks(pickerLifecycleCallbacks, false)
        supportFragmentManager.setFragmentResultListener(
            RemoteFolderPickerFragment.REQUEST_KEY,
            this,
        ) { _, bundle ->
            if (!showingPicker) return@setFragmentResultListener
            val path = bundle.getString(RemoteFolderPickerFragment.RESULT_PATH) ?: return@setFragmentResultListener
            val targetRemoteId =
                resolvePickerResultRemote(
                    sourceRemoteId = bundle.getString(RemoteFolderPickerFragment.RESULT_REMOTE),
                    activePickerRemoteId = activePickerRemoteId,
                    fragmentRemoteId = pickerRemoteId(supportFragmentManager.findFragmentByTag(PICKER_TAG)),
                ) ?: return@setFragmentResultListener
            viewModel.applyRemotePickerResult(targetRemoteId, path)
        }
    }

    private fun pickerRemoteId(fragment: Fragment?): String? =
        fragment
            ?.arguments
            ?.getParcelable<RemoteItem>(RemoteFolderPickerFragment.ARG_REMOTE)
            ?.name

    private fun createViewModel(): TaskEditorViewModel {
        val taskId = intent.getLongExtra(ID_EXTRA, 0L)
        return ViewModelProvider(
            this,
            TaskEditorViewModel.factory(
                repository = appContainer.dataRepository,
                remoteRepository = appContainer.remoteRepository,
                taskId = taskId,
            ),
        )[TaskEditorViewModel::class.java]
    }

    private fun createEditorView(): ComposeView {
        val callbacks = createCallbacks()
        val onBack = { onBackPressedDispatcher.onBackPressed() }
        return ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncTheme {
                    TaskEditorScreen(
                        state = uiState,
                        callbacks = callbacks,
                        onBack = onBack,
                    )
                }
            }
        }
    }

    private fun createCallbacks(): TaskEditorCallbacks =
        TaskEditorCallbacks(
            onTitleChange = viewModel::setTitle,
            onRemoteSelected = viewModel::onRemoteSelected,
            onRemotePathClick = { openRemotePicker() },
            onLocalPathClick = { openLocalPicker() },
            onDirectionSelected = viewModel::setDirection,
            onMd5sumChange = viewModel::setMd5sum,
            onWifiOnlyChange = viewModel::setWifiOnly,
            onDeleteExcludedChange = viewModel::setDeleteExcluded,
            onFilterSelected = viewModel::setFilterId,
            onCreateFilter = { openFilterActivity(null) },
            onEditFilter = { filter -> openFilterActivity(filter) },
            onDeleteFilter = { filter -> viewModel.deleteFilter(filter.id) },
            onFailFollowupSelected = viewModel::setOnFailFollowup,
            onSuccessFollowupSelected = viewModel::setOnSuccessFollowup,
            onReload = viewModel::reload,
            onSave = viewModel::save,
        )

    private fun addBackPressedCallback() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (showingPicker) {
                        closeRemotePicker()
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            },
        )
    }

    private fun restorePickerState(savedInstanceState: Bundle?) {
        if (savedInstanceState != null) {
            val fragment = supportFragmentManager.findFragmentByTag(PICKER_TAG)
            if (fragment != null) {
                activePickerRemoteId = pickerRemoteId(fragment)
                setPickerVisible(true)
            }
        }
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.state.collect { uiState = it }
                }
                launch {
                    viewModel.effects.collect(::handleEffect)
                }
            }
        }
    }

    override fun onDestroy() {
        supportFragmentManager.unregisterFragmentLifecycleCallbacks(pickerLifecycleCallbacks)
        super.onDestroy()
    }

    override fun onSupportNavigateUp(): Boolean {
        if (showingPicker) {
            closeRemotePicker()
        } else {
            finish()
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        if (showingPicker) {
            handlePickerMenuItem(item)
        } else {
            super.onOptionsItemSelected(item)
        }

    private fun handlePickerMenuItem(item: MenuItem): Boolean {
        val picker = supportFragmentManager.findFragmentByTag(PICKER_TAG)
        return when {
            picker != null && picker.onOptionsItemSelected(item) -> {
                true
            }

            item.itemId == android.R.id.home -> {
                closeRemotePicker()
                true
            }

            else -> {
                super.onOptionsItemSelected(item)
            }
        }
    }

    private fun openLocalPicker() {
        val intent =
            Intent(this.applicationContext, FilePicker::class.java).apply {
                putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
            }
        ActivityHelper.launchSafely(localPathLauncher, this, intent)
    }

    private fun openRemotePicker() {
        val remote =
            uiState.remotes.firstOrNull { it.name == uiState.remoteId } ?: return
        startRemotePicker(remote, "/")
    }

    private fun startRemotePicker(
        remote: RemoteItem,
        initialPath: String,
    ) {
        activePickerRemoteId = remote.name
        val fragment = RemoteFolderPickerFragment.newInstance(remote, initialPath)
        supportFragmentManager
            .beginTransaction()
            .replace(R.id.create_task_layout, fragment, PICKER_TAG)
            .commit()
        setPickerVisible(true)
    }

    private fun closeRemotePicker() {
        activePickerRemoteId = null
        supportFragmentManager.findFragmentByTag(PICKER_TAG)?.let { fragment ->
            supportFragmentManager.beginTransaction().remove(fragment).commit()
        }
        setPickerVisible(false)
    }

    private fun setPickerVisible(visible: Boolean) {
        showingPicker = visible
        pickerChrome.visibility = if (visible) View.VISIBLE else View.GONE
        pickerContainer.visibility = if (visible) View.VISIBLE else View.GONE
        editorContainer.visibility = if (visible) View.GONE else View.VISIBLE
        if (visible) {
            invalidateOptionsMenu()
        } else {
            setTitle(R.string.title_activity_task)
            invalidateOptionsMenu()
        }
    }

    private fun openFilterActivity(filter: Filter? = null) {
        val intent = Intent(this, FilterActivity::class.java)
        if (filter != null) {
            intent.putExtra(FilterActivity.ID_EXTRA, filter.id)
        }
        ActivityHelper.launchSafely(filterLauncher, this, intent)
    }

    private fun handleEffect(effect: TaskEditorViewModel.Effect) {
        when (effect) {
            TaskEditorViewModel.Effect.NotFound -> {
                Toasty.error(this, getString(R.string.taskactivity_task_not_found)).show()
                finish()
            }

            is TaskEditorViewModel.Effect.ValidationError -> {
                Toasty
                    .error(
                        applicationContext,
                        getString(effect.messageRes),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            }

            TaskEditorViewModel.Effect.Finished -> {
                finish()
            }
        }
    }

    companion object {
        const val ID_EXTRA = "TASK_EDIT_ID"
        private const val PICKER_TAG = "FILE_EXPLORER_FRAGMENT_TAG"

        internal fun resolvePickerResultRemote(
            sourceRemoteId: String?,
            activePickerRemoteId: String?,
            fragmentRemoteId: String?,
        ): String? {
            val expectedRemoteId = activePickerRemoteId ?: fragmentRemoteId ?: return null
            if (sourceRemoteId == null) return expectedRemoteId
            return sourceRemoteId.takeIf { it == expectedRemoteId }
        }
    }
}
