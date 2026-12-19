package de.felixnuesse.extract.settings.language

import android.content.Context
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import ca.pkay.rcloneexplorer.R
import java.util.Locale

data class LanguageOption(
    val locale: Locale,
    val label: String,
) {
    val tag: String
        get() = locale.toLanguageTag()
}

class LanguagePicker(
    private val context: Context,
) {
    fun getCurrentLocale(): Locale? {
        val appliedLocale = AppCompatDelegate.getApplicationLocales().get(0)
        if (appliedLocale != null) {
            return appliedLocale
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            context.resources.configuration.locales
                .get(0)
        } else {
            @Suppress("DEPRECATION")
            context.resources.configuration.locale
        }
    }

    fun supportedLocales(): List<Locale> =
        context.resources.getStringArray(R.array.locales).map { Locale.forLanguageTag(it) }

    fun languageOptions(): List<LanguageOption> =
        supportedLocales().map { locale ->
            LanguageOption(locale = locale, label = locale.displayLanguage)
        }

    fun setLanguage(lang: Locale) {
        val appLocale: LocaleListCompat = LocaleListCompat.create(lang)
        AppCompatDelegate.setApplicationLocales(appLocale)
    }

    internal fun initialSelection(
        options: List<LanguageOption>,
        current: Locale? = getCurrentLocale(),
    ): LanguageOption? {
        if (current == null) {
            return null
        }
        return options.firstOrNull { it.locale == current }
            ?: options.firstOrNull {
                it.tag.equals(current.toLanguageTag(), ignoreCase = true)
            }
    }
}
