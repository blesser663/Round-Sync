package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.ProviderListFragment.Companion.newProviderListConfig
import ca.pkay.rcloneexplorer.RemoteConfig.ProviderListFragment.ProviderSelectedListener
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.rclone.Provider
import ca.pkay.rcloneexplorer.rclone.RcloneConfigReadException
import ca.pkay.rcloneexplorer.shell.applyShellContentInsetsWithIme
import ca.pkay.rcloneexplorer.ui.HostSearchState
import ca.pkay.rcloneexplorer.ui.HostTopAppBar
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONException

class RemoteConfig :
    AppCompatActivity(),
    ProviderSelectedListener {
    private val outstateTitle = "ca.pkay.rcexplorer.remoteConfig.TITLE"
    private val outstateSearchVisible = "ca.pkay.rcexplorer.remoteConfig.SEARCH_VISIBLE"
    private val outstateSearchQuery = "ca.pkay.rcexplorer.remoteConfig.SEARCH_QUERY"
    private var mFragment: Fragment? = null
    private var hostTitle by mutableStateOf("")
    private var searchVisible by mutableStateOf(false)
    private var searchQuery by mutableStateOf("")
    private var searchFocusRequest by mutableStateOf(0)
    private var applyRestoredQueryOnStart = false

    companion object {
        private const val TAG = "RemoteConfig"
        const val CONFIG_EDIT_CODE = 139
        const val CONFIG_EDIT_TARGET = "CONFIG_EDIT_TARGET"
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyTheme()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hostTitle = title?.toString().orEmpty()
        searchVisible = savedInstanceState?.getBoolean(outstateSearchVisible) ?: false
        searchQuery =
            if (searchVisible) {
                savedInstanceState?.getString(outstateSearchQuery).orEmpty()
            } else {
                ""
            }
        searchFocusRequest = if (searchVisible) 1 else 0
        applyRestoredQueryOnStart = searchVisible && searchQuery.isNotEmpty()

        setContentView(createContentView())
        applyShellContentInsetsWithIme(findViewById(R.id.flFragment))
        onBackPressedDispatcher.addCallback(this, backCallback)

        val shouldEdit = intent.getStringExtra(CONFIG_EDIT_TARGET)
        val fragmentTransaction = supportFragmentManager.beginTransaction()
        if (savedInstanceState != null) {
            mFragment =
                supportFragmentManager.findFragmentById(R.id.flFragment)
                    ?: supportFragmentManager.findFragmentByTag("new config")
            if (mFragment !is DynamicRemoteConfigFragment && !shouldEdit.isNullOrEmpty()) {
                // The edit config load was cancelled before the config fragment was committed.
                mFragment = newProviderListConfig()
                fragmentTransaction.replace(R.id.flFragment, getCurrentFragment(), "config list")
                fragmentTransaction.commit()
                restoreTitle(savedInstanceState)
                loadEditConfig(shouldEdit)
                return
            }
            if (mFragment == null) {
                fragmentTransaction.replace(R.id.flFragment, getCurrentFragment(), "new config")
                fragmentTransaction.commit()
            }
            restoreTitle(savedInstanceState)
            return
        }

        mFragment = newProviderListConfig()
        fragmentTransaction.replace(R.id.flFragment, getCurrentFragment(), "config list")
        fragmentTransaction.commit()
        if (!shouldEdit.isNullOrEmpty()) {
            loadEditConfig(shouldEdit)
        }
    }

    override fun onStart() {
        super.onStart()
        if (applyRestoredQueryOnStart) {
            applyRestoredQueryOnStart = false
            applySearchQuery(searchQuery)
        }
    }

    private fun createContentView(): LinearLayout {
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
            }
        val topBar =
            ComposeView(this).apply {
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    RoundSyncHostTheme(
                        darkTheme = ActivityHelper.isDarkTheme(this@RemoteConfig),
                    ) {
                        HostTopAppBar(
                            title = hostTitle,
                            onBack = { onBackPressedDispatcher.onBackPressed() },
                            search =
                                HostSearchState(
                                    visible = searchVisible,
                                    query = searchQuery,
                                    onQueryChange = ::onSearchQueryChanged,
                                    onButtonClick = { toggleSearch(true) },
                                    onClearClick = ::onSearchClearClick,
                                    focusRequest = searchFocusRequest,
                                ),
                        )
                    }
                }
            }
        val fragmentContainer =
            FrameLayout(this).apply {
                id = R.id.flFragment
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        0,
                        1f,
                    )
            }
        root.addView(topBar)
        root.addView(fragmentContainer)
        return root
    }

    private fun restoreTitle(savedInstanceState: Bundle) {
        savedInstanceState.getString(outstateTitle)?.let { title ->
            if (title.isNotEmpty()) {
                setTitle(title)
            }
        }
    }

    private fun loadEditConfig(remoteName: String) {
        val rclone = appContainer.rclone
        lifecycleScope.launch {
            val config =
                try {
                    loadRemoteConfigForEdit(rclone, remoteName)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: RcloneConfigReadException) {
                    Toasty
                        .error(
                            this@RemoteConfig,
                            getString(R.string.error_getting_config),
                            Toast.LENGTH_SHORT,
                            true,
                        ).show()
                    return@launch
                }
            if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) {
                return@launch
            }
            val provider = loadProviderForConfig(rclone, config["type"]) ?: return@launch
            if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) {
                return@launch
            }
            mFragment = DynamicRemoteConfigFragment(provider.name, config)
            startConfig(provider)
        }
    }

    private suspend fun loadProviderForConfig(
        rclone: Rclone,
        providerType: String?,
    ): Provider? {
        val provider =
            try {
                val result = rclone.loadProviders()
                if (result.notifyUser) {
                    showProviderToast(R.string.error_getting_remotes)
                }
                result.providers.firstOrNull { it.name == providerType }
            } catch (e: JSONException) {
                Log.e(TAG, "Unable to parse cached providers", e)
                null
            }
        if (provider == null) {
            showProviderToast(R.string.error_getting_config)
        }
        return provider
    }

    private fun showProviderToast(messageRes: Int) {
        Toasty
            .error(
                this,
                getString(messageRes),
                Toast.LENGTH_SHORT,
                true,
            ).show()
    }

    private fun toggleSearch(show: Boolean) {
        if (show) {
            searchFocusRequest += 1
            searchVisible = true
        } else {
            val queryWasActive = searchQuery.isNotEmpty()
            searchVisible = false
            if (queryWasActive) {
                clearSearchQuery()
            }
        }
    }

    private fun clearSearchQuery() {
        if (searchQuery.isNotEmpty()) {
            searchQuery = ""
            applySearchQuery("")
        }
    }

    private fun resetSearchState() {
        searchVisible = false
        searchQuery = ""
    }

    private fun onSearchQueryChanged(query: String) {
        searchQuery = query
        applySearchQuery(query)
    }

    private fun applySearchQuery(query: String) {
        when (val fragment = currentContentFragment()) {
            is ProviderListFragment -> {
                fragment.setSearchterm(query)
            }

            is DynamicRemoteConfigFragment -> {
                fragment.setSearchterm(query)
            }
        }
    }

    private fun onSearchClearClick() {
        if (searchQuery.isNotEmpty()) {
            clearSearchQuery()
        } else {
            toggleSearch(false)
        }
    }

    private fun currentContentFragment(): Fragment? =
        mFragment ?: supportFragmentManager.findFragmentById(R.id.flFragment)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (hostTitle.isNotEmpty()) {
            outState.putString(outstateTitle, hostTitle)
        }
        outState.putBoolean(outstateSearchVisible, searchVisible)
        if (searchVisible) {
            outState.putString(outstateSearchQuery, searchQuery)
        }
    }

    override fun setTitle(title: CharSequence?) {
        super.setTitle(title)
        hostTitle = title?.toString().orEmpty()
    }

    override fun setTitle(titleRes: Int) {
        super.setTitle(titleRes)
        hostTitle = getString(titleRes)
    }

    override fun onSupportNavigateUp(): Boolean {
        handleBackAction()
        return true
    }

    private val backCallback =
        object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackAction()
            }
        }

    private fun handleBackAction() {
        if (searchVisible) {
            toggleSearch(false)
            return
        }

        if (mFragment is ProviderListFragment) {
            finish()
        } else if (mFragment is DynamicRemoteConfigFragment) {
            if ((mFragment as DynamicRemoteConfigFragment).isEditConfig()) {
                finish()
            } else {
                startProviderlist(hostTitle)
            }
        } else {
            startProviderlist()
        }
    }

    override fun onProviderSelected(provider: Provider) {
        if (provider == null) {
            Toasty
                .error(this, getString(R.string.nothing_selected), Toast.LENGTH_SHORT, true)
                .show()
            return
        }
        toggleSearch(false)
        mFragment = DynamicRemoteConfigFragment(provider.name)
        startConfig(provider)
    }

    private fun applyTheme() {
        ActivityHelper.applyTheme(this)
    }

    private fun startConfig(provider: Provider) {
        resetSearchState()
        val transaction = supportFragmentManager.beginTransaction()
        transaction.replace(R.id.flFragment, getCurrentFragment(), "new config")
        transaction.commit()
        setTitle(provider.getNameCapitalized())
    }

    private fun startProviderlist() {
        startProviderlist(null)
    }

    private fun startProviderlist(preselection: String?) {
        resetSearchState()
        mFragment = newProviderListConfig(preselection)
        val fragmentTransaction = supportFragmentManager.beginTransaction()
        fragmentTransaction.replace(R.id.flFragment, getCurrentFragment(), "config list")
        fragmentTransaction.commit()
        setTitle(R.string.title_activity_remote_config)
    }

    /**
     * This defauls to the provider list
     */
    private fun getCurrentFragment(): Fragment {
        if (mFragment == null) {
            return newProviderListConfig()
        }
        return mFragment!!
    }
}
