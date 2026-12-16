package ca.pkay.rcloneexplorer.rcd

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class RcdEnvironmentTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPreferences() {
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun defaultsSetTmpDirAndKeepModTimeEnabledWithoutProxy() {
        val env = RcdEnvironment.build(context)
        assertEquals("TMPDIR=${context.cacheDir.absolutePath}", env.single { it.startsWith("TMPDIR=") })
        assertFalse(env.contains("RCLONE_LOCAL_NO_SET_MODTIME=true"))
        assertFalse(env.any { it.startsWith("http_proxy=") })
        assertFalse(env.any { it.startsWith("https_proxy=") })
        assertFalse(env.any { it.startsWith("no_proxy=") })
    }

    @Test
    @Config(sdk = [23])
    fun legacyAndroidDisablesModTimeWithoutProxy() {
        val env = RcdEnvironment.build(context)
        assertTrue(env.contains("RCLONE_LOCAL_NO_SET_MODTIME=true"))
        assertFalse(env.any { it.startsWith("http_proxy=") })
    }

    @Test
    fun proxySettingsPopulateAuthenticatedProxyEnvironment() {
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .putBoolean(context.getString(R.string.pref_key_use_proxy), true)
            .putString(context.getString(R.string.pref_key_proxy_protocol), "https")
            .putString(context.getString(R.string.pref_key_proxy_host), "proxy.example")
            .putInt(context.getString(R.string.pref_key_proxy_port), 3128)
            .putString(context.getString(R.string.pref_key_proxy_username), "user")
            .putString(context.getString(R.string.pref_key_proxy_password), "secret")
            .putString(context.getString(R.string.pref_key_no_proxy_hosts), "localhost")
            .commit()

        val env = RcdEnvironment.build(context)
        val url = "https://user:secret@proxy.example:3128"
        assertTrue(env.contains("http_proxy=$url"))
        assertTrue(env.contains("https_proxy=$url"))
        assertTrue(env.contains("no_proxy=localhost"))
    }

    @Test
    fun blankProxyCredentialsOmitUserInfo() {
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .putBoolean(context.getString(R.string.pref_key_use_proxy), true)
            .putString(context.getString(R.string.pref_key_proxy_protocol), "http")
            .putString(context.getString(R.string.pref_key_proxy_host), "proxy.example")
            .putInt(context.getString(R.string.pref_key_proxy_port), 8080)
            .putString(context.getString(R.string.pref_key_proxy_username), "")
            .putString(context.getString(R.string.pref_key_proxy_password), "")
            .putString(context.getString(R.string.pref_key_no_proxy_hosts), "localhost")
            .commit()

        val env = RcdEnvironment.build(context)
        assertTrue(env.contains("http_proxy=http://proxy.example:8080"))
        assertFalse(env.any { it.contains("@proxy.example") })
    }
}
