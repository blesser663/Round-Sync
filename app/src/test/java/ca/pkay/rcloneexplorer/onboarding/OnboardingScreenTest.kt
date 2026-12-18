package ca.pkay.rcloneexplorer.onboarding

import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertiesAndroid
import androidx.compose.ui.state.ToggleableState
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushCompose
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.testTag
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h800dp")
class OnboardingScreenTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchHost(): ShellHostActivity = Robolectric.buildActivity(ShellHostActivity::class.java).setup().get()

    private fun AbstractComposeView.findTag(tag: String) =
        semanticsNodes(merged = true).firstOrNull { it.testTag() == tag }

    private fun tag(
        activity: ShellHostActivity,
        id: Int,
    ): String = onboardingResourceIdTag(activity, id)

    private fun pump(activity: ShellHostActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks(8)
        activity.composeView.flushCompose()
    }

    private fun slide(
        id: OnboardingSlideId,
        titleRes: Int,
        descriptionRes: Int,
        imageRes: Int,
    ): OnboardingSlide =
        OnboardingSlide(
            id = id,
            titleRes = titleRes,
            descriptionRes = descriptionRes,
            imageRes = imageRes,
        )

    private val welcome =
        slide(
            OnboardingSlideId.WELCOME,
            R.string.intro_welcome_title,
            R.string.intro_welcome_description,
            R.drawable.undraw_hello,
        )
    private val storage =
        slide(
            OnboardingSlideId.STORAGE,
            R.string.intro_storage_title,
            R.string.intro_storage_description,
            R.drawable.ic_intro_storage,
        )
    private val update =
        slide(
            OnboardingSlideId.UPDATE_CHECK,
            R.string.intro_update_checks_title,
            R.string.intro_update_checks_description,
            R.drawable.undraw_update,
        )
    private val success =
        slide(
            OnboardingSlideId.SUCCESS,
            R.string.intro_success,
            R.string.intro_successful_setup,
            R.drawable.undraw_sync,
        )

    private fun state(
        slides: List<OnboardingSlide>,
        index: Int,
        appUpdatesEnabled: Boolean = false,
    ): OnboardingUiState =
        OnboardingUiState(
            slides = slides,
            currentIndex = index,
            appUpdatesEnabled = appUpdatesEnabled,
        )

    private data class ScreenActions(
        val onBack: () -> Unit = {},
        val onNext: () -> Unit = {},
        val onAppUpdatesChange: (Boolean) -> Unit = {},
        val onRetryAppUpdates: () -> Unit = {},
        val onKeepSavedAppUpdates: () -> Unit = {},
    )

    private fun show(
        activity: ShellHostActivity,
        state: OnboardingUiState,
        actions: ScreenActions = ScreenActions(),
    ) {
        activity.showContent {
            RoundSyncTheme(darkTheme = false) {
                OnboardingScreen(
                    state = state,
                    onBack = actions.onBack,
                    onNext = actions.onNext,
                    onAppUpdatesChange = actions.onAppUpdatesChange,
                    onRetryAppUpdates = actions.onRetryAppUpdates,
                    onKeepSavedAppUpdates = actions.onKeepSavedAppUpdates,
                )
            }
        }
        pump(activity)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun semanticsExposeLegacyResourceIdsToUiAutomation() {
        val activity = launchHost()
        show(activity, state(listOf(welcome, success), 0))

        val root =
            activity.composeView
                .semanticsNodes(merged = false)
                .firstOrNull { it.config.contains(SemanticsPropertiesAndroid.TestTagsAsResourceId) }
        assertNotNull("Root must expose Compose test tags as resource ids", root)
        assertEquals(true, root!!.config[SemanticsPropertiesAndroid.TestTagsAsResourceId])
        assertEquals(
            "${activity.packageName}:id/next",
            activity.composeView.findTag(tag(activity, R.id.next))!!.testTag(),
        )
        assertEquals(
            "${activity.packageName}:id/title",
            activity.composeView.findTag(tag(activity, R.id.title))!!.testTag(),
        )
    }

    @Test
    fun firstSlideShowsTitleDescriptionStepProgressAndNextWithoutBack() {
        val activity = launchHost()
        val slides = listOf(welcome, storage, success)
        show(activity, state(slides, 0))

        val title = activity.composeView.findTag(tag(activity, R.id.title))
        assertNotNull("Title tag missing", title)
        assertTrue(title!!.hasText(activity.getString(R.string.intro_welcome_title)))
        assertTrue(
            "Slide title should expose heading semantics",
            title.config.contains(SemanticsProperties.Heading),
        )
        val description = activity.composeView.findTag(tag(activity, R.id.description))
        assertNotNull("Description tag missing", description)
        assertTrue(description!!.hasText(activity.getString(R.string.intro_welcome_description)))
        assertTrue(
            "Step description missing",
            activity.composeView
                .semanticsNodes(merged = true)
                .any { it.hasText(activity.getString(R.string.onboarding_step_description, 1, 3)) },
        )
        assertNull(
            "Back control must be hidden on the first slide",
            activity.composeView.findTag(tag(activity, R.id.back)),
        )

        val indicators = activity.composeView.findTag(TAG_INDICATORS)
        assertNotNull("Page indicators missing", indicators)
        val progress = indicators!!.config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(1f, progress.current)
        assertEquals(1f..3f, progress.range)

        val next = activity.composeView.findTag(tag(activity, R.id.next))
        assertNotNull("Next missing with legacy resource id", next)
        assertTrue(next!!.hasText(activity.getString(R.string.next)))
        assertEquals(Role.Button, next.config[SemanticsProperties.Role])
        val density = activity.resources.displayMetrics.density
        val minTargetPx = 48f * density
        assertTrue(
            "Next touch height ${next.boundsInRoot.height}px below 48dp",
            next.boundsInRoot.height >= minTargetPx - 0.5f,
        )
        assertTrue(
            "Next touch width ${next.boundsInRoot.width}px below 48dp",
            next.boundsInRoot.width >= minTargetPx - 0.5f,
        )
        val illustration = activity.composeView.findTag(tag(activity, R.id.image))
        assertNotNull("Illustration missing", illustration)
        assertTrue(
            "Compact layout should stack the illustration above the copy",
            illustration!!.boundsInRoot.bottom <= title.boundsInRoot.top + 1f,
        )
        assertTrue(
            "Onboarding illustrations must stay decorative",
            activity.composeView
                .semanticsNodes(merged = true)
                .none { it.config.contains(SemanticsProperties.ContentDescription) },
        )
    }

    @Test
    fun middleSlideExposesBackNextAndPermissionExplanation() {
        val activity = launchHost()
        var backClicks = 0
        var nextClicks = 0
        show(
            activity,
            state(listOf(welcome, storage, success), 1),
            ScreenActions(
                onBack = { backClicks++ },
                onNext = { nextClicks++ },
            ),
        )

        val back = activity.composeView.findTag(tag(activity, R.id.back))
        assertNotNull("Back control missing after first slide", back)
        assertTrue(back!!.hasText(activity.getString(R.string.back)))
        val density = activity.resources.displayMetrics.density
        assertTrue(
            "Back touch height ${back.boundsInRoot.height}px below 48dp",
            back.boundsInRoot.height >= 48f * density - 0.5f,
        )
        assertTrue(
            "Back touch width ${back.boundsInRoot.width}px below 48dp",
            back.boundsInRoot.width >= 48f * density - 0.5f,
        )
        back.click()
        assertEquals(1, backClicks)

        val next = activity.composeView.findTag(tag(activity, R.id.next))!!
        next.click()
        assertEquals(1, nextClicks)

        val description = activity.composeView.findTag(tag(activity, R.id.description))
        assertTrue(description!!.hasText(activity.getString(R.string.intro_storage_description)))
        val progress =
            activity.composeView
                .findTag(TAG_INDICATORS)!!
                .config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(2f, progress.current)
    }

    @Test
    fun lastSlideUsesDoneLabelAndLegacyDoneResourceId() {
        val activity = launchHost()
        show(activity, state(listOf(welcome, success), 1))

        assertNull(
            "Last slide must not keep the Next resource id",
            activity.composeView.findTag(tag(activity, R.id.next)),
        )
        val done = activity.composeView.findTag(tag(activity, R.id.done))
        assertNotNull(done)
        assertTrue(done!!.hasText(activity.getString(R.string.onboarding_done)))
        val density = activity.resources.displayMetrics.density
        assertTrue(
            "Done touch height ${done.boundsInRoot.height}px below 48dp",
            done.boundsInRoot.height >= 48f * density - 0.5f,
        )
        assertTrue(activity.composeView.findTag(tag(activity, R.id.back)) != null)
    }

    @Test
    fun updateSwitchExposesSwitchSemanticsPersistsSelectionAndMeetsTouchHeight() {
        val activity = launchHost()
        val uiState = mutableStateOf(state(listOf(update, success), 0, appUpdatesEnabled = false))
        val changes = mutableListOf<Boolean>()
        activity.showContent {
            RoundSyncTheme(darkTheme = false) {
                OnboardingScreen(
                    state = uiState.value,
                    onBack = {},
                    onNext = {},
                    onAppUpdatesChange = { checked ->
                        changes += checked
                        uiState.value = uiState.value.copy(appUpdatesEnabled = checked)
                    },
                )
            }
        }
        pump(activity)

        val row = activity.composeView.findTag(TAG_UPDATE_SWITCH)
        assertNotNull("Update switch row missing", row)
        assertEquals(Role.Switch, row!!.config[SemanticsProperties.Role])
        assertEquals(ToggleableState.Off, row.config[SemanticsProperties.ToggleableState])
        assertTrue(row.textValues().contains(activity.getString(R.string.onboarding_update_switch_label)))
        val density = activity.resources.displayMetrics.density
        assertTrue(
            "Switch row height ${row.boundsInRoot.height}px below 48dp",
            row.boundsInRoot.height >= 48f * density - 0.5f,
        )

        row.click()
        pump(activity)
        assertEquals(listOf(true), changes)
        val updated = activity.composeView.findTag(TAG_UPDATE_SWITCH)!!
        assertEquals(ToggleableState.On, updated.config[SemanticsProperties.ToggleableState])
        updated.click()
        pump(activity)
        assertEquals(listOf(true, false), changes)
        assertEquals(
            ToggleableState.Off,
            activity.composeView
                .findTag(TAG_UPDATE_SWITCH)!!
                .config[SemanticsProperties.ToggleableState],
        )
    }

    @Test
    fun updateSaveFailureExposesLiveRegionRetryAndDisablesCompletion() {
        val activity = launchHost()
        var retries = 0
        var keepSavedClicks = 0
        val failed =
            state(listOf(welcome, update, success), 2)
                .copy(appUpdatesSaveFailed = true)
        show(
            activity,
            failed,
            ScreenActions(
                onRetryAppUpdates = { retries++ },
                onKeepSavedAppUpdates = { keepSavedClicks++ },
            ),
        )

        val banner = activity.composeView.findTag(TAG_UPDATE_ERROR)
        assertNotNull("Update save error banner missing", banner)
        val errorMessage = activity.getString(R.string.onboarding_update_save_failed)
        assertTrue(
            "Update save error text missing",
            activity.composeView
                .semanticsNodes(merged = false)
                .any { it.hasText(errorMessage) },
        )
        assertEquals(
            LiveRegionMode.Polite,
            banner!!.config[SemanticsProperties.LiveRegion],
        )
        val retry = activity.composeView.findTag(TAG_UPDATE_RETRY)
        assertNotNull("Retry action missing", retry)
        assertTrue(retry!!.hasText(activity.getString(R.string.retry_failed_sync)))
        assertTrue(retry.click())
        pump(activity)
        assertEquals(1, retries)

        val keepSavedAction = activity.composeView.findTag(TAG_UPDATE_KEEP_SAVED)
        assertNotNull("Keep saved action missing", keepSavedAction)
        assertTrue(keepSavedAction!!.hasText(activity.getString(R.string.onboarding_update_keep_saved)))
        assertTrue(keepSavedAction.click())
        pump(activity)
        assertEquals(1, keepSavedClicks)

        val done = activity.composeView.findTag(tag(activity, R.id.done))
        assertNotNull(done)
        assertTrue(done!!.hasText(activity.getString(R.string.onboarding_done)))
        assertTrue(
            "Done must be disabled while the preference is unsaved",
            done.config.contains(SemanticsProperties.Disabled),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h320dp")
    fun scrollPositionResetsWhenTheSlideChanges() {
        val activity = launchHost()
        val slides = listOf(welcome, storage, success)
        val uiState = mutableStateOf(state(slides, 0))
        activity.showContent {
            RoundSyncTheme(darkTheme = false) {
                OnboardingScreen(
                    state = uiState.value,
                    onBack = {},
                    onNext = {},
                    onAppUpdatesChange = {},
                )
            }
        }
        pump(activity)

        fun scrollRange() =
            activity.composeView
                .semanticsNodes()
                .firstOrNull { it.config.contains(SemanticsActions.ScrollBy) }
                ?.config
                ?.get(SemanticsProperties.VerticalScrollAxisRange)

        val initialRange = scrollRange()
        assertNotNull("Scrollable slide content missing", initialRange)
        assertTrue("Slide content must be scrollable at this size", initialRange!!.maxValue() > 0f)
        val scrollable =
            activity.composeView
                .semanticsNodes()
                .first { it.config.contains(SemanticsActions.ScrollBy) }
        val scrolled =
            scrollable
                .config[SemanticsActions.ScrollBy]
                .action
                ?.invoke(0f, 250f)
        assertTrue("Slide content could not be scrolled", scrolled == true)
        pump(activity)

        val scrolledRange = scrollRange()
        assertNotNull("Scrollable slide content missing after scrolling", scrolledRange)
        assertTrue(
            "Slide should have scrolled before changing slides",
            scrolledRange!!.value() > 0f,
        )

        uiState.value = state(slides, 1)
        pump(activity)

        val nextTitle = activity.composeView.findTag(tag(activity, R.id.title))!!
        assertTrue(nextTitle.hasText(activity.getString(R.string.intro_storage_title)))
        val resetRange = scrollRange()
        assertNotNull("Scrollable slide content missing after changing slides", resetRange)
        assertEquals(
            "Next slide should reset scroll position to the top",
            0f,
            resetRange!!.value(),
            0.01f,
        )
    }

    @Test
    @Config(qualifiers = "w1100dp-h800dp")
    fun wideLayoutCapsContentWidthAndRemainsUsable() {
        val activity = launchHost()
        show(activity, state(listOf(welcome, storage, success), 0))

        val density = activity.resources.displayMetrics.density
        val title = activity.composeView.findTag(tag(activity, R.id.title))
        assertNotNull(title)
        val titleWidthDp = title!!.boundsInRoot.width / density
        assertTrue("Content should have layout width", titleWidthDp > 0f)
        assertTrue(
            "Content width ${titleWidthDp}dp should be capped for tablet layouts",
            titleWidthDp <= 960f + 1f,
        )
        val illustration = activity.composeView.findTag(tag(activity, R.id.image))
        assertNotNull(illustration)
        val illustrationBounds = illustration!!.boundsInRoot
        val titleBounds = title.boundsInRoot
        assertTrue(
            "Tablet layout should place illustration and copy side by side",
            illustrationBounds.right <= titleBounds.left + 1f,
        )
        val screenWidthDp = activity.window.decorView.width / density
        val minContentLeftDp = ((screenWidthDp - 960f) / 2f).coerceAtLeast(0f)
        assertTrue(
            "Capped content should stay centered on wide screens",
            illustrationBounds.left / density >= minContentLeftDp - 1f,
        )
        val next = activity.composeView.findTag(tag(activity, R.id.next))
        assertNotNull(next)
        assertFalse(next!!.boundsInRoot.width <= 0f)
        assertTrue(
            "Next control should remain on screen",
            next.boundsInRoot.right <= activity.window.decorView.width + 1f,
        )
    }
}
