package ca.pkay.rcloneexplorer.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class SettingsStoreConcurrencyTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun prefs(): SharedPreferences =
        context.getSharedPreferences("settings-concurrency-test", Context.MODE_PRIVATE)

    @Before
    fun clearPreferences() {
        prefs().edit().clear().commit()
    }

    @Test
    fun routineWritesDurablyCommitMirrorWhileImportAndRestoreKeepRollback() =
        runBlocking {
            val delegate = prefs()
            val tracking = TrackingPreferences(delegate)
            val store = SettingsStore(TestPreferencesDataStore(), tracking)

            store.setLogs(true)

            assertEquals(0, tracking.applies.get())
            assertEquals(1, tracking.commits.get())
            assertTrue(delegate.getBoolean(SettingsKeys.LOGS, false))
            assertTrue(store.current().logs)
            assertTrue(store.get().logs)

            tracking.commitSucceeds = false
            try {
                store.applyLegacyImport(
                    setOf(SettingsKeys.LOGS),
                    block = { putBoolean(SettingsKeys.LOGS, false) },
                )
                fail("Import should surface a failed durable commit")
            } catch (e: IOException) {
                assertEquals("Unable to import preferences", e.message)
            }
            assertEquals(2, tracking.commits.get())
            assertTrue(store.get().logs)
            assertTrue(store.current().logs)

            try {
                store.restoreLegacySnapshot(mapOf(SettingsKeys.LOGS to false))
                fail("Restore should surface a failed durable commit")
            } catch (e: IOException) {
                assertEquals("Unable to restore preferences", e.message)
            }
            assertEquals(3, tracking.commits.get())
            assertTrue(store.get().logs)
            assertTrue(store.current().logs)

            tracking.commitSucceeds = true
            store.restoreLegacySnapshot(mapOf(SettingsKeys.LOGS to false))
            assertFalse(store.get().logs)
            assertFalse(store.current().logs)
            assertEquals(4, tracking.commits.get())
        }

    @Test
    fun cancellationAfterDataStoreCommitStillUpdatesMirror() =
        runBlocking {
            val delegate = prefs()
            val tracking = TrackingPreferences(delegate)
            val store = SettingsStore(TestPreferencesDataStore(), tracking)
            val commitStarted = CountDownLatch(1)
            val releaseCommit = CountDownLatch(1)
            tracking.commitHook = {
                commitStarted.countDown()
                releaseCommit.await(5, TimeUnit.SECONDS)
            }

            val write =
                launch(Dispatchers.Default) {
                    store.setLogs(true)
                }
            try {
                withContext(Dispatchers.IO) {
                    assertTrue(commitStarted.await(5, TimeUnit.SECONDS))
                }
                write.cancel()
                releaseCommit.countDown()
                withTimeout(5_000) { write.join() }
            } finally {
                releaseCommit.countDown()
                withTimeout(5_000) { write.join() }
            }

            assertEquals(1, tracking.commits.get())
            assertTrue(delegate.getBoolean(SettingsKeys.LOGS, false))
            assertTrue(store.get().logs)
            assertTrue(store.current().logs)
        }

    @Test
    fun concurrentWritesInsideOneTransactionAreSerialized() =
        runBlocking {
            val legacy = prefs()
            val dataStore = TestPreferencesDataStore()
            val store = SettingsStore(dataStore, legacy)
            val firstGate = dataStore.gateNextWrite()
            var second: kotlinx.coroutines.Job? = null
            var secondGate: TestWriteGate? = null
            try {
                ConfigFileCoordinator.withTransaction {
                    coroutineScope {
                        val first =
                            launch(Dispatchers.IO) {
                                store.setLogs(true)
                            }
                        withTimeout(5_000) { firstGate.started.await() }
                        secondGate = dataStore.gateNextWrite()
                        second =
                            launch(Dispatchers.IO) {
                                store.setTheme("2")
                            }
                        val gate = secondGate!!
                        assertNull(withTimeoutOrNull(250) { gate.started.await() })

                        firstGate.release.complete(Unit)
                        withTimeout(5_000) { gate.started.await() }
                        gate.release.complete(Unit)
                        withTimeout(5_000) { first.join() }
                        withTimeout(5_000) { second!!.join() }
                    }
                }
            } finally {
                firstGate.release.complete(Unit)
                secondGate?.release?.complete(Unit)
                second?.join()
            }

            assertEquals(2, dataStore.updateAttempts.get())
            val snapshot = store.get()
            assertTrue(snapshot.logs)
            assertEquals("2", snapshot.theme)
            assertEquals(snapshot, store.current())
            assertTrue(legacy.getBoolean(SettingsKeys.LOGS, false))
            assertEquals("2", legacy.getString(SettingsKeys.THEME, null))
        }

    @Test
    fun concurrentWritesAcrossKeysStayConsistentInDataStoreAndMirror() =
        runBlocking {
            val legacy = prefs()
            val store = SettingsStore(TestPreferencesDataStore(), legacy)
            coroutineScope {
                launch(Dispatchers.IO) { store.setLogs(true) }
                launch(Dispatchers.IO) { store.setUseProxy(true) }
                launch(Dispatchers.IO) { store.setProxyProtocol("https") }
                launch(Dispatchers.IO) { store.setProxyHost("proxy.example") }
                launch(Dispatchers.IO) { store.setProxyPort(3128) }
                launch(Dispatchers.IO) { store.setTheme("2") }
                launch(Dispatchers.IO) { store.setEnableVcp(true) }
            }

            val snapshot = store.get()
            assertTrue(snapshot.logs)
            assertTrue(snapshot.useProxy)
            assertEquals("https", snapshot.proxyProtocol)
            assertEquals("proxy.example", snapshot.proxyHost)
            assertEquals(3128, snapshot.proxyPort)
            assertEquals("2", snapshot.theme)
            assertTrue(snapshot.enableVcp)
            assertEquals(snapshot, store.current())
        }

    @Test
    fun refreshFromLegacyPreferencesOnlyTouchesRequestedKeys() =
        runBlocking {
            val legacy = prefs()
            legacy
                .edit()
                .putBoolean(SettingsKeys.LOGS, true)
                .putString(SettingsKeys.PROXY_HOST, "legacy.example")
                .putString(SettingsKeys.THEME, "2")
                .commit()
            val initial =
                emptyPreferences()
                    .toMutablePreferences()
                    .apply {
                        this[booleanPreferencesKey(SettingsKeys.LOGS)] = false
                        this[stringPreferencesKey(SettingsKeys.PROXY_HOST)] = "store.example"
                        this[booleanPreferencesKey(SettingsKeys.MIGRATION_MARKER)] = true
                        this[booleanPreferencesKey(SettingsKeys.MIGRATION_MARKER_V2)] = true
                    }.toPreferences()
            val store = SettingsStore(TestPreferencesDataStore(initial), legacy)

            store.refreshFromLegacyPreferences(setOf(SettingsKeys.LOGS))

            val partiallyRefreshed = store.get()
            assertTrue(partiallyRefreshed.logs)
            assertEquals("store.example", partiallyRefreshed.proxyHost)
            assertEquals(DEFAULT_THEME, partiallyRefreshed.theme)
            // current() reads the compatibility mirror, which still reflects every legacy value.
            assertTrue(store.current().logs)
            assertEquals("legacy.example", store.current().proxyHost)
            assertEquals("2", store.current().theme)

            store.refreshFromLegacyPreferences()

            val refreshed = store.get()
            assertTrue(refreshed.logs)
            assertEquals("legacy.example", refreshed.proxyHost)
            assertEquals("2", refreshed.theme)
            assertEquals(refreshed, store.current())
        }

    @Test
    fun restoreLegacySnapshotRemovesSettingsKeysAbsentFromSnapshot() =
        runBlocking {
            val legacy = prefs()
            legacy
                .edit()
                .putBoolean(SettingsKeys.LOGS, true)
                .putString(SettingsKeys.PROXY_HOST, "old.example")
                .putString("unrelated_pref", "keep")
                .commit()
            val initial =
                emptyPreferences()
                    .toMutablePreferences()
                    .apply {
                        this[booleanPreferencesKey(SettingsKeys.LOGS)] = true
                        this[stringPreferencesKey(SettingsKeys.PROXY_HOST)] = "old.example"
                        this[booleanPreferencesKey(SettingsKeys.MIGRATION_MARKER)] = true
                        this[booleanPreferencesKey(SettingsKeys.MIGRATION_MARKER_V2)] = true
                    }.toPreferences()
            val store = SettingsStore(TestPreferencesDataStore(initial), legacy)

            store.restoreLegacySnapshot(mapOf("unrelated_pref" to "restored"))

            val restored = store.get()
            assertFalse(restored.logs)
            assertEquals(DEFAULT_PROXY_HOST, restored.proxyHost)
            assertEquals(restored, store.current())
            assertEquals("restored", legacy.getString("unrelated_pref", null))
        }

    @Test
    fun flowExposesCommittedSnapshots() =
        runBlocking {
            val store = SettingsStore(TestPreferencesDataStore(), prefs())
            assertFalse(store.settings.first().logs)
            store.setLogs(true)
            assertTrue(store.settings.first().logs)
            val asyncSnapshot = async(Dispatchers.IO) { store.get() }
            assertEquals(store.current(), asyncSnapshot.await())
        }

    private class TrackingPreferences(
        private val delegate: SharedPreferences,
    ) : SharedPreferences by delegate {
        val commits = AtomicInteger()
        val applies = AtomicInteger()

        @Volatile
        var commitSucceeds: Boolean = true

        @Volatile
        var commitHook: (() -> Unit)? = null

        override fun edit(): SharedPreferences.Editor = TrackingEditor(delegate.edit(), this)
    }

    private class TrackingEditor(
        private val delegate: SharedPreferences.Editor,
        private val preferences: TrackingPreferences,
    ) : SharedPreferences.Editor {
        override fun putString(
            key: String?,
            value: String?,
        ): SharedPreferences.Editor {
            delegate.putString(key, value)
            return this
        }

        override fun putStringSet(
            key: String?,
            values: MutableSet<String>?,
        ): SharedPreferences.Editor {
            delegate.putStringSet(key, values)
            return this
        }

        override fun putInt(
            key: String?,
            value: Int,
        ): SharedPreferences.Editor {
            delegate.putInt(key, value)
            return this
        }

        override fun putLong(
            key: String?,
            value: Long,
        ): SharedPreferences.Editor {
            delegate.putLong(key, value)
            return this
        }

        override fun putFloat(
            key: String?,
            value: Float,
        ): SharedPreferences.Editor {
            delegate.putFloat(key, value)
            return this
        }

        override fun putBoolean(
            key: String?,
            value: Boolean,
        ): SharedPreferences.Editor {
            delegate.putBoolean(key, value)
            return this
        }

        override fun remove(key: String?): SharedPreferences.Editor {
            delegate.remove(key)
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            delegate.clear()
            return this
        }

        override fun commit(): Boolean {
            preferences.commits.incrementAndGet()
            preferences.commitHook?.invoke()
            if (!preferences.commitSucceeds) return false
            return delegate.commit()
        }

        override fun apply() {
            preferences.applies.incrementAndGet()
            delegate.apply()
        }
    }
}
