package ca.pkay.rcloneexplorer.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.config.SharedPreferencesBackup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class Agent3SettingsStoreTest {
    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("settings-migration-test", Context.MODE_PRIVATE)

    @Test
    fun migrationCopiesLegacyValuesWithoutDeletingThem() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = prefs(context)
            seedLegacyValues(legacy)

            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val directory =
                File(context.filesDir, "settings-migration-test").apply {
                    deleteRecursively()
                    mkdirs()
                }
            try {
                val dataStore =
                    PreferenceDataStoreFactory.create(
                        scope = scope,
                        produceFile = { File(directory, "settings.preferences_pb") },
                        migrations = settingsMigrations(legacy),
                    )
                val store = SettingsStore(dataStore, legacy)
                val snapshot = store.get()

                assertMigratedSnapshot(snapshot)
                assertLegacyEntriesRetained(legacy)
            } finally {
                scope.cancel()
                directory.deleteRecursively()
            }
        }

    private fun seedLegacyValues(legacy: SharedPreferences) {
        legacy
            .edit()
            .putBoolean(SettingsKeys.SHOW_THUMBNAILS, false)
            .putLong(SettingsKeys.THUMBNAIL_SIZE_LIMIT, 5 * 1024 * 1024L)
            .putBoolean(SettingsKeys.WIFI_ONLY_TRANSFERS, true)
            .putBoolean(SettingsKeys.USE_PROXY, true)
            .putString(SettingsKeys.PROXY_PROTOCOL, "https")
            .putString(SettingsKeys.PROXY_HOST, "proxy.example")
            .putInt(SettingsKeys.PROXY_PORT, 3128)
            .putString(SettingsKeys.PROXY_USERNAME, "alice")
            .putString(SettingsKeys.PROXY_PASSWORD, "secret")
            .putInt(SettingsKeys.THEME_OLD, 1)
            .putBoolean(SettingsKeys.WRAP_FILENAMES, false)
            .putBoolean(SettingsKeys.APP_UPDATES, true)
            .putBoolean(SettingsKeys.APP_NOTIFICATION_REPORTS, false)
            .putBoolean(SettingsKeys.LOGS, true)
            .putBoolean(SettingsKeys.ENABLE_SAF, true)
            .putBoolean(SettingsKeys.REFRESH_LOCAL_ALIASES, false)
            .putBoolean(SettingsKeys.ENABLE_VCP, true)
            .putBoolean(SettingsKeys.VCP_DECLARE_LOCAL, false)
            .putBoolean(SettingsKeys.VCP_GRANT_ALL, true)
            .putString("unrelated_pref", "keep")
            .commit()
    }

    private fun assertMigratedSnapshot(snapshot: SettingsSnapshot) {
        assertFalse(snapshot.showThumbnails)
        assertEquals(5 * 1024 * 1024L, snapshot.thumbnailSizeLimit)
        assertTrue(snapshot.wifiOnlyTransfers)
        assertTrue(snapshot.useProxy)
        assertEquals("https", snapshot.proxyProtocol)
        assertEquals("proxy.example", snapshot.proxyHost)
        assertEquals(3128, snapshot.proxyPort)
        assertEquals("alice", snapshot.proxyUsername)
        assertEquals("secret", snapshot.proxyPassword)
        assertEquals("1", snapshot.theme)
        assertFalse(snapshot.wrapFilenames)
        assertTrue(snapshot.appUpdates)
        assertEquals(false, snapshot.appNotificationReports)
        assertTrue(snapshot.logs)
        assertTrue(snapshot.enableSaf)
        assertFalse(snapshot.refreshLocalAliases)
        assertTrue(snapshot.enableVcp)
        assertFalse(snapshot.vcpDeclareLocal)
        assertTrue(snapshot.vcpGrantAll)
    }

    private fun assertLegacyEntriesRetained(legacy: SharedPreferences) {
        // Legacy entries are retained as a compatibility mirror.
        assertEquals("keep", legacy.getString("unrelated_pref", null))
        assertFalse(legacy.getBoolean(SettingsKeys.SHOW_THUMBNAILS, true))
        assertEquals(3128, legacy.getInt(SettingsKeys.PROXY_PORT, 0))
        assertEquals("1", legacy.getString(SettingsKeys.THEME, null))
        assertEquals(1, legacy.getInt(SettingsKeys.THEME_OLD, 0))
        assertEquals("secret", legacy.getString(SettingsKeys.PROXY_PASSWORD, null))
    }

    @Test
    fun migrationIsIdempotentAndDoesNotOverwriteNewerDataStoreValues() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = prefs(context)
            legacy
                .edit()
                .clear()
                .putBoolean(SettingsKeys.LOGS, true)
                .commit()

            val migration = LegacySettingsMigration(legacy)
            assertTrue(migration.shouldMigrate(emptyPreferences()))
            val migrated = migration.migrate(emptyPreferences())
            assertTrue(migrated[booleanPreferencesKeyFor(SettingsKeys.LOGS)] == true)
            assertFalse(migration.shouldMigrate(migrated))

            // Newer DataStore state must survive even if the compatibility mirror has an older value.
            legacy.edit().putBoolean(SettingsKeys.LOGS, false).commit()
            assertFalse(migration.shouldMigrate(migrated))
            val remigrated = migration.migrate(migrated)
            assertTrue(remigrated[booleanPreferencesKeyFor(SettingsKeys.LOGS)] == true)
        }

    private fun booleanPreferencesKeyFor(name: String) =
        androidx.datastore.preferences.core
            .booleanPreferencesKey(name)

    @Test
    fun remigrationOfExistingV1DataStoreImportsNewlyOwnedKeysWithoutOverwritingValues() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = prefs(context)
            legacy
                .edit()
                .clear()
                // Stale mirror value for a key already owned by the v1 DataStore schema.
                .putBoolean(SettingsKeys.LOGS, false)
                .putString(SettingsKeys.NO_PROXY_HOSTS, "corp.local")
                .putBoolean(SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS, true)
                .commit()
            val v1Data =
                emptyPreferences()
                    .toMutablePreferences()
                    .apply {
                        this[booleanPreferencesKeyFor(SettingsKeys.MIGRATION_MARKER)] = true
                        this[booleanPreferencesKeyFor(SettingsKeys.LOGS)] = true
                    }.toPreferences()
            val migration = LegacySettingsMigration(legacy)

            assertTrue(migration.shouldMigrate(v1Data))
            val migrated = migration.migrate(v1Data)

            assertEquals(true, migrated[booleanPreferencesKeyFor(SettingsKeys.LOGS)])
            assertEquals(
                "corp.local",
                migrated[
                    androidx.datastore.preferences.core
                        .stringPreferencesKey(SettingsKeys.NO_PROXY_HOSTS),
                ],
            )
            assertEquals(
                true,
                migrated[booleanPreferencesKeyFor(SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS)],
            )
            assertEquals(true, migrated[booleanPreferencesKeyFor(SettingsKeys.MIGRATION_MARKER)])
            assertEquals(
                true,
                migrated[booleanPreferencesKeyFor(SettingsKeys.MIGRATION_MARKER_V2)],
            )
            assertFalse(migration.shouldMigrate(migrated))
        }

    @Test
    fun freshInstallDefaultsAreSeededIntoLegacyPreferencesAndBackupExport() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = PreferenceManager.getDefaultSharedPreferences(context)
            legacy.edit().clear().commit()
            seedLegacyDefaults(legacy)
            // Seeding is idempotent and never overwrites an existing value.
            legacy.edit().putString(SettingsKeys.PROXY_HOST, "custom.example").commit()
            seedLegacyDefaults(legacy)
            assertEquals("custom.example", legacy.getString(SettingsKeys.PROXY_HOST, null))
            legacy.edit().putString(SettingsKeys.PROXY_HOST, DEFAULT_PROXY_HOST).commit()
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val directory =
                File(context.filesDir, "settings-defaults-test").apply {
                    deleteRecursively()
                    mkdirs()
                }
            try {
                val dataStore =
                    PreferenceDataStoreFactory.create(
                        scope = scope,
                        produceFile = { File(directory, "settings.preferences_pb") },
                        migrations = settingsMigrations(legacy),
                    )
                val snapshot = SettingsStore(dataStore, legacy).get()
                assertFreshSnapshotDefaults(snapshot)
                assertFreshLegacyDefaults(legacy)

                // Seeding must not overwrite an existing explicit value.
                legacy.edit().putBoolean(SettingsKeys.APP_NOTIFICATION_REPORTS, false).commit()
                seedLegacyDefaults(legacy)
                assertFalse(legacy.getBoolean(SettingsKeys.APP_NOTIFICATION_REPORTS, true))
                legacy.edit().putBoolean(SettingsKeys.APP_NOTIFICATION_REPORTS, true).commit()

                val exported = JSONObject(SharedPreferencesBackup.export(context))
                assertFreshBackupDefaults(exported)
            } finally {
                scope.cancel()
                directory.deleteRecursively()
            }
        }

    private fun assertFreshSnapshotDefaults(snapshot: SettingsSnapshot) {
        assertFalse(snapshot.showThumbnails)
        assertEquals(DEFAULT_THUMBNAIL_SIZE_LIMIT, snapshot.thumbnailSizeLimit)
        assertEquals(20_971_520L, snapshot.thumbnailSizeLimit)
        assertEquals("http", snapshot.proxyProtocol)
        assertEquals("localhost", snapshot.proxyHost)
        assertEquals(8080, snapshot.proxyPort)
        assertEquals("", snapshot.proxyUsername)
        assertEquals("", snapshot.proxyPassword)
        assertEquals(DEFAULT_NO_PROXY_HOSTS, snapshot.noProxyHosts)
        assertFalse(snapshot.serveAllowRemoteAccess)
        assertTrue(snapshot.appNotificationReports)
    }

    private fun assertFreshLegacyDefaults(legacy: SharedPreferences) {
        assertFalse(legacy.getBoolean(SettingsKeys.SHOW_THUMBNAILS, true))
        assertEquals(
            DEFAULT_THUMBNAIL_SIZE_LIMIT,
            legacy.getLong(SettingsKeys.THUMBNAIL_SIZE_LIMIT, 0L),
        )
        assertEquals("http", legacy.getString(SettingsKeys.PROXY_PROTOCOL, null))
        assertEquals("localhost", legacy.getString(SettingsKeys.PROXY_HOST, null))
        assertEquals(8080, legacy.getInt(SettingsKeys.PROXY_PORT, 0))
        assertEquals("", legacy.getString(SettingsKeys.PROXY_USERNAME, null))
        assertEquals("", legacy.getString(SettingsKeys.PROXY_PASSWORD, null))
        assertEquals(
            DEFAULT_NO_PROXY_HOSTS,
            legacy.getString(SettingsKeys.NO_PROXY_HOSTS, null),
        )
        assertFalse(legacy.getBoolean(SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS, true))
        assertTrue(legacy.getBoolean(SettingsKeys.APP_NOTIFICATION_REPORTS, false))
        assertTrue(legacy.getBoolean(SettingsKeys.WRAP_FILENAMES, false))
        assertTrue(legacy.getBoolean(SettingsKeys.REFRESH_LOCAL_ALIASES, false))
        assertTrue(legacy.getBoolean(SettingsKeys.VCP_DECLARE_LOCAL, false))
    }

    private fun assertFreshBackupDefaults(exported: JSONObject) {
        assertFalse(exported.getBoolean("showThumbnails"))
        assertEquals(DEFAULT_THUMBNAIL_SIZE_LIMIT, exported.getLong("thumbnailSizeLimit"))
        assertEquals("http", exported.getString("proxyProtocol"))
        assertEquals("localhost", exported.getString("proxyHost"))
        assertEquals(8080, exported.getInt("proxyPort"))
        assertFalse(exported.getBoolean("appUpdates"))
        assertTrue(exported.getBoolean("appNotificationReports"))
        assertEquals("localhost", exported.getString("noProxyHosts"))
        assertFalse(exported.getBoolean("serveAllowRemoteAccess"))
    }

    @Test
    fun writesUpdateDataStoreAndCompatibilityMirror() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val legacy = prefs(context)
            legacy.edit().clear().commit()
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val directory =
                File(context.filesDir, "settings-write-test").apply {
                    deleteRecursively()
                    mkdirs()
                }
            try {
                val dataStore =
                    PreferenceDataStoreFactory.create(
                        scope = scope,
                        produceFile = { File(directory, "settings.preferences_pb") },
                        migrations = settingsMigrations(legacy),
                    )
                val store = SettingsStore(dataStore, legacy)

                store.setLogs(true)
                store.setProxyPort(8888)
                store.setProxyHost("localhost")
                store.setTheme("2")
                store.setThumbnailSizeLimit(1234L)
                store.setAppUpdates(true)

                val snapshot = store.get()
                assertTrue(snapshot.logs)
                assertTrue(snapshot.appUpdates)
                assertEquals(8888, snapshot.proxyPort)
                assertEquals("localhost", snapshot.proxyHost)
                assertEquals("2", snapshot.theme)
                assertEquals(1234L, snapshot.thumbnailSizeLimit)

                assertTrue(legacy.getBoolean(SettingsKeys.LOGS, false))
                assertTrue(legacy.getBoolean(SettingsKeys.APP_UPDATES, false))
                assertEquals(8888, legacy.getInt(SettingsKeys.PROXY_PORT, 0))
                assertEquals("localhost", legacy.getString(SettingsKeys.PROXY_HOST, null))
                assertEquals("2", legacy.getString(SettingsKeys.THEME, null))
                assertEquals(1234L, legacy.getLong(SettingsKeys.THUMBNAIL_SIZE_LIMIT, 0L))
            } finally {
                scope.cancel()
                directory.deleteRecursively()
            }
        }

    @Test
    fun backupImportRefreshesTheDataStoreSeamAndRemainsExportable() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            PreferenceManager
                .getDefaultSharedPreferences(context)
                .edit()
                .clear()
                .commit()
            val backup =
                JSONObject()
                    .put("showThumbnails", false)
                    .put("isWifiOnly", true)
                    .put("allowWhileIdle", false)
                    .put("useProxy", true)
                    .put("proxyProtocol", "socks5")
                    .put("proxyHost", "backup.example")
                    .put("proxyPort", 1080)
                    .put("proxyUser", "bob")
                    .put("safEnabled", true)
                    .put("refreshLaEnabled", false)
                    .put("vcpEnabled", true)
                    .put("vcpDeclareLocal", false)
                    .put("vcpGrantAll", true)
                    .put("isDarkTheme", true)
                    .put("isWrapFilenames", false)
                    .put("appUpdates", true)
                    .put("useLogs", true)
                    .toString()

            val store = SettingsStore(context)
            store.setThumbnailSizeLimit(42L)
            store.setProxyPassword("keep-secret")
            store.setAppNotificationReports(true)
            store.setNoProxyHosts("keep.local")
            store.setServeAllowRemoteAccess(true)
            SharedPreferencesBackup.importJson(backup, context)
            val snapshot = SettingsStore(context).get()
            assertEquals(42L, snapshot.thumbnailSizeLimit)
            assertEquals("keep-secret", snapshot.proxyPassword)
            assertTrue(snapshot.appNotificationReports)
            assertEquals("keep.local", snapshot.noProxyHosts)
            assertTrue(snapshot.serveAllowRemoteAccess)
            assertFalse(snapshot.showThumbnails)
            assertTrue(snapshot.wifiOnlyTransfers)
            assertTrue(snapshot.useProxy)
            assertEquals("socks5", snapshot.proxyProtocol)
            assertEquals("backup.example", snapshot.proxyHost)
            assertEquals(1080, snapshot.proxyPort)
            assertEquals("bob", snapshot.proxyUsername)
            assertTrue(snapshot.enableSaf)
            assertFalse(snapshot.refreshLocalAliases)
            assertTrue(snapshot.enableVcp)
            assertFalse(snapshot.vcpDeclareLocal)
            assertTrue(snapshot.vcpGrantAll)
            assertEquals("1", snapshot.theme)
            assertFalse(snapshot.wrapFilenames)
            assertTrue(snapshot.appUpdates)
            assertTrue(snapshot.logs)

            val exported = JSONObject(SharedPreferencesBackup.export(context))
            assertImportedBackupSnapshot(exported)
        }

    private fun assertImportedBackupSnapshot(exported: JSONObject) {
        assertEquals("socks5", exported.getString("proxyProtocol"))
        assertEquals("backup.example", exported.getString("proxyHost"))
        assertEquals(1080, exported.getInt("proxyPort"))
        assertEquals(42L, exported.getLong("thumbnailSizeLimit"))
        assertEquals("keep-secret", exported.getString("proxyPassword"))
        assertTrue(exported.getBoolean("appNotificationReports"))
        assertEquals("keep.local", exported.getString("noProxyHosts"))
        assertTrue(exported.getBoolean("serveAllowRemoteAccess"))
        assertTrue(exported.getBoolean("useLogs"))
    }

    @Test
    fun backupRoundTripRestoresAllSettingsOwnedByStore() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            PreferenceManager
                .getDefaultSharedPreferences(context)
                .edit()
                .clear()
                .commit()
            val store = SettingsStore(context)
            store.setThumbnailSizeLimit(123_456L)
            store.setProxyPassword("proxy-secret")
            store.setAppNotificationReports(false)
            store.setShowThumbnails(true)
            store.setNoProxyHosts("home.local")
            store.setServeAllowRemoteAccess(true)
            val exported = SharedPreferencesBackup.export(context)

            PreferenceManager
                .getDefaultSharedPreferences(context)
                .edit()
                .clear()
                .commit()
            val restoredStore = SettingsStore(context)
            restoredStore.setThumbnailSizeLimit(1L)
            restoredStore.setProxyPassword("other")
            restoredStore.setAppNotificationReports(true)
            restoredStore.setNoProxyHosts("other.local")
            restoredStore.setServeAllowRemoteAccess(false)
            SharedPreferencesBackup.importJson(exported, context)
            val restored = SettingsStore(context).get()
            assertEquals(123_456L, restored.thumbnailSizeLimit)
            assertEquals("proxy-secret", restored.proxyPassword)
            assertFalse(restored.appNotificationReports)
            assertTrue(restored.showThumbnails)
            assertEquals("home.local", restored.noProxyHosts)
            assertTrue(restored.serveAllowRemoteAccess)
        }
}
