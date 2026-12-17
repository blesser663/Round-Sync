@file:Suppress("LargeClass", "TooManyFunctions")

package ca.pkay.rcloneexplorer.config

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.AndroidRemoteListStore
import ca.pkay.rcloneexplorer.preferences.SettingsKeys
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.shell.ConfigTransferCoordinator
import ca.pkay.rcloneexplorer.shell.ImportResultDecision
import ca.pkay.rcloneexplorer.workmanager.ControlledNativeProcess
import ca.pkay.rcloneexplorer.workmanager.ProcessOwnership
import ca.pkay.rcloneexplorer.workmanager.ProcessOwnershipRegistry
import ca.pkay.rcloneexplorer.workmanager.isProcessAlive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.Reader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class ConfigBackupManagerTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val configFile: File get() = File(context.filesDir, "rclone.conf")
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)

    @Before
    fun setUp() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(AppDatabase.NAME)
        ConfigurationGeneration.resetForTest(context)
        configFile.delete()
        prefs.edit().clear().commit()
        Robolectric.setupContentProvider(FakeZipProvider::class.java, AUTHORITY)
        FakeZipProvider.mimeType = "application/zip"
        FakeZipProvider.mimeTypeFailure = null
        validationLogs().forEach { it.delete() }
    }

    @After
    fun tearDown() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(AppDatabase.NAME)
        ConfigurationGeneration.resetForTest(context)
        configFile.deleteRecursively()
        File(context.filesDir, "rclone.conf-tmp").delete()
        prefs.edit().clear().commit()
        FakeZipProvider.mimeType = "application/zip"
        FakeZipProvider.mimeTypeFailure = null
        validationLogs().forEach { it.delete() }
    }

    @Test
    fun zipImportReplacesConfigurationDatabaseAndPreferences() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            val uri =
                registerZip(
                    zipBytes(
                        mapOf(
                            "rclone.conf" to "[new]\ntype = local\n",
                            "rcx.json" to IMPORTED_DATABASE_JSON,
                            "rcx.prefs" to importedPreferencesJson(),
                        ),
                    ),
                )

            val result = manager().import(uri)

            assertEquals(ConfigBackupManager.ImportResult.Success, result)
            assertEquals("[new]\ntype = local\n", configFile.readText())
            val tasks = DatabaseHandler(context).use { it.allTasks }
            assertEquals(1, tasks.size)
            assertEquals(77L, tasks.single().id)
            assertEquals("Imported task", tasks.single().title)
            assertFalse(prefs.getBoolean(context.getString(R.string.pref_key_show_thumbnails), true))
            assertEquals("new.example", prefs.getString(context.getString(R.string.pref_key_proxy_host), null))
            assertEquals("1", prefs.getString(context.getString(R.string.pref_key_theme), null))
            assertTrue(prefs.getBoolean(context.getString(R.string.pref_key_logs), false))
            val settings = SettingsStore(context).get()
            assertFalse(settings.showThumbnails)
            assertEquals("new.example", settings.proxyHost)
            assertEquals("1", settings.theme)
            assertTrue(settings.logs)
        }

    @Test
    fun successfulImportAdvancesGenerationAndReconcilesPreviousTriggers() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            val taskId = DatabaseHandler(context).use { db -> db.allTasks.single().id }
            DatabaseHandler(context).use { db ->
                db.createTrigger(
                    Trigger(7L).apply {
                        title = "Old trigger"
                        triggerTarget = taskId
                    },
                    withId = true,
                )
            }
            ConfigurationGeneration.advance(context)
            assertEquals(1L, ConfigurationGeneration.current(context))
            val reconciled = mutableListOf<Pair<Long, List<Long>>>()

            val result =
                manager(
                    successfulImportWork = { target, previousTriggerIds ->
                        reconciled += ConfigurationGeneration.current(target) to previousTriggerIds.toList()
                    },
                ).import(registerZip(zipBytes(validEntries())))

            assertEquals(ConfigBackupManager.ImportResult.Success, result)
            assertEquals(2L, ConfigurationGeneration.current(context))
            assertEquals(listOf(2L to listOf(7L)), reconciled)
            val tasks = DatabaseHandler(context).use { it.allTasks }
            assertEquals(listOf(77L), tasks.map { it.id })
        }

    @Test
    fun successfulImportLeavesReconciliationMarkerDurableUntilPostImportWorkCompletes() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            var markerDuringWork = false

            val result =
                manager(
                    successfulImportWork = { target, _ ->
                        markerDuringWork = ConfigurationGeneration.isReconciliationPending(target)
                        throw IOException("process death before reconciliation")
                    },
                ).import(registerZip(zipBytes(validEntries())))

            assertEquals(ConfigBackupManager.ImportResult.Success, result)
            assertEquals(1L, ConfigurationGeneration.current(context))
            assertTrue(markerDuringWork)
            // The failed post-import work keeps the marker for startup/worker retry.
            assertTrue(ConfigurationGeneration.isReconciliationPending(context))
        }

    @Test
    fun failedImportRollbackRestoresDatabaseAndGenerationWithoutReconcilingWork() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            ConfigurationGeneration.advance(context)
            ConfigurationGeneration.advance(context)
            val generationBefore = ConfigurationGeneration.current(context)
            val reconciled = mutableListOf<Pair<Context, List<Long>>>()
            val failingManager =
                manager(
                    databaseImporter = { json, target -> Importer.importJson(json, target) },
                    preferencesImporter = { _, target ->
                        PreferenceManager
                            .getDefaultSharedPreferences(target)
                            .edit()
                            .putBoolean(target.getString(R.string.pref_key_logs), true)
                            .commit()
                        throw IOException("simulated preferences failure")
                    },
                    successfulImportWork = { target, previousTriggerIds ->
                        reconciled += target to previousTriggerIds.toList()
                    },
                )

            val result = failingManager.import(registerZip(zipBytes(validEntries())))

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                result,
            )
            assertEquals(generationBefore, ConfigurationGeneration.current(context))
            assertTrue(reconciled.isEmpty())
            assertLiveStateUnchanged(snapshot)
            assertTrue(ConfigurationGeneration.isCurrent(context, generationBefore))
            assertNoPendingGeneration()
        }

    @Test
    fun pendingMarkerIsDurableAcrossAllMutationStagesAndClearedOnCommit() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            ConfigurationGeneration.advance(context)
            val generationBefore = ConfigurationGeneration.current(context)
            val pendingObserved = mutableListOf<Long>()
            var committedGeneration: Long? = null
            val manager =
                manager(
                    configReplacer = { staged ->
                        pendingObserved += pendingGeneration() ?: -1L
                        assertEquals(generationBefore, ConfigurationGeneration.current(context))
                        rcloneReplacer(staged)
                    },
                    preferencesImporter = { json, target ->
                        pendingObserved += pendingGeneration() ?: -1L
                        assertEquals(generationBefore, ConfigurationGeneration.current(target))
                        SharedPreferencesBackup.importJson(json, target)
                    },
                    successfulImportWork = { _, _ ->
                        assertNoPendingGeneration()
                        committedGeneration = ConfigurationGeneration.current(context)
                    },
                )

            val result = manager.import(registerZip(zipBytes(validEntries())))

            assertEquals(ConfigBackupManager.ImportResult.Success, result)
            assertEquals(listOf(generationBefore + 1L, generationBefore + 1L), pendingObserved)
            assertEquals(generationBefore + 1L, committedGeneration)
            assertEquals(generationBefore + 1L, ConfigurationGeneration.current(context))
            assertNoPendingGeneration()
            assertTrue(snapshot.isNotEmpty())
        }

    @Test
    fun failedZipGenerationCommitRestoresLiveStateAndPreviousGeneration() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            ConfigurationGeneration.advance(context)
            val generationBefore = ConfigurationGeneration.current(context)
            var reconciled = false
            val failingManager =
                manager(
                    completeImportGeneration = { target ->
                        ConfigurationGeneration.advance(target)
                        throw IOException("simulated zip generation commit failure")
                    },
                    successfulImportWork = { _, _ -> reconciled = true },
                )

            val result = failingManager.import(registerZip(zipBytes(validEntries())))

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                result,
            )
            assertEquals(generationBefore, ConfigurationGeneration.current(context))
            assertTrue(ConfigurationGeneration.isCurrent(context, generationBefore))
            assertNoPendingGeneration()
            assertFalse(reconciled)
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun failedDefaultImportDoesNotExposeTransientGenerationAdvance() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            ConfigurationGeneration.advance(context)
            val generationBefore = ConfigurationGeneration.current(context)
            var generationDuringPreferences: Long? = null
            var reconciled = false
            val failingManager =
                manager(
                    preferencesImporter = { _, target ->
                        generationDuringPreferences = ConfigurationGeneration.current(target)
                        throw IOException("simulated preferences failure")
                    },
                    successfulImportWork = { _, _ -> reconciled = true },
                )

            val result = failingManager.import(registerZip(zipBytes(validEntries())))

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                result,
            )
            assertEquals(generationBefore, generationDuringPreferences)
            assertEquals(generationBefore, ConfigurationGeneration.current(context))
            assertTrue(ConfigurationGeneration.isCurrent(context, generationBefore))
            assertFalse(reconciled)
            assertLiveStateUnchanged(snapshot)
            assertNoPendingGeneration()
        }

    @Test
    fun failedImportBeforeDatabaseReplacementDoesNotAdvanceGeneration() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            ConfigurationGeneration.advance(context)
            val generationBefore = ConfigurationGeneration.current(context)
            var reconciled = false

            val result =
                manager(
                    successfulImportWork = { _, _ -> reconciled = true },
                ).import(
                    registerZip(
                        zipBytes(
                            validEntries(
                                database = """{"tasks":[{"id":1,"filterId":99}],"trigger":[],"filters":[]}""",
                            ),
                        ),
                    ),
                )

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON),
                result,
            )
            assertEquals(generationBefore, ConfigurationGeneration.current(context))
            assertFalse(reconciled)
            assertLiveStateUnchanged(snapshot)
            assertNoPendingGeneration()
        }

    @Test
    fun zipMissingConfigFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val result = manager().import(registerZip(zipBytes(validEntries().minus("rclone.conf"))))
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun corruptZipArchiveFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = Uri.parse("content://$AUTHORITY/${System.nanoTime()}.zip")
            shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
                ByteArrayInputStream("not a zip archive".toByteArray())
            }
            val result = manager().import(uri)
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipInvalidConfigFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val result = manager(validConfig = false).import(registerZip(zipBytes(validEntries())))
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_INVALID_CONF),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipMissingDatabaseJsonFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val result = manager().import(registerZip(zipBytes(validEntries().minus("rcx.json"))))
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_NO_JSON),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipInvalidDatabaseJsonFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = registerZip(zipBytes(validEntries(database = """{"tasks":[]}""")))
            val result = manager().import(uri)
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipMissingPreferencesFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val result = manager().import(registerZip(zipBytes(validEntries().minus("rcx.prefs"))))
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_NO_JSON),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipInvalidPreferencesJsonFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = registerZip(zipBytes(validEntries(preferences = "{not-json")))
            val result = manager().import(uri)
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipInvalidThemeFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val badPreferences =
                JSONObject(importedPreferencesJson())
                    .put("isDarkTheme", "not-a-theme")
                    .toString()
            val uri = registerZip(zipBytes(validEntries(preferences = badPreferences)))
            val result = manager().import(uri)
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipInvalidOptionalPreferencesFieldsFailWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val invalidFields =
                listOf(
                    "thumbnailSizeLimit" to "not-a-number",
                    "proxyPassword" to JSONObject.NULL,
                    "appNotificationReports" to "not-a-boolean",
                    "allowWhileIdle" to "not-a-boolean",
                )
            invalidFields.forEach { (field, value) ->
                val invalidPreferences =
                    JSONObject(importedPreferencesJson())
                        .put(field, value)
                        .toString()
                val result =
                    manager().import(
                        registerZip(zipBytes(validEntries(preferences = invalidPreferences))),
                    )
                assertEquals(
                    ConfigBackupManager.ImportResult.Failure(
                        ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON,
                    ),
                    result,
                )
                assertLiveStateUnchanged(snapshot)
            }
        }

    @Test
    fun failedPreferencesImportRollsBackMirrorAndDataStoreAfterCommit() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            seedAllSettings()
            val expectedPrefs = prefs.all.toMap()
            val expectedSettings = SettingsStore(context).get()
            val importedPreferences =
                JSONObject(importedPreferencesJson())
                    .put("showThumbnails", false)
                    .put("thumbnailSizeLimit", 99L)
                    .put("proxyHost", "new.example")
                    .put("proxyPassword", "imported-secret")
                    .put("appNotificationReports", false)
                    .put("useLogs", true)
                    .put("isDarkTheme", "1")
                    .toString()
            val failingManager =
                manager(
                    preferencesImporter = { json, target ->
                        SharedPreferencesBackup.importJson(json, target)
                        throw IOException("simulated failure after preferences commit")
                    },
                )

            val result =
                failingManager.import(
                    registerZip(zipBytes(validEntries(preferences = importedPreferences))),
                )

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                result,
            )
            assertEquals(expectedPrefs, prefs.all.toMap())
            assertEquals(expectedSettings, SettingsStore(context).get())
        }

    @Test
    fun failedPreferencesImportClearsDataStoreKeysAbsentFromSnapshot() =
        runBlocking(Dispatchers.IO) {
            SettingsStore(context).restoreLegacySnapshot(emptyMap<String, Any>())
            val snapshot = seedLiveState()
            SettingsStore(context).refreshFromLegacyPreferences()
            val expectedSettings = SettingsStore(context).get()
            val importedPreferences =
                JSONObject(importedPreferencesJson())
                    .put("showThumbnails", false)
                    .put("thumbnailSizeLimit", 99L)
                    .put("proxyHost", "new.example")
                    .put("proxyPassword", "imported-secret")
                    .put("appNotificationReports", false)
                    .put("useLogs", true)
                    .toString()
            val failingManager =
                manager(
                    preferencesImporter = { json, target ->
                        SharedPreferencesBackup.importJson(json, target)
                        throw IOException("simulated failure after preferences commit")
                    },
                )

            val result =
                failingManager.import(
                    registerZip(zipBytes(validEntries(preferences = importedPreferences))),
                )

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                result,
            )
            assertLiveStateUnchanged(snapshot)
            assertEquals(expectedSettings, SettingsStore(context).get())
        }

    @Test
    fun cancelledImportRestoresStateAndRethrowsCancellation() =
        runBlocking(Dispatchers.IO) {
            SettingsStore(context).restoreLegacySnapshot(emptyMap<String, Any>())
            val snapshot = seedLiveState()
            ConfigurationGeneration.advance(context)
            val generationBefore = ConfigurationGeneration.current(context)
            SettingsStore(context).refreshFromLegacyPreferences()
            val expectedSettings = SettingsStore(context).get()
            val importedPreferences =
                JSONObject(importedPreferencesJson())
                    .put("proxyHost", "new.example")
                    .put("proxyPassword", "imported-secret")
                    .put("appNotificationReports", false)
                    .toString()
            val cancellingManager =
                manager(
                    preferencesImporter = { json, target ->
                        SharedPreferencesBackup.importJson(json, target)
                        throw CancellationException("simulated cancellation")
                    },
                )

            val error =
                try {
                    cancellingManager.import(
                        registerZip(zipBytes(validEntries(preferences = importedPreferences))),
                    )
                    null
                } catch (e: CancellationException) {
                    e
                }

            assertNotNull(error)
            assertLiveStateUnchanged(snapshot)
            assertEquals(expectedSettings, SettingsStore(context).get())
            assertEquals(generationBefore, ConfigurationGeneration.current(context))
            assertTrue(ConfigurationGeneration.isCurrent(context, generationBefore))
            assertNoPendingGeneration()
        }

    @Test
    fun cancellationDuringSingleFileValidationStopsBeforeReplacement() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            FakeZipProvider.mimeType = null
            val uri = registerBytes("[single]\ntype = local\n".toByteArray(), "single.conf")
            var validated = false
            val job =
                launch {
                    val owner = this
                    val executor =
                        ProcessExecutor { _, _ ->
                            validated = true
                            owner.cancel()
                            ProcessBuilder("sh", "-c", "exit 0").start()
                        }
                    manager(executor = executor).importOnIo(uri)
                }
            job.join()

            assertTrue(validated)
            assertTrue(job.isCancelled)
            assertLiveStateUnchanged(snapshot)
            assertNoBackupStagingOrSourceTemps()
        }

    @Test
    fun cancellationDuringDatabaseImportRollsBackBeforeApplyingPreferences() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            ConfigurationGeneration.advance(context)
            val generationBefore = ConfigurationGeneration.current(context)
            val uri = registerZip(zipBytes(validEntries()))
            var preferencesStarted = false
            val job =
                launch {
                    val owner = this
                    manager(
                        databaseImporter = { json, target ->
                            Importer.importJson(json, target)
                            assertEquals(generationBefore + 1L, ConfigurationGeneration.current(target))
                            owner.cancel()
                        },
                        preferencesImporter = { _, _ -> preferencesStarted = true },
                    ).importOnIo(uri)
                }
            job.join()

            assertTrue(job.isCancelled)
            assertFalse(preferencesStarted)
            assertLiveStateUnchanged(snapshot)
            assertNoBackupStagingOrSourceTemps()
            assertEquals(generationBefore, ConfigurationGeneration.current(context))
            assertTrue(ConfigurationGeneration.isCurrent(context, generationBefore))
            assertNoPendingGeneration()
        }

    @Test
    fun cancellationDuringZipValidationStopsBeforeReplacement() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = registerZip(zipBytes(validEntries()))
            var validated = false
            var replacements = 0
            val job =
                launch {
                    val owner = this
                    val executor =
                        ProcessExecutor { _, _ ->
                            validated = true
                            owner.cancel()
                            ProcessBuilder("sh", "-c", "exit 0").start()
                        }
                    manager(
                        executor = executor,
                        configReplacer = {
                            replacements++
                            configFile.writeText("[new]\ntype = local\n")
                        },
                    ).importOnIo(uri)
                }
            job.join()

            assertTrue(validated)
            assertTrue(job.isCancelled)
            assertEquals(0, replacements)
            assertLiveStateUnchanged(snapshot)
            assertNoBackupStagingOrSourceTemps()
        }

    @Test
    fun cancellationDuringRunningSingleFileValidationDestroysProcessAndReleasesTransaction() =
        runBlocking(Dispatchers.Default) {
            val snapshot = seedLiveState()
            FakeZipProvider.mimeType = null
            val uri = registerBytes("[single]\ntype = local\n".toByteArray(), "single.conf")
            val process = BlockingValidationProcess()
            var replacements = 0
            var safPreferenceRead = false
            var cleanupRan = false
            var published: ImportResultDecision? = null
            val job =
                launch {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = {
                            safPreferenceRead = true
                            throw ClassCastException("Invalid preference type")
                        },
                        importConfig = {
                            manager(
                                executor = ProcessExecutor { _, _ -> process },
                                configReplacer = {
                                    replacements++
                                    configFile.writeText("[new]\ntype = local\n")
                                },
                            ).importOnIo(uri)
                        },
                        clearPreferences = {
                            cleanupRan = true
                            true
                        },
                        publishResult = { published = it },
                    )
                }
            try {
                assertTrue(process.waitStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(process.destroyed.get())
                assertTrue(process.streamsClosed.await(5, TimeUnit.SECONDS))
                assertEquals(0, replacements)
                assertFalse(safPreferenceRead)
                assertFalse(cleanupRan)
                assertNull(published)
                assertLiveStateUnchanged(snapshot)
                assertNoBackupStagingOrSourceTemps()
                assertTrue(importTempFiles().isEmpty())
                assertTrue(validationLogs().isEmpty())
                assertEquals(
                    "available",
                    withTimeout(2_000) { ConfigFileCoordinator.withTransaction { "available" } },
                )
            } finally {
                process.destroy()
            }
        }

    @Test
    fun cancellationDuringRunningZipValidationDestroysProcessAndCleansTransaction() =
        runBlocking(Dispatchers.Default) {
            val snapshot = seedLiveState()
            val uri = registerZip(zipBytes(validEntries()))
            val process = BlockingValidationProcess()
            var replacements = 0
            var safPreferenceRead = false
            var cleanupRan = false
            var published: ImportResultDecision? = null
            val job =
                launch {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = {
                            safPreferenceRead = true
                            throw ClassCastException("Invalid preference type")
                        },
                        importConfig = {
                            manager(
                                executor = ProcessExecutor { _, _ -> process },
                                configReplacer = {
                                    replacements++
                                    configFile.writeText("[new]\ntype = local\n")
                                },
                            ).importOnIo(uri)
                        },
                        clearPreferences = {
                            cleanupRan = true
                            true
                        },
                        publishResult = { published = it },
                    )
                }
            try {
                assertTrue(process.waitStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(process.destroyed.get())
                assertTrue(process.streamsClosed.await(5, TimeUnit.SECONDS))
                assertEquals(0, replacements)
                assertFalse(safPreferenceRead)
                assertFalse(cleanupRan)
                assertNull(published)
                assertLiveStateUnchanged(snapshot)
                assertNoBackupStagingOrSourceTemps()
                assertTrue(importTempFiles().isEmpty())
                assertTrue(validationLogs().isEmpty())
                assertEquals(
                    "available",
                    withTimeout(2_000) { ConfigFileCoordinator.withTransaction { "available" } },
                )
            } finally {
                process.destroy()
            }
        }

    @Test
    fun cancellationWhileStagingBlockedBackupSourceReleasesTransactionAndCleansTemp() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val stream = BlockingInputStream()
            val uri = Uri.parse("content://$AUTHORITY/blocked-${System.nanoTime()}.zip")
            shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { stream }
            var safPreferenceRead = false
            var cleanupRan = false
            var published: ImportResultDecision? = null
            val job =
                launch(Dispatchers.Default) {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = {
                            safPreferenceRead = true
                            throw ClassCastException("Invalid preference type")
                        },
                        importConfig = { manager().importOnIo(uri) },
                        clearPreferences = {
                            cleanupRan = true
                            true
                        },
                        publishResult = { published = it },
                    )
                }
            try {
                assertTrue(stream.readStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(stream.interrupted.get())
                assertTrue(stream.closed.await(5, TimeUnit.SECONDS))
                assertFalse(safPreferenceRead)
                assertFalse(cleanupRan)
                assertNull(published)
                assertLiveStateUnchanged(snapshot)
                assertNoBackupStagingOrSourceTemps()
                assertTrue(importTempFiles().isEmpty())
                assertTrue(validationLogs().isEmpty())
                assertEquals(
                    "available",
                    withTimeout(2_000) { ConfigFileCoordinator.withTransaction { "available" } },
                )
            } finally {
                stream.release()
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun cancellationDuringBlockedZipExtractionReleasesTransactionAndCleansStaging() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = registerZip(zipBytes(validEntries()))
            val stream = BlockingInputStream()
            var safPreferenceRead = false
            var cleanupRan = false
            var published: ImportResultDecision? = null
            val blockedManager =
                managerWithFileOperations(
                    extractZipEntry = { _, entryName, target ->
                        if (entryName == "rclone.conf") {
                            ConfigFileCoordinator.copyStreamCancellable(stream, target)
                            target
                        } else {
                            null
                        }
                    },
                )
            val job =
                launch(Dispatchers.Default) {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = {
                            safPreferenceRead = true
                            throw ClassCastException("Invalid preference type")
                        },
                        importConfig = { blockedManager.importOnIo(uri) },
                        clearPreferences = {
                            cleanupRan = true
                            true
                        },
                        publishResult = { published = it },
                    )
                }
            try {
                assertTrue(stream.readStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(stream.interrupted.get())
                assertTrue(stream.closed.await(5, TimeUnit.SECONDS))
                assertFalse(safPreferenceRead)
                assertFalse(cleanupRan)
                assertNull(published)
                assertLiveStateUnchanged(snapshot)
                assertNoBackupStagingOrSourceTemps()
                assertTrue(importTempFiles().isEmpty())
                assertTrue(validationLogs().isEmpty())
                assertEquals(
                    "available",
                    withTimeout(2_000) { ConfigFileCoordinator.withTransaction { "available" } },
                )
            } finally {
                stream.release()
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun cancellationDuringBlockedStagedReadReleasesTransactionAndCleansStaging() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = registerZip(zipBytes(validEntries()))
            val reader = BlockingReader()
            var safPreferenceRead = false
            var cleanupRan = false
            var published: ImportResultDecision? = null
            val blockedManager =
                managerWithFileOperations(
                    readText = { file ->
                        if (file.name == "rcx.json") {
                            ConfigFileCoordinator.readTextCancellable(reader)
                        } else {
                            ConfigFileCoordinator.readTextCancellable(file)
                        }
                    },
                )
            val job =
                launch(Dispatchers.Default) {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = {
                            safPreferenceRead = true
                            throw ClassCastException("Invalid preference type")
                        },
                        importConfig = { blockedManager.importOnIo(uri) },
                        clearPreferences = {
                            cleanupRan = true
                            true
                        },
                        publishResult = { published = it },
                    )
                }
            try {
                assertTrue(reader.readStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(reader.interrupted.get())
                assertTrue(reader.closed.await(5, TimeUnit.SECONDS))
                assertFalse(safPreferenceRead)
                assertFalse(cleanupRan)
                assertNull(published)
                assertLiveStateUnchanged(snapshot)
                assertNoBackupStagingOrSourceTemps()
                assertTrue(importTempFiles().isEmpty())
                assertTrue(validationLogs().isEmpty())
                assertEquals(
                    "available",
                    withTimeout(2_000) { ConfigFileCoordinator.withTransaction { "available" } },
                )
            } finally {
                reader.release()
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun partialZipImportCancellationRollsBackAndSkipsUnreadableSafPostCommitSteps() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = registerZip(zipBytes(validEntries()))
            var databaseStarted = false
            var safPreferenceRead = false
            var cleanupRan = false
            var published: ImportResultDecision? = null
            val job =
                launch {
                    val owner = this
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = {
                            safPreferenceRead = true
                            throw ClassCastException("Invalid preference type")
                        },
                        importConfig = {
                            manager(
                                configReplacer = {
                                    configFile.writeText("[new]\ntype = local\n")
                                    owner.cancel()
                                },
                                databaseImporter = { _, _ -> databaseStarted = true },
                            ).importOnIo(uri)
                        },
                        clearPreferences = {
                            cleanupRan = true
                            true
                        },
                        publishResult = { published = it },
                    )
                }
            withTimeout(5_000) { job.join() }

            assertTrue(job.isCancelled)
            assertFalse(databaseStarted)
            assertFalse(safPreferenceRead)
            assertFalse(cleanupRan)
            assertNull(published)
            assertLiveStateUnchanged(snapshot)
            assertNoBackupStagingOrSourceTemps()
            assertTrue(importTempFiles().isEmpty())
            assertTrue(validationLogs().isEmpty())
            assertEquals(
                "available",
                withTimeout(2_000) { ConfigFileCoordinator.withTransaction { "available" } },
            )
        }

    @Test
    fun committedZipImportWithUnreadableSafPreferenceCleansUpAndPublishesRetainedSuccess() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            val uri = registerZip(zipBytes(validEntries()))
            var cleanupRan = false
            var published: ImportResultDecision? = null
            val decision =
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { throw ClassCastException("Invalid preference type") },
                    importConfig = { manager().importOnIo(uri) },
                    clearPreferences = {
                        cleanupRan = true
                        true
                    },
                    publishResult = { published = it },
                )

            val expected =
                ImportResultDecision.Succeeded(
                    tryEnableSaf = false,
                    clearPreferences = true,
                    safPreferenceReadFailed = true,
                )
            assertTrue(cleanupRan)
            assertEquals(expected, decision)
            assertEquals(expected, published)
            assertEquals("[new]\ntype = local\n", configFile.readText())
            assertNoBackupStagingOrSourceTemps()
            assertTrue(importTempFiles().isEmpty())
            assertTrue(validationLogs().isEmpty())
            assertEquals(
                "available",
                withTimeout(2_000) { ConfigFileCoordinator.withTransaction { "available" } },
            )
        }

    @Test
    fun committedSingleFileImportWithActuallyUnreadableSafPreferenceCleansUpAndPublishesSuccess() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            FakeZipProvider.mimeType = null
            val safKey = context.getString(R.string.pref_key_enable_saf)
            val pinnedKey = context.getString(R.string.shared_preferences_pinned_remotes)
            prefs
                .edit()
                .putInt(safKey, 1)
                .putStringSet(pinnedKey, setOf("old-pin"))
                .commit()
            val uri = registerBytes("[single]\ntype = local\n".toByteArray(), "single.conf")
            var published: ImportResultDecision? = null

            val decision =
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { prefs.getBoolean(safKey, false) },
                    importConfig = { manager().importOnIo(uri) },
                    clearPreferences = { ConfigImportPreferences.clear(context, prefs) },
                    publishResult = { published = it },
                )

            val expected =
                ImportResultDecision.Succeeded(
                    tryEnableSaf = false,
                    clearPreferences = true,
                    safPreferenceReadFailed = true,
                )
            assertEquals(expected, decision)
            assertEquals(expected, published)
            assertEquals("[single]\ntype = local\n", configFile.readText())
            assertFalse(prefs.contains(pinnedKey))
            assertEquals(1, prefs.getInt(safKey, -1))
            assertNoBackupStagingOrSourceTemps()
            assertTrue(importTempFiles().isEmpty())
            assertTrue(validationLogs().isEmpty())
            assertEquals(
                "available",
                withTimeout(2_000) { ConfigFileCoordinator.withTransaction { "available" } },
            )
        }

    @Test
    fun cancellationBetweenZipConfigAndDatabaseWritesRollsBackConfig() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = registerZip(zipBytes(validEntries()))
            var configReplaced = false
            var databaseStarted = false
            val job =
                launch {
                    val owner = this
                    manager(
                        configReplacer = {
                            configReplaced = true
                            configFile.writeText("[new]\ntype = local\n")
                            owner.cancel()
                        },
                        databaseImporter = { _, _ -> databaseStarted = true },
                    ).importOnIo(uri)
                }
            job.join()

            assertTrue(configReplaced)
            assertTrue(job.isCancelled)
            assertFalse(databaseStarted)
            assertLiveStateUnchanged(snapshot)
            assertNoBackupStagingOrSourceTemps()
        }

    @Test
    fun cancellationDuringPreferencesImportRollsBackAllLiveState() =
        runBlocking(Dispatchers.IO) {
            SettingsStore(context).restoreLegacySnapshot(emptyMap<String, Any>())
            val snapshot = seedLiveState()
            SettingsStore(context).refreshFromLegacyPreferences()
            val expectedSettings = SettingsStore(context).get()
            val importedPreferences =
                JSONObject(importedPreferencesJson())
                    .put("proxyHost", "new.example")
                    .put("proxyPassword", "imported-secret")
                    .put("appNotificationReports", false)
                    .toString()
            val uri = registerZip(zipBytes(validEntries(preferences = importedPreferences)))
            val prefsWritten = CompletableDeferred<Unit>()
            val job =
                launch {
                    manager(
                        preferencesImporter = { json, target ->
                            SharedPreferencesBackup.importJson(json, target)
                            prefsWritten.complete(Unit)
                            awaitCancellation()
                        },
                    ).importOnIo(uri)
                }
            withTimeout(5_000) { prefsWritten.await() }
            job.cancelAndJoin()

            assertTrue(job.isCancelled)
            assertLiveStateUnchanged(snapshot)
            assertEquals(expectedSettings, SettingsStore(context).get())
            assertNoBackupStagingOrSourceTemps()
        }

    @Test
    fun cancellationWithIncompleteRollbackReportsFailureAndCleansStaging() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            val expectedPrefs = prefs.all.toMap()
            val expectedTasks = DatabaseHandler(context).use { db -> db.allTasks.map { it.id to it.title } }
            val uri = registerZip(zipBytes(validEntries()))
            val result =
                manager(
                    preferencesImporter = { _, target ->
                        val config = File(target.filesDir, "rclone.conf")
                        config.delete()
                        config.mkdirs()
                        File(config, "blocker").writeText("x")
                        throw CancellationException("simulated cancellation with broken rollback")
                    },
                ).importOnIo(uri)

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(
                    ConfigBackupManager.ImportFailure.UNSPECIFIED,
                    rollbackFailed = true,
                ),
                result,
            )
            assertTrue(configFile.isDirectory)
            assertEquals(expectedPrefs, prefs.all.toMap())
            val tasks = DatabaseHandler(context).use { db -> db.allTasks.map { it.id to it.title } }
            assertEquals(expectedTasks, tasks)
            assertNoBackupStagingOrSourceTemps()
        }

    @Test
    fun cancelledImportWrapperReportsIncompleteRollback() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            val expectedPrefs = prefs.all.toMap()
            val expectedTasks = DatabaseHandler(context).use { db -> db.allTasks.map { it.id to it.title } }
            val uri = registerZip(zipBytes(validEntries()))
            var result: ConfigBackupManager.ImportResult? = null
            val job =
                // Keep the caller off Dispatchers.IO so import() must cross the dispatcher
                // boundary that applies prompt cancellation on return.
                launch(Dispatchers.Default) {
                    val owner = this
                    result =
                        manager(
                            preferencesImporter = { _, target ->
                                val config = File(target.filesDir, "rclone.conf")
                                config.delete()
                                config.mkdirs()
                                File(config, "blocker").writeText("x")
                                owner.cancel()
                                throw CancellationException("simulated cancellation with broken rollback")
                            },
                        ).import(uri)
                }
            job.join()

            assertTrue(job.isCancelled)
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(
                    ConfigBackupManager.ImportFailure.UNSPECIFIED,
                    rollbackFailed = true,
                ),
                result,
            )
            assertTrue(configFile.isDirectory)
            assertEquals(expectedPrefs, prefs.all.toMap())
            val tasks = DatabaseHandler(context).use { db -> db.allTasks.map { it.id to it.title } }
            assertEquals(expectedTasks, tasks)
            assertNoBackupStagingOrSourceTemps()
        }

    @Test
    fun rollbackFailureIsReportedExplicitly() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            val expectedPrefs = prefs.all.toMap()
            val expectedTasks = DatabaseHandler(context).use { db -> db.allTasks.map { it.id to it.title } }
            val failingManager =
                manager(
                    preferencesImporter = { _, target ->
                        val config = File(target.filesDir, "rclone.conf")
                        config.delete()
                        config.mkdirs()
                        File(config, "blocker").writeText("x")
                        throw IOException("simulated failure with broken config restore")
                    },
                )

            val result =
                failingManager.import(registerZip(zipBytes(validEntries())))

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(
                    ConfigBackupManager.ImportFailure.UNSPECIFIED,
                    rollbackFailed = true,
                ),
                result,
            )
            assertEquals(expectedPrefs, prefs.all.toMap())
            val tasks = DatabaseHandler(context).use { db -> db.allTasks.map { it.id to it.title } }
            assertEquals(expectedTasks, tasks)
            assertEquals(1L, pendingGeneration())
            assertEquals(1L, ConfigurationGeneration.recoverPending(context))
            assertFalse(ConfigurationGeneration.isCurrent(context, 0L))
            assertNoPendingGeneration()
        }

    @Test
    fun incompleteDatabaseRollbackRestoresPreferencesBeforeKeepingMarkerAndRecoversFailClosed() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            ConfigurationGeneration.advance(context)
            val generationBefore = ConfigurationGeneration.current(context)
            var preferencesRestored = false
            val result =
                manager(
                    preferencesImporter = { _, target ->
                        PreferenceManager
                            .getDefaultSharedPreferences(target)
                            .edit()
                            .putBoolean(target.getString(R.string.pref_key_logs), true)
                            .commit()
                        throw IOException("simulated preferences failure")
                    },
                    restoreDatabase = { _, _ -> throw IOException("simulated database restore failure") },
                    restorePreferences = { state, target ->
                        preferencesRestored = true
                        assertEquals(generationBefore, ConfigurationGeneration.current(target))
                        assertEquals(generationBefore + 1L, pendingGeneration())
                        state.restorePreferences(target)
                    },
                ).import(registerZip(zipBytes(validEntries())))

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(
                    ConfigBackupManager.ImportFailure.UNSPECIFIED,
                    rollbackFailed = true,
                ),
                result,
            )
            assertTrue(preferencesRestored)
            assertEquals("[old]\ntype = local\n", configFile.readText())
            assertEquals(snapshot["preferences"], prefs.all.toMap())
            assertEquals(generationBefore, ConfigurationGeneration.current(context))
            assertEquals(generationBefore + 1L, pendingGeneration())

            val recovered = ConfigurationGeneration.recoverPending(context)
            assertEquals(generationBefore + 1L, recovered)
            assertFalse(ConfigurationGeneration.isCurrent(context, generationBefore))
            assertTrue(ConfigurationGeneration.isCurrent(context, recovered))
            assertNoPendingGeneration()
            assertEquals(recovered, ConfigurationGeneration.recoverPending(context))
        }

    @Test
    fun incompletePreferencesRollbackKeepsPendingMarkerAndRecoveryRejectsOldGeneration() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            ConfigurationGeneration.advance(context)
            val generationBefore = ConfigurationGeneration.current(context)
            val result =
                manager(
                    preferencesImporter = { json, target ->
                        SharedPreferencesBackup.importJson(json, target)
                        throw IOException("simulated failure after preferences commit")
                    },
                    restorePreferences = { _, _ ->
                        throw IOException("simulated preferences restore failure")
                    },
                ).import(registerZip(zipBytes(validEntries())))

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(
                    ConfigBackupManager.ImportFailure.UNSPECIFIED,
                    rollbackFailed = true,
                ),
                result,
            )
            assertEquals("[old]\ntype = local\n", configFile.readText())
            val tasks = DatabaseHandler(context).use { db -> db.allTasks.map { it.id to it.title } }
            assertEquals(snapshot["database"], tasks)
            assertEquals("new.example", prefs.getString(context.getString(R.string.pref_key_proxy_host), null))
            assertEquals(generationBefore, ConfigurationGeneration.current(context))
            assertEquals(generationBefore + 1L, pendingGeneration())

            val recovered = ConfigurationGeneration.recoverPending(context)
            assertEquals(generationBefore + 1L, recovered)
            assertFalse(ConfigurationGeneration.isCurrent(context, generationBefore))
            assertTrue(ConfigurationGeneration.isCurrent(context, recovered))
            assertNoPendingGeneration()
            assertEquals(recovered, ConfigurationGeneration.recoverPending(context))
        }

    @Test
    fun importAbortsWithoutMutatingLiveStateWhenTransferQuiesceFails() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val generationBefore = ConfigurationGeneration.current(context)
            var quiesceCalls = 0
            var configReplaced = false
            val result =
                manager(
                    beginTransferQuiesce = {
                        quiesceCalls++
                        false
                    },
                    configReplacer = { staged ->
                        configReplaced = true
                        rcloneReplacer(staged)
                    },
                ).import(registerZip(zipBytes(validEntries())))

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                result,
            )
            assertEquals(1, quiesceCalls)
            assertFalse(configReplaced)
            assertLiveStateUnchanged(snapshot)
            assertEquals(generationBefore, ConfigurationGeneration.current(context))
            assertNoPendingGeneration()
        }

    @Test
    fun importWaitsForTransferQuiesceBeforeMutatingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val quiesceStarted = CompletableDeferred<Unit>()
            val releaseQuiesce = CompletableDeferred<Unit>()
            var configReplaced = false
            val importing =
                launch {
                    manager(
                        beginTransferQuiesce = {
                            quiesceStarted.complete(Unit)
                            releaseQuiesce.await()
                            true
                        },
                        configReplacer = { staged ->
                            configReplaced = true
                            rcloneReplacer(staged)
                        },
                    ).import(registerZip(zipBytes(validEntries())))
                }

            withTimeout(5_000) { quiesceStarted.await() }
            assertFalse(configReplaced)
            assertLiveStateUnchanged(snapshot)
            assertNoPendingGeneration()

            releaseQuiesce.complete(Unit)
            withTimeout(5_000) { importing.join() }
            assertTrue(configReplaced)
            assertEquals("[new]\ntype = local\n", configFile.readText())
            assertNoPendingGeneration()
        }

    @Test
    fun importQuiescesActiveOwnedProcessBeforeMutatingLiveState() =
        runBlocking(Dispatchers.IO) {
            val registry =
                ProcessOwnershipRegistry(
                    graceMillis = 20,
                    forceWaitMillis = 30,
                    monitorIntervalMillis = 5,
                )
            val process = ControlledNativeProcess(exitOnDestroyCall = 1)
            val lease = requireNotNull(registry.acquire("active-import"))
            assertTrue(lease.beginSpawn())
            assertTrue(lease.attach(process))
            try {
                var configReplaceSawLiveProcess = false
                val result =
                    manager(
                        beginTransferQuiesce = { _ -> registry.beginQuiesce(timeoutMillis = 500) },
                        endTransferQuiesce = { _ -> registry.endQuiesce() },
                        configReplacer = { staged ->
                            configReplaceSawLiveProcess = process.isProcessAlive()
                            rcloneReplacer(staged)
                        },
                    ).import(registerZip(zipBytes(validEntries())))

                assertEquals(ConfigBackupManager.ImportResult.Success, result)
                assertFalse(process.isProcessAlive())
                assertFalse(
                    "Live config must not be replaced while a transfer process is alive",
                    configReplaceSawLiveProcess,
                )
                assertEquals("[new]\ntype = local\n", configFile.readText())
                assertNoPendingGeneration()
            } finally {
                process.markExited(0)
                lease.recordCleanup(true)
                registry.endQuiesce()
                registry.clearForTests()
            }
        }

    @Test
    fun importAbortsWithoutMutatingLiveStateWhenActiveProcessCannotBeStopped() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val generationBefore = ConfigurationGeneration.current(context)
            val registry =
                ProcessOwnershipRegistry(
                    graceMillis = 20,
                    forceWaitMillis = 30,
                    monitorIntervalMillis = 5,
                )
            val process = ControlledNativeProcess()
            val lease = requireNotNull(registry.acquire("stubborn-import"))
            assertTrue(lease.beginSpawn())
            assertTrue(lease.attach(process))
            var configReplaced = false
            try {
                val result =
                    manager(
                        beginTransferQuiesce = { _ -> registry.beginQuiesce(timeoutMillis = 80) },
                        endTransferQuiesce = { _ -> registry.endQuiesce() },
                        configReplacer = { staged ->
                            configReplaced = true
                            rcloneReplacer(staged)
                        },
                    ).import(registerZip(zipBytes(validEntries())))

                assertEquals(
                    ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                    result,
                )
                assertFalse(configReplaced)
                assertTrue(process.isProcessAlive())
                assertLiveStateUnchanged(snapshot)
                assertEquals(generationBefore, ConfigurationGeneration.current(context))
                assertNoPendingGeneration()
            } finally {
                process.markExited(0)
                lease.recordCleanup(true)
                registry.endQuiesce()
                registry.clearForTests()
            }
        }

    @Test
    fun failedPreferencesCommitRollsBackAllLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = registerZip(zipBytes(validEntries()))
            val failingManager =
                manager(
                    preferencesImporter = { _, target ->
                        PreferenceManager
                            .getDefaultSharedPreferences(target)
                            .edit()
                            .putBoolean(target.getString(R.string.pref_key_logs), true)
                            .putString(target.getString(R.string.pref_key_proxy_host), "partial.example")
                            .commit()
                        throw IOException("simulated preferences failure")
                    },
                )

            val result = failingManager.import(uri)

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun failedDatabaseImportRollsBackConfigurationAndPreferences() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val failingManager =
                manager(
                    databaseImporter = { _, target ->
                        DatabaseHandler(target).use { db ->
                            db.createTask(Task(0).apply { title = "Partial imported task" })
                        }
                        throw IOException("simulated database failure")
                    },
                )

            val result =
                failingManager.import(registerZip(zipBytes(validEntries())))

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun failedConfigReplacementRestoresConfigurationAndReportsFailure() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val failingManager =
                manager(
                    configReplacer = {
                        configFile.writeText("[partially-imported]\ntype = local\n")
                        throw IOException("simulated configuration replacement failure")
                    },
                )

            val result =
                failingManager.import(registerZip(zipBytes(validEntries())))

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun securityExceptionReadingSourceReturnsStructuredFailure() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            FakeZipProvider.mimeType = null
            val uri = Uri.parse("content://$AUTHORITY/denied-${System.nanoTime()}.conf")
            shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
                throw SecurityException("permission revoked")
            }

            val result = manager().import(uri)

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.RCLONE_CONF_NOT_VALID),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun runtimeFailureDuringNativeValidationReturnsStructuredFailure() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            FakeZipProvider.mimeType = null
            val executor =
                ProcessExecutor { _, _ ->
                    throw IllegalStateException("native executor crashed")
                }
            val uri =
                registerBytes(
                    "[single]\ntype = local\n".toByteArray(Charsets.UTF_8),
                    "upload-${System.nanoTime()}.conf",
                )

            val result = manager(executor = executor).import(uri)

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.RCLONE_CONF_NOT_VALID),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun mimeQueryRuntimeFailureFallsBackToZipSuffix() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            FakeZipProvider.mimeTypeFailure = IllegalStateException("provider getType failed")
            val uri = Uri.parse("content://$AUTHORITY/denied-${System.nanoTime()}.zip")
            shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
                throw SecurityException("permission revoked")
            }

            val result = manager().import(uri)

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF),
                result,
            )
            assertLiveStateUnchanged(snapshot)
            assertNoBackupStagingOrSourceTemps()
        }

    @Test
    fun securityExceptionDuringConfigExtractionMapsToZipMissingConf() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val failingManager =
                managerWithFileOperations(
                    extractZipEntry = { _, entryName, _ ->
                        if (entryName == "rclone.conf") {
                            throw SecurityException("configuration extraction denied")
                        }
                        null
                    },
                )

            val result = failingManager.import(registerZip(zipBytes(validEntries())))

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF),
                result,
            )
            assertLiveStateUnchanged(snapshot)
            assertNoBackupStagingOrSourceTemps()
        }

    @Test
    fun securityExceptionReadingStagedDatabaseMapsToZipNoJson() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val failingManager =
                managerWithFileOperations(
                    readText = { file ->
                        if (file.name == "rcx.json") {
                            throw SecurityException("staged database read denied")
                        }
                        file.readText(Charsets.UTF_8)
                    },
                )

            val result = failingManager.import(registerZip(zipBytes(validEntries())))

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_NO_JSON),
                result,
            )
            assertLiveStateUnchanged(snapshot)
            assertNoBackupStagingOrSourceTemps()
        }

    @Test
    fun importStagedConfigFailureReturnsStructuredResultAndCleansStaging() =
        runBlocking(Dispatchers.IO) {
            configFile.mkdirs()
            File(configFile, "blocker").writeText("keep")
            FakeZipProvider.mimeType = null
            val uri =
                registerBytes(
                    "[single]\ntype = local\n".toByteArray(Charsets.UTF_8),
                    "upload-${System.nanoTime()}.conf",
                )

            val result = manager().import(uri)

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.RCLONE_CONF_NOT_VALID),
                result,
            )
            assertTrue(configFile.isDirectory)
            assertEquals("keep", File(configFile, "blocker").readText())
            assertTrue(importTempFiles().isEmpty())
            assertTrue(sourceTempFiles().isEmpty())
        }

    @Test
    fun settingsWriteWaitsForActiveBackupTransaction() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            val importEntered = CompletableDeferred<Unit>()
            val releaseImport = CompletableDeferred<Unit>()
            val wrappedImporter: suspend (String, Context) -> Unit = { json, target ->
                SharedPreferencesBackup.importJson(json, target)
                importEntered.complete(Unit)
                releaseImport.await()
            }
            val importJob =
                async {
                    manager(preferencesImporter = wrappedImporter)
                        .import(registerZip(zipBytes(validEntries())))
                }
            importEntered.await()
            val settingsWaiting = CompletableDeferred<Unit>()
            val settingsWrite =
                async(Dispatchers.IO) {
                    SettingsStore(
                        context,
                        transactionOnWait = { settingsWaiting.complete(Unit) },
                    ).writeBoolean(SettingsKeys.SHOW_THUMBNAILS, true)
                }
            withTimeout(5_000) { settingsWaiting.await() }
            assertFalse(
                "Settings writes must not interleave with an active backup transaction",
                settingsWrite.isCompleted,
            )

            releaseImport.complete(Unit)
            assertEquals(ConfigBackupManager.ImportResult.Success, importJob.await())
            withTimeout(5_000) { settingsWrite.await() }
            assertTrue(SettingsStore(context).get().showThumbnails)
            assertTrue(prefs.getBoolean(context.getString(R.string.pref_key_show_thumbnails), false))
        }

    @Test
    fun importCleanupSerializesWithConcurrentSettingsWriter() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            val legacyKey = context.getString(R.string.shared_preferences_pinned_remotes)
            prefs.edit().putStringSet(legacyKey, setOf("old")).commit()
            val cleanupEntered = CompletableDeferred<Unit>()
            val releaseCleanup = CompletableDeferred<Unit>()
            val importJob =
                async {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = { false },
                        importConfig = {
                            manager().import(registerZip(zipBytes(validEntries())))
                        },
                        clearPreferences = {
                            cleanupEntered.complete(Unit)
                            releaseCleanup.await()
                            ConfigImportPreferences.clear(context, prefs)
                        },
                    )
                }
            withTimeout(5_000) { cleanupEntered.await() }
            val settingsWaiting = CompletableDeferred<Unit>()
            val settingsWrite =
                async {
                    SettingsStore(
                        context,
                        transactionOnWait = { settingsWaiting.complete(Unit) },
                    ).writeBoolean(SettingsKeys.SHOW_THUMBNAILS, true)
                }
            withTimeout(5_000) { settingsWaiting.await() }
            assertFalse(
                "Settings writes must not interleave between import and cleanup",
                settingsWrite.isCompleted,
            )
            releaseCleanup.complete(Unit)
            assertEquals(
                ImportResultDecision.Succeeded(tryEnableSaf = false, clearPreferences = true),
                importJob.await(),
            )
            withTimeout(5_000) { settingsWrite.await() }
            assertFalse(prefs.contains(legacyKey))
            assertTrue(SettingsStore(context).get().showThumbnails)
            assertTrue(prefs.getBoolean(context.getString(R.string.pref_key_show_thumbnails), false))
        }

    @Test
    fun importCleanupSerializesWithConcurrentRemoteListStoreWriter() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            val hiddenKey = context.getString(R.string.shared_preferences_hidden_remotes)
            prefs.edit().remove(hiddenKey).commit()
            val cleanupEntered = CompletableDeferred<Unit>()
            val releaseCleanup = CompletableDeferred<Unit>()
            val importJob =
                async {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = { false },
                        importConfig = {
                            manager().import(registerZip(zipBytes(validEntries())))
                        },
                        clearPreferences = {
                            cleanupEntered.complete(Unit)
                            releaseCleanup.await()
                            ConfigImportPreferences.clear(context, prefs)
                        },
                    )
                }
            withTimeout(5_000) { cleanupEntered.await() }
            val writerWaiting = CompletableDeferred<Unit>()
            val writerEntered = CompletableDeferred<Unit>()
            val store =
                AndroidRemoteListStore(
                    context = context,
                    prefs = prefs,
                    transactionOnWait = { writerWaiting.complete(Unit) },
                )
            val writerJob =
                launch {
                    store.setHiddenRemotes(setOf("alpha"))
                    writerEntered.complete(Unit)
                }
            withTimeout(5_000) { writerWaiting.await() }
            assertFalse(
                "Remote-list preference writes must not interleave between import and cleanup",
                writerEntered.isCompleted,
            )
            releaseCleanup.complete(Unit)
            assertEquals(
                ImportResultDecision.Succeeded(tryEnableSaf = false, clearPreferences = true),
                importJob.await(),
            )
            withTimeout(5_000) { writerEntered.await() }
            writerJob.join()
            assertEquals(setOf("alpha"), prefs.getStringSet(hiddenKey, emptySet()))
        }

    @Test
    fun failedImportTransactionLeavesLegacyPreferencesUntouched() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            val legacyKey = context.getString(R.string.shared_preferences_pinned_remotes)
            prefs.edit().putStringSet(legacyKey, setOf("old")).commit()

            val decision =
                ConfigTransferCoordinator.runImportTransaction(
                    safPreferenceEnabled = { true },
                    importConfig = {
                        manager().import(registerZip(zipBytes(validEntries().minus("rclone.conf"))))
                    },
                    clearPreferences = { ConfigImportPreferences.clear(context, prefs) },
                )

            assertEquals(
                ImportResultDecision.Failure(R.string.import_configuration_fail_zip_conf_missing),
                decision,
            )
            assertEquals(setOf("old"), prefs.getStringSet(legacyKey, null))
        }

    @Test
    fun zipImportAcceptsMissingMimeWhenContentIsZip() =
        runBlocking(Dispatchers.IO) {
            assertZipImportWithMime(mimeType = null)
        }

    @Test
    fun zipImportAcceptsGenericMimeWhenContentIsZip() =
        runBlocking(Dispatchers.IO) {
            assertZipImportWithMime(mimeType = "application/octet-stream")
        }

    @Test
    fun zipImportAcceptsAlternativeZipMime() =
        runBlocking(Dispatchers.IO) {
            assertZipImportWithMime(mimeType = "application/x-zip-compressed")
        }

    @Test
    fun truncatedZipArchiveWithMissingMimeFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val validZip = zipBytes(validEntries())
            val truncated = validZip.copyOf(validZip.size / 2)
            FakeZipProvider.mimeType = null
            val uri = registerBytes(truncated, "upload-${System.nanoTime()}.bin")

            val result = manager().import(uri)

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun corruptZipEntryChecksumWithMissingMimeFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val validZip = storedZipBytes(validEntries())
            val configContent = "[new]\ntype = local\n".toByteArray(Charsets.UTF_8)
            val offset = indexOf(validZip, configContent)
            assertTrue("Expected stored config bytes in archive", offset >= 0)
            val corrupted = validZip.copyOf()
            corrupted[offset] = (corrupted[offset] + 1).toByte()
            FakeZipProvider.mimeType = null
            val uri = registerBytes(corrupted, "upload-${System.nanoTime()}.bin")

            val result = manager().import(uri)

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun securityExceptionDuringCommitRollsBackLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val failingManager =
                manager(
                    databaseImporter = { _, target ->
                        DatabaseHandler(target).use { db ->
                            db.createTask(Task(0).apply { title = "Partial imported task" })
                        }
                        throw SecurityException("database write denied")
                    },
                )

            val result = failingManager.import(registerZip(zipBytes(validEntries())))

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun singleConfigImportAcceptsGenericContentWithoutZipExtension() =
        runBlocking(Dispatchers.IO) {
            configFile.writeText("[old]\ntype = local\n")
            val reconciled = mutableListOf<Pair<Long, List<Long>>>()
            FakeZipProvider.mimeType = null
            val uri =
                registerBytes(
                    "[single]\ntype = local\n".toByteArray(Charsets.UTF_8),
                    "upload-${System.nanoTime()}.conf",
                )

            val result =
                manager(
                    successfulImportWork = { target, previousTriggerIds ->
                        reconciled += ConfigurationGeneration.current(target) to previousTriggerIds.toList()
                    },
                ).import(uri)

            assertEquals(ConfigBackupManager.ImportResult.Success, result)
            assertEquals("[single]\ntype = local\n", configFile.readText())
            assertEquals(1L, ConfigurationGeneration.current(context))
            assertNoPendingGeneration()
            assertEquals(listOf(1L to emptyList<Long>()), reconciled)
        }

    @Test
    fun failedSingleConfigImportDoesNotAdvanceGeneration() =
        runBlocking(Dispatchers.IO) {
            configFile.writeText("[old]\ntype = local\n")
            FakeZipProvider.mimeType = null
            var reconciled = false
            val result =
                manager(
                    validConfig = false,
                    successfulImportWork = { _, _ -> reconciled = true },
                ).import(
                    registerBytes(
                        "[invalid]\ntype = local\n".toByteArray(Charsets.UTF_8),
                        "upload-${System.nanoTime()}.conf",
                    ),
                )

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.RCLONE_CONF_NOT_VALID),
                result,
            )
            assertEquals("[old]\ntype = local\n", configFile.readText())
            assertEquals(0L, ConfigurationGeneration.current(context))
            assertFalse(reconciled)
            assertNoPendingGeneration()
        }

    @Test
    fun failedSingleConfigGenerationCommitRestoresConfigAndPreviousGeneration() =
        runBlocking(Dispatchers.IO) {
            configFile.writeText("[old]\ntype = local\n")
            ConfigurationGeneration.advance(context)
            val generationBefore = ConfigurationGeneration.current(context)
            var reconciled = false
            FakeZipProvider.mimeType = null
            val uri =
                registerBytes(
                    "[single]\ntype = local\n".toByteArray(Charsets.UTF_8),
                    "upload-${System.nanoTime()}.conf",
                )

            val result =
                manager(
                    completeImportGeneration = { target ->
                        ConfigurationGeneration.advance(target)
                        throw IOException("simulated generation commit failure")
                    },
                    successfulImportWork = { _, _ -> reconciled = true },
                ).import(uri)

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                result,
            )
            assertEquals("[old]\ntype = local\n", configFile.readText())
            assertEquals(generationBefore, ConfigurationGeneration.current(context))
            assertTrue(ConfigurationGeneration.isCurrent(context, generationBefore))
            assertNoPendingGeneration()
            assertFalse(reconciled)
            assertTrue(importTempFiles().isEmpty())
        }

    @Test
    fun failedSingleConfigRollbackKeepsPendingMarkerWhenConfigRestoreFails() =
        runBlocking(Dispatchers.IO) {
            configFile.writeText("[old]\ntype = local\n")
            ConfigurationGeneration.advance(context)
            val generationBefore = ConfigurationGeneration.current(context)
            FakeZipProvider.mimeType = null
            val uri =
                registerBytes(
                    "[single]\ntype = local\n".toByteArray(Charsets.UTF_8),
                    "upload-${System.nanoTime()}.conf",
                )

            val result =
                manager(
                    completeImportGeneration = { throw IOException("simulated generation commit failure") },
                    restoreSingleConfig = { _, _ ->
                        throw IOException("simulated single config restore failure")
                    },
                ).import(uri)

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(
                    ConfigBackupManager.ImportFailure.UNSPECIFIED,
                    rollbackFailed = true,
                ),
                result,
            )
            assertEquals("[single]\ntype = local\n", configFile.readText())
            assertEquals(generationBefore, ConfigurationGeneration.current(context))
            assertEquals(generationBefore + 1L, pendingGeneration())

            val recovered = ConfigurationGeneration.recoverPending(context)
            assertEquals(generationBefore + 1L, recovered)
            assertFalse(ConfigurationGeneration.isCurrent(context, generationBefore))
            assertTrue(ConfigurationGeneration.isCurrent(context, recovered))
            assertNoPendingGeneration()
            assertEquals(recovered, ConfigurationGeneration.recoverPending(context))
        }

    @Test
    fun simulatedCrashAfterImportStateReplacementRecoversGenerationOnce() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            ConfigurationGeneration.advance(context)
            assertEquals(1L, ConfigurationGeneration.current(context))
            val generationPrefs =
                context.getSharedPreferences(
                    ConfigurationGeneration.PREFERENCES_NAME,
                    Context.MODE_PRIVATE,
                )
            generationPrefs
                .edit()
                .putLong(ConfigurationGeneration.KEY_GENERATION, 1L)
                .putLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 2L)
                .commit()
            Importer.importJsonForRollback(IMPORTED_DATABASE_JSON, context)
            configFile.writeText("[new]\ntype = local\n")

            assertEquals(2L, ConfigurationGeneration.recoverPending(context))

            assertEquals(2L, ConfigurationGeneration.current(context))
            assertFalse(ConfigurationGeneration.isCurrent(context, 1L))
            assertTrue(ConfigurationGeneration.isCurrent(context, 2L))
            assertNoPendingGeneration()
            assertEquals("[new]\ntype = local\n", configFile.readText())
            val tasks = DatabaseHandler(context).use { it.allTasks }
            assertEquals(listOf(77L), tasks.map { it.id })
            // Recovering the same marker again must not advance beyond the target.
            assertEquals(2L, ConfigurationGeneration.recoverPending(context))
            assertEquals(2L, ConfigurationGeneration.current(context))
        }

    @Test
    fun legacyEncryptedZipConfigImportIsAccepted() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            val encryptedConfig =
                "# Encrypted rclone configuration File\n\nRCLONE_ENCRYPT_V0:\n" +
                    encryptedPayload()
            val executor =
                ProcessExecutor { _, _ ->
                    ProcessBuilder(
                        "sh",
                        "-c",
                        "printf '%s' 'Failed to load config file: unable to decrypt configuration " +
                            "and not allowed to ask for password - set RCLONE_CONFIG_PASS to your " +
                            "configuration password' >&2; exit 1",
                    ).start()
                }
            val encryptedManager = manager(executor = executor)
            val uri =
                registerZip(
                    zipBytes(validEntries(config = encryptedConfig)),
                )

            val result = encryptedManager.import(uri)

            assertEquals(ConfigBackupManager.ImportResult.Success, result)
            assertEquals(encryptedConfig, configFile.readText())
            val tasks = DatabaseHandler(context).use { it.allTasks }
            assertEquals(77L, tasks.single().id)
        }

    private suspend fun assertZipImportWithMime(mimeType: String?) {
        seedLiveState()
        FakeZipProvider.mimeType = mimeType
        val uri =
            registerBytes(
                zipBytes(validEntries()),
                "upload-${System.nanoTime()}.bin",
            )

        val result = manager().import(uri)

        assertEquals(ConfigBackupManager.ImportResult.Success, result)
        assertEquals("[new]\ntype = local\n", configFile.readText())
        val settings = SettingsStore(context).get()
        assertFalse(settings.showThumbnails)
        assertEquals("new.example", settings.proxyHost)
    }

    private fun storedZipBytes(entries: Map<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, content) ->
                val bytes = content.toByteArray(Charsets.UTF_8)
                val crc = CRC32().also { it.update(bytes) }
                val entry =
                    ZipEntry(name).apply {
                        method = ZipEntry.STORED
                        size = bytes.size.toLong()
                        compressedSize = bytes.size.toLong()
                        this.crc = crc.value
                    }
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private fun indexOf(
        haystack: ByteArray,
        needle: ByteArray,
    ): Int {
        outer@ for (start in 0..haystack.size - needle.size) {
            for (offset in needle.indices) {
                if (haystack[start + offset] != needle[offset]) continue@outer
            }
            return start
        }
        return -1
    }

    private fun encryptedPayload(): String =
        android.util.Base64.encodeToString(
            ByteArray(64) { index -> (index + 1).toByte() },
            android.util.Base64.NO_WRAP,
        )

    private suspend fun seedAllSettings() {
        val store = SettingsStore(context)
        store.writeBoolean(SettingsKeys.SHOW_THUMBNAILS, true)
        store.writeLong(SettingsKeys.THUMBNAIL_SIZE_LIMIT, 2048L)
        store.writeBoolean(SettingsKeys.WIFI_ONLY_TRANSFERS, true)
        store.writeBoolean(SettingsKeys.USE_PROXY, false)
        store.writeString(SettingsKeys.PROXY_PROTOCOL, "http")
        store.writeString(SettingsKeys.PROXY_HOST, "old.example")
        store.writeInt(SettingsKeys.PROXY_PORT, 8080)
        store.writeString(SettingsKeys.PROXY_USERNAME, "old-user")
        store.writeString(SettingsKeys.PROXY_PASSWORD, "keep-secret")
        store.writeString(SettingsKeys.THEME, "2")
        store.writeBoolean(SettingsKeys.WRAP_FILENAMES, true)
        store.writeBoolean(SettingsKeys.APP_UPDATES, false)
        store.writeBoolean(SettingsKeys.APP_NOTIFICATION_REPORTS, true)
        store.writeBoolean(SettingsKeys.LOGS, false)
        store.writeBoolean(SettingsKeys.ENABLE_SAF, false)
        store.writeBoolean(SettingsKeys.REFRESH_LOCAL_ALIASES, true)
        store.writeBoolean(SettingsKeys.ENABLE_VCP, false)
        store.writeBoolean(SettingsKeys.VCP_DECLARE_LOCAL, true)
        store.writeBoolean(SettingsKeys.VCP_GRANT_ALL, false)
    }

    private fun seedLiveState(): Map<String, Any?> {
        configFile.writeText("[old]\ntype = local\n")
        DatabaseHandler(context).use { db ->
            db.createTask(Task(0).apply { title = "Original task" })
        }
        prefs
            .edit()
            .putBoolean(context.getString(R.string.pref_key_show_thumbnails), true)
            .putString(context.getString(R.string.pref_key_proxy_host), "old.example")
            .putString(context.getString(R.string.pref_key_theme), "0")
            .putString("unrelated_pref", "keep")
            .putStringSet("unrelated_set", setOf("a", "b"))
            .commit()
        val tasks = DatabaseHandler(context).use { db -> db.allTasks.map { it.id to it.title } }
        return mapOf(
            "config" to configFile.readText(),
            "database" to tasks,
            "preferences" to prefs.all.toMap(),
        )
    }

    private fun assertLiveStateUnchanged(snapshot: Map<String, Any?>) {
        assertEquals(snapshot["config"], configFile.readText())
        val tasks = DatabaseHandler(context).use { db -> db.allTasks.map { it.id to it.title } }
        assertEquals(snapshot["database"], tasks)
        assertEquals(snapshot["preferences"], prefs.all.toMap())
    }

    private fun assertNoPendingGeneration() {
        val generationPrefs =
            context.getSharedPreferences(
                ConfigurationGeneration.PREFERENCES_NAME,
                Context.MODE_PRIVATE,
            )
        assertFalse(
            "Pending import marker must be cleared",
            generationPrefs.contains(ConfigurationGeneration.KEY_PENDING_GENERATION),
        )
    }

    private fun pendingGeneration(): Long? {
        val generationPrefs =
            context.getSharedPreferences(
                ConfigurationGeneration.PREFERENCES_NAME,
                Context.MODE_PRIVATE,
            )
        return if (generationPrefs.contains(ConfigurationGeneration.KEY_PENDING_GENERATION)) {
            generationPrefs.getLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 0L)
        } else {
            null
        }
    }

    private fun rcloneReplacer(staged: File) {
        val executor = ProcessExecutor { _, _ -> ProcessBuilder("sh", "-c", "exit 0").start() }
        Rclone(context, executor).configuration.replaceConfigFile(staged)
    }

    private fun validEntries(
        config: String = "[new]\ntype = local\n",
        database: String = IMPORTED_DATABASE_JSON,
        preferences: String = importedPreferencesJson(),
    ): Map<String, String> =
        mapOf(
            "rclone.conf" to config,
            "rcx.json" to database,
            "rcx.prefs" to preferences,
        )

    private fun importedPreferencesJson(): String =
        JSONObject(SharedPreferencesBackup.export(context))
            .put("showThumbnails", false)
            .put("proxyHost", "new.example")
            .put("proxyPort", 3128)
            .put("isDarkTheme", "1")
            .put("useLogs", true)
            .toString()

    private fun zipBytes(entries: Map<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private fun registerZip(bytes: ByteArray): Uri = registerBytes(bytes, "${System.nanoTime()}.zip")

    private fun registerBytes(
        bytes: ByteArray,
        name: String,
    ): Uri {
        val uri = Uri.parse("content://$AUTHORITY/$name")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }
        return uri
    }

    @Suppress("LongParameterList")
    private fun manager(
        validConfig: Boolean = true,
        preferencesImporter: (suspend (String, Context) -> Unit)? = null,
        databaseImporter: ((String, Context) -> Unit)? = null,
        executor: ProcessExecutor? = null,
        configReplacer: ((File) -> Unit)? = null,
        successfulImportWork: (suspend (Context, Collection<Long>) -> Unit)? = null,
        completeImportGeneration: ((Context) -> Long)? = null,
        restoreConfig: ((ConfigBackupState) -> Unit)? = null,
        restoreDatabase: ((ConfigBackupState, Context) -> Unit)? = null,
        restorePreferences: (suspend (ConfigBackupState, Context) -> Unit)? = null,
        restoreSingleConfig: ((File, ByteArray?) -> Unit)? = null,
        beginTransferQuiesce: (suspend (Context) -> Boolean)? = null,
        endTransferQuiesce: ((Context) -> Unit)? = null,
    ): ConfigBackupManager {
        val processExecutor =
            executor ?: ProcessExecutor { _, _ ->
                if (validConfig) {
                    ProcessBuilder("sh", "-c", "exit 0").start()
                } else {
                    ProcessBuilder("sh", "-c", "printf 'could not parse line' >&2; exit 1").start()
                }
            }
        val rclone = Rclone(context, processExecutor)
        val fileOperations =
            ConfigBackupFileOperations(
                configReplacer = configReplacer ?: { staged -> rclone.configuration.replaceConfigFile(staged) },
                extractZipEntry = { archive, entryName, target ->
                    rclone.configuration.extractZipEntryCancellable(archive, entryName, target)
                },
            )
        return ConfigBackupManager(
            context,
            rclone,
            databaseImporter = databaseImporter ?: { json, target -> Importer.importJsonForRollback(json, target) },
            preferencesImporter =
                preferencesImporter ?: { json, target -> SharedPreferencesBackup.importJson(json, target) },
            fileOperations = fileOperations,
            successfulImportWork = successfulImportWork ?: { _, _ -> },
            completeImportGeneration =
                completeImportGeneration ?: { target -> ConfigurationGeneration.completeImport(target) },
            cancelSyncWork = { },
            restoreConfig = restoreConfig ?: { state -> state.restoreConfig() },
            restoreDatabase = restoreDatabase ?: { state, target -> state.restoreDatabase(target) },
            restorePreferences = restorePreferences ?: { state, target -> state.restorePreferences(target) },
            restoreSingleConfig =
                restoreSingleConfig ?: { file, snapshot ->
                    ConfigBackupState.restoreConfigFile(file, snapshot)
                },
            beginTransferQuiesce = beginTransferQuiesce ?: { _ -> ProcessOwnership.registry.beginQuiesce() },
            endTransferQuiesce = endTransferQuiesce ?: { _ -> ProcessOwnership.registry.endQuiesce() },
        )
    }

    private fun managerWithFileOperations(
        extractZipEntry: (suspend (File, String, File) -> File?)? = null,
        readText: (suspend (File) -> String)? = null,
    ): ConfigBackupManager {
        val executor = ProcessExecutor { _, _ -> ProcessBuilder("sh", "-c", "exit 0").start() }
        val rclone = Rclone(context, executor)
        val fileOperations =
            ConfigBackupFileOperations(
                configReplacer = { staged -> rclone.configuration.replaceConfigFile(staged) },
                extractZipEntry =
                    extractZipEntry ?: { archive, entryName, target ->
                        rclone.configuration.extractZipEntryCancellable(archive, entryName, target)
                    },
                readText = readText ?: { file -> ConfigFileCoordinator.readTextCancellable(file) },
            )
        return ConfigBackupManager(
            context,
            rclone,
            databaseImporter = { json, target -> Importer.importJsonForRollback(json, target) },
            preferencesImporter = { json, target -> SharedPreferencesBackup.importJson(json, target) },
            fileOperations = fileOperations,
            successfulImportWork = { _, _ -> },
            cancelSyncWork = { },
        )
    }

    private fun backupStagingDirs(): List<File> =
        context.filesDir
            .listFiles()
            ?.filter { it.name.startsWith("backup-import-") }
            .orEmpty()

    private fun importTempFiles(): List<File> =
        context.filesDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone.conf-import-") }
            .orEmpty()

    private fun sourceTempFiles(): List<File> =
        context.cacheDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone-backup-source-") }
            .orEmpty()

    private fun validationLogs(): List<File> =
        context.cacheDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone-config-check-") }
            .orEmpty()

    private fun assertNoBackupStagingOrSourceTemps() {
        assertTrue(backupStagingDirs().isEmpty())
        assertTrue(sourceTempFiles().isEmpty())
    }

    private class BlockingInputStream : InputStream() {
        val readStarted = CountDownLatch(1)
        val interrupted = AtomicBoolean(false)
        val closed = CountDownLatch(1)
        private val release = CountDownLatch(1)

        override fun read(): Int {
            val buffer = ByteArray(1)
            val count = read(buffer, 0, 1)
            return if (count < 0) -1 else buffer[0].toInt() and 0xFF
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (length == 0) return 0
            readStarted.countDown()
            return try {
                release.await()
                -1
            } catch (e: InterruptedException) {
                interrupted.set(true)
                throw IOException("read interrupted", e)
            }
        }

        override fun close() {
            closed.countDown()
        }

        fun release() {
            release.countDown()
        }
    }

    private class BlockingReader : Reader() {
        val readStarted = CountDownLatch(1)
        val interrupted = AtomicBoolean(false)
        val closed = CountDownLatch(1)
        private val release = CountDownLatch(1)

        override fun read(
            cbuf: CharArray,
            off: Int,
            len: Int,
        ): Int {
            if (len == 0) return 0
            readStarted.countDown()
            return try {
                release.await()
                -1
            } catch (e: InterruptedException) {
                interrupted.set(true)
                throw IOException("read interrupted", e)
            }
        }

        override fun close() {
            closed.countDown()
        }

        fun release() {
            release.countDown()
        }
    }

    private class BlockingValidationProcess : Process() {
        val waitStarted = CountDownLatch(1)
        val destroyed = AtomicBoolean(false)
        val streamsClosed = CountDownLatch(1)
        private val lock = Object()
        private val stdin = TrackedOutputStream()
        private val stdout = LiveInputStream()
        private val stderr = LiveInputStream()

        override fun waitFor(): Int {
            waitStarted.countDown()
            synchronized(lock) {
                while (!destroyed.get()) {
                    try {
                        lock.wait()
                    } catch (_: InterruptedException) {
                        // A live process remains blocked in waitFor until destroy() terminates it.
                    }
                }
            }
            return 1
        }

        override fun destroy() {
            if (destroyed.compareAndSet(false, true)) {
                synchronized(lock) { lock.notifyAll() }
                stdin.closeFromProcess()
                stdout.closeFromProcess()
                stderr.closeFromProcess()
                streamsClosed.countDown()
            }
        }

        override fun destroyForcibly(): Process {
            destroy()
            return this
        }

        override fun isAlive(): Boolean = !destroyed.get()

        override fun exitValue(): Int {
            if (!destroyed.get()) {
                throw IllegalThreadStateException("process is still running")
            }
            return 1
        }

        override fun getOutputStream(): OutputStream {
            waitStarted.countDown()
            return stdin
        }

        override fun getInputStream(): InputStream {
            waitStarted.countDown()
            return stdout
        }

        override fun getErrorStream(): InputStream {
            waitStarted.countDown()
            return stderr
        }
    }

    private class LiveInputStream : InputStream() {
        private val lock = Object()
        private var closed = false

        override fun read(): Int {
            val buffer = ByteArray(1)
            val count = read(buffer, 0, 1)
            return if (count < 0) -1 else buffer[0].toInt() and 0xFF
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (length == 0) return 0
            synchronized(lock) {
                while (!closed) {
                    try {
                        lock.wait()
                    } catch (_: InterruptedException) {
                        // Pipe reaches EOF only when destroy() closes it.
                    }
                }
            }
            return -1
        }

        override fun close() {
            closeFromProcess()
        }

        fun closeFromProcess() {
            synchronized(lock) {
                closed = true
                lock.notifyAll()
            }
        }
    }

    private class TrackedOutputStream : OutputStream() {
        private val lock = Object()
        private var closed = false

        override fun write(value: Int) {
            synchronized(lock) {
                if (closed) throw IOException("Stream closed")
            }
        }

        override fun write(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ) {
            synchronized(lock) {
                if (closed) throw IOException("Stream closed")
            }
        }

        override fun close() {
            closeFromProcess()
        }

        fun closeFromProcess() {
            synchronized(lock) {
                closed = true
            }
        }
    }

    @Suppress("LongParameterList")
    class FakeZipProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun getType(uri: Uri): String? {
            mimeTypeFailure?.let { throw it }
            return mimeType
        }

        companion object {
            @Volatile
            var mimeType: String? = "application/zip"

            @Volatile
            var mimeTypeFailure: RuntimeException? = null
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? = null

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    private companion object {
        const val AUTHORITY = "ca.pkay.rcloneexplorer.test.backup"
        const val IMPORTED_DATABASE_JSON =
            """{"tasks":[{"id":77,"name":"Imported task","syncDirection":2}],"trigger":[],"filters":[]}"""
    }
}
