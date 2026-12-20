package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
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
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.appContainer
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
import ca.pkay.rcloneexplorer.shell.ShellActionItem
import ca.pkay.rcloneexplorer.shell.applyShellContentInsetsWithIme
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerHostState
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.ui.TASK_HOST_TOP_BAR_HEIGHT_DP
import ca.pkay.rcloneexplorer.ui.TaskEditorCallbacks
import ca.pkay.rcloneexplorer.ui.TaskHostCallbacks
import ca.pkay.rcloneexplorer.ui.TaskHostPickerState
import ca.pkay.rcloneexplorer.ui.TaskHostScreen
import ca.pkay.rcloneexplorer.util.ActivityHelper
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class TaskActivity : AppCompatActivity() {
    private lateinit var viewModel: TaskEditorViewModel
    private var uiState by mutableStateOf(TaskEditorViewModel.UiState())

    private lateinit var pickerContainer: FrameLayout

    private var showingPicker by mutableStateOf(false)
    private var activePickerRemoteId: String? = null
    private var pickerTitle by mutableStateOf("")
    private var pickerSearchMode by mutableStateOf(false)
    private var pickerSearchQuery by mutableStateOf("")
    private var pickerSearchFocusRequest by mutableStateOf(0)
    private val pickerActions: List<ShellActionItem> by lazy { createPickerActions() }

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
                    f.setHostStateListener(null)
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

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        pickerTitle = title?.toString().orEmpty()
        viewModel = createViewModel()
        val callbacks = createCallbacks()
        setContentView(createHostView(callbacks))
        registerPickerListeners()
        addBackPressedCallback()
        restorePickerState(savedInstanceState)
        observeViewModel()
    }

    private fun createHostView(callbacks: TaskEditorCallbacks): View {
        val root = FrameLayout(this)
        val hostCallbacks =
            TaskHostCallbacks(
                onEditorBack = { onBackPressedDispatcher.onBackPressed() },
                onPickerBack = ::handlePickerBack,
                onPickerAction = ::onPickerTopBarAction,
                onPickerTopBarHeightChanged = ::setPickerTopOffset,
                onPickerSearchQueryChange = ::onPickerSearchQueryChanged,
                onPickerSearchClear = ::onPickerSearchClearClicked,
            )
        val hostCompose =
            ComposeView(this).apply {
                id = R.id.task_host_compose
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    RoundSyncHostTheme(
                        darkTheme = ActivityHelper.isDarkTheme(this@TaskActivity),
                    ) {
                        TaskHostScreen(
                            state = uiState,
                            callbacks = callbacks,
                            picker =
                                TaskHostPickerState(
                                    showing = showingPicker,
                                    title = pickerTitle,
                                    actions = pickerActions,
                                    searchMode = pickerSearchMode,
                                    searchQuery = pickerSearchQuery,
                                    searchFocusRequest = pickerSearchFocusRequest,
                                ),
                            hostCallbacks = hostCallbacks,
                        )
                    }
                }
            }
        pickerContainer =
            FrameLayout(this).apply {
                id = R.id.create_task_layout
                visibility = View.GONE
                layoutParams =
                    FrameLayout
                        .LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT,
                        ).apply {
                            topMargin = initialPickerTopOffset()
                        }
            }
        applyShellContentInsetsWithIme(pickerContainer)
        root.addView(hostCompose)
        root.addView(pickerContainer)
        return root
    }

    private fun initialPickerTopOffset(): Int {
        val topBar = (TASK_HOST_TOP_BAR_HEIGHT_DP * resources.displayMetrics.density).roundToInt()
        val statusBarRes = resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBar =
            if (statusBarRes > 0) {
                resources.getDimensionPixelSize(statusBarRes)
            } else {
                0
            }
        return statusBar + topBar
    }

    private fun createPickerActions(): List<ShellActionItem> =
        listOf(
            ShellActionItem(
                itemId = R.id.action_search,
                title = getString(R.string.search),
                iconRes = R.drawable.ic_search,
                primary = true,
            ),
            ShellActionItem(
                itemId = R.id.action_sort,
                title = getString(R.string.sort),
                iconRes = R.drawable.ic_sort,
                primary = true,
            ),
            ShellActionItem(
                itemId = R.id.action_new_folder,
                title = getString(R.string.new_folder),
                iconRes = R.drawable.ic_create_new_folder,
                primary = true,
            ),
        )

    private fun setPickerTopOffset(heightPx: Int) {
        val params = pickerContainer.layoutParams as? FrameLayout.LayoutParams
        if (heightPx > 0 && params != null && params.topMargin != heightPx) {
            params.topMargin = heightPx
            pickerContainer.layoutParams = params
        }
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
            val rootMode =
                if (bundle.containsKey(RemoteFolderPickerFragment.RESULT_ROOT_MODE)) {
                    bundle.getBoolean(RemoteFolderPickerFragment.RESULT_ROOT_MODE)
                } else {
                    null
                }
            viewModel.applyRemotePickerResult(targetRemoteId, path, rootMode)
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
                        handlePickerBack()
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
                (fragment as? RemoteFolderPickerFragment)?.setHostStateListener(::onPickerHostStateChanged)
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

    private fun onPickerTopBarAction(itemId: Int) {
        handlePickerHostAction(itemId)
    }

    override fun setTitle(title: CharSequence?) {
        super.setTitle(title)
        pickerTitle = title?.toString().orEmpty()
    }

    override fun setTitle(titleRes: Int) {
        super.setTitle(titleRes)
        pickerTitle = getString(titleRes)
    }

    override fun onDestroy() {
        supportFragmentManager.unregisterFragmentLifecycleCallbacks(pickerLifecycleCallbacks)
        super.onDestroy()
    }

    override fun onSupportNavigateUp(): Boolean {
        if (showingPicker) {
            handlePickerBack()
        } else {
            finish()
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        if (showingPicker && handlePickerHostAction(item.itemId)) {
            true
        } else {
            super.onOptionsItemSelected(item)
        }

    private fun handlePickerHostAction(itemId: Int): Boolean {
        if (itemId == android.R.id.home) {
            handlePickerBack()
            return true
        }
        val picker = supportFragmentManager.findFragmentByTag(PICKER_TAG) as? RemoteFolderPickerFragment
        return picker?.handleHostAction(itemId) == true
    }

    private fun handlePickerBack() {
        val picker = supportFragmentManager.findFragmentByTag(PICKER_TAG) as? RemoteFolderPickerFragment
        if (picker?.handlePickerBackPressed() == true) return
        closeRemotePicker()
    }

    private fun onPickerHostStateChanged(state: RemoteFolderPickerHostState) {
        val openingSearch = state.searchMode && !pickerSearchMode
        pickerSearchMode = state.searchMode
        pickerSearchQuery = if (state.searchMode) state.searchQuery else ""
        if (openingSearch) {
            pickerSearchFocusRequest += 1
        }
    }

    private fun onPickerSearchQueryChanged(query: String) {
        val picker = supportFragmentManager.findFragmentByTag(PICKER_TAG) as? RemoteFolderPickerFragment
        picker?.onSearchQueryChanged(query)
    }

    private fun onPickerSearchClearClicked() {
        val picker = supportFragmentManager.findFragmentByTag(PICKER_TAG) as? RemoteFolderPickerFragment
        picker?.onSearchClearClicked()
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
        val initialPath = uiState.remotePath.ifEmpty { "/" }
        val rootMode =
            if (remote.isRemoteType(RemoteItem.SFTP)) uiState.remoteRootMode else null
        startRemotePicker(remote, initialPath, rootMode)
    }

    private fun startRemotePicker(
        remote: RemoteItem,
        initialPath: String,
        rootMode: Boolean? = null,
    ) {
        activePickerRemoteId = remote.name
        resetPickerSearchState()
        val fragment = RemoteFolderPickerFragment.newInstance(remote, initialPath, rootMode)
        fragment.setHostStateListener(::onPickerHostStateChanged)
        supportFragmentManager
            .beginTransaction()
            .replace(R.id.create_task_layout, fragment, PICKER_TAG)
            .commit()
        setPickerVisible(true)
    }

    private fun closeRemotePicker() {
        activePickerRemoteId = null
        supportFragmentManager.findFragmentByTag(PICKER_TAG)?.let { fragment ->
            (fragment as? RemoteFolderPickerFragment)?.setHostStateListener(null)
            supportFragmentManager.beginTransaction().remove(fragment).commit()
        }
        setPickerVisible(false)
    }

    private fun setPickerVisible(visible: Boolean) {
        showingPicker = visible
        pickerContainer.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) {
            resetPickerSearchState()
            setTitle(R.string.title_activity_task)
        }
    }

    private fun resetPickerSearchState() {
        pickerSearchMode = false
        pickerSearchQuery = ""
        pickerSearchFocusRequest = 0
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
            val expectedRemoteId = activePickerRemoteId ?: fragmentRemoteId
            return when {
                expectedRemoteId == null -> null
                sourceRemoteId == null -> expectedRemoteId
                sourceRemoteId == expectedRemoteId -> sourceRemoteId
                else -> null
            }
        }
    }
}
