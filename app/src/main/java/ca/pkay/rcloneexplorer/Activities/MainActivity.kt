package ca.pkay.rcloneexplorer.Activities

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.AsyncTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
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
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.Database.json.SharedPreferencesBackup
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
import ca.pkay.rcloneexplorer.RemoteRepository
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigHelper
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.PermissionManager
import ca.pkay.rcloneexplorer.util.SharedPreferencesUtil
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationView
import de.felixnuesse.extract.updates.UpdateChecker
import es.dmoral.toasty.Toasty
import org.json.JSONException
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.ArrayList
import java.util.Calendar
import java.util.HashMap
import java.util.HashSet
import java.util.UUID

class MainActivity : AppCompatActivity(), NavigationView.OnNavigationItemSelectedListener,
    RemotesFragment.OnRemoteClickListener, RemotesFragment.AddRemoteToNavDrawer, InputDialog.OnPositive {

    companion object {
        private const val TAG = "MainActivity"
        const val MAIN_ACTIVITY_START_LOG = "MAIN_ACTIVITY_START_LOG"
        const val MAIN_ACTIVITY_START_IMPORT = "MAIN_ACTIVITY_START_IMPORT"
        const val MAIN_ACTIVITY_START_EXPORT = "MAIN_ACTIVITY_START_EXPORT"
        private const val READ_REQUEST_CODE = 42 // code when opening rclone config file
        private const val REQUEST_PERMISSION_CODE = 62 // code when requesting permissions
        private const val REQUEST_PERMISSION_CODE_POST_NOTIFICATIONS = 63
        private const val SETTINGS_CODE = 71 // code when coming back from settings
        private const val WRITE_REQUEST_CODE = 81 // code when exporting config
    }

    private val FILE_EXPLORER_FRAGMENT_TAG = "ca.pkay.rcexplorer.MAIN_ACTIVITY_FILE_EXPLORER_TAG"
    private lateinit var navigationView: NavigationView
    private lateinit var drawer: DrawerLayout
    private lateinit var rclone: Rclone
    private var fragment: Fragment? = null
    private lateinit var context: Context
    private var drawerPinnedRemoteIds: HashMap<Int, RemoteItem> = HashMap()
    private var availableDrawerPinnedRemoteId = 0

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
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        val actionbar: ActionBar? = supportActionBar
        if (actionbar != null) {
            actionbar.setDisplayHomeAsUpEnabled(true)
            actionbar.setHomeAsUpIndicator(R.drawable.ic_menu)
        }

        drawer = findViewById(R.id.drawer_layout)
        navigationView = findViewById(R.id.nav_view)
        navigationView.setNavigationItemSelectedListener(this)

        rclone = Rclone(this)

        findViewById<View>(R.id.locked_config_btn).setOnClickListener { askForConfigPassword() }


        val lastVersionCode = sharedPreferences.getInt(getString(R.string.pref_key_version_code), -1)
        val lastVersionName = sharedPreferences.getString(getString(R.string.pref_key_version_name), "")
        val currentVersionCode = BuildConfig.VERSION_CODE / 10 // drop ABI flag digit
        val currentVersionName = BuildConfig.VERSION_NAME

        val upgrading = lastVersionCode < currentVersionCode || lastVersionName != currentVersionName
        lifecycleScope.launch {
            val locked = !upgrading && withContext(Dispatchers.IO) { rclone.isConfigEncrypted() }
            lifecycle.withResumed {
                showInitialContent(savedInstanceState, upgrading, locked, lastVersionCode)
            }
        }
    }

    private fun showInitialContent(savedInstanceState: Bundle?, upgrading: Boolean, locked: Boolean, lastVersionCode: Int) {
        val startIntent = intent
        val bundle = intent.extras
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)
        val currentVersionCode = BuildConfig.VERSION_CODE / 10
        val currentVersionName = BuildConfig.VERSION_NAME
        var refreshShortcuts = false
        var shortcut: String? = null
        if (upgrading) {
            if (lastVersionCode == 9) {
                AppShortcutsHelper.removeAllAppShortcuts(this)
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
            fragment = supportFragmentManager.findFragmentByTag(FILE_EXPLORER_FRAGMENT_TAG)
            val currentFragment = fragment
            if (currentFragment is FileExplorerFragment) {
                val transaction = supportFragmentManager.beginTransaction()
                transaction.replace(R.id.flFragment, currentFragment, FILE_EXPLORER_FRAGMENT_TAG)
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

        //todo: Migrate import and export out of the main activity
        if (MAIN_ACTIVITY_START_IMPORT == startIntent.action) {
            startConfigImportFlow()
        }

        //todo: Migrate import and export out of the main activity
        if (MAIN_ACTIVITY_START_EXPORT == startIntent.action) {
            startConfigExportFlow()
        }

        findViewById<View>(R.id.navAbout).setOnClickListener {
            val aboutIntent = Intent(this, AboutActivity::class.java)
            startActivity(aboutIntent)
        }

        findViewById<View>(R.id.navSettings).setOnClickListener {
            val settingsIntent = Intent(this, SettingsActivity::class.java)
            ActivityHelper.tryStartActivityForResult(this, settingsIntent, SETTINGS_CODE)
        }

        if (!locked) pinRemotesToDrawer(refreshShortcuts, shortcut)
        updatePermissionFragmentVisibility()
        lifecycleScope.launch(Dispatchers.IO) { TriggerService(applicationContext).queueTrigger() }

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

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return if (item.itemId == android.R.id.home && fragment !is FileExplorerFragment) {
            drawer.openDrawer(GravityCompat.START)
            true
        } else {
            super.onOptionsItemSelected(item)
        }
    }

    fun openNavigationDrawer() {
        drawer.openDrawer(GravityCompat.START)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        // result from file picker (for importing config file)
        if (requestCode == READ_REQUEST_CODE && resultCode == Activity.RESULT_OK) {
            if (data != null) {
                val uri = data.data
                CopyConfigFile().execute(uri)
            }
        } else if (requestCode == SETTINGS_CODE && resultCode == Activity.RESULT_OK) {
            val themeChanged = data!!.getBooleanExtra(SettingsActivity.THEME_CHANGED, false)
            if (themeChanged) {
                recreate()
            }
        } else if (requestCode == WRITE_REQUEST_CODE && resultCode == Activity.RESULT_OK) {
            if (data != null) {
                val uri = data.data!!
                try {
                    rclone.exportConfigFile(uri)
                } catch (e: IOException) {
                    FLog.e(TAG, "Could not export config file to %s", e, uri)
                    Toasty.error(
                        this,
                        getString(R.string.error_exporting_config_file),
                        Toast.LENGTH_SHORT,
                        true
                    ).show()
                }
            }
        } else if (requestCode == FileExplorerFragment.STREAMING_INTENT_RESULT) {
            val serveIntent = Intent(this, StreamingService::class.java)
            context.stopService(serveIntent)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        for (i in permissions.indices) {
            if (permissions[i] == Manifest.permission.WRITE_EXTERNAL_STORAGE) {
                // add/remove path aliases, depending on availability
                val refresh = RefreshLocalAliases()
                if (refresh.isRequired()) {
                    refresh.execute()
                }
            }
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

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val drawer = findViewById<DrawerLayout>(R.id.drawer_layout)
        var superOnBackPressed = true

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
                    superOnBackPressed = false
                } else if (currentFragment is TriggerFragment) {
                    startRemotesFragment()
                    superOnBackPressed = false
                }
            }
        }
        if (superOnBackPressed) {
            super.onBackPressed()
        }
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
        when (id) {
            R.id.nav_remotes, R.id.nav_tasks, R.id.nav_trigger, R.id.nav_logs, R.id.nav_permissions ->
                SharedPreferencesUtil.setLastOpenFragment(this, id)
            R.id.nav_import, R.id.nav_export ->
                SharedPreferencesUtil.setLastOpenFragment(this, R.id.nav_remotes)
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
            fragmentManager.beginTransaction().replace(R.id.flFragment, fragmentToStart)
                .commitAllowingStateLoss()
        }
    }

    private var remoteRefresh: Job? = null

    private fun pinRemotesToDrawer(refreshShortcuts: Boolean = false, shortcut: String? = null) {
        remoteRefresh?.cancel()
        remoteRefresh = lifecycleScope.launch {
            val snapshot = withContext(Dispatchers.IO) { RemoteRepository(rclone).refresh() }
            lifecycle.withResumed {
                if (refreshShortcuts) AppShortcutsHelper.populateAppShortcuts(context, snapshot)
                if (shortcut != null) {
                    val item = snapshot.firstOrNull { it.name == shortcut }
                    if (item == null) {
                        Toasty.error(context, getString(R.string.remote_not_found), Toast.LENGTH_SHORT, true).show()
                        finish()
                        return@withResumed
                    }
                    AppShortcutsHelper.reportAppShortcutUsage(context, item.name)
                    startRemote(item, false)
                }
                renderPinnedRemotes(snapshot.sorted())
            }
        }
    }

    private fun renderPinnedRemotes(remoteItems: List<RemoteItem>) {
        val menu = navigationView.menu
        menu.removeItem(1)
        drawerPinnedRemoteIds.clear()
        availableDrawerPinnedRemoteId = 2

        val subMenu: SubMenu = menu.addSubMenu(
            R.id.drawer_pinned_header,
            1,
            Menu.NONE,
            R.string.nav_drawer_pinned_header
        )

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val renamedRemotes = sharedPreferences.getStringSet(
            getString(R.string.pref_key_renamed_remotes), HashSet()
        ) ?: HashSet()
        for (item in remoteItems) {
            if (renamedRemotes.contains(item.name)) {
                val displayName = sharedPreferences.getString(
                    getString(R.string.pref_key_renamed_remote_prefix, item.name), item.name
                )
                item.displayName = displayName ?: item.name
            }
        }
        for (remoteItem in remoteItems) {
            if (remoteItem.isDrawerPinned) {
                val menuItem = subMenu.add(
                    R.id.nav_pinned,
                    availableDrawerPinnedRemoteId,
                    Menu.NONE,
                    remoteItem.displayName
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
            fragmentManager.beginTransaction().replace(R.id.flFragment, remotesFragment)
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
            CopyConfigFile().execute(uri)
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
    override fun onPositive(tag: String?, input: String) {
        DecryptConfig().execute(input)
    }

    fun importConfigFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"

        ActivityHelper.tryStartActivityForResult(this, intent, READ_REQUEST_CODE)
    }

    fun exportConfigFile() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "text/*"
        val date = SimpleDateFormat("yyyy-MM-dd_HHmmss")
        val localTime = date.format(Calendar.getInstance().time)

        intent.putExtra(Intent.EXTRA_TITLE, getString(R.string.app_name) + "-backup-" + localTime + ".zip")
        ActivityHelper.tryStartActivityForResult(this, intent, WRITE_REQUEST_CODE)
    }

    fun requestPermissions() {
        val refreshLocalAliases = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(getString(R.string.pref_key_refresh_local_aliases), true)
        if (refreshLocalAliases) {
            FLog.d(TAG, "Reloading local path aliases")
            val refresh = RefreshLocalAliases()
            if (refresh.isRequired()) {
                refresh.execute()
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

    private fun startRemote(remote: RemoteItem, addToBackStack: Boolean) {
        val explorerFragment = FileExplorerFragment.newInstance(remote)
        fragment = explorerFragment
        val transaction = supportFragmentManager.beginTransaction()
        transaction.replace(R.id.flFragment, explorerFragment, FILE_EXPLORER_FRAGMENT_TAG)
        if (addToBackStack) {
            transaction.addToBackStack(null)
        }
        transaction.commit()

        AppShortcutsHelper.reportAppShortcutUsage(this, remote.name)
        //navigationView.getMenu().getItem(0).setChecked(false);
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

    @SuppressLint("StaticFieldLeak")
    private inner class CopyConfigFile : AsyncTask<Uri?, Void, Boolean>() {

        private val SUCCESS_IMPORT = 0
        private val FAILURE_UNSPECIFIED = 1
        private val FAILURE_RCLONE_CONF_NOT_VALID = 2
        private val FAILURE_ZIP_NO_JSON = 3
        private val FAILURE_ZIP_INVALID_JSON = 4
        private val FAILURE_ZIP_INVALID_CONF = 5
        private val FAILURE_ZIP_MISSING_CONF = 6

        private var statusCode = FAILURE_UNSPECIFIED
        private var loadingDialog: LoadingDialog? = null

        override fun onPreExecute() {
            super.onPreExecute()
            findViewById<View>(R.id.locked_config).visibility = View.GONE
            val dialog = LoadingDialog()
                .setTitle(R.string.copying_rclone_config)
                .setCanCancel(false)
            loadingDialog = dialog
            dialog.show(supportFragmentManager, "loading dialog")
        }

        //todo: Check shared preferences if they will be overridden by the onPostExecute
        //todo: This assumes that zip-files are uncorrupted. That means that if the rclone.conf is valid,
        //todo: but the jsons are not, we import half a configuration package.

        override fun doInBackground(vararg uris: Uri?): Boolean {
            val uri = uris[0]!!
            val resolver: ContentResolver = context.contentResolver
            val mime = resolver.getType(uri)

            if (mime == "application/zip") {
                try {
                    val validRclone = rclone.copyConfigFileFromZip(uri)
                    if (!validRclone) {
                        statusCode = FAILURE_ZIP_INVALID_CONF
                        return false
                    }
                    statusCode = SUCCESS_IMPORT
                } catch (e: Exception) {
                    statusCode = FAILURE_ZIP_MISSING_CONF
                    return false
                }

                try {
                    var json = rclone.readDatabaseJson(uri)
                    Importer.importJson(json, context)
                    json = rclone.readSharedPrefs(uri)
                    SharedPreferencesBackup.importJson(json, context)
                } catch (e: JSONException) {
                    statusCode = FAILURE_ZIP_INVALID_JSON
                    return false
                } catch (e: Exception) {
                    statusCode = FAILURE_ZIP_NO_JSON
                    return false
                }
                return true
            }

            try {
                val validRclone = rclone.copyConfigFile(uri)
                if (validRclone) {
                    statusCode = SUCCESS_IMPORT
                    return true
                }
                statusCode = FAILURE_RCLONE_CONF_NOT_VALID
                return false
            } catch (e: IOException) {
                statusCode = FAILURE_RCLONE_CONF_NOT_VALID
                return false
            }
        }

        override fun onPostExecute(success: Boolean) {
            super.onPostExecute(success)
            Dialogs.dismissSilently(loadingDialog)

            var errorMessage = getString(R.string.copying_rclone_config_fail)
            if (!success) {
                when (statusCode) {
                    FAILURE_RCLONE_CONF_NOT_VALID, FAILURE_ZIP_INVALID_CONF ->
                        errorMessage = getString(R.string.import_configuration_fail_rclone)
                    FAILURE_ZIP_MISSING_CONF ->
                        errorMessage = getString(R.string.import_configuration_fail_zip_conf_missing)
                    FAILURE_ZIP_NO_JSON, FAILURE_ZIP_INVALID_JSON ->
                        errorMessage = getString(R.string.import_configuration_fail_zip_json_missing)
                }
                Toasty.error(context, errorMessage, Toast.LENGTH_LONG, true).show()
                return
            }

            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
            if (sharedPreferences.getBoolean(getString(R.string.pref_key_enable_saf), false)) {
                RemoteConfigHelper.enableSaf(context)
            }

            val editor = sharedPreferences.edit()
            editor.remove(getString(R.string.shared_preferences_pinned_remotes))
            editor.remove(getString(R.string.shared_preferences_drawer_pinned_remotes))
            editor.remove(getString(R.string.shared_preferences_hidden_remotes))
            editor.remove(getString(R.string.pref_key_accessible_storage_locations))
            editor.apply()

            lifecycleScope.launch {
                val locked = withContext(Dispatchers.IO) { rclone.isConfigEncrypted() }
                lifecycle.withResumed {
                    if (locked) {
                        remoteRefresh?.cancel()
                        renderPinnedRemotes(emptyList())
                        askForConfigPassword()
                    } else {
                        AppShortcutsHelper.removeAllAppShortcuts(context)
                        pinRemotesToDrawer(refreshShortcuts = true)
                        startRemotesFragment()
                    }
                }
            }
        }
    }

    private inner class RefreshLocalAliases : AsyncTask<Void, Void, Boolean>() {

        private val EMULATED = "5d44cd8d-397c-4107-b79b-17f2b6a071e8"

        private var loadingDialog: LoadingDialog? = null

        private fun isPermissable(file: File): Boolean {
            return if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                Environment.isExternalStorageLegacy(file)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager(file)
            } else {
                true
            }
        }

        fun isRequired(): Boolean {
            var externalVolumes: Array<String>? = null
            var persisted = PreferenceManager.getDefaultSharedPreferences(context)
                .getString(getString(R.string.pref_key_accessible_storage_locations), null)
            if (null != persisted) {
                externalVolumes = persisted.split("|").toTypedArray()
            }
            val current = context.getExternalFilesDirs(null)
                .filterNotNull()
                .map { getRootOrSelf(it) }
                .filter { isPermissable(it) }
                .map { it.absolutePath }
                .toTypedArray()

            if (externalVolumes.contentDeepEquals(current)) {
                FLog.d(TAG, "Storage volumes not changed, no refresh required")
                return false
            } else {
                FLog.d(TAG, "Storage volumnes changed, refresh required")
                externalVolumes = current
                persisted = TextUtils.join("|", current)
                PreferenceManager.getDefaultSharedPreferences(context).edit()
                    .putString(getString(R.string.pref_key_accessible_storage_locations), persisted)
                    .apply()
                return true
            }
        }

        override fun onPreExecute() {
            super.onPreExecute()
            if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) {
                FLog.w(TAG, "Invalid state, stopping drive refresh")
                cancel(true)
                return
            }
            val v = findViewById<View>(R.id.locked_config)
            if (v != null) {
                v.visibility = View.GONE
            }
            val dialog = LoadingDialog()
                .setTitle(R.string.refreshing_local_alias_remotes)
                .setCanCancel(false)
            loadingDialog = dialog
            dialog.show(supportFragmentManager, "loading dialog")
        }

        override fun doInBackground(vararg aVoid: Void?): Boolean? {
            if (isCancelled) {
                return null
            }
            val pref = PreferenceManager.getDefaultSharedPreferences(context)
            val generated = pref.getStringSet(
                getString(R.string.pref_key_local_alias_remotes), HashSet()
            ) ?: HashSet()
            val renamed = pref.getStringSet(
                getString(R.string.pref_key_renamed_remotes), HashSet()
            ) ?: HashSet()
            val editor = pref.edit()
            for (remote in generated) {
                rclone.deleteRemote(remote)
                renamed.remove(remote)
                editor.remove(getString(R.string.pref_key_renamed_remote_prefix, remote))
            }
            editor.putStringSet(getString(R.string.pref_key_renamed_remotes), renamed)
            editor.apply()
            val dirs = context.getExternalFilesDirs(null)
            for (file in dirs) {
                // May be null if the path is currently not available
                if (null == file) {
                    continue
                }
                if (file.path.contains(BuildConfig.APPLICATION_ID)) {
                    try {
                        val root = getVolumeRoot(file)
                        if (root.canRead()) {
                            addLocalRemote(root)
                        } else if (file.canRead()) {
                            addLocalRemote(file)
                        }
                    } catch (e: NullPointerException) {
                        // ignored, this is not a valid file
                        FLog.w(TAG, "doInBackground: could not read file", e)
                    } catch (e: IOException) {
                        // ignored, this is not a valid file
                        FLog.w(TAG, "doInBackground: could not read file", e)
                    }
                }
            }
            return null
        }

        private fun getRootOrSelf(file: File): File {
            val root = getVolumeRoot(file)
            return if (root.canRead()) {
                root
            } else {
                file
            }
        }

        private fun getVolumeRoot(file: File): File {
            val path = file.absolutePath
            var levelsUp = 0
            var index = path.length
            while (levelsUp++ <= 3) {
                index = path.lastIndexOf('/', index - 1)
            }
            return File(path.substring(0, index))
        }

        private fun addLocalRemote(root: File) {
            val pref = PreferenceManager.getDefaultSharedPreferences(context)
            var name = root.canonicalPath
            var id = UUID.randomUUID().toString()
            try {
                if (Environment.isExternalStorageEmulated(root)) {
                    id = EMULATED
                }
            } catch (e: IllegalArgumentException) {
                FLog.e(TAG, "RefreshLocalAliases/addLocalRemote: %s is not a valid path", e, name)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val storageManager = getSystemService(Context.STORAGE_SERVICE) as StorageManager
                val storageVolume: StorageVolume? = storageManager.getStorageVolume(root)
                if (null != storageVolume) {
                    name = storageVolume.getDescription(context) ?: name
                    val uuid = storageVolume.getUuid()
                    if (null != uuid) {
                        id = uuid
                    }
                }
            }

            val path = root.absolutePath
            val options = ArrayList<String>()
            options.add(id)
            options.add("alias")
            options.add("remote")
            options.add(path)
            FLog.d(TAG, "Adding local remote [%s] remote = %s", id, path)
            val process = rclone.configCreate(options) ?: return
            try {
                process.waitFor()
                if (process.exitValue() != 0) {
                    FLog.w(TAG, "addLocalRemote: process error")
                    return
                }
            } catch (e: InterruptedException) {
                FLog.e(TAG, "addLocalRemote: process error", e)
                return
            }
            val renamedRemotes = pref.getStringSet(
                getString(R.string.pref_key_renamed_remotes), HashSet()
            ) ?: HashSet()
            val pinnedRemotes = pref.getStringSet(
                getString(R.string.shared_preferences_drawer_pinned_remotes), HashSet()
            ) ?: HashSet()
            val generatedRemotes = pref.getStringSet(
                getString(R.string.pref_key_local_alias_remotes), HashSet()
            ) ?: HashSet()
            renamedRemotes.add(id)
            pinnedRemotes.add(id)
            generatedRemotes.add(id)
            pref.edit()
                .putStringSet(getString(R.string.pref_key_renamed_remotes), renamedRemotes)
                .putString(getString(R.string.pref_key_renamed_remote_prefix, id), name)
                .putStringSet(getString(R.string.shared_preferences_drawer_pinned_remotes), pinnedRemotes)
                .putStringSet(getString(R.string.pref_key_local_alias_remotes), generatedRemotes)
                .apply()
        }

        override fun onPostExecute(success: Boolean?) {
            super.onPostExecute(success)
            Dialogs.dismissSilently(loadingDialog)
            AppShortcutsHelper.removeAllAppShortcuts(context)
            pinRemotesToDrawer(refreshShortcuts = true)

            if (fragment is RemotesFragment) {
                startRemotesFragment()
            }
        }
    }

    @SuppressLint("StaticFieldLeak")
    private inner class DecryptConfig : AsyncTask<String, Void, Boolean>() {

        private var loadingDialog: LoadingDialog? = null

        override fun onPreExecute() {
            super.onPreExecute()
            val dialog = LoadingDialog()
                .setTitle(R.string.working)
                .setCanCancel(false)
            loadingDialog = dialog
            dialog.show(supportFragmentManager, "loading dialog")
        }

        override fun doInBackground(vararg strings: String): Boolean {
            return rclone.decryptConfig(strings[0])
        }

        override fun onPostExecute(success: Boolean) {
            super.onPostExecute(success)
            Dialogs.dismissSilently(loadingDialog)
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
