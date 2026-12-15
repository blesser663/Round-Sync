package ca.pkay.rcloneexplorer.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SettingsMirrorConsistencyTest {
    private fun legacyPreferences(context: Context): SharedPreferences =
        context.getSharedPreferences("settings-mirror-consistency-test", Context.MODE_PRIVATE)

    private fun <T> withStore(
        legacy: SharedPreferences,
        block: suspend (SettingsStore) -> T,
    ): T {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val directory =
            File(context.filesDir, "settings-mirror-consistency-data").apply {
                deleteRecursively()
                mkdirs()
            }
        return try {
            val dataStore =
                PreferenceDataStoreFactory.create(
                    scope = scope,
                    produceFile = { File(directory, "settings.preferences_pb") },
                    migrations = settingsMigrations(legacy),
                )
            runBlocking { block(SettingsStore(dataStore, legacy)) }
        } finally {
            scope.cancel()
            directory.deleteRecursively()
        }
    }

    @Test
    fun currentSnapshotMatchesDataStoreAfterWritesAndLegacyMirror() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val legacy = legacyPreferences(context).also { it.edit().clear().commit() }
        withStore(legacy) { store ->
            store.setLogs(true)
            store.setUseProxy(true)
            store.setProxyProtocol("https")
            store.setProxyHost("proxy.example")
            store.setProxyPort(3128)
            store.setProxyUsername("alice")
            store.setProxyPassword("secret")
            store.setNoProxyHosts("localhost,internal")
            store.setTheme("2")
            store.setServeAllowRemoteAccess(true)
            store.setAppNotificationReports(false)
            store.setWifiOnlyTransfers(true)

            val snapshot = store.get()
            val current = store.current()
            assertEquals(snapshot, current)
            assertTrue(current.logs)
            assertTrue(current.useProxy)
            assertEquals("https", current.proxyProtocol)
            assertEquals("proxy.example", current.proxyHost)
            assertEquals(3128, current.proxyPort)
            assertEquals("alice", current.proxyUsername)
            assertEquals("secret", current.proxyPassword)
            assertEquals("localhost,internal", current.noProxyHosts)
            assertEquals("2", current.theme)
            assertTrue(current.serveAllowRemoteAccess)
            assertFalse(current.appNotificationReports)
            assertTrue(current.wifiOnlyTransfers)

            assertTrue(legacy.getBoolean(SettingsKeys.LOGS, false))
            assertTrue(legacy.getBoolean(SettingsKeys.USE_PROXY, false))
            assertEquals("localhost,internal", legacy.getString(SettingsKeys.NO_PROXY_HOSTS, null))
            assertEquals("2", legacy.getString(SettingsKeys.THEME, null))
            assertTrue(legacy.getBoolean(SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS, false))
        }
    }

    @Test
    fun currentSnapshotSeesLegacyValuesAndThemeFallbackBeforeDataStoreMigration() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val legacy =
            legacyPreferences(context).also {
                it
                    .edit()
                    .clear()
                    .putBoolean(SettingsKeys.LOGS, true)
                    .putString(SettingsKeys.NO_PROXY_HOSTS, "corp-proxy")
                    .putInt(SettingsKeys.THEME_OLD, 1)
                    .commit()
            }
        withStore(legacy) { store ->
            val beforeMigration = store.current()
            assertTrue(beforeMigration.logs)
            assertEquals("corp-proxy", beforeMigration.noProxyHosts)
            assertEquals("1", beforeMigration.theme)

            val migrated = store.get()
            assertEquals(beforeMigration, migrated)
            assertEquals("1", legacy.getString(SettingsKeys.THEME, null))
            assertEquals(1, legacy.getInt(SettingsKeys.THEME_OLD, 0))
        }
    }

    @Test
    fun backupImportAndSnapshotRestoreRefreshTheSynchronousSnapshot() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val legacy = legacyPreferences(context).also { it.edit().clear().commit() }
        withStore(legacy) { store ->
            store.applyLegacyImport(
                setOf(
                    SettingsKeys.LOGS,
                    SettingsKeys.PROXY_HOST,
                    SettingsKeys.NO_PROXY_HOSTS,
                    SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS,
                ),
                {
                    putBoolean(SettingsKeys.LOGS, true)
                    putString(SettingsKeys.PROXY_HOST, "imported.example")
                    putString(SettingsKeys.NO_PROXY_HOSTS, "imported.local")
                    putBoolean(SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS, true)
                },
            )
            assertEquals(store.get(), store.current())
            assertTrue(store.current().logs)
            assertEquals("imported.example", store.current().proxyHost)
            assertEquals("imported.local", store.current().noProxyHosts)
            assertTrue(store.current().serveAllowRemoteAccess)

            store.restoreLegacySnapshot(
                mapOf(
                    SettingsKeys.LOGS to false,
                    SettingsKeys.NO_PROXY_HOSTS to "restored.local",
                    SettingsKeys.THEME to "1",
                ),
            )
            assertEquals(store.get(), store.current())
            assertFalse(store.current().logs)
            assertEquals("restored.local", store.current().noProxyHosts)
            assertEquals("1", store.current().theme)
        }
    }

    @Test
    fun clearLegacyMirrorKeyOnlyRemovesTheTargetedCompatibilityEntry() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val legacy =
            legacyPreferences(context).also {
                it
                    .edit()
                    .clear()
                    .putString("accessible_storage_locations", "primary")
                    .putBoolean(SettingsKeys.LOGS, true)
                    .commit()
            }
        withStore(legacy) { store ->
            store.clearLegacyMirrorKey("accessible_storage_locations")
            assertNull(legacy.getString("accessible_storage_locations", null))
            assertTrue(legacy.getBoolean(SettingsKeys.LOGS, false))
            assertTrue(store.current().logs)
            assertTrue(store.get().logs)
        }
    }
}
