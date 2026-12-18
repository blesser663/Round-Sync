package ca.pkay.rcloneexplorer.onboarding

import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import ca.pkay.rcloneexplorer.R

internal enum class OnboardingSlideId {
    WELCOME,
    COMMUNITY,
    PERMISSION_CHANGED,
    STORAGE,
    NOTIFICATIONS,
    BATTERY_OPTIMIZATION,
    UPDATE_CHECK,
    SUCCESS,
}

internal data class OnboardingSlide(
    val id: OnboardingSlideId,
    @StringRes val titleRes: Int,
    @StringRes val descriptionRes: Int,
    @DrawableRes val imageRes: Int,
)

internal data class OnboardingStartupInput(
    val v1Completed: Boolean,
    val v2Completed: Boolean,
    val updatesAlreadyEnabled: Boolean,
    val storageGranted: Boolean,
    val notificationsGranted: Boolean,
    val batteryOptimizationsExempt: Boolean,
    val notificationsSupported: Boolean,
    val managedInstallation: Boolean,
)

internal data class OnboardingPlan(
    val slides: List<OnboardingSlide>,
    val resetAppUpdates: Boolean,
    val updatesEnabledAtStart: Boolean,
)

private val slidesById: Map<OnboardingSlideId, OnboardingSlide> =
    listOf(
        OnboardingSlide(
            id = OnboardingSlideId.WELCOME,
            titleRes = R.string.intro_welcome_title,
            descriptionRes = R.string.intro_welcome_description,
            imageRes = R.drawable.undraw_hello,
        ),
        OnboardingSlide(
            id = OnboardingSlideId.COMMUNITY,
            titleRes = R.string.intro_community_title,
            descriptionRes = R.string.intro_community_description,
            imageRes = R.drawable.undraw_the_world_is_mine,
        ),
        OnboardingSlide(
            id = OnboardingSlideId.PERMISSION_CHANGED,
            titleRes = R.string.intro_permission_changed_title,
            descriptionRes = R.string.intro_permission_changed_description,
            imageRes = R.drawable.undraw_completion,
        ),
        OnboardingSlide(
            id = OnboardingSlideId.STORAGE,
            titleRes = R.string.intro_storage_title,
            descriptionRes = R.string.intro_storage_description,
            imageRes = R.drawable.ic_intro_storage,
        ),
        OnboardingSlide(
            id = OnboardingSlideId.NOTIFICATIONS,
            titleRes = R.string.intro_notifications_title,
            descriptionRes = R.string.intro_notifications_description,
            imageRes = R.drawable.undraw_post_online,
        ),
        OnboardingSlide(
            id = OnboardingSlideId.BATTERY_OPTIMIZATION,
            titleRes = R.string.intro_battery_optimizations_title,
            descriptionRes = R.string.intro_battery_optimizations_description,
            imageRes = R.drawable.undraw_electricity,
        ),
        OnboardingSlide(
            id = OnboardingSlideId.UPDATE_CHECK,
            titleRes = R.string.intro_update_checks_title,
            descriptionRes = R.string.intro_update_checks_description,
            imageRes = R.drawable.undraw_update,
        ),
        OnboardingSlide(
            id = OnboardingSlideId.SUCCESS,
            titleRes = R.string.intro_success,
            descriptionRes = R.string.intro_successful_setup,
            imageRes = R.drawable.undraw_sync,
        ),
    ).associateBy { it.id }

internal fun slideFor(id: OnboardingSlideId): OnboardingSlide = slidesById.getValue(id)

internal fun buildOnboardingPlan(input: OnboardingStartupInput): OnboardingPlan {
    val resetAppUpdates = input.v1Completed && !input.v2Completed
    val updatesEnabledAtStart = if (resetAppUpdates) false else input.updatesAlreadyEnabled
    val slides = mutableListOf<OnboardingSlide>()

    if (!input.v1Completed) {
        slides += slideFor(OnboardingSlideId.WELCOME)
        slides += slideFor(OnboardingSlideId.COMMUNITY)
    } else {
        slides += slideFor(OnboardingSlideId.PERMISSION_CHANGED)
    }

    if (!input.storageGranted) {
        slides += slideFor(OnboardingSlideId.STORAGE)
    }

    if (input.notificationsSupported && !input.notificationsGranted) {
        slides += slideFor(OnboardingSlideId.NOTIFICATIONS)
    }

    if (!input.batteryOptimizationsExempt) {
        slides += slideFor(OnboardingSlideId.BATTERY_OPTIMIZATION)
    }

    if (!input.managedInstallation && !updatesEnabledAtStart) {
        slides += slideFor(OnboardingSlideId.UPDATE_CHECK)
    }

    slides += slideFor(OnboardingSlideId.SUCCESS)

    return OnboardingPlan(
        slides = slides,
        resetAppUpdates = resetAppUpdates,
        updatesEnabledAtStart = updatesEnabledAtStart,
    )
}

internal data class OnboardingSavedState(
    val currentSlideId: OnboardingSlideId? = null,
    val currentIndex: Int = 0,
    val appUpdatesEnabled: Boolean = false,
    val optimizationRequested: Boolean = false,
    val notificationsRequested: Boolean = false,
    val finishRequested: Boolean = false,
    val slideIds: List<OnboardingSlideId> = emptyList(),
    val appUpdatesWritePending: Boolean = false,
    val appUpdatesRetryValue: Boolean? = null,
) {
    fun writeTo(outState: Bundle) {
        outState.putString(KEY_SLIDE_ID, currentSlideId?.name)
        outState.putStringArrayList(KEY_SLIDE_IDS, ArrayList(slideIds.map { it.name }))
        outState.putInt(KEY_CURRENT_INDEX, currentIndex)
        outState.putBoolean(KEY_APP_UPDATES, appUpdatesEnabled)
        outState.putBoolean(KEY_UPDATE_PENDING, appUpdatesWritePending)
        outState.remove(KEY_UPDATE_RETRY)
        appUpdatesRetryValue?.let { outState.putBoolean(KEY_UPDATE_RETRY, it) }
        outState.putBoolean(KEY_OPTIMIZATION_REQUESTED, optimizationRequested)
        outState.putBoolean(KEY_NOTIFICATIONS_REQUESTED, notificationsRequested)
        outState.putBoolean(KEY_FINISH_REQUESTED, finishRequested)
    }

    companion object {
        private const val KEY_SLIDE_ID = "onboarding_slide_id"
        private const val KEY_SLIDE_IDS = "onboarding_slide_ids"
        private const val KEY_CURRENT_INDEX = "onboarding_current_index"
        private const val KEY_APP_UPDATES = "onboarding_app_updates_enabled"
        private const val KEY_UPDATE_PENDING = "onboarding_app_updates_pending"
        private const val KEY_UPDATE_RETRY = "onboarding_app_updates_retry"
        private const val KEY_OPTIMIZATION_REQUESTED = "onboarding_optimization_requested"
        private const val KEY_NOTIFICATIONS_REQUESTED = "onboarding_notifications_requested"
        private const val KEY_FINISH_REQUESTED = "onboarding_finish_requested"

        fun readFrom(savedInstanceState: Bundle?): OnboardingSavedState? {
            val state = savedInstanceState?.takeIf(::hasSavedStateKeys) ?: return null
            val slideId =
                state.getString(KEY_SLIDE_ID)?.let { name ->
                    OnboardingSlideId.entries.firstOrNull { it.name == name }
                }
            val slideIds =
                state
                    .getStringArrayList(KEY_SLIDE_IDS)
                    ?.mapNotNull { name -> OnboardingSlideId.entries.firstOrNull { it.name == name } }
                    .orEmpty()
            return OnboardingSavedState(
                currentSlideId = slideId,
                currentIndex = state.getInt(KEY_CURRENT_INDEX, 0),
                appUpdatesEnabled = state.getBoolean(KEY_APP_UPDATES, false),
                optimizationRequested = state.getBoolean(KEY_OPTIMIZATION_REQUESTED, false),
                notificationsRequested = state.getBoolean(KEY_NOTIFICATIONS_REQUESTED, false),
                finishRequested = state.getBoolean(KEY_FINISH_REQUESTED, false),
                slideIds = slideIds,
                appUpdatesWritePending = state.getBoolean(KEY_UPDATE_PENDING, false),
                appUpdatesRetryValue = KEY_UPDATE_RETRY.takeIf(state::containsKey)?.let(state::getBoolean),
            )
        }

        private fun hasSavedStateKeys(state: Bundle): Boolean =
            listOf(KEY_CURRENT_INDEX, KEY_SLIDE_ID, KEY_SLIDE_IDS, KEY_FINISH_REQUESTED)
                .any(state::containsKey)
    }
}
