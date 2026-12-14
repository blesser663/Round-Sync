package ca.pkay.rcloneexplorer

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import android.view.ContextThemeWrapper
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import androidx.preference.PreferenceManager
import java.util.Locale

/**
 * Design goal: Manage runtime resource configuration (locale, theme)
 */
object RuntimeConfiguration {

    private const val TAG = "RuntimeConfiguration"

    @JvmStatic
    fun attach(host: Activity?, context: Context): Context {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)

        var locale = Locale.getDefault()
        if (preferences.contains(context.getString(R.string.pref_key_locale))) {
            val localeTag = preferences.getString(context.getString(R.string.pref_key_locale), "en-US")
            locale = Locale.forLanguageTag(localeTag)
        }

        val configuredContext = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            applyLocale(context, locale, host)
        } else {
            applyLocalePre24(context, locale)
        }

        //ThemeHelper.applyDarkMode(host.getApplicationContext());
        return ContextThemeWrapper(configuredContext, R.style.AppTheme)
    }

    @JvmStatic
    fun attach(context: Context): Context {
        return attach(null, context)
    }

    @RequiresApi(Build.VERSION_CODES.N)
    @JvmStatic
    fun applyLocale(context: Context, locale: Locale, host: Activity?): Context {
        val conf = context.resources.configuration
        Locale.setDefault(locale)
        conf.setLocale(locale)
        if (null != host && shouldOverride()) {
            host.applyOverrideConfiguration(conf)
        }
        return context.createConfigurationContext(conf)
    }

    private fun shouldOverride(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP &&
            Build.VERSION.SDK_INT <= Build.VERSION_CODES.N_MR1
    }

    @Suppress("DEPRECATION")
    @JvmStatic
    fun applyLocalePre24(context: Context, locale: Locale): Context {
        val res: Resources = context.resources
        val conf = res.configuration
        Locale.setDefault(locale)
        conf.setLocale(locale)
        res.updateConfiguration(conf, res.displayMetrics)
        return context
    }

    @JvmStatic
    fun applyTheme(context: Context, darkTheme: Boolean): Context {
        val themeRes = R.style.AppTheme

        return ContextThemeWrapper(context, themeRes)
    }

    @VisibleForTesting
    internal class ContextConfigurationWrapper : ContextThemeWrapper() {

        companion object {
            @JvmStatic
            fun wrap(context: Context, themeResId: Int, locale: Locale): ContextThemeWrapper {
                val conf: Configuration = context.resources.configuration
                conf.setLocale(locale)
                // API 24+
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    val localeList = LocaleList(locale)
                    LocaleList.setDefault(localeList)
                    conf.setLocales(localeList)
                }
                val configuredContext = context.createConfigurationContext(conf)
                return ContextThemeWrapper(configuredContext, themeResId)
            }
        }
    }
}
