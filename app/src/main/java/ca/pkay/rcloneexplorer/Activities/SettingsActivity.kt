package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowCompat
import androidx.fragment.app.Fragment
import ca.pkay.rcloneexplorer.Fragments.PermissionFragment
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.Settings.FileAccessSettingsFragment
import ca.pkay.rcloneexplorer.Settings.GeneralPreferencesFragment
import ca.pkay.rcloneexplorer.Settings.LogPreferencesFragment
import ca.pkay.rcloneexplorer.Settings.NotificationPreferencesFragment
import ca.pkay.rcloneexplorer.Settings.SettingsFragment
import ca.pkay.rcloneexplorer.Settings.ThemingPreferencesFragment
import ca.pkay.rcloneexplorer.shell.applyShellContentInsetsWithIme
import ca.pkay.rcloneexplorer.ui.HostTopAppBar
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper

class SettingsActivity :
    AppCompatActivity(),
    SettingsFragment.OnSettingCategorySelectedListener,
    SettingsFragment.OnSettingNavigationListener {
    companion object {
        const val THEME_CHANGED = "ca.pkay.rcexplorer.SettingsActivity.THEME_CHANGED"
        private const val SAVED_THEME_CHANGE = "ca.pkay.rcexplorer.SettingsActivity.OUTSTATE_THEME_CHANGED"
    }

    private var themeHasChanged = false
    private var hostTitle by mutableStateOf("")

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hostTitle = title?.toString().orEmpty()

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
                        darkTheme = ActivityHelper.isDarkTheme(this@SettingsActivity),
                    ) {
                        HostTopAppBar(
                            title = hostTitle,
                            onBack = { onBackPressedDispatcher.onBackPressed() },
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
        setContentView(root)
        applyShellContentInsetsWithIme(fragmentContainer)

        // FragmentManager restores both the selected category and its back stack.
        if (savedInstanceState == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.flFragment, SettingsFragment())
                .commit()
        }
        themeHasChanged = savedInstanceState?.getBoolean(SAVED_THEME_CHANGE) ?: false
        setResult(RESULT_OK, Intent().putExtra(THEME_CHANGED, themeHasChanged))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(SAVED_THEME_CHANGE, themeHasChanged)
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
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    override fun onSettingCategoryClicked(category: Int) {
        val screen =
            when (category) {
                SettingsFragment.GENERAL_SETTINGS -> GeneralPreferencesFragment()
                SettingsFragment.FILE_ACCESS_SETTINGS -> FileAccessSettingsFragment.newInstance()
                SettingsFragment.LOOK_AND_FEEL_SETTINGS -> ThemingPreferencesFragment()
                SettingsFragment.LOGGING_SETTINGS -> LogPreferencesFragment()
                SettingsFragment.NOTIFICATION_SETTINGS -> NotificationPreferencesFragment()
                else -> return
            }
        openScreen(screen)
    }

    override fun onSystemAccessClicked() {
        setTitle(R.string.wave10_settings_system_access)
        openScreen(
            PermissionFragment.newInstance(
                navigateOnAllGranted = false,
                titleRes = R.string.wave10_settings_system_access,
            ),
        )
    }

    override fun onAboutClicked() {
        startActivity(Intent(this, AboutActivity::class.java))
    }

    private fun openScreen(screen: Fragment) {
        supportFragmentManager
            .beginTransaction()
            .replace(R.id.flFragment, screen)
            .addToBackStack(null)
            .commit()
    }
}
