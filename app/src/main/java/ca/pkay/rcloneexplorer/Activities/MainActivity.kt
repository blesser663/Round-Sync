package ca.pkay.rcloneexplorer.Activities

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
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
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.preference.PreferenceManager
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
import ca.pkay.rcloneexplorer.config.LocalAliasManager
import ca.pkay.rcloneexplorer.importErrorMessage
import ca.pkay.rcloneexplorer.preferences.AppStateStore
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.PermissionManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationView
import de.felixnuesse.extract.updates.UpdateChecker
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.ArrayList
import java.util.Calendar
import java.util.HashMap
import java.util.HashSet
import java.util.UUID
import kotlin.coroutines.coroutineContext

@Suppress("LargeClass")
class MainActivity :
    AppCompatActivity(),
    NavigationView.OnNavigationItemSelectedListener,
    RemotesFragment.OnRemoteClickListener,
    RemotesFragment.AddRemoteToNavDrawer,
    InputDialog.OnPositive {
    companion object {
        private const val TAG = "MainActivity"
        const val MAIN_ACTIVITY_START_LOG = "MAIN_ACTIVITY_START_LOG"
        const val MAIN_ACTIVITY_START_IMPORT = "MAIN_ACTIVITY_START_IMPORT"
        const val MAIN_ACTIVITY_START_EXPORT = "MAIN_ACTIVITY_START_EXPORT"
    }

    private val fileExplorerFragmentTag = "ca.pkay.rcexplorer.MAIN_ACTIVITY_FILE_EXPLORER_TAG"
    private lateinit var navigationView: NavigationView
    private lateinit var drawer: DrawerLayout
    private lateinit var rclone: Rclone
    private val configBackupManager by lazy { ConfigBackupManager(this, rclone) }
    private val localAliasManager by lazy { LocalAliasManager(this, rclone) }
    private var fragment: Fragment? = null
    private lateinit var context: Context
    private var drawerPinnedRemoteIds: HashMap<Int, RemoteItem> = HashMap()
    private var availableDrawerPinnedRemoteId = 0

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

        ActivityHelper.applyTheme(this)

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)
        val allPermissionsGranted = PermissionManager(this).hasAllRequiredPermissions()
        val completedIntroOnce = OnboardingActivity.completedIntro(this)
        if (!allPermissionsGranted || !completedIntroOnce) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
        }

        context = this
        drawerPinnedRemoteIds = HashMap()
        availableDrawerPinnedRemoteId = 2
        setContentView(R.layout.activity_main)
        enableBackCallback()
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        val actionbar: ActionBar? = supportActionBar
        if (actionbar != null) {
            actionbar.setDisplayHomeAsUpEnabled(true)
            actionbar.setHomeAsUpIndicator(R.drawable.ic_menu)
            actionbar.setHomeActionContentDescription(R.string.navigation_menu_content_description)
        }

        drawer = findViewById(R.id.drawer_layout)
        navigationView = findViewById(R.id.nav_view)
        navigationView.setNavigationItemSelectedListener(this)

        rclone = appContainer.rclone

        findViewById<View>(R.id.locked_config_btn).setOnClickListener { askForConfigPassword() }

        val lastVersionCode = sharedPreferences.getInt(getString(R.string.pref_key_version_code), -1)
        val lastVersionName = sharedPreferences.getString(getString(R.string.pref_key_version_name), "")
        val currentVersionCode = BuildConfig.VERSION_CODE / 10 // drop ABI flag digit
        val currentVersionName = BuildConfig.VERSION_NAME

        val upgrading = lastVersionCode < currentVersionCode || lastVersionName != currentVersionName
        lifecycleScope.launch {
            val clearLegacyShortcuts = upgrading && lastVersionCode == 9
            if (clearLegacyShortcuts) {
                AppShortcutsHelper.removeAllAppShortcuts(applicationContext)
            }
            val locked = !upgrading && withContext(Dispatchers.IO) { rclone.isConfigEncrypted() }
            lifecycle.withResumed {
                showInitialContent(
                    savedInstanceState,
                    upgrading,
                    locked,
                    lastVersionCode,
                    clearLegacyShortcuts,
                )
            }
        }
    }

    private fun showInitialContent(
        savedInstanceState: Bundle?,
        upgrading: Boolean,
        locked: Boolean,
        lastVersionCode: Int,
        clearedLegacyShortcuts: Boolean,
    ) {
        val startIntent = intent
        val bundle = intent.extras
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)
        val currentVersionCode = BuildConfig.VERSION_CODE / 10
        val currentVersionName = BuildConfig.VERSION_NAME
        var refreshShortcuts = false
        var shortcut: String? = null
        if (upgrading) {
            if (clearedLegacyShortcuts) {
                refreshShortcuts = true
            }

            startRemotesFragment()

            val editor = sharedPreferences.edit()
            editor.putInt(getString(R.string.pref_key_version_code), currentVersionCode)
            editor.putString(getString(R.string.pref_key_version_name), currentVersionName)
            editor.apply()
        } else if (locked) {
            askForConfigPassword()
        } else if (savedInstanceState != null) {
            fragment = supportFragmentManager.findFragmentByTag(fileExplorerFragmentTag)
            val currentFragment = fragment
            if (currentFragment is FileExplorerFragment) {
                val transaction = supportFragmentManager.beginTransaction()
                transaction.replace(R.id.flFragment, currentFragment, fileExplorerFragmentTag)
                transaction.commit()
            } else {
                startRemotesFragment()
            }
        } else if (bundle != null && bundle.containsKey(AppShortcutsHelper.APP_SHORTCUT_REMOTE_NAME)) {
            shortcut = bundle.getString(AppShortcutsHelper.APP_SHORTCUT_REMOTE_NAME)
        } else {
            startRemotesFragment()
        }

        if (MAIN_ACTIVITY_START_LOG == startIntent.action) {
            startLogFragment()
        }

        // todo: Migrate import and export out of the main activity
        if (MAIN_ACTIVITY_START_IMPORT == startIntent.action) {
            startConfigImportFlow()
        }

        // todo: Migrate import and export out of the main activity
        if (MAIN_ACTIVITY_START_EXPORT == startIntent.action) {
            startConfigExportFlow()
        }

        findViewById<View>(R.id.navAbout).setOnClickListener {
            val aboutIntent = Intent(this, AboutActivity::class.java)
            startActivity(aboutIntent)
        }

        findViewById<View>(R.id.navSettings).setOnClickListener {
            val settingsIntent = Intent(this, SettingsActivity::class.java)
            ActivityHelper.launchSafely(settingsLauncher, this, settingsIntent)
        }

        if (!locked) pinRemotesToDrawer(refreshShortcuts, shortcut)
        updatePermissionFragmentVisibility()
        lifecycleScope.launch { appContainer.triggerService.queueTrigger() }

        UpdateChecker(this).schedule()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionFragmentVisibility()
        if (MAIN_ACTIVITY_START_LOG == intent.action) {
            startLogFragment()
            navigationView.setCheckedItem(R.id.nav_logs)
        }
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

    fun openNavigationDrawer() {
        drawer.openDrawer(GravityCompat.START)
    }

    fun onStoragePermissionResult() {
        // add/remove path aliases, depending on availability
        if (localAliasManager.isRefreshRequired()) {
            refreshLocalAliases()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // TODO: document deletion on exit
        val dir = externalCacheDir
        if (dir != null && dir.isDirectory) {
            val children: Array<String> = dir.list()!!
            for (aChildren in children) {
                File(dir, aChildren).delete()
            }
        }
    }

    private val backCallback =
        object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val drawer = findViewById<DrawerLayout>(R.id.drawer_layout)
                var handleDefault = true

                // Always hide search icon when fragments go back
                val searchButton = findViewById<View>(R.id.searchButton)
                searchButton.visibility = View.INVISIBLE

                if (drawer.isDrawerOpen(GravityCompat.START)) {
                    drawer.closeDrawer(GravityCompat.START)
                } else {
                    val currentFragment = fragment
                    if (currentFragment != null) {
                        if (currentFragment is FileExplorerFragment) {
                            if (currentFragment.onBackButtonPressed()) {
                                return
                            } else {
                                fragment = null
                            }
                        } else if (currentFragment is TasksFragment) {
                            startRemotesFragment()
                            handleDefault = false
                        } else if (currentFragment is TriggerFragment) {
                            startRemotesFragment()
                            handleDefault = false
                        }
                    }
                }
                if (handleDefault) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        }

    private fun enableBackCallback() {
        onBackPressedDispatcher.addCallback(this, backCallback)
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean {
        // Handle navigation view item clicks here.

        // Always hide search icon when fragments go back
        val searchButton = findViewById<View>(R.id.searchButton)
        searchButton.visibility = View.INVISIBLE

        val id = item.itemId
        navigationView.setCheckedItem(id)
        if (drawerPinnedRemoteIds.containsKey(id)) {
            val remote = drawerPinnedRemoteIds[id]
            if (remote != null) {
                startPinnedRemote(remote)
            }
            return true
        }

        // set the last used fragment on each call.
        if (id == R.id.nav_remotes || id == R.id.nav_tasks || id == R.id.nav_trigger ||
            id == R.id.nav_logs || id == R.id.nav_permissions || id == R.id.nav_import ||
            id == R.id.nav_export
        ) {
            val fragmentId =
                if (id == R.id.nav_import || id == R.id.nav_export) {
                    R.id.nav_remotes
                } else {
                    id
                }
            lifecycleScope.launch {
                appContainer.appStateStore.setLastOpenFragment(fragmentId)
            }
        }
        startFragmentById(id)

        val drawer = findViewById<DrawerLayout>(R.id.drawer_layout)
        drawer.closeDrawer(GravityCompat.START)
        return true
    }

    private fun startFragmentById(id: Int) {
        when (id) {
            R.id.nav_remotes -> startRemotesFragment()
            R.id.nav_tasks -> startTasksFragment()
            R.id.nav_trigger -> startTriggerFragment()
            R.id.nav_logs -> startLogFragment()
            R.id.nav_permissions -> startPermissionFragment()
        }
    }

    private fun startConfigExportFlow() {
        if (rclone.isConfigFileCreated()) {
            exportConfigFile()
        } else {
            Toasty.info(this, getString(R.string.no_config_found), Toast.LENGTH_SHORT, true).show()
        }
    }

    private fun startConfigImportFlow() {
        if (rclone.isConfigFileCreated()) {
            warnUserAboutOverwritingConfiguration()
        } else {
            val configUri = rclone.searchExternalConfig()
            if (null != configUri) {
                askUseExternalConfig(configUri)
            } else {
                importConfigFile()
            }
        }
    }

    private fun startTasksFragment() {
        startFragment(TasksFragment.newInstance())
    }

    private fun startTriggerFragment() {
        startFragment(TriggerFragment.newInstance())
    }

    private fun startLogFragment() {
        startFragment(LogFragment.newInstance())
    }

    private fun startPermissionFragment() {
        startFragment(PermissionFragment.newInstance())
    }

    private fun startFragment(fragmentToStart: Fragment) {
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
        for (remoteItem in remoteItems) {
            if (remoteItem.isDrawerPinned) {
                val menuItem =
                    subMenu.add(
                        R.id.nav_pinned,
                        availableDrawerPinnedRemoteId,
                        Menu.NONE,
                        remoteItem.displayName,
                    )
                drawerPinnedRemoteIds[availableDrawerPinnedRemoteId] = remoteItem
                availableDrawerPinnedRemoteId++
                menuItem.setIcon(remoteItem.getRemoteIcon())
            }
        }
    }

    fun startRemotesFragment() {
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
        navigationView.setCheckedItem(R.id.nav_remotes)
    }

    private fun warnUserAboutOverwritingConfiguration() {
        val builder = MaterialAlertDialogBuilder(context, R.style.RoundedCornersDialog)
        builder.setTitle(R.string.replace_config_file_question)
        builder.setMessage(R.string.config_file_lost_statement)
        builder.setPositiveButton(R.string.continue_statement) { dialogInterface, _ ->
            dialogInterface.cancel()
            val configUri = rclone.searchExternalConfig()
            if (null != configUri) {
                askUseExternalConfig(configUri)
            } else {
                importConfigFile()
            }
        }
        builder.setNegativeButton(R.string.cancel) { dialogInterface, _ -> dialogInterface.cancel() }
        builder.show()
    }

    fun askUseExternalConfig(uri: Uri) {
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

    fun importConfigFile() {
        ActivityHelper.launchSafely(importConfigLauncher, this, arrayOf("*/*"), true)
    }

    fun exportConfigFile() {
        val date = SimpleDateFormat("yyyy-MM-dd_HHmmss")
        val localTime = date.format(Calendar.getInstance().time)
        val title = getString(R.string.app_name) + "-backup-" + localTime + ".zip"
        ActivityHelper.launchSafely(exportConfigLauncher, this, title, true)
    }

    fun requestPermissions() {
        val refreshLocalAliases =
            PreferenceManager
                .getDefaultSharedPreferences(context)
                .getBoolean(getString(R.string.pref_key_refresh_local_aliases), true)
        if (refreshLocalAliases) {
            FLog.d(TAG, "Reloading local path aliases")
            if (localAliasManager.isRefreshRequired()) {
                refreshLocalAliases()
            }
        }
    }

    private fun updatePermissionFragmentVisibility() {
        val navMenu = navigationView.menu
        navMenu.findItem(R.id.nav_permissions).isVisible = !PermissionManager(this).hasAllPermissions()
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

        lifecycleScope.launch {
            AppShortcutsHelper.reportAppShortcutUsage(applicationContext, remote.name)
        }
        // navigationView.getMenu().getItem(0).setChecked(false);
    }

    private fun startPinnedRemote(remoteItem: RemoteItem) {
        val currentFragment = fragment
        if (currentFragment != null && currentFragment is FileExplorerFragment) {
            val fragmentManager = supportFragmentManager

            // this is the case when remote gets started from a shortcut
            // therefore back should exit the app, and not go into remotes screen
            if (fragmentManager.backStackEntryCount == 0) {
                startRemote(remoteItem, false)
            } else {
                for (i in 0 until fragmentManager.backStackEntryCount) {
                    fragmentManager.popBackStack()
                }

                startRemote(remoteItem, true)
            }
        } else {
            startRemote(remoteItem, true)
        }

        val drawer = findViewById<DrawerLayout>(R.id.drawer_layout)
        drawer.closeDrawer(GravityCompat.START)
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

    private fun importConfig(uri: Uri?) {
        if (uri == null) return
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) {
            FLog.w(TAG, "Invalid state, stopping config import")
            return
        }
        findViewById<View>(R.id.locked_config).visibility = View.GONE
        val dialog =
            LoadingDialog()
                .setTitle(R.string.copying_rclone_config)
                .setCanCancel(false)
        dialog.show(supportFragmentManager, "loading dialog")
        lifecycleScope.launch {
            val result =
                try {
                    configBackupManager.import(uri)
                } finally {
                    Dialogs.dismissSilently(dialog)
                }

            if (result is ConfigBackupManager.ImportResult.Failure) {
                Toasty.error(context, importErrorMessage(result), Toast.LENGTH_LONG, true).show()
                return@launch
            }

            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
            if (
                sharedPreferences.getBoolean(getString(R.string.pref_key_enable_saf), false) &&
                !RemoteConfigHelper.enableSaf(context)
            ) {
                Toasty
                    .error(
                        context,
                        getString(R.string.error_creating_remote),
                        Toast.LENGTH_SHORT,
                        true,
                    ).show()
            }

            val editor = sharedPreferences.edit()
            editor.remove(getString(R.string.shared_preferences_pinned_remotes))
            editor.remove(getString(R.string.shared_preferences_drawer_pinned_remotes))
            editor.remove(getString(R.string.shared_preferences_hidden_remotes))
            editor.remove(getString(R.string.pref_key_accessible_storage_locations))
            editor.apply()

            val locked = withContext(Dispatchers.IO) { rclone.isConfigEncrypted() }
            if (!locked) {
                AppShortcutsHelper.removeAllAppShortcuts(applicationContext)
            }
            lifecycle.withResumed {
                if (locked) {
                    remoteRefresh?.cancel()
                    renderPinnedRemotes(emptyList())
                    askForConfigPassword()
                } else {
                    pinRemotesToDrawer(refreshShortcuts = true)
                    startRemotesFragment()
                }
            }
        }
    }

    private fun refreshLocalAliases() {
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) {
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
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) {
            return
        }
        val dialog =
            LoadingDialog()
                .setTitle(R.string.working)
                .setCanCancel(false)
        dialog.show(supportFragmentManager, "loading dialog")
        lifecycleScope.launch {
            val success = withContext(Dispatchers.IO) { rclone.decryptConfig(input) }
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
