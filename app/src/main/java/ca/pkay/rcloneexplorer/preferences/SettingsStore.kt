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
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    const val NO_PROXY_HOSTS = "no_proxy_hosts"
    const val THEME = "pref_key_theme"
    const val THEME_OLD = "pref_key_theme_mode"
    const val WRAP_FILENAMES = "pref_key_wrap_filenames"
    const val APP_UPDATES = "pref_key_app_updates"
    const val APP_NOTIFICATION_REPORTS = "pref_key_app_notification_reports"
    const val LOGS = "pref_key_logs"
    const val SERVE_ALLOW_REMOTE_ACCESS = "choice_serve_allow_ext"
    const val ENABLE_SAF = "pref_key_enable_saf"
    const val REFRESH_LOCAL_ALIASES = "refresh_local_aliases"
    const val ENABLE_VCP = "vcp_enable"
    const val VCP_DECLARE_LOCAL = "vcp_declare_local"
    const val VCP_GRANT_ALL = "vcp_grant_all"
    const val MIGRATION_MARKER = "settings_shared_prefs_migrated_v1"
    const val MIGRATION_MARKER_V2 = "settings_shared_prefs_migrated_v2"
}

internal const val DEFAULT_SHOW_THUMBNAILS = false
internal const val DEFAULT_THUMBNAIL_SIZE_LIMIT = 20_971_520L
internal const val DEFAULT_WIFI_ONLY_TRANSFERS = false
internal const val DEFAULT_USE_PROXY = false
internal const val DEFAULT_PROXY_PROTOCOL = "http"
internal const val DEFAULT_PROXY_HOST = "localhost"
internal const val DEFAULT_PROXY_PORT = 8080
internal const val DEFAULT_PROXY_USERNAME = ""
internal const val DEFAULT_PROXY_PASSWORD = ""
internal const val DEFAULT_NO_PROXY_HOSTS = "localhost"
internal const val DEFAULT_THEME = "0"
internal const val DEFAULT_WRAP_FILENAMES = true
internal const val DEFAULT_APP_UPDATES = false
internal const val DEFAULT_APP_NOTIFICATION_REPORTS = true
internal const val DEFAULT_LOGS = false
internal const val DEFAULT_SERVE_ALLOW_REMOTE_ACCESS = false
internal const val DEFAULT_ENABLE_SAF = false
internal const val DEFAULT_REFRESH_LOCAL_ALIASES = true
internal const val DEFAULT_ENABLE_VCP = false
internal const val DEFAULT_VCP_DECLARE_LOCAL = true
internal const val DEFAULT_VCP_GRANT_ALL = false

/** Immutable snapshot of the preference values owned by the settings screens. */
data class SettingsSnapshot(
    val showThumbnails: Boolean = DEFAULT_SHOW_THUMBNAILS,
    val thumbnailSizeLimit: Long = DEFAULT_THUMBNAIL_SIZE_LIMIT,
    val wifiOnlyTransfers: Boolean = DEFAULT_WIFI_ONLY_TRANSFERS,
    val useProxy: Boolean = DEFAULT_USE_PROXY,
    val proxyProtocol: String = DEFAULT_PROXY_PROTOCOL,
    val proxyHost: String = DEFAULT_PROXY_HOST,
    val proxyPort: Int = DEFAULT_PROXY_PORT,
    val proxyUsername: String = DEFAULT_PROXY_USERNAME,
    val proxyPassword: String = DEFAULT_PROXY_PASSWORD,
    val noProxyHosts: String = DEFAULT_NO_PROXY_HOSTS,
    val theme: String = DEFAULT_THEME,
    val wrapFilenames: Boolean = DEFAULT_WRAP_FILENAMES,
    val appUpdates: Boolean = DEFAULT_APP_UPDATES,
    val appNotificationReports: Boolean = DEFAULT_APP_NOTIFICATION_REPORTS,
    val logs: Boolean = DEFAULT_LOGS,
    val serveAllowRemoteAccess: Boolean = DEFAULT_SERVE_ALLOW_REMOTE_ACCESS,
    val enableSaf: Boolean = DEFAULT_ENABLE_SAF,
    val refreshLocalAliases: Boolean = DEFAULT_REFRESH_LOCAL_ALIASES,
    val enableVcp: Boolean = DEFAULT_ENABLE_VCP,
    val vcpDeclareLocal: Boolean = DEFAULT_VCP_DECLARE_LOCAL,
    val vcpGrantAll: Boolean = DEFAULT_VCP_GRANT_ALL,
)

private val markerKey = booleanPreferencesKey(SettingsKeys.MIGRATION_MARKER)
private val markerV2Key = booleanPreferencesKey(SettingsKeys.MIGRATION_MARKER_V2)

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
        SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS to
            booleanPreferencesKey(SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS),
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
        SettingsKeys.NO_PROXY_HOSTS to stringPreferencesKey(SettingsKeys.NO_PROXY_HOSTS),
        SettingsKeys.THEME to stringPreferencesKey(SettingsKeys.THEME),
    )

internal val legacySettingKeys: Set<String> =
    boolSettingKeys.keys + longSettingKeys.keys + intSettingKeys.keys + stringSettingKeys.keys

private fun <T> MutablePreferences.putLegacyValue(
    key: Preferences.Key<T>,
    value: T?,
    overwrite: Boolean,
) {
    if (value != null && (overwrite || this[key] == null)) {
        this[key] = value
    }
}

private fun MutablePreferences.copyLegacyBooleans(
    values: Map<String, *>,
    overwrite: Boolean,
) {
    boolSettingKeys.forEach { (name, key) ->
        putLegacyValue(key, values[name] as? Boolean, overwrite)
    }
}

private fun MutablePreferences.copyLegacyLongs(
    values: Map<String, *>,
    overwrite: Boolean,
) {
    longSettingKeys.forEach { (name, key) ->
        val value =
            when (val raw = values[name]) {
                is Number -> raw.toLong()
                is String -> raw.toLongOrNull()
                else -> null
            }
        putLegacyValue(key, value, overwrite)
    }
}

private fun MutablePreferences.copyLegacyInts(
    values: Map<String, *>,
    overwrite: Boolean,
) {
    intSettingKeys.forEach { (name, key) ->
        val value =
            when (val raw = values[name]) {
                is Number -> raw.toInt()
                is String -> raw.toIntOrNull()
                else -> null
            }
        putLegacyValue(key, value, overwrite)
    }
}

private fun MutablePreferences.copyLegacyStrings(
    values: Map<String, *>,
    overwrite: Boolean,
) {
    stringSettingKeys.forEach { (name, key) ->
        val value =
            when (val raw = values[name]) {
                is String -> raw
                is Number, is Boolean -> raw.toString()
                else -> null
            }
        putLegacyValue(key, value, overwrite)
    }
}

private fun copyLegacyTheme(
    current: MutablePreferences,
    legacy: SharedPreferences,
    values: Map<String, *>,
) {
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
            ConfigFileCoordinator.withPreferencesLock {
                legacy.edit().putString(SettingsKeys.THEME, migrated).apply()
            }
        }
    }
}

private data class LegacyCopyOptions(
    val keys: Set<String> = legacySettingKeys,
    val clearFirst: Boolean = false,
    val migrateTheme: Boolean = true,
)

private fun copyLegacyInto(
    current: MutablePreferences,
    legacy: SharedPreferences,
    overwrite: Boolean,
    options: LegacyCopyOptions = LegacyCopyOptions(),
) {
    if (options.clearFirst) {
        boolSettingKeys.values.forEach { current.remove(it) }
        longSettingKeys.values.forEach { current.remove(it) }
        intSettingKeys.values.forEach { current.remove(it) }
        stringSettingKeys.values.forEach { current.remove(it) }
    }
    val allValues = legacy.all
    val values = allValues.filterKeys { it in options.keys }
    current.copyLegacyBooleans(values, overwrite)
    current.copyLegacyLongs(values, overwrite)
    current.copyLegacyInts(values, overwrite)
    current.copyLegacyStrings(values, overwrite)
    if (options.migrateTheme && SettingsKeys.THEME in options.keys) {
        copyLegacyTheme(current, legacy, allValues)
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
    mutable[markerV2Key] = true
    return mutable.toPreferences()
}

/**
 * One-way, non-destructive, idempotent migration from the default SharedPreferences file.
 *
 * Values are copied into DataStore but intentionally left in SharedPreferences because several
 * legacy components still read them directly. Versioned markers prevent a later app start from
 * overwriting newer DataStore values with the stale compatibility mirror, while still importing
 * keys added to the schema in a later version.
 */
internal class LegacySettingsMigration(
    private val legacy: SharedPreferences,
) : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData[markerKey] != true || currentData[markerV2Key] != true

    override suspend fun migrate(currentData: Preferences): Preferences =
        copyLegacyIntoPreferences(currentData, legacy, overwrite = false)

    override suspend fun cleanUp() {
        // Deliberately keep the legacy SharedPreferences entries for un-migrated readers.
    }
}

internal fun settingsMigrations(legacy: SharedPreferences): List<DataMigration<Preferences>> =
    listOf(LegacySettingsMigration(legacy))

private fun settingsDataStore(context: Context): DataStore<Preferences> =
    applicationPreferencesDataStore(context, "settings") { appContext ->
        settingsMigrations(PreferenceManager.getDefaultSharedPreferences(appContext))
    }

private fun toSettingsSnapshot(preferences: Preferences): SettingsSnapshot {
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
        wifiOnlyTransfers = bool(SettingsKeys.WIFI_ONLY_TRANSFERS, DEFAULT_WIFI_ONLY_TRANSFERS),
        useProxy = bool(SettingsKeys.USE_PROXY, DEFAULT_USE_PROXY),
        proxyProtocol = string(SettingsKeys.PROXY_PROTOCOL, DEFAULT_PROXY_PROTOCOL),
        proxyHost = string(SettingsKeys.PROXY_HOST, DEFAULT_PROXY_HOST),
        proxyPort =
            preferences[intSettingKeys.getValue(SettingsKeys.PROXY_PORT)]
                ?: DEFAULT_PROXY_PORT,
        proxyUsername = string(SettingsKeys.PROXY_USERNAME, DEFAULT_PROXY_USERNAME),
        proxyPassword = string(SettingsKeys.PROXY_PASSWORD, DEFAULT_PROXY_PASSWORD),
        noProxyHosts = string(SettingsKeys.NO_PROXY_HOSTS, DEFAULT_NO_PROXY_HOSTS),
        theme = string(SettingsKeys.THEME, DEFAULT_THEME),
        wrapFilenames = bool(SettingsKeys.WRAP_FILENAMES, DEFAULT_WRAP_FILENAMES),
        appUpdates = bool(SettingsKeys.APP_UPDATES, DEFAULT_APP_UPDATES),
        appNotificationReports =
            bool(SettingsKeys.APP_NOTIFICATION_REPORTS, DEFAULT_APP_NOTIFICATION_REPORTS),
        logs = bool(SettingsKeys.LOGS, DEFAULT_LOGS),
        serveAllowRemoteAccess =
            bool(SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS, DEFAULT_SERVE_ALLOW_REMOTE_ACCESS),
        enableSaf = bool(SettingsKeys.ENABLE_SAF, DEFAULT_ENABLE_SAF),
        refreshLocalAliases =
            bool(SettingsKeys.REFRESH_LOCAL_ALIASES, DEFAULT_REFRESH_LOCAL_ALIASES),
        enableVcp = bool(SettingsKeys.ENABLE_VCP, DEFAULT_ENABLE_VCP),
        vcpDeclareLocal = bool(SettingsKeys.VCP_DECLARE_LOCAL, DEFAULT_VCP_DECLARE_LOCAL),
        vcpGrantAll = bool(SettingsKeys.VCP_GRANT_ALL, DEFAULT_VCP_GRANT_ALL),
    )
}

/**
 * Typed, DataStore-backed settings seam.
 *
 * New Compose settings screens read and write through this store. Writes are mirrored into the
 * legacy SharedPreferences file so existing components keep their behavior until they migrate.
 */
class SettingsStore internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val legacy: SharedPreferences?,
    private val transactionOnWait: (() -> Unit)? = null,
) {
    constructor(context: Context) : this(
        settingsDataStore(context.applicationContext),
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext),
    )

    internal constructor(
        context: Context,
        transactionOnWait: (() -> Unit)?,
    ) : this(
        settingsDataStore(context.applicationContext),
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext),
        transactionOnWait,
    )

    private val preferences: Flow<Preferences> =
        dataStore.data.catch { error ->
            if (error is IOException) {
                emit(emptyPreferences())
            } else {
                throw error
            }
        }

    val settings: Flow<SettingsSnapshot> = preferences.map(::toSettingsSnapshot)

    suspend fun get(): SettingsSnapshot = settings.first()

    /**
     * Synchronous snapshot for legacy call sites that cannot suspend (process environment setup,
     * activity theme selection, worker callbacks).
     *
     * [SettingsStore] keeps the compatibility SharedPreferences mirror in sync with DataStore on
     * every write, migration and backup import, so this reads the mirror instead of blocking on
     * DataStore. Remove this bridge once all readers are asynchronous.
     */
    fun current(): SettingsSnapshot = legacy?.let { toLegacySnapshot(it.all) } ?: SettingsSnapshot()

    internal suspend fun writeBoolean(
        name: String,
        value: Boolean,
    ) {
        val key = boolSettingKeys.getValue(name)
        ConfigFileCoordinator.withTransaction(onWait = transactionOnWait) {
            settingsLock.withLock {
                dataStore.edit { it[key] = value }
                mirror { putBoolean(name, value) }
            }
        }
    }

    internal suspend fun writeLong(
        name: String,
        value: Long,
    ) {
        val key = longSettingKeys.getValue(name)
        ConfigFileCoordinator.withTransaction(onWait = transactionOnWait) {
            settingsLock.withLock {
                dataStore.edit { it[key] = value }
                mirror { putLong(name, value) }
            }
        }
    }

    internal suspend fun writeInt(
        name: String,
        value: Int,
    ) {
        val key = intSettingKeys.getValue(name)
        ConfigFileCoordinator.withTransaction(onWait = transactionOnWait) {
            settingsLock.withLock {
                dataStore.edit { it[key] = value }
                mirror { putInt(name, value) }
            }
        }
    }

    internal suspend fun writeString(
        name: String,
        value: String,
    ) {
        val key = stringSettingKeys.getValue(name)
        ConfigFileCoordinator.withTransaction(onWait = transactionOnWait) {
            settingsLock.withLock {
                dataStore.edit { it[key] = value }
                mirror { putString(name, value) }
            }
        }
    }

    private suspend fun mirror(block: SharedPreferences.Editor.() -> Unit) {
        val legacyPreferences = legacy ?: return
        withContext(Dispatchers.IO) {
            ConfigFileCoordinator.withPreferencesLock {
                legacyPreferences.edit().apply(block).commit()
            }
        }
    }

    /**
     * Applies a parsed legacy settings update and syncs DataStore under the shared settings lock.
     * Only keys present in [importedKeys] are read back, so settings that are not part of a backup
     * (or newer optional backup fields) keep their current DataStore values.
     */
    internal suspend fun applyLegacyImport(
        importedKeys: Set<String>,
        block: SharedPreferences.Editor.() -> Unit,
        markMigrated: Boolean = true,
    ) {
        ConfigFileCoordinator.withTransaction(onWait = transactionOnWait) {
            settingsLock.withLock {
                val legacyPreferences = legacy
                if (legacyPreferences != null) {
                    val committed =
                        withContext(Dispatchers.IO) {
                            ConfigFileCoordinator.withPreferencesLock {
                                legacyPreferences.edit().apply(block).commit()
                            }
                        }
                    if (!committed) {
                        throw IOException("Unable to import preferences")
                    }
                    if (importedKeys.isNotEmpty() || markMigrated) {
                        dataStore.edit { current ->
                            copyLegacyInto(
                                current,
                                legacyPreferences,
                                overwrite = true,
                                options = LegacyCopyOptions(keys = importedKeys),
                            )
                            if (markMigrated) {
                                current[markerKey] = true
                                current[markerV2Key] = true
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Restores a full SharedPreferences snapshot and synchronizes DataStore under the shared lock.
     * Settings keys absent from the snapshot are removed so a failed import cannot leave imported
     * values behind in DataStore.
     */
    internal suspend fun restoreLegacySnapshot(snapshot: Map<String, *>) {
        ConfigFileCoordinator.withTransaction(onWait = transactionOnWait) {
            settingsLock.withLock {
                val legacyPreferences = legacy
                if (legacyPreferences != null) {
                    withContext(Dispatchers.IO) {
                        ConfigFileCoordinator.withPreferencesLock {
                            val editor = legacyPreferences.edit().clear()
                            snapshot.forEach { (key, value) -> putPreference(editor, key, value) }
                            if (!editor.commit()) {
                                throw IOException("Unable to restore preferences")
                            }
                        }
                    }
                }
                dataStore.edit { current ->
                    boolSettingKeys.values.forEach { current.remove(it) }
                    longSettingKeys.values.forEach { current.remove(it) }
                    intSettingKeys.values.forEach { current.remove(it) }
                    stringSettingKeys.values.forEach { current.remove(it) }
                    if (legacyPreferences != null) {
                        copyLegacyInto(
                            current,
                            legacyPreferences,
                            overwrite = true,
                            options = LegacyCopyOptions(clearFirst = true, migrateTheme = false),
                        )
                    }
                    current[markerKey] = true
                    current[markerV2Key] = true
                }
            }
        }
    }

    /**
     * Re-applies the legacy SharedPreferences values to DataStore. Used after a backup import,
     * which still writes the compatibility mirror directly.
     */
    suspend fun refreshFromLegacyPreferences(keys: Set<String> = legacySettingKeys) {
        val legacyPreferences = legacy ?: return
        ConfigFileCoordinator.withTransaction(onWait = transactionOnWait) {
            settingsLock.withLock {
                dataStore.edit { current ->
                    copyLegacyInto(
                        current,
                        legacyPreferences,
                        overwrite = true,
                        options = LegacyCopyOptions(keys = keys),
                    )
                    current[markerKey] = true
                    current[markerV2Key] = true
                }
            }
        }
    }
}

// SettingsStore instances are created by several legacy fragments; serialize writes so
// DataStore and the SharedPreferences compatibility mirror cannot interleave.
@Volatile
private var settingsLock = Mutex()

/**
 * Starts with a fresh settings lock for a new application instance so a cancelled or abandoned
 * write from an earlier Robolectric test cannot block writes in the next test.
 */
internal fun resetSettingsLockForApplicationStart() {
    settingsLock = Mutex()
}
