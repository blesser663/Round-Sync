package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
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
import ca.pkay.rcloneexplorer.RuntimeConfiguration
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
import ca.pkay.rcloneexplorer.shell.ShellActionItem
import ca.pkay.rcloneexplorer.shell.applyShellContentInsets
import ca.pkay.rcloneexplorer.ui.HostTopAppBar
import ca.pkay.rcloneexplorer.ui.HostTopBarMenu
import ca.pkay.rcloneexplorer.ui.TaskEditorCallbacks
import ca.pkay.rcloneexplorer.ui.TaskEditorScreen
import ca.pkay.rcloneexplorer.util.ActivityHelper
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.launch

class TaskActivity : AppCompatActivity() {
    private lateinit var viewModel: TaskEditorViewModel
    private var uiState by mutableStateOf(TaskEditorViewModel.UiState())

    private lateinit var pickerChrome: LinearLayout
    private lateinit var pickerContainer: FrameLayout
    private lateinit var editorContainer: FrameLayout
    private lateinit var toolbar: Toolbar

    private var showingPicker = false
    private var activePickerRemoteId: String? = null
    private var pickerTitle by mutableStateOf("")
    private var pickerActions by mutableStateOf<List<ShellActionItem>>(emptyList())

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

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        pickerTitle = title?.toString().orEmpty()
        setContentView(createContentView())
        bindViews()
        registerPickerListeners()
        viewModel = createViewModel()
        editorContainer.addView(createEditorView())
        addBackPressedCallback()
        restorePickerState(savedInstanceState)
        observeViewModel()
    }

    private fun createContentView(): View {
        val root = FrameLayout(this)
        editorContainer = createEditorContainer()
        pickerChrome = createPickerChrome()
        toolbar = createHiddenToolbar()
        root.addView(editorContainer)
        root.addView(pickerChrome)
        root.addView(toolbar)
        return root
    }

    private fun createEditorContainer(): FrameLayout =
        FrameLayout(this).apply {
            id = R.id.task_editor_container
            layoutParams =
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                )
        }

    private fun createPickerChrome(): LinearLayout {
        val chrome =
            LinearLayout(this).apply {
                id = R.id.picker_chrome
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
            }
        chrome.addView(createPickerTopBar())
        chrome.addView(createPickerContent())
        return chrome
    }

    private fun createPickerTopBar(): ComposeView =
        ComposeView(this).apply {
            layoutParams =
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                RoundSyncTheme(
                    darkTheme = ActivityHelper.isDarkTheme(this@TaskActivity),
                    dynamicColor = false,
                ) {
                    HostTopAppBar(
                        title = pickerTitle,
                        onBack = ::closeRemotePicker,
                        menu =
                            HostTopBarMenu(
                                items = pickerActions,
                                onSelected = ::onPickerTopBarAction,
                            ),
                    )
                }
            }
        }

    private fun createPickerContent(): LinearLayout {
        val content =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        0,
                        1f,
                    )
            }
        content.addView(createBreadcrumbWrapper())
        pickerContainer = createPickerContainer()
        content.addView(pickerContainer)
        applyShellContentInsets(content)
        return content
    }

    private fun createBreadcrumbWrapper(): FrameLayout {
        val horizontalPadding = (16 * resources.displayMetrics.density).toInt()
        val verticalPadding = (8 * resources.displayMetrics.density).toInt()
        val wrapper =
            FrameLayout(this).apply {
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
            }
        val breadcrumbs =
            BreadcrumbView(this).apply {
                id = R.id.breadcrumb_view
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                    )
                visibility = View.GONE
            }
        wrapper.addView(breadcrumbs)
        return wrapper
    }

    private fun createPickerContainer(): FrameLayout =
        FrameLayout(this).apply {
            id = R.id.create_task_layout
            visibility = View.GONE
            layoutParams =
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                )
        }

    private fun createHiddenToolbar(): Toolbar =
        Toolbar(this).apply {
            id = R.id.toolbar
            visibility = View.GONE
            layoutParams =
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                )
        }

    private fun bindViews() {
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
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

    override fun onCreatePanelMenu(
        featureId: Int,
        menu: Menu,
    ): Boolean {
        val created = super.onCreatePanelMenu(featureId, menu)
        if (featureId == Window.FEATURE_OPTIONS_PANEL) {
            syncPickerActions(menu)
        }
        return created
    }

    override fun onPreparePanel(
        featureId: Int,
        view: View?,
        menu: Menu,
    ): Boolean {
        val prepared = super.onPreparePanel(featureId, view, menu)
        if (featureId == Window.FEATURE_OPTIONS_PANEL) {
            syncPickerActions(menu)
        }
        return prepared
    }

    private fun syncPickerActions(menu: Menu) {
        pickerActions =
            (0 until menu.size()).mapNotNull { index ->
                val item = menu.getItem(index)
                if (!item.isVisible || item.hasSubMenu()) return@mapNotNull null
                val title = item.title?.toString().orEmpty()
                if (title.isEmpty() && item.icon == null) return@mapNotNull null
                val iconRes =
                    when (item.itemId) {
                        R.id.action_search -> R.drawable.ic_search
                        R.id.action_sort -> R.drawable.ic_sort
                        R.id.action_new_folder -> R.drawable.ic_create_new_folder
                        else -> null
                    }
                ShellActionItem(
                    itemId = item.itemId,
                    title = title,
                    iconRes = iconRes,
                    primary = iconRes != null,
                )
            }
    }

    private fun onPickerTopBarAction(itemId: Int) {
        val item = toolbar.menu.findItem(itemId) ?: return
        onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, item)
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
        val fragment = RemoteFolderPickerFragment.newInstance(remote, initialPath, rootMode)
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
