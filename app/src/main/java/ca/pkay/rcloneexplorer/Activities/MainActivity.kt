package ca.pkay.rcloneexplorer.Activities

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.Window
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.menu.MenuBuilder
import androidx.appcompat.widget.Toolbar
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.preference.PreferenceManager
import androidx.work.WorkManager
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Fragments.FileExplorerFragment
import ca.pkay.rcloneexplorer.Fragments.RemotesFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteRepository
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.config.LocalAliasManager
import ca.pkay.rcloneexplorer.preferences.refreshLocalAliasesEnabled
import ca.pkay.rcloneexplorer.shell.ConfigImportHost
import ca.pkay.rcloneexplorer.shell.ConfigTransferController
import ca.pkay.rcloneexplorer.shell.ConfigTransferCoordinator
import ca.pkay.rcloneexplorer.shell.ExplorerChrome
import ca.pkay.rcloneexplorer.shell.ExplorerChromeHost
import ca.pkay.rcloneexplorer.shell.ExplorerChromeWindow
import ca.pkay.rcloneexplorer.shell.ExplorerNavigationIcon
import ca.pkay.rcloneexplorer.shell.MainShellBottomBar
import ca.pkay.rcloneexplorer.shell.MainShellDrawer
import ca.pkay.rcloneexplorer.shell.MainShellNavigationRail
import ca.pkay.rcloneexplorer.shell.MainShellTopBar
import ca.pkay.rcloneexplorer.shell.PermissionCoordinator
import ca.pkay.rcloneexplorer.shell.PermissionHost
import ca.pkay.rcloneexplorer.shell.ShellActions
import ca.pkay.rcloneexplorer.shell.ShellChromeController
import ca.pkay.rcloneexplorer.shell.ShellDestination
import ca.pkay.rcloneexplorer.shell.ShellDrawerController
import ca.pkay.rcloneexplorer.shell.ShellDrawerCoordinator
import ca.pkay.rcloneexplorer.shell.ShellEffect
import ca.pkay.rcloneexplorer.shell.ShellEffectCoordinator
import ca.pkay.rcloneexplorer.shell.ShellEffectHost
import ca.pkay.rcloneexplorer.shell.ShellExplorerChrome
import ca.pkay.rcloneexplorer.shell.ShellExternalDestination
import ca.pkay.rcloneexplorer.shell.ShellInsetsCoordinator
import ca.pkay.rcloneexplorer.shell.ShellLayoutPolicy
import ca.pkay.rcloneexplorer.shell.ShellLegacyCompat
import ca.pkay.rcloneexplorer.shell.ShellNavigationController
import ca.pkay.rcloneexplorer.shell.ShellNavigator
import ca.pkay.rcloneexplorer.shell.ShellSelection
import ca.pkay.rcloneexplorer.shell.ShellStartupActionCoordinator
import ca.pkay.rcloneexplorer.shell.ShellState
import ca.pkay.rcloneexplorer.shell.ShellToolbarCoordinator
import ca.pkay.rcloneexplorer.shell.ShellTopBarCallbacks
import ca.pkay.rcloneexplorer.shell.StartupAction
import ca.pkay.rcloneexplorer.shell.StartupContentInput
import ca.pkay.rcloneexplorer.shell.StartupCoordinator
import ca.pkay.rcloneexplorer.shell.StartupInitialContent
import ca.pkay.rcloneexplorer.shell.StartupPlan
import ca.pkay.rcloneexplorer.shell.XmlExplorerChrome
import ca.pkay.rcloneexplorer.ui.LockedConfigScreen
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.PermissionManager
import ca.pkay.rcloneexplorer.workmanager.EphemeralWorker
import ca.pkay.rcloneexplorer.workmanager.SharedUploadStaging
import com.google.android.material.navigation.NavigationView
import de.felixnuesse.extract.updates.UpdateChecker
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.HashSet
import java.util.concurrent.TimeUnit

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
        const val MAIN_ACTIVITY_START_LOG = ShellActions.START_LOG
        const val MAIN_ACTIVITY_START_IMPORT = ShellActions.START_IMPORT
        const val MAIN_ACTIVITY_START_EXPORT = ShellActions.START_EXPORT
        private const val KEY_SHELL_DESTINATION = "shell_destination"
        private const val KEY_SHELL_DRAWER_SELECTION = "shell_drawer_selection"
        private const val KEY_SHELL_DRAWER_SELECTION_REMOTE = "shell_drawer_selection_remote"
    }

    private val fileExplorerFragmentTag = "ca.pkay.rcexplorer.MAIN_ACTIVITY_FILE_EXPLORER_TAG"
    private var optionsToolbar: Toolbar? = null
    private lateinit var rclone: Rclone
    private val localAliasManager by lazy { LocalAliasManager(this, rclone) }
    private lateinit var context: Context
    private val shellState get() = navigationController.shellState
    private val chromeController = ShellChromeController()
    private val drawerController = ShellDrawerController()
    private val drawerCoordinator = ShellDrawerCoordinator(drawerController)
    private val legacyCompat by lazy { ShellLegacyCompat(this) }
    private val effectCoordinator by lazy {
        ShellEffectCoordinator(
            object : ShellEffectHost {
                override fun hideSearch() {
                    explorerChrome().hideSearchBar()
                    hideSearchButton()
                }

                override fun selectDrawerItem(menuItemId: Int) = this@MainActivity.selectDrawerItem(menuItemId)

                override fun recordLastOpenFragment(destination: ShellDestination) =
                    this@MainActivity.recordLastOpenFragment(destination)

                override fun showDestination(destination: ShellDestination) {
                    navigationController.startDestination(destination)
                }

                override fun openPinnedRemote(effect: ShellEffect.OpenPinnedRemote) =
                    this@MainActivity.openPinnedRemote(effect)

                override fun closeDrawer() {
                    legacyCompat.drawer.closeDrawer(GravityCompat.START)
                }

                override fun clearCurrentFragment() {
                    navigationController.clearCurrentFragment()
                }

                override fun openSettings() {
                    configTransferController.launchSettings()
                }

                override fun openAbout() {
                    startActivity(Intent(this@MainActivity, AboutActivity::class.java))
                }

                override fun startConfigImport() {
                    configTransferController.startConfigImportFlow()
                }

                override fun startConfigExport() {
                    configTransferController.startConfigExportFlow()
                }
            },
        )
    }
    private val shellToolbarCoordinator by lazy {
        ShellToolbarCoordinator(
            menuProvider = { optionsToolbar?.menu },
            onActionsChanged = chromeController::setActions,
            onMenuItemSelected = { item -> onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, item) },
        )
    }
    private lateinit var navigationController: ShellNavigationController
    private var restoredShellDestination: ShellDestination? = null
    private var restoredDrawerSelectionId: Int? = null
    private var restoredDrawerSelectionRemoteName: String? = null
    private val startupActionCoordinator by lazy {
        ShellStartupActionCoordinator(::executeStartupAction)
    }
    private var shellTopBar: ComposeView? = null
    private var lockedConfigOverlay: ComposeView? = null
    private var lockedConfigVisible = false
    private var lockedConfigPreviousDrawerLockMode: Int? = null
    private lateinit var shellInsetsCoordinator: ShellInsetsCoordinator
    private var remoteRefresh: Job? = null

    private val configTransferController by lazy {
        ConfigTransferController(
            activity = this,
            rcloneProvider = { rclone },
            onSetLockedConfigVisible = ::setLockedConfigVisible,
            onCancelRemoteRefresh = { remoteRefresh?.cancel() },
            onRenderEmptyPinnedRemotes = { renderPinnedRemotes(emptyList()) },
            onRefreshPinnedRemotes = { refresh -> pinRemotesToDrawer(refreshShortcuts = refresh) },
            onStartRemotesFragment = { startRemotesFragment() },
        )
    }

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
                                val actionbar: ActionBar = supportActionBar ?: return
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readRestoredShellSelection(savedInstanceState)

        ActivityHelper.applyTheme(this)

        if (redirectToOnboardingIfNeeded()) return
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)

        initializeShell()
        rclone = appContainer.rclone
        configTransferController.observeImportState()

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

    private fun initializeShell() {
        context = this
        drawerCoordinator.clear()
        setContentView(R.layout.activity_main)
        shellInsetsCoordinator =
            ShellInsetsCoordinator(
                root = findViewById(R.id.drawer_layout),
                destinationProvider = ::currentVisibleDestination,
                wideLayoutProvider = {
                    ShellLayoutPolicy.isWideLayout(resources.configuration.smallestScreenWidthDp)
                },
                densityProvider = { resources.displayMetrics.density },
            )
        shellInsetsCoordinator.apply()
        chromeController.updateTitle(title)
        navigationController =
            ShellNavigationController(
                fragmentManager = supportFragmentManager,
                containerId = R.id.flFragment,
                fileExplorerFragmentTag = fileExplorerFragmentTag,
                onSelectDrawerItem = ::selectDrawerItem,
                isFinishing = { isFinishing },
                onReportShortcutUsage = { remote ->
                    lifecycleScope.launch {
                        AppShortcutsHelper.reportAppShortcutUsage(applicationContext, remote.name)
                    }
                },
                onDestinationChanged = { destination ->
                    shellInsetsCoordinator.updateNavigationVisibility(destination)
                },
            )
        setupShell()
        legacyCompat.bindDrawerAccessibility()
        enableBackCallback()
        setupToolbar()
        explorerChrome()
        legacyCompat.bindNavigationListener(this)
    }

    private fun currentVisibleDestination(): ShellDestination? =
        if (::navigationController.isInitialized) {
            navigationController.shellState.currentDestination
        } else {
            null
        }

    private fun scheduleStaleSharedUploadCleanup() {
        lifecycleScope.launch {
            // Wait until the activity is resumed so WorkManager initialization and
            // shared-preference staging checks do not compete with first-frame shell
            // startup.
            lifecycle.withResumed { }
            withContext(Dispatchers.IO) {
                if (canCleanupStaleSharedUploads()) {
                    SharedUploadStaging.cleanupStale(applicationContext)
                }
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
        startupActionCoordinator.setContentReady()
        if (plan.startLog) {
            executeStartupAction(StartupAction.START_LOG)
        }
        if (plan.startImport) {
            executeStartupAction(StartupAction.START_IMPORT)
        }
        if (plan.startExport) {
            executeStartupAction(StartupAction.START_EXPORT)
        }
        startupActionCoordinator.drainPending()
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
            StartupAction.START_IMPORT -> configTransferController.startConfigImportFlow()
            StartupAction.START_EXPORT -> configTransferController.startConfigExportFlow()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val action = StartupCoordinator.actionFor(intent.action)
        startupActionCoordinator.dispatch(action)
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
                configTransferController.askForConfigPassword()
            }

            StartupInitialContent.RestoreExplorer -> {
                navigationController.restoreExplorer(restoredFragment)
            }

            is StartupInitialContent.Shortcut -> {
                Unit
            }

            StartupInitialContent.Remotes -> {
                val restored =
                    hasSavedInstanceState &&
                        navigationController.restoreRestoredTopLevelContent(restoredShellDestination)
                if (!restored) {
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
        if (::navigationController.isInitialized) {
            outState.putString(KEY_SHELL_DESTINATION, navigationController.shellState.currentDestination?.name)
        }
        val selectedId = drawerController.state.selectedItemId
        if (selectedId != null) {
            outState.putInt(KEY_SHELL_DRAWER_SELECTION, selectedId)
            drawerCoordinator.nameForPinnedRemote(selectedId)?.let { remoteName ->
                outState.putString(KEY_SHELL_DRAWER_SELECTION_REMOTE, remoteName)
            }
        }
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
        val matchingId = drawerCoordinator.pinnedRemoteIdFor(remoteName)
        if (matchingId != null) {
            selectDrawerItem(matchingId)
        } else {
            clearDrawerSelection()
        }
    }

    private fun selectDrawerItem(menuItemId: Int) {
        legacyCompat.setCheckedItem(menuItemId)
        drawerController.setSelectedItem(menuItemId)
    }

    private fun clearDrawerSelection() {
        legacyCompat.clearCheckedItem()
        drawerController.setSelectedItem(null)
    }

    private fun bindDrawerFooterActions() {
        legacyCompat.bindDrawerFooterActions(
            onAbout = { executeShellEffects(ShellNavigator.openExternal(ShellExternalDestination.ABOUT)) },
            onSettings = { executeShellEffects(ShellNavigator.openExternal(ShellExternalDestination.SETTINGS)) },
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

    private fun setupShell() {
        val topBar = findViewById<ComposeView>(R.id.shell_top_bar)
        val drawerCompose = findViewById<ComposeView>(R.id.shell_drawer)
        val bottomNav = findViewById<ComposeView>(R.id.shell_bottom_nav)
        val navRail = findViewById<ComposeView>(R.id.shell_nav_rail)
        val lockedConfig = findViewById<ComposeView>(R.id.locked_config)
        shellTopBar = topBar
        lockedConfigOverlay = lockedConfig
        val darkTheme = ActivityHelper.isDarkTheme(this)
        configureShellTopBar(topBar, darkTheme)
        configureShellDrawer(drawerCompose, darkTheme)
        configureShellNavigationChrome(bottomNav, navRail, darkTheme)
        configureLockedConfigOverlay(lockedConfig, darkTheme)
        shellInsetsCoordinator.updateNavigationVisibility()
    }

    private fun configureShellTopBar(
        topBar: ComposeView,
        darkTheme: Boolean,
    ) {
        val topBarCallbacks =
            ShellTopBarCallbacks(
                onNavigationClick = ::onShellNavigationClick,
                onSearchButtonClick = { explorerChromeInstance.onSearchButtonClicked() },
                onSearchQueryChange = { query -> explorerChromeInstance.onSearchQueryChanged(query) },
                onSearchClearClick = { explorerChromeInstance.onSearchClearClicked() },
                onBreadcrumbClick = ::onShellBreadcrumbClicked,
                onActionSelected = ::onShellActionSelected,
            )
        topBar.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        // The XML/AppCompat theme and explorer chrome resolve md_theme resources, including the
        // API 31+ system-color overrides; RoundSyncHostTheme keeps Compose on the same contract.
        topBar.setContent {
            RoundSyncHostTheme(darkTheme = darkTheme) {
                val state = chromeController.state
                MainShellTopBar(
                    state = state,
                    callbacks = topBarCallbacks,
                )
            }
        }
    }

    private fun configureShellDrawer(
        drawerCompose: ComposeView,
        darkTheme: Boolean,
    ) {
        drawerCompose.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        drawerCompose.setContent {
            RoundSyncHostTheme(darkTheme = darkTheme) {
                val state = drawerController.state
                MainShellDrawer(
                    state = state,
                    onDestinationSelected = ::onShellDrawerDestinationSelected,
                    onFooterSelected = ::onShellDrawerFooterSelected,
                )
            }
        }
    }

    private fun configureShellNavigationChrome(
        bottomNav: ComposeView,
        navRail: ComposeView,
        darkTheme: Boolean,
    ) {
        bottomNav.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        bottomNav.setContent {
            RoundSyncHostTheme(darkTheme = darkTheme) {
                val state = drawerController.state
                MainShellBottomBar(
                    state = state,
                    onDestinationSelected = ::onShellDrawerDestinationSelected,
                    onSettingsSelected = { onShellDrawerFooterSelected(R.id.navSettings) },
                )
            }
        }
        navRail.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        navRail.setContent {
            RoundSyncHostTheme(darkTheme = darkTheme) {
                val state = drawerController.state
                MainShellNavigationRail(
                    state = state,
                    onDestinationSelected = ::onShellDrawerDestinationSelected,
                    onSettingsSelected = { onShellDrawerFooterSelected(R.id.navSettings) },
                )
            }
        }
    }

    private fun configureLockedConfigOverlay(
        overlay: ComposeView,
        darkTheme: Boolean,
    ) {
        overlay.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        overlay.setContent {
            RoundSyncHostTheme(darkTheme = darkTheme) {
                LockedConfigScreen(
                    onUnlockClick = { configTransferController.askForConfigPassword() },
                )
            }
        }
    }

    private fun setupToolbar() {
        optionsToolbar = findViewById(R.id.toolbar)
        legacyCompat.setupToolbar()
    }

    @SuppressLint("RestrictedApi")
    private fun onShellNavigationClick() {
        if (lockedConfigVisible) return
        val homeItem = MenuBuilder(this).add(Menu.NONE, android.R.id.home, Menu.NONE, "")
        val handled = onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, homeItem)
        if (!handled && navigationController.fragment !is FileExplorerFragment) {
            openNavigationDrawer()
        }
    }

    private fun onShellBreadcrumbClicked(path: String) {
        if (lockedConfigVisible) return
        explorerChromeInstance.onBreadcrumbClicked(path)
    }

    private fun onShellActionSelected(itemId: Int) {
        if (lockedConfigVisible) return
        shellToolbarCoordinator.dispatchAction(itemId)
    }

    private fun onShellDrawerDestinationSelected(menuItemId: Int) {
        selectShellMenuItem(menuItemId)
    }

    private fun onShellDrawerFooterSelected(itemId: Int) {
        if (lockedConfigVisible) return
        val destination =
            when (itemId) {
                R.id.navSettings -> ShellExternalDestination.SETTINGS
                R.id.navAbout -> ShellExternalDestination.ABOUT
                else -> return
            }
        executeShellEffects(ShellNavigator.openExternal(destination))
    }

    private fun scheduleShellActionSync() {
        val topBar = shellTopBar ?: return
        topBar.post { syncShellActionsFromOptionsToolbar() }
    }

    private fun syncShellActionsFromOptionsToolbar() {
        shellToolbarCoordinator.syncFromMenu(optionsToolbar?.menu)
    }

    private fun syncShellActions(menu: Menu) {
        shellToolbarCoordinator.syncFromMenu(menu)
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

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (lockedConfigVisible) return true
        return if (item.itemId == android.R.id.home && navigationController.fragment !is FileExplorerFragment) {
            openNavigationDrawer()
            true
        } else {
            super.onOptionsItemSelected(item)
        }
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
        if (lockedConfigVisible) return
        legacyCompat.drawer.openDrawer(GravityCompat.START)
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
                if (lockedConfigVisible) return
                val transition =
                    ShellNavigator.handleBack(currentShellState()) {
                        (navigationController.fragment as? FileExplorerFragment)?.onBackButtonPressed() ?: false
                    }
                navigationController.updateState(transition.state)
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
        navigationController.currentState(legacyCompat.drawer.isDrawerOpen(GravityCompat.START))

    private fun executeShellEffects(effects: List<ShellEffect>) {
        if (lockedConfigVisible) return
        effectCoordinator.execute(effects)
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

    private fun openPinnedRemote(effect: ShellEffect.OpenPinnedRemote) {
        val remote = drawerCoordinator.pinnedRemote(effect.remoteMenuItemId) ?: return
        if (effect.clearBackStack) {
            navigationController.popAllBackStackEntries()
        }
        navigationController.startRemote(remote, effect.addToBackStack)
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean = selectShellMenuItem(item.itemId)

    private fun selectShellMenuItem(id: Int): Boolean {
        if (lockedConfigVisible) return true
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
                    if (drawerCoordinator.pinnedRemote(id) != null) {
                        ShellSelection.PinnedRemote(id)
                    } else {
                        ShellSelection.Unhandled(id)
                    }
                }
            }
        val transition = ShellNavigator.select(currentShellState(), selection)
        navigationController.updateState(transition.state)
        executeShellEffects(transition.effects)
        return true
    }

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
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val renamedRemotes: Set<String> =
            sharedPreferences.getStringSet(
                getString(R.string.pref_key_renamed_remotes),
                HashSet(),
            ) ?: HashSet()
        val drawerRemotes =
            drawerCoordinator.renderPinnedRemotes(remoteItems) { remoteItem ->
                if (renamedRemotes.contains(remoteItem.name)) {
                    sharedPreferences.getString(
                        getString(R.string.pref_key_renamed_remote_prefix, remoteItem.name),
                        remoteItem.name,
                    ) ?: remoteItem.name
                } else {
                    remoteItem.name
                }
            }
        legacyCompat.renderPinnedRemotes(drawerRemotes)
        resolveRestoredPinnedDrawerSelection()
    }

    override fun startRemotesFragment() {
        navigationController.startRemotesFragment()
    }

    override fun askUseExternalConfig(uri: Uri) {
        configTransferController.askUseExternalConfig(uri)
    }

    override fun onPositive(
        tag: String?,
        input: String,
    ) {
        configTransferController.decryptConfig(input)
    }

    override fun importConfigFile() {
        configTransferController.importConfigFile()
    }

    fun exportConfigFile() {
        configTransferController.exportConfigFile()
    }

    fun requestPermissions() {
        val refreshLocalAliases = appContainer.settingsStore.refreshLocalAliasesEnabled()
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
        val hasAllPermissions = PermissionManager(this).hasAllPermissions()
        val visible = PermissionCoordinator.isPermissionItemVisible(hasAllPermissions)
        legacyCompat.setPermissionsVisible(visible)
        drawerController.setPermissionsVisible(visible)
    }

    override fun onRemoteClick(remote: RemoteItem) {
        startRemote(remote, true)
    }

    private fun startRemote(
        remote: RemoteItem,
        addToBackStack: Boolean,
    ) {
        navigationController.startRemote(remote, addToBackStack)
    }

    override fun addRemoteToNavDrawer() {
        legacyCompat.clearPinnedMenu()
        drawerCoordinator.clear()
        pinRemotesToDrawer()
    }

    override fun removeRemoteFromNavDrawer() {
        legacyCompat.clearPinnedMenu()
        drawerCoordinator.clear()
        pinRemotesToDrawer()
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
        setLockedConfigVisible(false)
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

            if (navigationController.fragment is RemotesFragment) {
                startRemotesFragment()
            }
        }
    }

    internal fun setLockedConfigVisible(visible: Boolean) {
        val overlay = lockedConfigOverlay ?: findViewById<View>(R.id.locked_config) ?: return
        lockedConfigVisible = visible
        val drawer = findViewById<DrawerLayout>(R.id.drawer_layout)
        legacyCompat.setLockedConfigVisible(visible)
        if (visible) {
            if (lockedConfigPreviousDrawerLockMode == null) {
                lockedConfigPreviousDrawerLockMode = drawer.getDrawerLockMode(GravityCompat.START)
            }
            drawer.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, GravityCompat.START)
            drawer.closeDrawer(GravityCompat.START, false)
        } else {
            lockedConfigPreviousDrawerLockMode?.let { previousMode ->
                drawer.setDrawerLockMode(previousMode, GravityCompat.START)
            }
            lockedConfigPreviousDrawerLockMode = null
        }
        overlay.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            overlay.requestApplyInsets()
        }
    }

    internal fun currentDrawerSelectionId(): Int? = drawerController.state.selectedItemId

    internal fun currentPinnedRemoteIds(): List<Int> = drawerController.state.pinnedRemotes.map { it.menuItemId }
}
