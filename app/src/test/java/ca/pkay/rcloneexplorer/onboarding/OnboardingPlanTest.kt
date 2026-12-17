package ca.pkay.rcloneexplorer.onboarding

import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingPlanTest {
    @Suppress("LongParameterList")
    private fun input(
        v1Completed: Boolean = false,
        v2Completed: Boolean = false,
        updatesAlreadyEnabled: Boolean = false,
        storageGranted: Boolean = true,
        notificationsGranted: Boolean = true,
        batteryOptimizationsExempt: Boolean = true,
        notificationsSupported: Boolean = true,
        managedInstallation: Boolean = false,
    ): OnboardingStartupInput =
        OnboardingStartupInput(
            v1Completed = v1Completed,
            v2Completed = v2Completed,
            updatesAlreadyEnabled = updatesAlreadyEnabled,
            storageGranted = storageGranted,
            notificationsGranted = notificationsGranted,
            batteryOptimizationsExempt = batteryOptimizationsExempt,
            notificationsSupported = notificationsSupported,
            managedInstallation = managedInstallation,
        )

    private fun slideIds(input: OnboardingStartupInput): List<OnboardingSlideId> =
        buildOnboardingPlan(input).slides.map { it.id }

    @Test
    fun firstRunIncludesEveryApplicableSlideInLegacyOrder() {
        val plan =
            buildOnboardingPlan(
                input(
                    storageGranted = false,
                    notificationsGranted = false,
                    batteryOptimizationsExempt = false,
                    updatesAlreadyEnabled = false,
                ),
            )

        assertEquals(
            listOf(
                OnboardingSlideId.WELCOME,
                OnboardingSlideId.COMMUNITY,
                OnboardingSlideId.STORAGE,
                OnboardingSlideId.NOTIFICATIONS,
                OnboardingSlideId.BATTERY_OPTIMIZATION,
                OnboardingSlideId.UPDATE_CHECK,
                OnboardingSlideId.SUCCESS,
            ),
            plan.slides.map { it.id },
        )
        assertFalse(plan.resetAppUpdates)
        assertFalse(plan.updatesEnabledAtStart)
    }

    @Test
    fun firstRunOmitsGrantedAndUnsupportedSlides() {
        val plan =
            buildOnboardingPlan(
                input(
                    storageGranted = true,
                    notificationsGranted = false,
                    notificationsSupported = false,
                    batteryOptimizationsExempt = true,
                    updatesAlreadyEnabled = false,
                ),
            )

        assertEquals(
            listOf(
                OnboardingSlideId.WELCOME,
                OnboardingSlideId.COMMUNITY,
                OnboardingSlideId.UPDATE_CHECK,
                OnboardingSlideId.SUCCESS,
            ),
            plan.slides.map { it.id },
        )
    }

    @Test
    fun firstRunOmitsUpdateSlideWhenUpdatesAlreadyEnabledOrManaged() {
        val enabled =
            slideIds(input(updatesAlreadyEnabled = true, notificationsSupported = false))
        val managed =
            slideIds(
                input(
                    managedInstallation = true,
                    batteryOptimizationsExempt = true,
                ),
            )

        assertEquals(
            listOf(OnboardingSlideId.WELCOME, OnboardingSlideId.COMMUNITY, OnboardingSlideId.SUCCESS),
            enabled,
        )
        assertEquals(
            listOf(OnboardingSlideId.WELCOME, OnboardingSlideId.COMMUNITY, OnboardingSlideId.SUCCESS),
            managed,
        )
    }

    @Test
    fun v1ToV2UpgradeResetsUpdatesAndShowsOptInSlide() {
        val plan =
            buildOnboardingPlan(
                input(
                    v1Completed = true,
                    v2Completed = false,
                    updatesAlreadyEnabled = true,
                ),
            )

        assertEquals(
            listOf(
                OnboardingSlideId.PERMISSION_CHANGED,
                OnboardingSlideId.UPDATE_CHECK,
                OnboardingSlideId.SUCCESS,
            ),
            plan.slides.map { it.id },
        )
        assertTrue(plan.resetAppUpdates)
        assertFalse(plan.updatesEnabledAtStart)
    }

    @Test
    fun v1ToV2UpgradeStillOmitsUpdateSlideForManagedInstallations() {
        val plan =
            buildOnboardingPlan(
                input(
                    v1Completed = true,
                    v2Completed = false,
                    updatesAlreadyEnabled = true,
                    managedInstallation = true,
                ),
            )

        assertEquals(
            listOf(OnboardingSlideId.PERMISSION_CHANGED, OnboardingSlideId.SUCCESS),
            plan.slides.map { it.id },
        )
        assertTrue(plan.resetAppUpdates)
        assertFalse(plan.updatesEnabledAtStart)
    }

    @Test
    fun v1ToV2UpgradeIncludesMissingPermissionsBeforeUpdateOptIn() {
        val plan =
            buildOnboardingPlan(
                input(
                    v1Completed = true,
                    v2Completed = false,
                    storageGranted = false,
                    notificationsGranted = false,
                    batteryOptimizationsExempt = false,
                ),
            )

        assertEquals(
            listOf(
                OnboardingSlideId.PERMISSION_CHANGED,
                OnboardingSlideId.STORAGE,
                OnboardingSlideId.NOTIFICATIONS,
                OnboardingSlideId.BATTERY_OPTIMIZATION,
                OnboardingSlideId.UPDATE_CHECK,
                OnboardingSlideId.SUCCESS,
            ),
            plan.slides.map { it.id },
        )
    }

    @Test
    fun alreadyCompletedIntroDoesNotResetUpdates() {
        val plan =
            buildOnboardingPlan(
                input(
                    v1Completed = true,
                    v2Completed = true,
                    updatesAlreadyEnabled = true,
                    storageGranted = false,
                ),
            )

        assertEquals(
            listOf(
                OnboardingSlideId.PERMISSION_CHANGED,
                OnboardingSlideId.STORAGE,
                OnboardingSlideId.SUCCESS,
            ),
            plan.slides.map { it.id },
        )
        assertFalse(plan.resetAppUpdates)
        assertTrue(plan.updatesEnabledAtStart)
    }

    private val expectedAssets =
        mapOf(
            OnboardingSlideId.WELCOME to
                Triple(
                    R.string.intro_welcome_title,
                    R.string.intro_welcome_description,
                    R.drawable.undraw_hello,
                ),
            OnboardingSlideId.COMMUNITY to
                Triple(
                    R.string.intro_community_title,
                    R.string.intro_community_description,
                    R.drawable.undraw_the_world_is_mine,
                ),
            OnboardingSlideId.PERMISSION_CHANGED to
                Triple(
                    R.string.intro_permission_changed_title,
                    R.string.intro_permission_changed_description,
                    R.drawable.undraw_completion,
                ),
            OnboardingSlideId.STORAGE to
                Triple(
                    R.string.intro_storage_title,
                    R.string.intro_storage_description,
                    R.drawable.ic_intro_storage,
                ),
            OnboardingSlideId.NOTIFICATIONS to
                Triple(
                    R.string.intro_notifications_title,
                    R.string.intro_notifications_description,
                    R.drawable.undraw_post_online,
                ),
            OnboardingSlideId.BATTERY_OPTIMIZATION to
                Triple(
                    R.string.intro_battery_optimizations_title,
                    R.string.intro_battery_optimizations_description,
                    R.drawable.undraw_electricity,
                ),
            OnboardingSlideId.UPDATE_CHECK to
                Triple(
                    R.string.intro_update_checks_title,
                    R.string.intro_update_checks_description,
                    R.drawable.undraw_update,
                ),
            OnboardingSlideId.SUCCESS to
                Triple(
                    R.string.intro_success,
                    R.string.intro_successful_setup,
                    R.drawable.undraw_sync,
                ),
        )

    @Test
    fun slidesReuseLegacyStringAndDrawableAssets() {
        assertEquals(OnboardingSlideId.entries.toSet(), expectedAssets.keys)
        OnboardingSlideId.entries.forEach { id ->
            val slide = slideFor(id)
            val (title, description, image) = expectedAssets.getValue(id)
            assertEquals(title, slide.titleRes)
            assertEquals(description, slide.descriptionRes)
            assertEquals(image, slide.imageRes)
        }
    }
}
