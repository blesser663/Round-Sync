package ca.pkay.rcloneexplorer.Activities

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.text.InputType
import android.text.TextUtils
import android.view.Menu
import android.view.MenuItem
import android.view.SubMenu
import android.view.View
import android.view.Window
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.menu.MenuBuilder
import androidx.appcompat.widget.Toolbar
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import androidx.preference.PreferenceManager
import androidx.work.WorkManager
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Fragments.FileExplorerFragment
import ca.pkay.rcloneexplorer.Fragments.LogFragment
import ca.pkay.rcloneexplorer.Fragments.PermissionFragment
import ca.pkay.rcloneexplorer.Fragments.RemotesFragment
import ca.pkay.rcloneexplorer.Fragments.TasksFragment
import ca.pkay.rcloneexplorer.Fragments.TriggerFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigHelper
import ca.pkay.rcloneexplorer.RemoteRepository
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import ca.pkay.rcloneexplorer.config.ConfigImportPreferences
import ca.pkay.rcloneexplorer.config.LocalAliasManager
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ConfigImportHost
import ca.pkay.rcloneexplorer.shell.ConfigImportState
import ca.pkay.rcloneexplorer.shell.ConfigImportViewModel
import ca.pkay.rcloneexplorer.shell.ConfigTransferCoordinator
import ca.pkay.rcloneexplorer.shell.ExplorerChrome
import ca.pkay.rcloneexplorer.shell.ExplorerChromeHost
import ca.pkay.rcloneexplorer.shell.ExplorerChromeWindow
import ca.pkay.rcloneexplorer.shell.ExplorerNavigationIcon
import ca.pkay.rcloneexplorer.shell.ExportStartDecision
import ca.pkay.rcloneexplorer.shell.ImportResultDecision
import ca.pkay.rcloneexplorer.shell.ImportStartDecision
import ca.pkay.rcloneexplorer.shell.MainShellDrawer
import ca.pkay.rcloneexplorer.shell.MainShellTopBar
import ca.pkay.rcloneexplorer.shell.PermissionCoordinator
import ca.pkay.rcloneexplorer.shell.PermissionHost
import ca.pkay.rcloneexplorer.shell.ShellActions
import ca.pkay.rcloneexplorer.shell.ShellChromeController
import ca.pkay.rcloneexplorer.shell.ShellDestination
import ca.pkay.rcloneexplorer.shell.ShellDrawerController
import ca.pkay.rcloneexplorer.shell.ShellDrawerRemoteItem
import ca.pkay.rcloneexplorer.shell.ShellEffect
import ca.pkay.rcloneexplorer.shell.ShellExplorerChrome
import ca.pkay.rcloneexplorer.shell.ShellExternalDestination
import ca.pkay.rcloneexplorer.shell.ShellMenuActions
import ca.pkay.rcloneexplorer.shell.ShellNavigator
import ca.pkay.rcloneexplorer.shell.ShellSelection
import ca.pkay.rcloneexplorer.shell.ShellState
import ca.pkay.rcloneexplorer.shell.ShellTopBarCallbacks
import ca.pkay.rcloneexplorer.shell.StartupAction
import ca.pkay.rcloneexplorer.shell.StartupContentInput
import ca.pkay.rcloneexplorer.shell.StartupCoordinator
import ca.pkay.rcloneexplorer.shell.StartupInitialContent
import ca.pkay.rcloneexplorer.shell.StartupPlan
import ca.pkay.rcloneexplorer.shell.XmlExplorerChrome
import ca.pkay.rcloneexplorer.shell.applyShellContentInsets
import ca.pkay.rcloneexplorer.shell.applyShellFullScreenInsets
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.PermissionManager
import ca.pkay.rcloneexplorer.workmanager.EphemeralWorker
import ca.pkay.rcloneexplorer.workmanager.SharedUploadStaging
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationView
import de.felixnuesse.extract.updates.UpdateChecker
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import java.util.ArrayList
import java.util.HashMap
import java.util.HashSet
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

@Suppress("LargeClass", "TooManyFunctions")
class MainActivity :
    AppCompatActivity(),
    NavigationView.OnNavigationItemSelectedListener,
    RemotesFragment.OnRemoteClickListener,
    RemotesFragment.AddRemoteToNavDrawer,
    InputDialog.OnPositive,
    ConfigImportHost,
    PermissionHost,
    ExplorerChromeHost {
    companion object {
        private const val TAG = "MainActivity"
        private const val IMPORT_LOADING_DIALOG_TAG = "config_import_loading"
        const val MAIN_ACTIVITY_START_LOG = ShellActions.START_LOG
        const val MAIN_ACTIVITY_START_IMPORT = ShellActions.START_IMPORT
        const val MAIN_ACTIVITY_START_EXPORT = ShellActions.START_EXPORT
        private const val KEY_SHELL_DESTINATION = "shell_destination"
        private const val KEY_SHELL_DRAWER_SELECTION = "shell_drawer_selection"
        private const val KEY_SHELL_DRAWER_SELECTION_REMOTE = "shell_drawer_selection_remote"
    }

    private val fileExplorerFragmentTag = "ca.pkay.rcexplorer.MAIN_ACTIVITY_FILE_EXPLORER_TAG"
    private lateinit var navigationView: NavigationView
    private lateinit var drawer: DrawerLayout
    private lateinit var rclone: Rclone
    private val configBackupManager by lazy { ConfigBackupManager(this, rclone) }
    private val configImportViewModel: ConfigImportViewModel by viewModels {
        ConfigImportViewModel.factory()
    }
    private val localAliasManager by lazy { LocalAliasManager(this, rclone) }
    private var fragment: Fragment? = null
    private lateinit var context: Context
    private var drawerPinnedRemoteIds: HashMap<Int, RemoteItem> = HashMap()
    private var availableDrawerPinnedRemoteId = 0
    private var shellState = ShellState()
    private val chromeController = ShellChromeController()
    private val drawerController = ShellDrawerController()
    private var restoredShellDestination: ShellDestination? = null
    private var restoredDrawerSelectionId: Int? = null
    private var restoredDrawerSelectionRemoteName: String? = null
    private val pendingStartupActions = mutableListOf<StartupAction>()
    private var startupContentReady = false
    private lateinit var shellTopBar: ComposeView
    private lateinit var shellDrawer: ComposeView
    private val explorerChromeInstance by lazy {
        ShellExplorerChrome(
            controller = chromeController,
            titleResolver = { titleRes -> getString(titleRes) },
            onChromeChanged = ::scheduleShellActionSync,
            legacy =
                XmlExplorerChrome(
                    shellRootProvider = { findViewById<View>(android.R.id.content) },
                    window =
                        object : ExplorerChromeWindow {
                            override fun currentTitle(): CharSequence? = this@MainActivity.title

                            override fun setTitle(title: CharSequence) {
                                this@MainActivity.setTitle(title)
                            }

                            override fun setTitle(titleRes: Int) {
                                this@MainActivity.setTitle(titleRes)
                            }

                            override fun setNavigationIcon(icon: ExplorerNavigationIcon) {
                                val actionbar = supportActionBar ?: return
                                actionbar.setDisplayHomeAsUpEnabled(true)
                                actionbar.setHomeAsUpIndicator(
                                    if (icon == ExplorerNavigationIcon.CANCEL) {
                                        R.drawable.ic_cancel_white
                                    } else {
                                        R.drawable.ic_menu
                                    },
                                )
                            }

                            override fun openNavigationDrawer() = this@MainActivity.openNavigationDrawer()
                        },
                ),
        )
    }

    private val settingsLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val themeChanged = result.data?.getBooleanExtra(SettingsActivity.THEME_CHANGED, false) ?: false
                if (themeChanged) {
                    recreate()
                }
            }
        }

    private val importConfigLauncher =
        registerForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) {
                importConfig(uri)
            }
        }

    private val exportConfigLauncher =
        registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip"),
        ) { uri ->
            if (uri != null) {
                lifecycleScope.launch {
                    try {
                        configBackupManager.export(uri)
                    } catch (e: IOException) {
                        showConfigExportError(uri, e)
                    } catch (e: SecurityException) {
                        showConfigExportError(uri, e)
                    } catch (e: IllegalStateException) {
                        showConfigExportError(uri, e)
                    }
                }
            }
        }

    private fun showConfigExportError(
        uri: Uri,
        error: Exception,
    ) {
        FLog.e(TAG, "Could not export config file to %s", error, uri)
        Toasty
            .error(
                this,
                getString(R.string.error_exporting_config_file),
                Toast.LENGTH_SHORT,
                true,
            ).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readRestoredShellSelection(savedInstanceState)

        ActivityHelper.applyTheme(this)

        if (redirectToOnboardingIfNeeded()) return
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)

        context = this
        drawerPinnedRemoteIds = HashMap()
        availableDrawerPinnedRemoteId = 2
        setContentView(R.layout.activity_main)
        applyShellContentInsets(findViewById(R.id.flFragment))
        applyShellFullScreenInsets(findViewById(R.id.locked_config))
        chromeController.updateTitle(title)
        setupShell()
        enableBackCallback()
        setupToolbar()
        explorerChrome()

        drawer = findViewById(R.id.drawer_layout)
        navigationView = findViewById(R.id.nav_view)
        navigationView.setNavigationItemSelectedListener(this)

        rclone = appContainer.rclone
        observeConfigImportState()

        findViewById<View>(R.id.locked_config_btn).setOnClickListener { askForConfigPassword() }

        val lastVersionCode = sharedPreferences.getInt(getString(R.string.pref_key_version_code), -1)
        val lastVersionName = sharedPreferences.getString(getString(R.string.pref_key_version_name), "")
        val currentVersionCode = BuildConfig.VERSION_CODE / 10 // drop ABI flag digit
        val currentVersionName = BuildConfig.VERSION_NAME

        val upgrading =
            StartupCoordinator.isUpgrading(
                lastVersionCode = lastVersionCode,
                lastVersionName = lastVersionName,
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
            )
        val clearLegacyShortcuts =
            StartupCoordinator.shouldClearLegacyShortcuts(upgrading, lastVersionCode)
        val startupIntent = intent
        scheduleStaleSharedUploadCleanup()
        lifecycleScope.launch {
            if (clearLegacyShortcuts) {
                AppShortcutsHelper.removeAllAppShortcuts(applicationContext)
            }
            val locked =
                StartupCoordinator.shouldCheckConfigEncryption(upgrading) &&
                    withContext(Dispatchers.IO) { rclone.isConfigEncrypted() }
            lifecycle.withResumed {
                showInitialContent(
                    savedInstanceState,
                    upgrading,
                    locked,
                    clearLegacyShortcuts,
                    startupIntent,
                )
            }
        }
    }

    private fun scheduleStaleSharedUploadCleanup() {
        lifecycleScope.launch(Dispatchers.IO) {
            if (canCleanupStaleSharedUploads()) {
                SharedUploadStaging.cleanupStale(applicationContext)
            }
        }
    }

    /**
     * Stale staging cleanup is conservative: it only runs when no ephemeral transfer is
     * pending or running, so a worker queued before a process restart can still consume its
     * staged input. If WorkManager cannot be queried, skip cleanup rather than risk deleting
     * an active input.
     */
    private fun canCleanupStaleSharedUploads(): Boolean =
        runCatching {
            WorkManager
                .getInstance(applicationContext)
                .getWorkInfosByTag(EphemeralWorker::class.java.name)
                .get(2, TimeUnit.SECONDS)
                .none { !it.state.isFinished }
        }.getOrDefault(false)

    private fun redirectToOnboardingIfNeeded(): Boolean {
        val allPermissionsGranted = PermissionManager(this).hasAllRequiredPermissions()
        val completedIntroOnce = OnboardingActivity.completedIntro(this)
        if (!StartupCoordinator.requiresOnboarding(allPermissionsGranted, completedIntroOnce)) return false
        startActivity(Intent(this, OnboardingActivity::class.java))
        finish()
        return true
    }

    private fun showInitialContent(
        savedInstanceState: Bundle?,
        upgrading: Boolean,
        locked: Boolean,
        clearedLegacyShortcuts: Boolean,
        startIntent: Intent,
    ) {
        val bundle = startIntent.extras
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)
        val currentVersionCode = BuildConfig.VERSION_CODE / 10
        val currentVersionName = BuildConfig.VERSION_NAME
        val restoredFragment =
            if (savedInstanceState != null) {
                supportFragmentManager.findFragmentByTag(fileExplorerFragmentTag) as? FileExplorerFragment
            } else {
                null
            }
        val hasShortcutExtra =
            bundle != null && bundle.containsKey(AppShortcutsHelper.APP_SHORTCUT_REMOTE_NAME)
        val plan =
            StartupCoordinator.plan(
                StartupContentInput(
                    upgrading = upgrading,
                    locked = locked,
                    clearedLegacyShortcuts = clearedLegacyShortcuts,
                    hasSavedInstanceState = savedInstanceState != null,
                    restoredExplorerAvailable = restoredFragment != null,
                    hasShortcutExtra = hasShortcutExtra,
                    shortcutRemoteName = bundle?.getString(AppShortcutsHelper.APP_SHORTCUT_REMOTE_NAME),
                    action = StartupCoordinator.actionFor(startIntent.action),
                ),
            )

        applyInitialContent(plan, restoredFragment, savedInstanceState != null)
        applyRestoredDrawerSelection()
        if (plan.persistVersion) {
            persistVersion(sharedPreferences, currentVersionCode, currentVersionName)
        }
        startupContentReady = true
        if (plan.startLog) {
            executeStartupAction(StartupAction.START_LOG)
        }
        if (plan.startImport) {
            executeStartupAction(StartupAction.START_IMPORT)
        }
        if (plan.startExport) {
            executeStartupAction(StartupAction.START_EXPORT)
        }
        drainPendingStartupActions()
        bindDrawerFooterActions()
        if (plan.pinnedRemotes) {
            pinRemotesToDrawer(plan.refreshShortcuts, plan.shortcutRemoteName)
        }
        updatePermissionFragmentVisibility()
        lifecycleScope.launch { appContainer.triggerService.queueTrigger() }

        UpdateChecker(this).schedule()
    }

    private fun executeStartupAction(action: StartupAction) {
        when (action) {
            StartupAction.NONE -> Unit
            StartupAction.START_LOG -> selectShellMenuItem(R.id.nav_logs)
            StartupAction.START_IMPORT -> startConfigImportFlow()
            StartupAction.START_EXPORT -> startConfigExportFlow()
        }
    }

    private fun drainPendingStartupActions() {
        while (pendingStartupActions.isNotEmpty()) {
            executeStartupAction(pendingStartupActions.removeAt(0))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val action = StartupCoordinator.actionFor(intent.action)
        if (action == StartupAction.NONE) return
        if (startupContentReady) {
            executeStartupAction(action)
        } else {
            pendingStartupActions += action
        }
    }

    private fun applyInitialContent(
        plan: StartupPlan,
        restoredFragment: FileExplorerFragment?,
        hasSavedInstanceState: Boolean,
    ) {
        when (plan.initialContent) {
            is StartupInitialContent.Upgrade -> {
                startRemotesFragment()
            }

            StartupInitialContent.Locked -> {
                askForConfigPassword()
            }

            StartupInitialContent.RestoreExplorer -> {
                restoreExplorer(restoredFragment)
            }

            is StartupInitialContent.Shortcut -> {
                Unit
            }

            StartupInitialContent.Remotes -> {
                if (!hasSavedInstanceState || !restoreRestoredTopLevelContent()) {
                    startRemotesFragment()
                }
            }
        }
    }

    private fun readRestoredShellSelection(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) return
        restoredShellDestination =
            savedInstanceState.getString(KEY_SHELL_DESTINATION)?.let { name ->
                runCatching { ShellDestination.valueOf(name) }.getOrNull()
            }
        restoredDrawerSelectionId =
            savedInstanceState
                .getInt(KEY_SHELL_DRAWER_SELECTION, -1)
                .takeIf { it != -1 }
        restoredDrawerSelectionRemoteName =
            savedInstanceState.getString(KEY_SHELL_DRAWER_SELECTION_REMOTE)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SHELL_DESTINATION, shellState.currentDestination?.name)
        val selectedId = drawerController.state.selectedItemId
        if (selectedId != null) {
            outState.putInt(KEY_SHELL_DRAWER_SELECTION, selectedId)
            drawerPinnedRemoteIds[selectedId]?.let { remote ->
                outState.putString(KEY_SHELL_DRAWER_SELECTION_REMOTE, remote.name)
            }
        }
    }

    private fun restoreRestoredTopLevelContent(): Boolean {
        val destination = restoredShellDestination
        val restoredFragment = supportFragmentManager.findFragmentById(R.id.flFragment)
        if (destination == null || destination == ShellDestination.EXPLORER || restoredFragment == null) {
            return false
        }
        fragment = restoredFragment
        shellState =
            shellState.copy(
                currentDestination = destination,
                explorerBackStackEntryCount = 0,
            )
        return true
    }

    private fun applyRestoredDrawerSelection() {
        val remoteName = restoredDrawerSelectionRemoteName
        if (remoteName != null) {
            val selectedId = restoredDrawerSelectionId
            if (selectedId != null) {
                drawerController.setSelectedItem(selectedId)
            }
            return
        }
        val selectedId = restoredDrawerSelectionId ?: return
        restoredDrawerSelectionId = null
        selectDrawerItem(selectedId)
    }

    private fun resolveRestoredPinnedDrawerSelection() {
        val remoteName = restoredDrawerSelectionRemoteName ?: return
        restoredDrawerSelectionRemoteName = null
        restoredDrawerSelectionId = null
        val matchingId =
            drawerPinnedRemoteIds.entries.firstOrNull { it.value.name == remoteName }?.key
        if (matchingId != null) {
            selectDrawerItem(matchingId)
        } else {
            clearDrawerSelection()
        }
    }

    private fun selectDrawerItem(menuItemId: Int) {
        navigationView.setCheckedItem(menuItemId)
        drawerController.setSelectedItem(menuItemId)
    }

    private fun clearDrawerSelection() {
        navigationView.checkedItem?.isChecked = false
        drawerController.setSelectedItem(null)
    }

    private fun restoreExplorer(restoredFragment: FileExplorerFragment?) {
        if (restoredFragment == null) {
            startRemotesFragment()
            return
        }
        fragment = restoredFragment
        supportFragmentManager
            .beginTransaction()
            .replace(R.id.flFragment, restoredFragment, fileExplorerFragmentTag)
            .commit()
        shellState =
            shellState.copy(
                currentDestination = ShellDestination.EXPLORER,
                explorerBackStackEntryCount = 0,
            )
    }

    private fun persistVersion(
        sharedPreferences: SharedPreferences,
        currentVersionCode: Int,
        currentVersionName: String,
    ) {
        sharedPreferences
            .edit()
            .putInt(getString(R.string.pref_key_version_code), currentVersionCode)
            .putString(getString(R.string.pref_key_version_name), currentVersionName)
            .apply()
    }

    private fun bindDrawerFooterActions() {
        findViewById<View>(R.id.navAbout).setOnClickListener {
            executeShellEffects(ShellNavigator.openExternal(ShellExternalDestination.ABOUT))
        }
        findViewById<View>(R.id.navSettings).setOnClickListener {
            executeShellEffects(ShellNavigator.openExternal(ShellExternalDestination.SETTINGS))
        }
    }

    private fun setupShell() {
        shellTopBar = findViewById(R.id.shell_top_bar)
        shellDrawer = findViewById(R.id.shell_drawer)
        val topBarCallbacks =
            ShellTopBarCallbacks(
                onNavigationClick = ::onShellNavigationClick,
                onSearchButtonClick = { explorerChromeInstance.onSearchButtonClicked() },
                onSearchQueryChange = { query -> explorerChromeInstance.onSearchQueryChanged(query) },
                onSearchClearClick = { explorerChromeInstance.onSearchClearClicked() },
                onBreadcrumbClick = ::onShellBreadcrumbClicked,
                onActionSelected = ::onShellActionSelected,
            )
        val darkTheme = ActivityHelper.isDarkTheme(this)
        shellTopBar.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        // The XML/AppCompat theme and explorer chrome resolve md_theme resources, including the
        // API 31+ system-color overrides; keep the Compose shell on the same color contract.
        shellTopBar.setContent {
            RoundSyncTheme(darkTheme = darkTheme, dynamicColor = false) {
                val state = chromeController.state
                MainShellTopBar(
                    state = state,
                    callbacks = topBarCallbacks,
                )
            }
        }
        shellDrawer.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        shellDrawer.setContent {
            RoundSyncTheme(darkTheme = darkTheme, dynamicColor = false) {
                val state = drawerController.state
                MainShellDrawer(
                    state = state,
                    onDestinationSelected = ::onShellDrawerDestinationSelected,
                    onFooterSelected = ::onShellDrawerFooterSelected,
                )
            }
        }
    }

    @SuppressLint("RestrictedApi")
    private fun onShellNavigationClick() {
        val homeItem = MenuBuilder(this).add(Menu.NONE, android.R.id.home, Menu.NONE, "")
        val handled = onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, homeItem)
        if (!handled && fragment !is FileExplorerFragment) {
            openNavigationDrawer()
        }
    }

    private fun onShellBreadcrumbClicked(path: String) {
        explorerChromeInstance.onBreadcrumbClicked(path)
    }

    private fun onShellActionSelected(itemId: Int) {
        val item = findViewById<Toolbar>(R.id.toolbar)?.menu?.findItem(itemId) ?: return
        onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, item)
    }

    private fun onShellDrawerDestinationSelected(menuItemId: Int) {
        selectShellMenuItem(menuItemId)
    }

    private fun onShellDrawerFooterSelected(itemId: Int) {
        val destination =
            when (itemId) {
                R.id.navSettings -> ShellExternalDestination.SETTINGS
                R.id.navAbout -> ShellExternalDestination.ABOUT
                else -> return
            }
        executeShellEffects(ShellNavigator.openExternal(destination))
    }

    private fun scheduleShellActionSync() {
        if (!::shellTopBar.isInitialized) return
        shellTopBar.post { syncShellActionsFromToolbar() }
    }

    private fun syncShellActionsFromToolbar() {
        val toolbar = findViewById<Toolbar>(R.id.toolbar) ?: return
        syncShellActions(toolbar.menu)
    }

    private fun syncShellActions(menu: Menu) {
        chromeController.setActions(ShellMenuActions.fromMenu(menu))
    }

    override fun onResume() {
        super.onResume()
        updatePermissionFragmentVisibility()
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        requestPermissions()
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        if (item.itemId == android.R.id.home && fragment !is FileExplorerFragment) {
            drawer.openDrawer(GravityCompat.START)
            true
        } else {
            super.onOptionsItemSelected(item)
        }

    override fun onCreatePanelMenu(
        featureId: Int,
        menu: Menu,
    ): Boolean {
        val created = super.onCreatePanelMenu(featureId, menu)
        if (featureId == Window.FEATURE_OPTIONS_PANEL) {
            syncShellActions(menu)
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
            syncShellActions(menu)
        }
        return prepared
    }

    override fun setTitle(title: CharSequence?) {
        super.setTitle(title)
        chromeController.updateTitle(title)
        scheduleShellActionSync()
    }

    override fun setTitle(titleRes: Int) {
        super.setTitle(titleRes)
        chromeController.updateTitle(getString(titleRes))
        scheduleShellActionSync()
    }

    override fun explorerChrome(): ExplorerChrome = explorerChromeInstance

    fun openNavigationDrawer() {
        drawer.openDrawer(GravityCompat.START)
    }

    override fun onStoragePermissionResult() {
        // add/remove path aliases, depending on availability
        lifecycleScope.launch {
            val refreshRequired = withContext(Dispatchers.IO) { localAliasManager.isRefreshRequired() }
            if (PermissionCoordinator.shouldRefreshAfterStoragePermission(refreshRequired)) {
                refreshLocalAliases()
            }
        }
    }

    private val backCallback =
        object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val transition =
                    ShellNavigator.handleBack(currentShellState()) {
                        (fragment as? FileExplorerFragment)?.onBackButtonPressed() ?: false
                    }
                shellState = transition.state
                executeShellEffects(transition.effects)
                if (!transition.consumed) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        }

    private fun enableBackCallback() {
        onBackPressedDispatcher.addCallback(this, backCallback)
    }

    private fun currentShellState(): ShellState =
        shellState.copy(
            drawerOpen = drawer.isDrawerOpen(GravityCompat.START),
            explorerBackStackEntryCount = supportFragmentManager.backStackEntryCount,
        )

    private fun executeShellEffects(effects: List<ShellEffect>) {
        effects.forEach { effect ->
            when (effect) {
                ShellEffect.HideSearch -> {
                    explorerChrome().hideSearchBar()
                    hideSearchButton()
                }

                is ShellEffect.SetCheckedItem -> {
                    selectDrawerItem(effect.menuItemId)
                }

                is ShellEffect.RecordLastOpenFragment -> {
                    recordLastOpenFragment(effect.destination)
                }

                is ShellEffect.ShowDestination -> {
                    startDestination(effect.destination)
                }

                is ShellEffect.OpenPinnedRemote -> {
                    openPinnedRemote(effect)
                }

                ShellEffect.CloseDrawer -> {
                    drawer.closeDrawer(GravityCompat.START)
                }

                ShellEffect.ClearCurrentFragment -> {
                    fragment = null
                }

                ShellEffect.OpenSettings -> {
                    launchSettings()
                }

                ShellEffect.OpenAbout -> {
                    startActivity(Intent(this, AboutActivity::class.java))
                }

                ShellEffect.StartConfigImport -> {
                    startConfigImportFlow()
                }

                ShellEffect.StartConfigExport -> {
                    startConfigExportFlow()
                }
            }
        }
    }

    private fun hideSearchButton() {
        explorerChrome().hideSearchButton()
    }

    private fun recordLastOpenFragment(destination: ShellDestination) {
        val fragmentId = destination.menuItemId() ?: return
        lifecycleScope.launch {
            appContainer.appStateStore.setLastOpenFragment(fragmentId)
        }
    }

    private fun ShellDestination.menuItemId(): Int? =
        when (this) {
            ShellDestination.REMOTES -> R.id.nav_remotes
            ShellDestination.TASKS -> R.id.nav_tasks
            ShellDestination.TRIGGER -> R.id.nav_trigger
            ShellDestination.LOGS -> R.id.nav_logs
            ShellDestination.PERMISSIONS -> R.id.nav_permissions
            ShellDestination.EXPLORER -> null
        }

    private fun startDestination(destination: ShellDestination) {
        when (destination) {
            ShellDestination.REMOTES -> startRemotesFragment()
            ShellDestination.TASKS -> startTasksFragment()
            ShellDestination.TRIGGER -> startTriggerFragment()
            ShellDestination.LOGS -> startLogFragment()
            ShellDestination.PERMISSIONS -> startPermissionFragment()
            ShellDestination.EXPLORER -> Unit
        }
    }

    private fun openPinnedRemote(effect: ShellEffect.OpenPinnedRemote) {
        val remote = drawerPinnedRemoteIds[effect.remoteMenuItemId] ?: return
        if (effect.clearBackStack) {
            val fragmentManager = supportFragmentManager
            for (i in 0 until fragmentManager.backStackEntryCount) {
                fragmentManager.popBackStack()
            }
        }
        startRemote(remote, effect.addToBackStack)
    }

    private fun launchSettings() {
        val settingsIntent = Intent(this, SettingsActivity::class.java)
        ActivityHelper.launchSafely(settingsLauncher, this, settingsIntent)
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean = selectShellMenuItem(item.itemId)

    private fun selectShellMenuItem(id: Int): Boolean {
        val selection =
            when (id) {
                R.id.nav_remotes -> {
                    ShellSelection.TopLevel(id, ShellDestination.REMOTES)
                }

                R.id.nav_tasks -> {
                    ShellSelection.TopLevel(id, ShellDestination.TASKS)
                }

                R.id.nav_trigger -> {
                    ShellSelection.TopLevel(id, ShellDestination.TRIGGER)
                }

                R.id.nav_logs -> {
                    ShellSelection.TopLevel(id, ShellDestination.LOGS)
                }

                R.id.nav_permissions -> {
                    ShellSelection.TopLevel(id, ShellDestination.PERMISSIONS)
                }

                R.id.nav_import -> {
                    ShellSelection.ImportConfig(id)
                }

                R.id.nav_export -> {
                    ShellSelection.ExportConfig(id)
                }

                else -> {
                    if (drawerPinnedRemoteIds.containsKey(id)) {
                        ShellSelection.PinnedRemote(id)
                    } else {
                        ShellSelection.Unhandled(id)
                    }
                }
            }
        val transition = ShellNavigator.select(currentShellState(), selection)
        shellState = transition.state
        executeShellEffects(transition.effects)
        return true
    }

    private fun startConfigExportFlow() {
        val decision =
            ConfigTransferCoordinator.startExport(
                configExists = rclone.isConfigFileCreated(),
                appName = getString(R.string.app_name),
                timestampMillis = System.currentTimeMillis(),
            )
        when (decision) {
            is ExportStartDecision.CreateDocument -> {
                exportConfigFile(decision.fileName)
            }

            ExportStartDecision.NoConfigFound -> {
                Toasty.info(this, getString(R.string.no_config_found), Toast.LENGTH_SHORT, true).show()
            }
        }
    }

    private fun startConfigImportFlow() {
        val decision =
            ConfigTransferCoordinator.startImport(
                configExists = rclone.isConfigFileCreated(),
                externalConfig = { rclone.searchExternalConfig() },
            )
        handleImportStartDecision(decision)
    }

    private fun handleImportStartDecision(decision: ImportStartDecision<Uri>) {
        when (decision) {
            ImportStartDecision.WarnOverwrite -> warnUserAboutOverwritingConfiguration()
            is ImportStartDecision.AskUseExternalConfig -> askUseExternalConfig(decision.uri)
            ImportStartDecision.PickImportFile -> importConfigFile()
        }
    }

    private fun startTasksFragment() {
        startFragment(TasksFragment.newInstance(), ShellDestination.TASKS)
    }

    private fun startTriggerFragment() {
        startFragment(TriggerFragment.newInstance(), ShellDestination.TRIGGER)
    }

    private fun startLogFragment() {
        startFragment(LogFragment.newInstance(), ShellDestination.LOGS)
    }

    private fun startPermissionFragment() {
        startFragment(PermissionFragment.newInstance(), ShellDestination.PERMISSIONS)
    }

    private fun startFragment(
        fragmentToStart: Fragment,
        destination: ShellDestination,
    ) {
        fragment = fragmentToStart
        val fragmentManager = supportFragmentManager

        for (i in 0 until fragmentManager.backStackEntryCount) {
            fragmentManager.popBackStack()
        }

        if (!isFinishing) {
            fragmentManager
                .beginTransaction()
                .replace(R.id.flFragment, fragmentToStart)
                .commitAllowingStateLoss()
        }
        shellState =
            shellState.copy(
                currentDestination = destination,
                explorerBackStackEntryCount = 0,
            )
    }

    private var remoteRefresh: Job? = null

    private fun pinRemotesToDrawer(
        refreshShortcuts: Boolean = false,
        shortcut: String? = null,
    ) {
        remoteRefresh?.cancel()
        remoteRefresh =
            lifecycleScope.launch {
                val snapshot = withContext(Dispatchers.IO) { appContainer.remoteRepository.refresh() }
                if (refreshShortcuts) AppShortcutsHelper.populateAppShortcuts(context, snapshot)
                val shortcutItem = shortcut?.let { name -> snapshot.firstOrNull { it.name == name } }
                if (shortcut != null) {
                    if (shortcutItem == null) {
                        lifecycle.withResumed {
                            Toasty.error(context, getString(R.string.remote_not_found), Toast.LENGTH_SHORT, true).show()
                            finish()
                        }
                        return@launch
                    }
                    AppShortcutsHelper.reportAppShortcutUsage(context, shortcutItem.name)
                }
                lifecycle.withResumed {
                    if (shortcutItem != null) startRemote(shortcutItem, false)
                    renderPinnedRemotes(snapshot.sorted())
                }
            }
    }

    private fun renderPinnedRemotes(remoteItems: List<RemoteItem>) {
        val menu = navigationView.menu
        menu.removeItem(1)
        drawerPinnedRemoteIds.clear()
        availableDrawerPinnedRemoteId = 2

        val subMenu: SubMenu =
            menu.addSubMenu(
                R.id.drawer_pinned_header,
                1,
                Menu.NONE,
                R.string.nav_drawer_pinned_header,
            )

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val renamedRemotes =
            sharedPreferences.getStringSet(
                getString(R.string.pref_key_renamed_remotes),
                HashSet(),
            ) ?: HashSet()
        for (item in remoteItems) {
            if (renamedRemotes.contains(item.name)) {
                val displayName =
                    sharedPreferences.getString(
                        getString(R.string.pref_key_renamed_remote_prefix, item.name),
                        item.name,
                    )
                item.displayName = displayName ?: item.name
            }
        }
        val drawerRemotes = mutableListOf<ShellDrawerRemoteItem>()
        for (remoteItem in remoteItems) {
            if (remoteItem.isDrawerPinned) {
                val menuItem =
                    subMenu.add(
                        R.id.nav_pinned,
                        availableDrawerPinnedRemoteId,
                        Menu.NONE,
                        remoteItem.displayName,
                    )
                menuItem.isCheckable = true
                drawerPinnedRemoteIds[availableDrawerPinnedRemoteId] = remoteItem
                val iconRes = remoteItem.getRemoteIcon()
                drawerRemotes +=
                    ShellDrawerRemoteItem(
                        menuItemId = availableDrawerPinnedRemoteId,
                        title = remoteItem.displayName,
                        iconRes = iconRes,
                    )
                availableDrawerPinnedRemoteId++
                menuItem.setIcon(iconRes)
            }
        }
        drawerController.setPinnedRemotes(drawerRemotes)
        resolveRestoredPinnedDrawerSelection()
    }

    override fun startRemotesFragment() {
        val remotesFragment = RemotesFragment.newInstance()
        fragment = remotesFragment
        val fragmentManager = supportFragmentManager

        for (i in 0 until fragmentManager.backStackEntryCount) {
            fragmentManager.popBackStack()
        }

        if (!isFinishing) {
            fragmentManager
                .beginTransaction()
                .replace(R.id.flFragment, remotesFragment)
                .commitAllowingStateLoss()
        }
        shellState =
            shellState.copy(
                currentDestination = ShellDestination.REMOTES,
                explorerBackStackEntryCount = 0,
            )
        selectDrawerItem(R.id.nav_remotes)
    }

    private fun warnUserAboutOverwritingConfiguration() {
        val builder = MaterialAlertDialogBuilder(context, R.style.RoundedCornersDialog)
        builder.setTitle(R.string.replace_config_file_question)
        builder.setMessage(R.string.config_file_lost_statement)
        builder.setPositiveButton(R.string.continue_statement) { dialogInterface, _ ->
            dialogInterface.cancel()
            val decision =
                ConfigTransferCoordinator.afterOverwriteConfirmed(rclone.searchExternalConfig())
            handleImportStartDecision(decision)
        }
        builder.setNegativeButton(R.string.cancel) { dialogInterface, _ -> dialogInterface.cancel() }
        builder.show()
    }

    override fun askUseExternalConfig(uri: Uri) {
        val builder = AlertDialog.Builder(this)
        builder.setTitle(R.string.config_use_external_question)
        builder.setMessage(context.getString(R.string.config_import_external_explain, uri.toString()))
        builder.setPositiveButton(R.string.continue_statement) { dialogInterface, _ ->
            dialogInterface.cancel()
            importConfig(uri)
        }
        builder.setNegativeButton(R.string.cancel) { dialogInterface, _ ->
            dialogInterface.cancel()
            importConfigFile()
        }
        builder.show()
    }

    private fun askForConfigPassword() {
        findViewById<View>(R.id.locked_config).visibility = View.VISIBLE
        InputDialog()
            .setTitle(R.string.config_password_protected)
            .setMessage(R.string.please_enter_password)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.okay_confirmation)
            .setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
            .show(supportFragmentManager, "input dialog")
    }

    /*
     * Input Dialog callback
     */
    override fun onPositive(
        tag: String?,
        input: String,
    ) {
        decryptConfig(input)
    }

    override fun importConfigFile() {
        ActivityHelper.launchSafely(importConfigLauncher, this, arrayOf("*/*"), true)
    }

    fun exportConfigFile() {
        val decision =
            ConfigTransferCoordinator.startExport(
                configExists = true,
                appName = getString(R.string.app_name),
                timestampMillis = System.currentTimeMillis(),
            )
        if (decision is ExportStartDecision.CreateDocument) {
            exportConfigFile(decision.fileName)
        }
    }

    private fun exportConfigFile(fileName: String) {
        ActivityHelper.launchSafely(exportConfigLauncher, this, fileName, true)
    }

    fun requestPermissions() {
        val refreshLocalAliases =
            PreferenceManager
                .getDefaultSharedPreferences(context)
                .getBoolean(getString(R.string.pref_key_refresh_local_aliases), true)
        if (refreshLocalAliases) {
            FLog.d(TAG, "Reloading local path aliases")
            lifecycleScope.launch {
                val refreshRequired = withContext(Dispatchers.IO) { localAliasManager.isRefreshRequired() }
                if (PermissionCoordinator.shouldRefreshOnRequest(refreshLocalAliases, refreshRequired)) {
                    refreshLocalAliases()
                }
            }
        }
    }

    private fun updatePermissionFragmentVisibility() {
        val navMenu = navigationView.menu
        val hasAllPermissions = PermissionManager(this).hasAllPermissions()
        val visible = PermissionCoordinator.isPermissionItemVisible(hasAllPermissions)
        navMenu.findItem(R.id.nav_permissions).isVisible = visible
        drawerController.setPermissionsVisible(visible)
    }

    override fun onRemoteClick(remote: RemoteItem) {
        startRemote(remote, true)
    }

    private fun startRemote(
        remote: RemoteItem,
        addToBackStack: Boolean,
    ) {
        val explorerFragment = FileExplorerFragment.newInstance(remote)
        fragment = explorerFragment
        val transaction = supportFragmentManager.beginTransaction()
        transaction.replace(R.id.flFragment, explorerFragment, fileExplorerFragmentTag)
        if (addToBackStack) {
            transaction.addToBackStack(null)
        }
        transaction.commit()
        shellState =
            shellState.copy(
                currentDestination = ShellDestination.EXPLORER,
                explorerBackStackEntryCount = if (addToBackStack) 1 else 0,
            )

        lifecycleScope.launch {
            AppShortcutsHelper.reportAppShortcutUsage(applicationContext, remote.name)
        }
        // navigationView.getMenu().getItem(0).setChecked(false);
    }

    override fun addRemoteToNavDrawer() {
        val menu = navigationView.menu

        // remove all items and add them again so that it's in alpha order
        menu.removeItem(1)
        drawerPinnedRemoteIds.clear()
        availableDrawerPinnedRemoteId = 1

        pinRemotesToDrawer()
    }

    override fun removeRemoteFromNavDrawer() {
        val menu = navigationView.menu

        // remove all items and add them again so that it's in alpha order
        menu.removeItem(1)
        drawerPinnedRemoteIds.clear()
        availableDrawerPinnedRemoteId = 1

        pinRemotesToDrawer()
    }

    private fun observeConfigImportState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                configImportViewModel.state.collect { state ->
                    if (isChangingConfigurations || isFinishing || isDestroyed) {
                        return@collect
                    }
                    when (state) {
                        ConfigImportState.Idle -> {
                            dismissImportLoadingDialog()
                        }

                        ConfigImportState.Running -> {
                            showImportLoadingDialog()
                        }

                        is ConfigImportState.Completed -> {
                            dismissImportLoadingDialog()
                            if (handleImportResult(state.decision)) {
                                configImportViewModel.acknowledgeResult()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun setupToolbar() {
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        val actionbar: ActionBar? = supportActionBar
        if (actionbar != null) {
            actionbar.setDisplayHomeAsUpEnabled(true)
            actionbar.setHomeAsUpIndicator(R.drawable.ic_menu)
            actionbar.setHomeActionContentDescription(R.string.navigation_menu_content_description)
        }
    }

    private fun showImportLoadingDialog() {
        val canShow =
            !isChangingConfigurations &&
                ConfigTransferCoordinator.canRunConfigOperation(
                    isFinishing = isFinishing,
                    isDestroyed = isDestroyed,
                    isStateSaved = supportFragmentManager.isStateSaved,
                )
        if (!canShow) return
        if (supportFragmentManager.findFragmentByTag(IMPORT_LOADING_DIALOG_TAG) != null) return
        LoadingDialog()
            .setTitle(R.string.copying_rclone_config)
            .setCanCancel(false)
            .show(supportFragmentManager, IMPORT_LOADING_DIALOG_TAG)
    }

    private fun dismissImportLoadingDialog() {
        if (isFinishing || isDestroyed) return
        Dialogs.dismissSilently(
            supportFragmentManager.findFragmentByTag(IMPORT_LOADING_DIALOG_TAG) as? LoadingDialog,
        )
    }

    private suspend fun handleImportResult(decision: ImportResultDecision): Boolean {
        if (isChangingConfigurations || isFinishing || isDestroyed) return false
        return when (decision) {
            is ImportResultDecision.Failure -> {
                Toasty
                    .error(this, getString(decision.messageRes), Toast.LENGTH_LONG, true)
                    .show()
                true
            }

            is ImportResultDecision.Succeeded -> {
                handleImportSuccess(decision)
            }
        }
    }

    private fun importConfig(uri: Uri?) {
        if (uri == null) return
        if (
            !ConfigTransferCoordinator.canRunConfigOperation(
                isFinishing = isFinishing,
                isDestroyed = isDestroyed,
                isStateSaved = supportFragmentManager.isStateSaved,
            )
        ) {
            FLog.w(TAG, "Invalid state, stopping config import")
            return
        }
        findViewById<View>(R.id.locked_config).visibility = View.GONE
        val appContext = applicationContext
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(appContext)
        val backupManager = configBackupManager
        val started =
            configImportViewModel.startImport(
                safPreferenceEnabled = {
                    sharedPreferences.getBoolean(
                        appContext.getString(R.string.pref_key_enable_saf),
                        false,
                    )
                },
                importConfig = { backupManager.importOnIo(uri) },
                clearPreferences = {
                    ConfigImportPreferences.clear(appContext, sharedPreferences)
                },
                enableSaf = { RemoteConfigHelper.enableSaf(appContext) },
            )
        if (!started) {
            FLog.w(TAG, "Configuration import already in progress")
        }
    }

    private suspend fun handleImportSuccess(resultDecision: ImportResultDecision.Succeeded): Boolean {
        val locked = withContext(Dispatchers.IO) { rclone.isConfigEncrypted() }
        val postImportPlan = ConfigTransferCoordinator.afterImportConfigEncryptionChecked(locked)
        // Shortcut removal awaits DataStore cleanup, so it cannot run inside the non-suspending
        // withResumed block. It is idempotent and runs before any non-idempotent UI settlement.
        if (postImportPlan.removeAllShortcuts) {
            AppShortcutsHelper.removeAllAppShortcuts(applicationContext)
        }
        return lifecycle.withResumed {
            if (isChangingConfigurations || isFinishing || isDestroyed) return@withResumed false
            if (resultDecision.preferencesCleanupFailed) {
                FLog.e(TAG, "Configuration imported, but legacy preferences could not be cleared")
                Toasty
                    .error(
                        this,
                        getString(R.string.import_configuration_cleanup_failed),
                        Toast.LENGTH_LONG,
                        true,
                    ).show()
            }
            if (resultDecision.safPreferenceReadFailed) {
                Toasty
                    .error(
                        this,
                        getString(R.string.import_saf_preference_unreadable),
                        Toast.LENGTH_LONG,
                        true,
                    ).show()
            }
            if (resultDecision.safEnableFailed) {
                Toasty
                    .error(
                        this,
                        getString(R.string.import_saf_enable_failed),
                        Toast.LENGTH_LONG,
                        true,
                    ).show()
            }
            if (postImportPlan.requireConfigPassword) {
                if (postImportPlan.cancelRemoteRefresh) {
                    remoteRefresh?.cancel()
                }
                if (postImportPlan.renderEmptyPinnedRemotes) {
                    renderPinnedRemotes(emptyList())
                }
                askForConfigPassword()
            } else {
                if (postImportPlan.refreshPinnedRemotesWithShortcuts) {
                    pinRemotesToDrawer(refreshShortcuts = true)
                }
                if (postImportPlan.showRemotes) {
                    startRemotesFragment()
                }
            }
            true
        }
    }

    private fun refreshLocalAliases() {
        if (
            !ConfigTransferCoordinator.canRunConfigOperation(
                isFinishing = isFinishing,
                isDestroyed = isDestroyed,
                isStateSaved = supportFragmentManager.isStateSaved,
            )
        ) {
            FLog.w(TAG, "Invalid state, stopping drive refresh")
            return
        }
        val v = findViewById<View>(R.id.locked_config)
        if (v != null) {
            v.visibility = View.GONE
        }
        val dialog =
            LoadingDialog()
                .setTitle(R.string.refreshing_local_alias_remotes)
                .setCanCancel(false)
        dialog.show(supportFragmentManager, "loading dialog")
        lifecycleScope.launch {
            localAliasManager.refreshLocalAliases()
            Dialogs.dismissSilently(dialog)
            AppShortcutsHelper.removeAllAppShortcuts(context)
            pinRemotesToDrawer(refreshShortcuts = true)

            if (fragment is RemotesFragment) {
                startRemotesFragment()
            }
        }
    }

    private fun decryptConfig(input: String) {
        if (
            !ConfigTransferCoordinator.canRunConfigOperation(
                isFinishing = isFinishing,
                isDestroyed = isDestroyed,
                isStateSaved = supportFragmentManager.isStateSaved,
            )
        ) {
            return
        }
        val dialog =
            LoadingDialog()
                .setTitle(R.string.working)
                .setCanCancel(false)
        dialog.show(supportFragmentManager, "loading dialog")
        lifecycleScope.launch {
            val success = rclone.decryptConfig(input)
            Dialogs.dismissSilently(dialog)
            if (!success) {
                Toasty.error(context, getString(R.string.error_unlocking_config), Toast.LENGTH_LONG, true).show()
                askForConfigPassword()
            } else {
                findViewById<View>(R.id.locked_config).visibility = View.GONE
                AppShortcutsHelper.removeAllAppShortcuts(context)
                pinRemotesToDrawer(refreshShortcuts = true)
            }
        }
    }
}
