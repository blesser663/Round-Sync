package ca.pkay.rcloneexplorer.dialogs

import android.os.Bundle
import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.core.os.LocaleListCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Settings.GeneralPreferencesFragment
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import de.felixnuesse.extract.settings.language.LanguagePickerDialog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.Locale
import java.util.concurrent.TimeUnit

class GeneralPreferencesLanguageHostActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        val container =
            FrameLayout(this).apply {
                id = R.id.flFragment
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
            }
        setContentView(container)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class GeneralPreferencesLanguageTest {
    private var controller: ActivityController<GeneralPreferencesLanguageHostActivity>? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowDialog.reset()
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
    }

    @After
    fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        idleMainAndCompose()
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
        ShadowDialog.reset()
    }

    private fun launchFragment(): GeneralPreferencesFragment {
        val fragment = GeneralPreferencesFragment()
        val nextController =
            Robolectric.buildActivity(GeneralPreferencesLanguageHostActivity::class.java).create()
        controller = nextController
        nextController
            .get()
            .supportFragmentManager
            .beginTransaction()
            .add(R.id.flFragment, fragment, "general")
            .commitNow()
        nextController.start().resume().visible()
        idleMainAndCompose()
        return fragment
    }

    private fun awaitCondition(
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            flushComposeTasks(8)
            if (System.nanoTime() >= deadline) error("Timed out waiting for condition")
            Thread.sleep(5)
        }
        idleMainAndCompose()
    }

    @Test
    fun languageSelectionUpdatesGeneralPreferencesSummary() {
        val fragment = launchFragment()
        val activity = checkNotNull(controller).get()
        val composeView = fragment.requireView() as ComposeView
        val languageTitle = activity.getString(R.string.pref_locale)
        awaitCondition {
            composeView.semanticsNodes(merged = true).any { it.hasText(languageTitle) }
        }

        assertTrue(
            composeView
                .semanticsNodes(merged = true)
                .clickableWithText(languageTitle)
                .click(),
        )
        idleMainAndCompose()
        awaitCondition {
            (fragment.childFragmentManager.findFragmentByTag(LanguagePickerDialog.TAG) as? DialogFragment)
                ?.dialog != null
        }
        val dialogFragment =
            fragment.childFragmentManager.findFragmentByTag(LanguagePickerDialog.TAG) as LanguagePickerDialog
        val dialog = checkNotNull(dialogFragment.dialog)
        val german = Locale.forLanguageTag("de-DE")
        val germanOption =
            dialog.semanticsNodes(merged = true).first { node ->
                node.hasText(german.displayLanguage) && node.config.contains(SemanticsProperties.Role)
            }
        assertEquals(Role.RadioButton, germanOption.config[SemanticsProperties.Role])
        assertTrue(germanOption.click())
        idleMainAndCompose()
        assertTrue(
            dialog
                .semanticsNodes(merged = true)
                .clickableWithText(activity.getString(R.string.select))
                .click(),
        )
        idleMainAndCompose()

        assertEquals("de-DE", AppCompatDelegate.getApplicationLocales().get(0)?.toLanguageTag())
        awaitCondition {
            composeView
                .semanticsNodes(merged = false)
                .flatMap { it.textValues() }
                .contains(german.displayLanguage)
        }
        assertTrue(
            composeView
                .semanticsNodes(merged = false)
                .flatMap { it.textValues() }
                .contains(german.displayLanguage),
        )
    }
}
