package ca.pkay.rcloneexplorer.dialogs

import android.app.Dialog
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.core.os.LocaleListCompat
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.testTag
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import de.felixnuesse.extract.settings.language.LANGUAGE_PICKER_LIST_TAG
import de.felixnuesse.extract.settings.language.LANGUAGE_PICKER_TITLE_TAG
import de.felixnuesse.extract.settings.language.LanguageOption
import de.felixnuesse.extract.settings.language.LanguagePicker
import de.felixnuesse.extract.settings.language.LanguagePickerContent
import de.felixnuesse.extract.settings.language.LanguagePickerDialog
import de.felixnuesse.extract.settings.language.languageOptionTag
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class LanguagePickerDialogTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowDialog.reset()
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
    }

    @After
    fun tearDown() {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
        ShadowDialog.reset()
    }

    private fun launchHost(): ActivityController<DialogTestHostActivity> =
        Robolectric.buildActivity(DialogTestHostActivity::class.java).setup()

    private fun showPicker(
        activity: DialogTestHostActivity,
        tag: String = "language",
    ): Dialog = activity.showDialogFragment(LanguagePickerDialog(), tag)

    private fun Dialog.optionNode(label: String): SemanticsNode =
        semanticsNodes(merged = true).first { node ->
            node.hasText(label) && node.config.contains(SemanticsProperties.Role)
        }

    private fun resourceLocales(activity: DialogTestHostActivity): List<Locale> =
        activity.resources.getStringArray(R.array.locales).map { Locale.forLanguageTag(it) }

    private fun productionSource(relativePath: String): String {
        val roots = listOf(File("."), File("app"))
        val file =
            roots
                .map { File(it, "src/main/java/$relativePath") }
                .firstOrNull { it.isFile }
        return checkNotNull(file) { "Missing production source $relativePath" }.readText()
    }

    @Test
    fun rendersResourceLocalesTitleHeadingInitialSelectionAndTags() {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("de-DE"))
        val controller = launchHost()
        try {
            val activity = controller.get()
            val dialog = showPicker(activity)
            val locales = resourceLocales(activity)
            val labels = locales.map { it.displayLanguage }
            val title = activity.getString(R.string.pref_locale_dlg_title)
            val titleNode =
                dialog
                    .semanticsNodes()
                    .firstOrNull { it.testTag() == LANGUAGE_PICKER_TITLE_TAG }
            assertNotNull("Title test tag missing", titleNode)
            assertTrue(titleNode!!.hasText(title))
            assertTrue(
                "Title should expose heading semantics",
                titleNode.config.contains(SemanticsProperties.Heading),
            )
            assertTrue(
                dialog.semanticsNodes().any { it.testTag() == LANGUAGE_PICKER_LIST_TAG },
            )
            locales.forEachIndexed { index, locale ->
                val option = dialog.optionNode(labels[index])
                assertEquals(Role.RadioButton, option.config[SemanticsProperties.Role])
                assertEquals(languageOptionTag(locale), option.testTag())
                assertTrue(
                    "Only the applied locale should start selected",
                    option.config[SemanticsProperties.Selected] == (locale.toLanguageTag() == "de-DE"),
                )
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun selectingAndConfirmingAppliesExpectedLocaleAndInvokesCallback() {
        val controller = launchHost()
        try {
            val activity = controller.get()
            var selectedLocale: Locale? = null
            var callbackCount = 0
            activity.languageCallback = { locale ->
                selectedLocale = locale
                callbackCount++
            }
            val dialog = showPicker(activity)
            val chinese = Locale.forLanguageTag("zh-CN")
            val english = Locale.forLanguageTag("en-US")
            assertTrue(dialog.optionNode(chinese.displayLanguage).click())
            idleMainAndCompose()

            assertTrue(dialog.optionNode(chinese.displayLanguage).config[SemanticsProperties.Selected])
            assertFalse(dialog.optionNode(english.displayLanguage).config[SemanticsProperties.Selected])
            assertEquals(0, AppCompatDelegate.getApplicationLocales().size())
            assertEquals(0, callbackCount)

            assertTrue(
                dialog
                    .semanticsNodes(merged = true)
                    .clickableWithText(activity.getString(R.string.select))
                    .click(),
            )
            idleMainAndCompose()

            assertEquals("zh-CN", AppCompatDelegate.getApplicationLocales().get(0)?.toLanguageTag())
            assertEquals("zh-CN", selectedLocale?.toLanguageTag())
            assertEquals(1, callbackCount)
            assertFalse(dialog.isShowing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun cancelDismissesWithoutApplyingLocaleOrInvokingCallback() {
        val controller = launchHost()
        try {
            val activity = controller.get()
            var selectedLocale: Locale? = null
            var callbackCount = 0
            activity.languageCallback = { locale ->
                selectedLocale = locale
                callbackCount++
            }
            val dialog = showPicker(activity)
            assertTrue(dialog.optionNode(Locale.forLanguageTag("de-DE").displayLanguage).click())
            idleMainAndCompose()
            assertTrue(
                dialog
                    .semanticsNodes(merged = true)
                    .clickableWithText(activity.getString(R.string.cancel))
                    .click(),
            )
            idleMainAndCompose()

            assertNull(selectedLocale)
            assertEquals(0, callbackCount)
            assertTrue(AppCompatDelegate.getApplicationLocales().isEmpty())
            assertFalse(dialog.isShowing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun reopeningDialogReflectsAppliedSelection() {
        val controller = launchHost()
        try {
            val activity = controller.get()
            var selectedLocale: Locale? = null
            activity.languageCallback = { selectedLocale = it }
            val firstDialog = showPicker(activity, "first")
            val german = Locale.forLanguageTag("de-DE")
            val english = Locale.forLanguageTag("en-US")
            assertTrue(firstDialog.optionNode(german.displayLanguage).click())
            idleMainAndCompose()
            assertTrue(
                firstDialog
                    .semanticsNodes(merged = true)
                    .clickableWithText(activity.getString(R.string.select))
                    .click(),
            )
            idleMainAndCompose()
            assertEquals("de-DE", selectedLocale?.toLanguageTag())
            assertFalse(firstDialog.isShowing)

            val reopened = showPicker(activity, "reopened")
            assertTrue(reopened.optionNode(german.displayLanguage).config[SemanticsProperties.Selected])
            assertFalse(reopened.optionNode(english.displayLanguage).config[SemanticsProperties.Selected])
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun pendingSelectionSurvivesActivityRecreation() {
        val controller = launchHost()
        val tag = "language"
        try {
            val dialog = showPicker(controller.get(), tag)
            val chinese = Locale.forLanguageTag("zh-CN")
            assertTrue(dialog.optionNode(chinese.displayLanguage).click())
            idleMainAndCompose()
            assertTrue(dialog.optionNode(chinese.displayLanguage).config[SemanticsProperties.Selected])

            controller.recreate()
            idleMainAndCompose()
            val restoredActivity = controller.get()
            var selectedLocale: Locale? = null
            restoredActivity.languageCallback = { selectedLocale = it }
            val restoredFragment =
                restoredActivity.supportFragmentManager.findFragmentByTag(tag) as LanguagePickerDialog
            val restoredDialog = checkNotNull(restoredFragment.dialog)
            assertTrue(
                restoredDialog.optionNode(chinese.displayLanguage).config[SemanticsProperties.Selected],
            )
            assertTrue(
                restoredDialog
                    .semanticsNodes(merged = true)
                    .clickableWithText(restoredActivity.getString(R.string.select))
                    .click(),
            )
            idleMainAndCompose()
            assertEquals("zh-CN", selectedLocale?.toLanguageTag())
            assertEquals("zh-CN", AppCompatDelegate.getApplicationLocales().get(0)?.toLanguageTag())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun pickerContentUsesLightAndDarkBlueThemeTokens() {
        val options = listOf(LanguageOption(Locale.forLanguageTag("fr-FR"), "French"))
        val lightScheme = capturePickerScheme(darkTheme = false, options)
        val darkScheme = capturePickerScheme(darkTheme = true, options)
        val context = ApplicationProvider.getApplicationContext<Context>()

        assertEquals(context.getColor(R.color.md_theme_light_surface), lightScheme.surface.toArgb())
        assertEquals(context.getColor(R.color.md_theme_dark_surface), darkScheme.surface.toArgb())
        assertEquals(context.getColor(R.color.md_theme_light_primary), lightScheme.primary.toArgb())
        assertEquals(context.getColor(R.color.md_theme_dark_primary), darkScheme.primary.toArgb())
        assertNotEquals(lightScheme.surface.toArgb(), darkScheme.surface.toArgb())
    }

    private fun capturePickerScheme(
        darkTheme: Boolean,
        options: List<LanguageOption>,
    ): ColorScheme {
        val controller = Robolectric.buildActivity(ShellHostActivity::class.java).setup()
        try {
            val activity = controller.get()
            var captured: ColorScheme? = null
            activity.showContent {
                RoundSyncHostTheme(darkTheme = darkTheme) {
                    captured = MaterialTheme.colorScheme
                    LanguagePickerContent(
                        options = options,
                        selectedLocale = options.first().locale,
                        onSelect = {},
                        onDismiss = {},
                        onConfirm = {},
                    )
                }
            }
            val selected =
                activity.composeView
                    .semanticsNodes(merged = true)
                    .first { it.hasText("French") && it.config.contains(SemanticsProperties.Role) }
            assertEquals(Role.RadioButton, selected.config[SemanticsProperties.Role])
            assertTrue(selected.config[SemanticsProperties.Selected])
            return checkNotNull(captured)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun pickerHasNoLegacyAdapterOrSpinnerLayoutDependency() {
        val pickerSource =
            productionSource("de/felixnuesse/extract/settings/language/LanguagePicker.kt")
        val dialogSource =
            productionSource("de/felixnuesse/extract/settings/language/LanguagePickerDialog.kt")
        assertFalse(pickerSource.contains("ArrayAdapter"))
        assertFalse(pickerSource.contains("spinner_dropdown_item"))
        assertFalse(dialogSource.contains("ArrayAdapter"))
        assertFalse(dialogSource.contains("spinner_dropdown_item"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val packageName = context.packageName
        assertEquals(0, context.resources.getIdentifier("spinner_dropdown_item", "layout", packageName))
        assertEquals(0, context.resources.getIdentifier("activity_sharing", "layout", packageName))
        assertEquals(0, context.resources.getIdentifier("content_sharing", "layout", packageName))
    }

    @Test
    fun languagePickerExposesSupportedLocalesAndCurrentLocale() {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("de-DE"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val picker = LanguagePicker(context)
        assertEquals(listOf("en-US", "de-DE", "zh-CN"), picker.supportedLocales().map { it.toLanguageTag() })
        assertEquals("de-DE", picker.getCurrentLocale()?.toLanguageTag())
        assertEquals(
            listOf("English", "German", "Chinese"),
            picker.languageOptions().map { it.label },
        )
    }
}
