package ca.pkay.rcloneexplorer.Activities

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.onboarding.OnboardingViewModel
import ca.pkay.rcloneexplorer.util.PermissionManager
import com.github.appintro.AppIntro2
import de.felixnuesse.extract.onboarding.IdentifiableAppIntroFragment
import de.felixnuesse.extract.onboarding.IdentifiableSwitchAppIntroFragment
import de.felixnuesse.extract.onboarding.SlideLeaveInterface
import de.felixnuesse.extract.onboarding.SlideSwitchCallback
import de.felixnuesse.extract.updates.UpdateChecker
import kotlinx.coroutines.launch

class OnboardingActivity :
    AppIntro2(),
    SlideLeaveInterface,
    SlideSwitchCallback {
    companion object {
        private const val INTRO_V1_12_0_COMPLETED = "intro_v1_12_0_completed"
        private const val INTRO_V2_5_2_COMPLETED = "intro_v2_5_2_completed"

        // please add all intro versions to onDonePressed.
        private const val LATEST_INTRO = INTRO_V2_5_2_COMPLETED

        private const val SLIDE_ID_WELCOME = "SLIDE_ID_WELCOME"
        private const val SLIDE_ID_COMMUNITY = "SLIDE_ID_COMMUNITY"
        private const val SLIDE_ID_PERMCHANGE = "SLIDE_ID_PERMCHANGE"
        private const val SLIDE_ID_STORAGE = "SLIDE_ID_STORAGE"
        private const val SLIDE_ID_NOTIFICATIONS = "SLIDE_ID_NOTIFICATIONS"
        private const val SLIDE_ID_BATTERY_OPTIMIZATION = "SLIDE_ID_BATTERY_OPTIMIZATION"
        private const val SLIDE_ID_SUCCESS = "SLIDE_ID_SUCCESS"
        private const val SLIDE_ID_UPDATECHECK = "SLIDE_ID_UPDATECHECK"

        fun completedIntro(context: Context): Boolean {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            // if it is a managed installation, dont show the intro screen for updates.
            return prefs.getBoolean(LATEST_INTRO, UpdateChecker(context).isManagedInstallation())
        }
    }

    private var permissionsManager = PermissionManager(this)
    private lateinit var preferences: SharedPreferences
    private var onboardingFinished = false
    private val onboardingViewModel: OnboardingViewModel by viewModels {
        OnboardingViewModel.factory(application.appContainer.settingsStore)
    }

    private val allFilesLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) {}

    private val storagePermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) {}

    private var color = R.color.intro_color1

    override fun onResume() {
        enableEdgeToEdge()
        super.onResume()
        setImmersiveMode()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setImmersiveMode()
        showStatusBar(true)

        preferences = PreferenceManager.getDefaultSharedPreferences(this)
        isWizardMode = true
        isColorTransitionsEnabled = true

        // dont allow the intro to be bypassed
        isSystemBackButtonLocked = true

        val v1Completed = preferences.getBoolean(INTRO_V1_12_0_COMPLETED, false)
        val v2Completed = preferences.getBoolean(INTRO_V2_5_2_COMPLETED, false)
        var updatesAlreadyEnabled =
            preferences.getBoolean(getString(R.string.pref_key_app_updates), false)
        // fix Opt-In updatecheck in 2.5.1
        // i forcefully reset the appupdate check, so that it will be off, going forward.
        // later we ask for permission again.

        if (v1Completed && !v2Completed) {
            // only if the app has been set up, and before v2.5.2.
            updatesAlreadyEnabled = false
            onboardingViewModel.setAppUpdates(false)
        }

        if (!v1Completed) {
            addSlide(
                IdentifiableAppIntroFragment.createInstance(
                    title = getString(R.string.intro_welcome_title),
                    description = getString(R.string.intro_welcome_description),
                    imageDrawable = R.drawable.undraw_hello,
                    backgroundColorRes = color,
                    id = SLIDE_ID_WELCOME,
                    callback = this,
                ),
            )
            switchColor()
            addSlide(
                IdentifiableAppIntroFragment.createInstance(
                    title = getString(R.string.intro_community_title),
                    description = getString(R.string.intro_community_description),
                    imageDrawable = R.drawable.undraw_the_world_is_mine,
                    backgroundColorRes = color,
                    id = SLIDE_ID_COMMUNITY,
                    callback = this,
                ),
            )
            switchColor()
        } else {
            addSlide(
                IdentifiableAppIntroFragment.createInstance(
                    title = getString(R.string.intro_permission_changed_title),
                    description = getString(R.string.intro_permission_changed_description),
                    imageDrawable = R.drawable.undraw_completion,
                    backgroundColorRes = color,
                    id = SLIDE_ID_PERMCHANGE,
                    callback = this,
                ),
            )
            switchColor()
        }

        if (!permissionsManager.grantedStorage()) {
            addSlide(
                IdentifiableAppIntroFragment.createInstance(
                    title = getString(R.string.intro_storage_title),
                    description = getString(R.string.intro_storage_description),
                    imageDrawable = R.drawable.ic_intro_storage,
                    backgroundColorRes = color,
                    id = SLIDE_ID_STORAGE,
                    callback = this,
                ),
            )
            switchColor()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!permissionsManager.grantedNotifications()) {
                addSlide(
                    IdentifiableAppIntroFragment.createInstance(
                        title = getString(R.string.intro_notifications_title),
                        description = getString(R.string.intro_notifications_description),
                        imageDrawable = R.drawable.undraw_post_online,
                        backgroundColorRes = color,
                        id = SLIDE_ID_NOTIFICATIONS,
                        callback = this,
                    ),
                )
                switchColor()
            }
        }

        if (!permissionsManager.grantedBatteryOptimizationExemption()) {
            addSlide(
                IdentifiableAppIntroFragment.createInstance(
                    title = getString(R.string.intro_battery_optimizations_title),
                    description = getString(R.string.intro_battery_optimizations_description),
                    imageDrawable = R.drawable.undraw_electricity,
                    backgroundColorRes = color,
                    id = SLIDE_ID_BATTERY_OPTIMIZATION,
                    callback = this,
                ),
            )
            switchColor()
        }

        if (
            !UpdateChecker(this.applicationContext).isManagedInstallation() &&
            !updatesAlreadyEnabled
        ) {
            addSlide(
                IdentifiableSwitchAppIntroFragment.createInstance(
                    title = getString(R.string.intro_update_checks_title),
                    description = getString(R.string.intro_update_checks_description),
                    imageDrawable = R.drawable.undraw_update,
                    backgroundColorRes = color,
                    id = SLIDE_ID_UPDATECHECK,
                    callback = this,
                    switchCallback = this,
                ),
            )
            switchColor()
        }

        addSlide(
            IdentifiableAppIntroFragment.createInstance(
                title = getString(R.string.intro_success),
                description = getString(R.string.intro_successful_setup),
                imageDrawable = R.drawable.undraw_sync,
                backgroundColorRes = color,
                id = SLIDE_ID_SUCCESS,
                callback = this,
            ),
        )
        switchColor()
    }

    override fun onDonePressed(currentFragment: Fragment?) {
        if (onboardingFinished) {
            return
        }
        onboardingFinished = true
        lifecycleScope.launch {
            onboardingViewModel.awaitPendingWrite()
            completeOnboarding()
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

    private var optimizationRequested = false
    private var notificationsRequested = false

    override fun allowSlideLeave(id: String): Boolean =
        when (id) {
            SLIDE_ID_BATTERY_OPTIMIZATION -> optimizationRequested
            SLIDE_ID_NOTIFICATIONS -> notificationsRequested
            SLIDE_ID_STORAGE -> permissionsManager.grantedStorage()
            else -> true
        }

    @SuppressLint("InlinedApi") // If the permission is not reqired, notificationPermission is null anyway.
    override fun onSlideLeavePrevented(id: String) {
        when (id) {
            SLIDE_ID_STORAGE -> {
                permissionsManager.requestStorage(allFilesLauncher, storagePermissionLauncher)
            }

            SLIDE_ID_BATTERY_OPTIMIZATION -> {
                permissionsManager.requestBatteryOptimizationException()
                optimizationRequested = true
            }

            SLIDE_ID_NOTIFICATIONS -> {
                notificationPermission?.launch(Manifest.permission.POST_NOTIFICATIONS)
                notificationsRequested = true
            }

            else -> {}
        }
    }

    private var notificationPermission =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionsManager.registerInitialRequestNotificationPermission(this)
        } else {
            null
        }

    private fun switchColor() {
        if (color == R.color.intro_color1) {
            color = R.color.intro_color2
        } else {
            color = R.color.intro_color1
        }
    }

    override fun switchChanged(
        id: String,
        isChecked: Boolean,
    ) {
        when (id) {
            SLIDE_ID_UPDATECHECK -> {
                onboardingViewModel.setAppUpdates(isChecked)
            }

            else -> {}
        }
    }
}
