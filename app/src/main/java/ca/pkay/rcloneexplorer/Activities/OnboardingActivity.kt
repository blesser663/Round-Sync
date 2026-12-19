package ca.pkay.rcloneexplorer.Activities

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Window
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.onboarding.OnboardingAction
import ca.pkay.rcloneexplorer.onboarding.OnboardingSavedState
import ca.pkay.rcloneexplorer.onboarding.OnboardingScreen
import ca.pkay.rcloneexplorer.onboarding.OnboardingStartupInput
import ca.pkay.rcloneexplorer.onboarding.OnboardingViewModel
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.PermissionManager
import de.felixnuesse.extract.updates.UpdateChecker
import kotlinx.coroutines.launch

class OnboardingActivity : AppCompatActivity() {
    companion object {
        private const val INTRO_V1_12_0_COMPLETED = "intro_v1_12_0_completed"
        private const val INTRO_V2_5_2_COMPLETED = "intro_v2_5_2_completed"

        // please add all intro versions to completeOnboarding.
        private const val LATEST_INTRO = INTRO_V2_5_2_COMPLETED

        fun completedIntro(context: Context): Boolean {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            // if it is a managed installation, dont show the intro screen for updates.
            return prefs.getBoolean(LATEST_INTRO, UpdateChecker(context).isManagedInstallation())
        }
    }

    private val permissionsManager = PermissionManager(this)
    private val onboardingViewModel: OnboardingViewModel by viewModels {
        OnboardingViewModel.factory(application.appContainer.settingsStore)
    }

    private val allFilesLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) {
            permissionRequestInFlight = false
        }

    private val storagePermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) {
            permissionRequestInFlight = false
        }

    private val notificationPermission =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) {
                permissionRequestInFlight = false
            }
        } else {
            null
        }

    private var permissionRequestInFlight = false
    private var completionDispatched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }

        onboardingViewModel.initialize(
            input = buildStartupInput(),
            savedState = OnboardingSavedState.readFrom(savedInstanceState),
        )
        lockSystemBack()

        val content =
            ComposeView(this).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    val state by onboardingViewModel.state.collectAsState()
                    val darkTheme = ActivityHelper.isDarkTheme(this@OnboardingActivity)
                    SideEffect {
                        applySystemBarAppearance(window, darkTheme)
                    }
                    RoundSyncHostTheme(darkTheme = darkTheme) {
                        OnboardingScreen(
                            state = state,
                            onBack = { onboardingViewModel.goBack() },
                            onNext = ::handlePrimaryAction,
                            onAppUpdatesChange = onboardingViewModel::setAppUpdates,
                            onRetryAppUpdates = onboardingViewModel::retryAppUpdates,
                            onKeepSavedAppUpdates = onboardingViewModel::keepSavedAppUpdates,
                        )
                    }
                }
            }
        setContentView(content)

        if (onboardingViewModel.state.value.finishRequested) {
            finishAfterPendingWrites()
        }
    }

    override fun onResume() {
        enableEdgeToEdge()
        permissionRequestInFlight = false
        super.onResume()
        applyImmersiveSystemBars()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        onboardingViewModel.savedState().writeTo(outState)
    }

    private fun lockSystemBack() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    // The onboarding flow must not be bypassed with the system back button.
                }
            },
        )
    }

    private fun buildStartupInput(): OnboardingStartupInput {
        val preferences = PreferenceManager.getDefaultSharedPreferences(this)
        return OnboardingStartupInput(
            v1Completed = preferences.getBoolean(INTRO_V1_12_0_COMPLETED, false),
            v2Completed = preferences.getBoolean(INTRO_V2_5_2_COMPLETED, false),
            updatesAlreadyEnabled =
                application.appContainer.settingsStore
                    .current()
                    .appUpdates,
            storageGranted = permissionsManager.grantedStorage(),
            notificationsGranted = permissionsManager.grantedNotifications(),
            batteryOptimizationsExempt = permissionsManager.grantedBatteryOptimizationExemption(),
            notificationsSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
            managedInstallation = UpdateChecker(applicationContext).isManagedInstallation(),
        )
    }

    private fun handlePrimaryAction() {
        val action =
            onboardingViewModel.onPrimaryAction(
                storageGranted = permissionsManager.grantedStorage(),
            )
        when (action) {
            OnboardingAction.Advance,
            OnboardingAction.None,
            -> {
                Unit
            }

            OnboardingAction.RequestStorage -> {
                requestPermissionOnce {
                    permissionsManager.requestStorage(
                        allFilesLauncher,
                        storagePermissionLauncher,
                    )
                }
            }

            OnboardingAction.RequestNotifications -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    requestPermissionOnce {
                        notificationPermission?.launch(Manifest.permission.POST_NOTIFICATIONS)
                        true
                    }
                }
            }

            OnboardingAction.RequestBatteryOptimization -> {
                requestPermissionOnce {
                    permissionsManager.requestBatteryOptimizationException()
                    true
                }
            }

            OnboardingAction.Finish -> {
                finishAfterPendingWrites()
            }
        }
    }

    private fun requestPermissionOnce(request: () -> Boolean) {
        if (permissionRequestInFlight) return
        permissionRequestInFlight = true
        if (!request()) {
            permissionRequestInFlight = false
        }
    }

    private fun finishAfterPendingWrites() {
        if (completionDispatched) return
        completionDispatched = true
        lifecycleScope.launch {
            if (onboardingViewModel.awaitPendingWrite()) {
                completeOnboarding()
            } else {
                completionDispatched = false
            }
        }
    }

    private fun completeOnboarding() {
        PreferenceManager
            .getDefaultSharedPreferences(this)
            .edit()
            .putBoolean(INTRO_V1_12_0_COMPLETED, true)
            .putBoolean(INTRO_V2_5_2_COMPLETED, true)
            .apply()
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun applyImmersiveSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}

private fun applySystemBarAppearance(
    window: Window,
    darkTheme: Boolean,
) {
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    controller.isAppearanceLightStatusBars = !darkTheme
    controller.isAppearanceLightNavigationBars = !darkTheme
}
