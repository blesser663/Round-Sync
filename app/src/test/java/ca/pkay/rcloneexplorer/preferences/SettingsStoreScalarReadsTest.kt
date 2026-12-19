package ca.pkay.rcloneexplorer.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class SettingsStoreScalarReadsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun preferences(name: String): SharedPreferences =
        context.getSharedPreferences(name, Context.MODE_PRIVATE).also {
            it.edit().clear().commit()
        }

    @Test
    fun scalarReadsAndCurrentSnapshotAvoidCopyingLegacyMap() {
        val delegate = preferences("scalar-reads-no-copy")
        delegate
            .edit()
            .putBoolean(SettingsKeys.LOGS, true)
            .putBoolean(SettingsKeys.USE_PROXY, true)
            .putString(SettingsKeys.PROXY_PROTOCOL, "https")
            .putString(SettingsKeys.PROXY_HOST, "proxy.example")
            .putInt(SettingsKeys.PROXY_PORT, 3128)
            .putString(SettingsKeys.PROXY_USERNAME, "alice")
            .putString(SettingsKeys.PROXY_PASSWORD, "secret")
            .putString(SettingsKeys.NO_PROXY_HOSTS, "localhost,internal")
            .putString(SettingsKeys.THEME, "2")
            .putBoolean(SettingsKeys.REFRESH_LOCAL_ALIASES, false)
            .putString("unrelated_pref", "x")
            .commit()
        val fullMapCopies = AtomicInteger()
        val instrumented =
            object : SharedPreferences by delegate {
                override fun getAll(): MutableMap<String, *> {
                    fullMapCopies.incrementAndGet()
                    return delegate.all
                }
            }
        val store = SettingsStore(TestPreferencesDataStore(), instrumented)

        assertTrue(store.logsEnabled())
        assertEquals("2", store.currentThemeMode())
        assertFalse(store.refreshLocalAliasesEnabled())
        assertEquals(
            LegacyProxySettings(
                protocol = "https",
                host = "proxy.example",
                port = 3128,
                username = "alice",
                password = "secret",
                noProxyHosts = "localhost,internal",
            ),
            store.proxyEnvironmentSettings(),
        )
        val snapshot = store.current()
        assertTrue(snapshot.logs)
        assertEquals("2", snapshot.theme)
        assertTrue(snapshot.useProxy)
        assertEquals(3128, snapshot.proxyPort)
        assertFalse(snapshot.refreshLocalAliases)
        assertEquals("expected no full-map SharedPreferences copies", 0, fullMapCopies.get())
    }

    @Test
    fun scalarAndSnapshotReadersMatchMapBasedLegacySnapshot() {
        val legacy = preferences("scalar-reads-equivalence")
        legacy
            .edit()
            .putBoolean(SettingsKeys.SHOW_THUMBNAILS, true)
            .putLong(SettingsKeys.THUMBNAIL_SIZE_LIMIT, 4096L)
            .putBoolean(SettingsKeys.WIFI_ONLY_TRANSFERS, true)
            .putBoolean(SettingsKeys.USE_PROXY, true)
            .putString(SettingsKeys.PROXY_PROTOCOL, "socks5")
            .putString(SettingsKeys.PROXY_HOST, "10.0.0.1")
            .putInt(SettingsKeys.PROXY_PORT, 1080)
            .putString(SettingsKeys.PROXY_USERNAME, "user")
            .putString(SettingsKeys.PROXY_PASSWORD, "pass")
            .putString(SettingsKeys.NO_PROXY_HOSTS, "local")
            .putString(SettingsKeys.THEME, "1")
            .putBoolean(SettingsKeys.WRAP_FILENAMES, false)
            .putBoolean(SettingsKeys.APP_UPDATES, true)
            .putBoolean(SettingsKeys.APP_NOTIFICATION_REPORTS, false)
            .putBoolean(SettingsKeys.LOGS, true)
            .putBoolean(SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS, true)
            .putBoolean(SettingsKeys.ENABLE_SAF, true)
            .putBoolean(SettingsKeys.REFRESH_LOCAL_ALIASES, false)
            .putBoolean(SettingsKeys.ENABLE_VCP, true)
            .putBoolean(SettingsKeys.VCP_DECLARE_LOCAL, false)
            .putBoolean(SettingsKeys.VCP_GRANT_ALL, true)
            .commit()
        val store = SettingsStore(TestPreferencesDataStore(), legacy)
        val expected = toLegacySnapshot(legacy.all)

        assertEquals(expected, store.current())
        assertEquals(expected.theme, store.currentThemeMode())
        assertEquals(expected.logs, store.logsEnabled())
        assertEquals(expected.refreshLocalAliases, store.refreshLocalAliasesEnabled())
        assertEquals(
            LegacyProxySettings(
                protocol = expected.proxyProtocol,
                host = expected.proxyHost,
                port = expected.proxyPort,
                username = expected.proxyUsername,
                password = expected.proxyPassword,
                noProxyHosts = expected.noProxyHosts,
            ),
            store.proxyEnvironmentSettings(),
        )
    }

    @Test
    fun legacyThemeKeyFallbackMatchesMapSnapshot() {
        val legacy = preferences("scalar-reads-theme-fallback")
        val store = SettingsStore(TestPreferencesDataStore(), legacy)

        assertEquals(DEFAULT_THEME, store.currentThemeMode())
        assertEquals(toLegacySnapshot(legacy.all).theme, store.currentThemeMode())

        legacy.edit().putInt(SettingsKeys.THEME_OLD, 1).commit()
        assertEquals("1", store.currentThemeMode())
        assertEquals(toLegacySnapshot(legacy.all).theme, store.currentThemeMode())

        legacy.edit().putString(SettingsKeys.THEME, "2").commit()
        assertEquals("2", store.currentThemeMode())
        assertEquals(toLegacySnapshot(legacy.all).theme, store.currentThemeMode())

        legacy.edit().remove(SettingsKeys.THEME).commit()
        assertEquals("1", store.currentThemeMode())
        assertEquals(toLegacySnapshot(legacy.all).theme, store.currentThemeMode())
    }

    @Test
    fun proxySettingsReadNullWhenProxyDisabledOrLegacyMirrorAbsent() {
        val legacy = preferences("scalar-reads-no-proxy")
        val store = SettingsStore(TestPreferencesDataStore(), legacy)
        assertNull(store.proxyEnvironmentSettings())

        legacy.edit().putBoolean(SettingsKeys.USE_PROXY, false).commit()
        assertNull(store.proxyEnvironmentSettings())

        val noLegacyStore = SettingsStore(TestPreferencesDataStore(), legacy = null)
        assertNull(noLegacyStore.proxyEnvironmentSettings())
        assertEquals(DEFAULT_THEME, noLegacyStore.currentThemeMode())
        assertEquals(DEFAULT_LOGS, noLegacyStore.logsEnabled())
        assertEquals(
            SettingsSnapshot(),
            noLegacyStore.current(),
        )
    }
}
