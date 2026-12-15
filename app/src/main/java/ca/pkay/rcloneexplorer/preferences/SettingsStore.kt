package ca.pkay.rcloneexplorer.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Key names mirror `res/values/prefkeys.xml` and the legacy XML preference screens.
 * They remain in the default SharedPreferences file as a non-destructive compatibility mirror for
 * components that have not migrated to [SettingsStore] yet.
 */
internal object SettingsKeys {
    const val SHOW_THUMBNAILS = "pref_key_show_thumbnails"
    const val THUMBNAIL_SIZE_LIMIT = "thumbnail_max_size"
    const val WIFI_ONLY_TRANSFERS = "pref_key_wifi_only_transfers"
    const val USE_PROXY = "use_proxy"
    const val PROXY_PROTOCOL = "proxy_protocol"
    const val PROXY_HOST = "proxy_host"
    const val PROXY_PORT = "proxy_port"
    const val PROXY_USERNAME = "proxy_username"
    const val PROXY_PASSWORD = "proxy_password"
    const val THEME = "pref_key_theme"
    const val THEME_OLD = "pref_key_theme_mode"
    const val WRAP_FILENAMES = "pref_key_wrap_filenames"
    const val APP_UPDATES = "pref_key_app_updates"
    const val APP_NOTIFICATION_REPORTS = "pref_key_app_notification_reports"
    const val LOGS = "pref_key_logs"
    const val ENABLE_SAF = "pref_key_enable_saf"
    const val REFRESH_LOCAL_ALIASES = "refresh_local_aliases"
    const val ENABLE_VCP = "vcp_enable"
    const val VCP_DECLARE_LOCAL = "vcp_declare_local"
    const val VCP_GRANT_ALL = "vcp_grant_all"
    const val MIGRATION_MARKER = "settings_shared_prefs_migrated_v1"
}

internal const val DEFAULT_SHOW_THUMBNAILS = true
internal const val DEFAULT_THUMBNAIL_SIZE_LIMIT = 1_048_576L
internal const val DEFAULT_PROXY_PROTOCOL = "http"
internal const val DEFAULT_PROXY_HOST = "example.com"
internal const val DEFAULT_PROXY_PORT = 8080
internal const val DEFAULT_THEME = "0"
internal const val DEFAULT_WRAP_FILENAMES = true
internal const val DEFAULT_REFRESH_LOCAL_ALIASES = true
internal const val DEFAULT_VCP_DECLARE_LOCAL = true

/** Immutable snapshot of the preference values owned by the settings screens. */
data class SettingsSnapshot(
    val showThumbnails: Boolean = true,
    val thumbnailSizeLimit: Long = 1_048_576L,
    val wifiOnlyTransfers: Boolean = false,
    val useProxy: Boolean = false,
    val proxyProtocol: String = "http",
    val proxyHost: String = "example.com",
    val proxyPort: Int = 8080,
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    val theme: String = "0",
    val wrapFilenames: Boolean = true,
    val appUpdates: Boolean = false,
    val appNotificationReports: Boolean = false,
    val logs: Boolean = false,
    val enableSaf: Boolean = false,
    val refreshLocalAliases: Boolean = true,
    val enableVcp: Boolean = false,
    val vcpDeclareLocal: Boolean = true,
    val vcpGrantAll: Boolean = false,
)

private val markerKey = booleanPreferencesKey(SettingsKeys.MIGRATION_MARKER)

private val boolSettingKeys =
    mapOf(
        SettingsKeys.SHOW_THUMBNAILS to booleanPreferencesKey(SettingsKeys.SHOW_THUMBNAILS),
        SettingsKeys.WIFI_ONLY_TRANSFERS to booleanPreferencesKey(SettingsKeys.WIFI_ONLY_TRANSFERS),
        SettingsKeys.USE_PROXY to booleanPreferencesKey(SettingsKeys.USE_PROXY),
        SettingsKeys.WRAP_FILENAMES to booleanPreferencesKey(SettingsKeys.WRAP_FILENAMES),
        SettingsKeys.APP_UPDATES to booleanPreferencesKey(SettingsKeys.APP_UPDATES),
        SettingsKeys.APP_NOTIFICATION_REPORTS to
            booleanPreferencesKey(SettingsKeys.APP_NOTIFICATION_REPORTS),
        SettingsKeys.LOGS to booleanPreferencesKey(SettingsKeys.LOGS),
        SettingsKeys.ENABLE_SAF to booleanPreferencesKey(SettingsKeys.ENABLE_SAF),
        SettingsKeys.REFRESH_LOCAL_ALIASES to
            booleanPreferencesKey(SettingsKeys.REFRESH_LOCAL_ALIASES),
        SettingsKeys.ENABLE_VCP to booleanPreferencesKey(SettingsKeys.ENABLE_VCP),
        SettingsKeys.VCP_DECLARE_LOCAL to booleanPreferencesKey(SettingsKeys.VCP_DECLARE_LOCAL),
        SettingsKeys.VCP_GRANT_ALL to booleanPreferencesKey(SettingsKeys.VCP_GRANT_ALL),
    )

private val longSettingKeys =
    mapOf(
        SettingsKeys.THUMBNAIL_SIZE_LIMIT to
            longPreferencesKey(SettingsKeys.THUMBNAIL_SIZE_LIMIT),
    )

private val intSettingKeys =
    mapOf(
        SettingsKeys.PROXY_PORT to intPreferencesKey(SettingsKeys.PROXY_PORT),
    )

private val stringSettingKeys =
    mapOf(
        SettingsKeys.PROXY_PROTOCOL to stringPreferencesKey(SettingsKeys.PROXY_PROTOCOL),
        SettingsKeys.PROXY_HOST to stringPreferencesKey(SettingsKeys.PROXY_HOST),
        SettingsKeys.PROXY_USERNAME to stringPreferencesKey(SettingsKeys.PROXY_USERNAME),
        SettingsKeys.PROXY_PASSWORD to stringPreferencesKey(SettingsKeys.PROXY_PASSWORD),
        SettingsKeys.THEME to stringPreferencesKey(SettingsKeys.THEME),
    )

internal val legacySettingKeys: Set<String> =
    boolSettingKeys.keys + longSettingKeys.keys + intSettingKeys.keys + stringSettingKeys.keys

private fun copyLegacyInto(
    current: MutablePreferences,
    legacy: SharedPreferences,
    overwrite: Boolean,
) {
    val values = legacy.all
    boolSettingKeys.forEach { (name, key) ->
        val value = values[name] as? Boolean ?: return@forEach
        if (overwrite || current[key] == null) current[key] = value
    }
    longSettingKeys.forEach { (name, key) ->
        val value =
            when (val raw = values[name]) {
                is Number -> raw.toLong()
                is String -> raw.toLongOrNull()
                else -> null
            } ?: return@forEach
        if (overwrite || current[key] == null) current[key] = value
    }
    intSettingKeys.forEach { (name, key) ->
        val value =
            when (val raw = values[name]) {
                is Number -> raw.toInt()
                is String -> raw.toIntOrNull()
                else -> null
            } ?: return@forEach
        if (overwrite || current[key] == null) current[key] = value
    }
    stringSettingKeys.forEach { (name, key) ->
        val value =
            when (val raw = values[name]) {
                is String -> raw
                is Number, is Boolean -> raw.toString()
                else -> null
            } ?: return@forEach
        if (overwrite || current[key] == null) current[key] = value
    }
    val themeKey = stringSettingKeys.getValue(SettingsKeys.THEME)
    if (current[themeKey] == null) {
        val oldTheme = values[SettingsKeys.THEME_OLD]
        val migrated =
            when (oldTheme) {
                is Number, is String -> oldTheme.toString()
                else -> null
            }
        if (migrated != null) {
            current[themeKey] = migrated
            // Keep the old key (non-destructive) while making the new key visible to legacy readers.
            legacy.edit().putString(SettingsKeys.THEME, migrated).apply()
        }
    }
}

private fun copyLegacyIntoPreferences(
    current: Preferences,
    legacy: SharedPreferences,
    overwrite: Boolean,
): Preferences {
    val mutable = current.toMutablePreferences()
    copyLegacyInto(mutable, legacy, overwrite)
    mutable[markerKey] = true
    return mutable.toPreferences()
}

/**
 * One-way, non-destructive, idempotent migration from the default SharedPreferences file.
 *
 * Values are copied into DataStore but intentionally left in SharedPreferences because several
 * legacy components still read them directly. A marker prevents a later app start from
 * overwriting newer DataStore values with the stale compatibility mirror.
 */
internal class LegacySettingsMigration(
    private val legacy: SharedPreferences,
) : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean = currentData[markerKey] != true

    override suspend fun migrate(currentData: Preferences): Preferences =
        copyLegacyIntoPreferences(currentData, legacy, overwrite = false)

    override suspend fun cleanUp() {
        // Deliberately keep the legacy SharedPreferences entries for un-migrated readers.
    }
}

internal fun settingsMigrations(legacy: SharedPreferences): List<DataMigration<Preferences>> =
    listOf(LegacySettingsMigration(legacy))

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    produceMigrations = { context ->
        settingsMigrations(PreferenceManager.getDefaultSharedPreferences(context))
    },
)

/**
 * Typed, DataStore-backed settings seam.
 *
 * New Compose settings screens read and write through this store. Writes are mirrored into the
 * legacy SharedPreferences file so existing components keep their behavior until they migrate.
 */
class SettingsStore internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val legacy: SharedPreferences?,
) {
    constructor(context: Context) : this(
        context.applicationContext.settingsDataStore,
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext),
    )

    private val preferences: Flow<Preferences> =
        dataStore.data.catch { error ->
            if (error is IOException) {
                emit(emptyPreferences())
            } else {
                throw error
            }
        }

    val settings: Flow<SettingsSnapshot> = preferences.map(::toSnapshot)

    suspend fun get(): SettingsSnapshot = settings.first()

    private fun toSnapshot(preferences: Preferences): SettingsSnapshot {
        fun bool(
            name: String,
            default: Boolean,
        ): Boolean = preferences[boolSettingKeys.getValue(name)] ?: default

        fun string(
            name: String,
            default: String,
        ): String = preferences[stringSettingKeys.getValue(name)] ?: default

        return SettingsSnapshot(
            showThumbnails = bool(SettingsKeys.SHOW_THUMBNAILS, DEFAULT_SHOW_THUMBNAILS),
            thumbnailSizeLimit =
                preferences[longSettingKeys.getValue(SettingsKeys.THUMBNAIL_SIZE_LIMIT)]
                    ?: DEFAULT_THUMBNAIL_SIZE_LIMIT,
            wifiOnlyTransfers = bool(SettingsKeys.WIFI_ONLY_TRANSFERS, false),
            useProxy = bool(SettingsKeys.USE_PROXY, false),
            proxyProtocol = string(SettingsKeys.PROXY_PROTOCOL, DEFAULT_PROXY_PROTOCOL),
            proxyHost = string(SettingsKeys.PROXY_HOST, DEFAULT_PROXY_HOST),
            proxyPort =
                preferences[intSettingKeys.getValue(SettingsKeys.PROXY_PORT)]
                    ?: DEFAULT_PROXY_PORT,
            proxyUsername = string(SettingsKeys.PROXY_USERNAME, ""),
            proxyPassword = string(SettingsKeys.PROXY_PASSWORD, ""),
            theme = string(SettingsKeys.THEME, DEFAULT_THEME),
            wrapFilenames = bool(SettingsKeys.WRAP_FILENAMES, DEFAULT_WRAP_FILENAMES),
            appUpdates = bool(SettingsKeys.APP_UPDATES, false),
            appNotificationReports = bool(SettingsKeys.APP_NOTIFICATION_REPORTS, false),
            logs = bool(SettingsKeys.LOGS, false),
            enableSaf = bool(SettingsKeys.ENABLE_SAF, false),
            refreshLocalAliases =
                bool(SettingsKeys.REFRESH_LOCAL_ALIASES, DEFAULT_REFRESH_LOCAL_ALIASES),
            enableVcp = bool(SettingsKeys.ENABLE_VCP, false),
            vcpDeclareLocal = bool(SettingsKeys.VCP_DECLARE_LOCAL, DEFAULT_VCP_DECLARE_LOCAL),
            vcpGrantAll = bool(SettingsKeys.VCP_GRANT_ALL, false),
        )
    }

    private suspend fun writeBoolean(
        name: String,
        value: Boolean,
    ) {
        val key = boolSettingKeys.getValue(name)
        dataStore.edit { it[key] = value }
        mirror { putBoolean(name, value) }
    }

    private suspend fun writeLong(
        name: String,
        value: Long,
    ) {
        val key = longSettingKeys.getValue(name)
        dataStore.edit { it[key] = value }
        mirror { putLong(name, value) }
    }

    private suspend fun writeInt(
        name: String,
        value: Int,
    ) {
        val key = intSettingKeys.getValue(name)
        dataStore.edit { it[key] = value }
        mirror { putInt(name, value) }
    }

    private suspend fun writeString(
        name: String,
        value: String,
    ) {
        val key = stringSettingKeys.getValue(name)
        dataStore.edit { it[key] = value }
        mirror { putString(name, value) }
    }

    private suspend fun mirror(block: SharedPreferences.Editor.() -> Unit) {
        val legacyPreferences = legacy ?: return
        withContext(Dispatchers.IO) {
            legacyPreferences.edit().apply(block).commit()
        }
    }

    suspend fun setShowThumbnails(value: Boolean) = writeBoolean(SettingsKeys.SHOW_THUMBNAILS, value)

    suspend fun setThumbnailSizeLimit(bytes: Long) = writeLong(SettingsKeys.THUMBNAIL_SIZE_LIMIT, bytes)

    suspend fun setWifiOnlyTransfers(value: Boolean) = writeBoolean(SettingsKeys.WIFI_ONLY_TRANSFERS, value)

    suspend fun setUseProxy(value: Boolean) = writeBoolean(SettingsKeys.USE_PROXY, value)

    suspend fun setProxyProtocol(value: String) = writeString(SettingsKeys.PROXY_PROTOCOL, value)

    suspend fun setProxyHost(value: String) = writeString(SettingsKeys.PROXY_HOST, value)

    suspend fun setProxyPort(value: Int) = writeInt(SettingsKeys.PROXY_PORT, value)

    suspend fun setProxyUsername(value: String) = writeString(SettingsKeys.PROXY_USERNAME, value)

    suspend fun setProxyPassword(value: String) = writeString(SettingsKeys.PROXY_PASSWORD, value)

    suspend fun setTheme(value: String) = writeString(SettingsKeys.THEME, value)

    suspend fun setWrapFilenames(value: Boolean) = writeBoolean(SettingsKeys.WRAP_FILENAMES, value)

    suspend fun setAppUpdates(value: Boolean) = writeBoolean(SettingsKeys.APP_UPDATES, value)

    suspend fun setAppNotificationReports(value: Boolean) = writeBoolean(SettingsKeys.APP_NOTIFICATION_REPORTS, value)

    suspend fun setLogs(value: Boolean) = writeBoolean(SettingsKeys.LOGS, value)

    suspend fun setEnableSaf(value: Boolean) = writeBoolean(SettingsKeys.ENABLE_SAF, value)

    suspend fun setRefreshLocalAliases(value: Boolean) = writeBoolean(SettingsKeys.REFRESH_LOCAL_ALIASES, value)

    suspend fun setEnableVcp(value: Boolean) = writeBoolean(SettingsKeys.ENABLE_VCP, value)

    suspend fun setVcpDeclareLocal(value: Boolean) = writeBoolean(SettingsKeys.VCP_DECLARE_LOCAL, value)

    suspend fun setVcpGrantAll(value: Boolean) = writeBoolean(SettingsKeys.VCP_GRANT_ALL, value)

    /**
     * Re-applies the legacy SharedPreferences values to DataStore. Used after a backup import,
     * which still writes the compatibility mirror directly.
     */
    suspend fun refreshFromLegacyPreferences() {
        val legacyPreferences = legacy ?: return
        dataStore.edit { current ->
            copyLegacyInto(current, legacyPreferences, overwrite = true)
            current[markerKey] = true
        }
    }
}
