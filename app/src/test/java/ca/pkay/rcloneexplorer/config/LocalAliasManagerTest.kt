package ca.pkay.rcloneexplorer.config

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class LocalAliasManagerTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)

    private val oldAlias = LocalAliasDescriptor(id = "old", name = "Old", path = "/old")
    private val newAlias = LocalAliasDescriptor(id = "new", name = "New", path = "/new")
    private val secondAlias = LocalAliasDescriptor(id = "second", name = "Second", path = "/second")

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
        prefs
            .edit()
            .putStringSet(string(R.string.pref_key_local_alias_remotes), setOf(oldAlias.id))
            .putStringSet(string(R.string.pref_key_renamed_remotes), setOf(oldAlias.id))
            .putStringSet(string(R.string.shared_preferences_drawer_pinned_remotes), setOf(oldAlias.id))
            .putString(prefixKey(oldAlias.id), oldAlias.name)
            .commit()
    }

    @Test
    fun createsDesiredBeforeDeletingObsoleteAndPersistsPrefsOnSuccess() =
        runBlocking {
            val operations = FakeAliasOperations()
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val manager = LocalAliasManager(context, operations) { listOf(newAlias) }

            manager.refreshLocalAliases()

            assertEquals(listOf("create:new", "delete:old"), operations.events)
            assertFalse(oldAlias.id in operations.configs)
            assertEquals(aliasConfig(newAlias), operations.configs[newAlias.id])
            assertEquals(setOf(newAlias.id), strings(R.string.pref_key_local_alias_remotes))
            assertEquals(setOf(newAlias.id), strings(R.string.pref_key_renamed_remotes))
            assertEquals(setOf(newAlias.id), strings(R.string.shared_preferences_drawer_pinned_remotes))
            assertEquals(newAlias.name, prefs.getString(prefixKey(newAlias.id), null))
            assertNull(prefs.getString(prefixKey(oldAlias.id), null))
            assertTrue(prefs.contains(accessibleLocationsKey()))
        }

    @Test
    fun refreshPreservesUserPinAndRenameChoicesForExistingAliases() =
        runBlocking {
            prefs
                .edit()
                .putStringSet(string(R.string.pref_key_renamed_remotes), emptySet())
                .putStringSet(string(R.string.shared_preferences_drawer_pinned_remotes), emptySet())
                .putString(prefixKey(oldAlias.id), "My custom name")
                .commit()
            val operations = FakeAliasOperations()
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val updated = oldAlias.copy(name = "Old Updated", path = "/old-new")
            val manager = LocalAliasManager(context, operations) { listOf(updated) }

            manager.refreshLocalAliases()

            assertEquals(listOf("update:old"), operations.events)
            assertEquals(aliasConfig(updated), operations.configs[oldAlias.id])
            assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_local_alias_remotes))
            assertTrue(strings(R.string.pref_key_renamed_remotes).isEmpty())
            assertTrue(strings(R.string.shared_preferences_drawer_pinned_remotes).isEmpty())
            assertEquals("My custom name", prefs.getString(prefixKey(oldAlias.id), null))
            assertTrue(prefs.contains(accessibleLocationsKey()))
        }

    @Test
    fun configReadFailureAbortsRefreshWithoutDeletingAliases() =
        runBlocking {
            val operations = FakeAliasOperations(configFailureOn = oldAlias.id)
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val manager = LocalAliasManager(context, operations) { listOf(oldAlias) }

            manager.refreshLocalAliases()

            assertTrue(operations.events.isEmpty())
            assertEquals(aliasConfig(oldAlias), operations.configs[oldAlias.id])
            assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_local_alias_remotes))
            assertEquals(oldAlias.name, prefs.getString(prefixKey(oldAlias.id), null))
            assertNull(prefs.getString(accessibleLocationsKey(), null))
        }

    @Test
    fun configReadFailureWhileFindingObsoleteAliasRollsBackCreatedAlias() =
        runBlocking {
            val operations = FakeAliasOperations(configFailureOn = oldAlias.id)
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val manager = LocalAliasManager(context, operations) { listOf(newAlias) }

            manager.refreshLocalAliases()

            assertEquals(listOf("create:new", "delete:new"), operations.events)
            assertNull(operations.configs[newAlias.id])
            assertEquals(aliasConfig(oldAlias), operations.configs[oldAlias.id])
            assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_local_alias_remotes))
            assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_renamed_remotes))
            assertEquals(oldAlias.name, prefs.getString(prefixKey(oldAlias.id), null))
            assertNull(prefs.getString(accessibleLocationsKey(), null))
        }

    @Test
    fun failureCreatingAliasPreservesOldAliasAndPrefsAndRollsBackPartialCreates() =
        runBlocking {
            val operations = FakeAliasOperations(failOnCreate = secondAlias.id)
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val manager = LocalAliasManager(context, operations) { listOf(newAlias, secondAlias) }

            manager.refreshLocalAliases()

            assertTrue("delete:old" !in operations.events)
            assertEquals(aliasConfig(oldAlias), operations.configs[oldAlias.id])
            assertNull(operations.configs[newAlias.id])
            assertNull(operations.configs[secondAlias.id])
            assertTrue("delete:new" in operations.events)
            assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_local_alias_remotes))
            assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_renamed_remotes))
            assertEquals(setOf(oldAlias.id), strings(R.string.shared_preferences_drawer_pinned_remotes))
            assertEquals(oldAlias.name, prefs.getString(prefixKey(oldAlias.id), null))
            assertNull(prefs.getString(prefixKey(newAlias.id), null))
            assertNull(prefs.getString(accessibleLocationsKey(), null))
        }

    @Test
    fun cancellationDuringCreationRollsBackAndRethrows() {
        val operations = FakeAliasOperations(cancelOnCreate = secondAlias.id)
        operations.configs[oldAlias.id] = aliasConfig(oldAlias)
        val manager = LocalAliasManager(context, operations) { listOf(newAlias, secondAlias) }

        val failure =
            runCatching {
                runBlocking { manager.refreshLocalAliases() }
            }.exceptionOrNull()

        assertTrue("Expected cancellation but got $failure", failure is CancellationException)
        assertTrue("delete:old" !in operations.events)
        assertEquals(aliasConfig(oldAlias), operations.configs[oldAlias.id])
        assertNull(operations.configs[newAlias.id])
        assertTrue("delete:new" in operations.events)
        assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_local_alias_remotes))
        assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_renamed_remotes))
        assertEquals(oldAlias.name, prefs.getString(prefixKey(oldAlias.id), null))
        assertNull(prefs.getString(accessibleLocationsKey(), null))
    }

    @Test
    fun failureDeletingObsoletePreservesExistingAliasAndRollsBackCreatedAlias() =
        runBlocking {
            val operations = FakeAliasOperations(failOnDelete = oldAlias.id)
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val manager = LocalAliasManager(context, operations) { listOf(newAlias) }

            manager.refreshLocalAliases()

            assertTrue("delete:new" in operations.events)
            assertEquals(aliasConfig(oldAlias), operations.configs[oldAlias.id])
            assertNull(operations.configs[newAlias.id])
            assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_local_alias_remotes))
            assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_renamed_remotes))
            assertEquals(setOf(oldAlias.id), strings(R.string.shared_preferences_drawer_pinned_remotes))
            assertEquals(oldAlias.name, prefs.getString(prefixKey(oldAlias.id), null))
            assertNull(prefs.getString(prefixKey(newAlias.id), null))
            assertNull(prefs.getString(accessibleLocationsKey(), null))
        }

    @Test
    fun cancellationDuringObsoleteDeletionRollsBackAndRethrows() {
        val operations = FakeAliasOperations(cancelOnDelete = oldAlias.id)
        operations.configs[oldAlias.id] = aliasConfig(oldAlias)
        val manager = LocalAliasManager(context, operations) { listOf(newAlias) }

        val failure =
            runCatching {
                runBlocking { manager.refreshLocalAliases() }
            }.exceptionOrNull()

        assertTrue("Expected cancellation but got $failure", failure is CancellationException)
        assertTrue("delete:new" in operations.events)
        assertEquals(aliasConfig(oldAlias), operations.configs[oldAlias.id])
        assertNull(operations.configs[newAlias.id])
        assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_local_alias_remotes))
        assertNull(prefs.getString(prefixKey(newAlias.id), null))
        assertNull(prefs.getString(accessibleLocationsKey(), null))
    }

    @Test
    fun concurrentDirectPreferenceChangesAreMergedWithoutStaleOverwrite() =
        runBlocking {
            val gate = CountDownLatch(1)
            val entered = CountDownLatch(1)
            val operations = FakeAliasOperations(createGate = gate, createEntered = entered)
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val manager =
                LocalAliasManager(
                    context = context,
                    operations = operations,
                    accessibleLocationsProvider = { listOf("current-volume") },
                    desiredAliasesProvider = { listOf(oldAlias, newAlias) },
                )

            val refreshJob = launch(Dispatchers.IO) { manager.refreshLocalAliases() }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            ConfigFileCoordinator.withPreferencesLock {
                prefs
                    .edit()
                    .putStringSet(string(R.string.shared_preferences_drawer_pinned_remotes), setOf("user"))
                    .putStringSet(string(R.string.pref_key_renamed_remotes), setOf("user"))
                    .putString(prefixKey(oldAlias.id), "Custom old")
                    .putString(prefixKey("user"), "User rename")
                    .commit()
            }

            gate.countDown()
            refreshJob.join()

            assertEquals(
                setOf(oldAlias.id, newAlias.id),
                strings(R.string.pref_key_local_alias_remotes),
            )
            assertEquals(
                setOf("user", newAlias.id),
                strings(R.string.shared_preferences_drawer_pinned_remotes),
            )
            assertEquals(setOf("user", newAlias.id), strings(R.string.pref_key_renamed_remotes))
            assertEquals(newAlias.name, prefs.getString(prefixKey(newAlias.id), null))
            assertEquals("Custom old", prefs.getString(prefixKey(oldAlias.id), null))
            assertEquals("User rename", prefs.getString(prefixKey("user"), null))
            assertEquals("current-volume", prefs.getString(accessibleLocationsKey(), null))
        }

    @Test
    fun concurrentCleanupDuringRefreshIsNotOverwrittenByStaleSnapshot() =
        runBlocking {
            prefs
                .edit()
                .putString(accessibleLocationsKey(), "old-volume")
                .putStringSet(string(R.string.shared_preferences_hidden_remotes), setOf("hidden"))
                .putStringSet(string(R.string.shared_preferences_pinned_remotes), setOf("main-pin"))
                .commit()
            val gate = CountDownLatch(1)
            val entered = CountDownLatch(1)
            val operations = FakeAliasOperations(createGate = gate, createEntered = entered)
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val manager =
                LocalAliasManager(
                    context = context,
                    operations = operations,
                    accessibleLocationsProvider = { listOf("current-volume") },
                    desiredAliasesProvider = { listOf(newAlias) },
                )

            val refreshJob = launch(Dispatchers.IO) { manager.refreshLocalAliases() }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertTrue(ConfigImportPreferences.clear(context, prefs))

            gate.countDown()
            refreshJob.join()

            assertEquals(setOf(newAlias.id), strings(R.string.pref_key_local_alias_remotes))
            assertEquals(
                setOf(newAlias.id),
                strings(R.string.shared_preferences_drawer_pinned_remotes),
            )
            assertEquals(setOf(newAlias.id), strings(R.string.pref_key_renamed_remotes))
            assertFalse(prefs.contains(accessibleLocationsKey()))
            assertFalse(prefs.contains(string(R.string.shared_preferences_hidden_remotes)))
            assertFalse(prefs.contains(string(R.string.shared_preferences_pinned_remotes)))
        }

    @Test
    fun concurrentCleanupWhenAccessibleMarkerWasAbsentStillPersistsFreshMarker() =
        runBlocking {
            val gate = CountDownLatch(1)
            val entered = CountDownLatch(1)
            val operations = FakeAliasOperations(createGate = gate, createEntered = entered)
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val manager =
                LocalAliasManager(
                    context = context,
                    operations = operations,
                    accessibleLocationsProvider = { listOf("fresh-volume") },
                    desiredAliasesProvider = { listOf(newAlias) },
                )

            val refreshJob = launch(Dispatchers.IO) { manager.refreshLocalAliases() }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertTrue(ConfigImportPreferences.clear(context, prefs))

            gate.countDown()
            refreshJob.join()

            // Removing an already-absent marker has no value to preserve; the refresh owns
            // writing the current storage-volume marker on success.
            assertEquals("fresh-volume", prefs.getString(accessibleLocationsKey(), null))
            assertEquals(setOf(newAlias.id), strings(R.string.pref_key_local_alias_remotes))
        }

    @Test
    fun concurrentGeneratedAliasChangeAbortsRefreshAndRollsBackAliasOperations() =
        runBlocking {
            val gate = CountDownLatch(1)
            val entered = CountDownLatch(1)
            val operations = FakeAliasOperations(createGate = gate, createEntered = entered)
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val manager = LocalAliasManager(context, operations) { listOf(newAlias) }

            val refreshJob = launch(Dispatchers.IO) { manager.refreshLocalAliases() }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            ConfigFileCoordinator.withPreferencesLock {
                prefs
                    .edit()
                    .putStringSet(string(R.string.pref_key_local_alias_remotes), setOf("external"))
                    .commit()
            }

            gate.countDown()
            refreshJob.join()

            assertEquals(setOf("external"), strings(R.string.pref_key_local_alias_remotes))
            assertEquals(aliasConfig(oldAlias), operations.configs[oldAlias.id])
            assertNull(operations.configs[newAlias.id])
            assertTrue("delete:new" in operations.events)
            assertTrue("restore:old" in operations.events)
            assertNull(prefs.getString(accessibleLocationsKey(), null))
        }

    @Test
    fun concurrentRefreshesAreSerialized() =
        runBlocking {
            val gate = CountDownLatch(1)
            val entered = CountDownLatch(1)
            val secondWaiting = CountDownLatch(1)
            val operations = FakeAliasOperations(createGate = gate, createEntered = entered)
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)

            val first = LocalAliasManager(context, operations) { listOf(newAlias) }
            val second = LocalAliasManager(context, operations) { listOf(newAlias) }
            val firstJob = launch(Dispatchers.IO) { first.refreshLocalAliases() }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val secondJob =
                launch(Dispatchers.IO) {
                    second.refreshLocalAliases(onWait = { secondWaiting.countDown() })
                }
            assertTrue(
                "Second refresh did not reach the refresh lock",
                secondWaiting.await(2, TimeUnit.SECONDS),
            )
            assertEquals(1, operations.maxActive.get())

            gate.countDown()
            firstJob.join()
            secondJob.join()
            assertEquals(1, operations.maxActive.get())
            assertEquals(listOf("create:new", "delete:old"), operations.events)
            assertEquals(aliasConfig(newAlias), operations.configs[newAlias.id])
            assertEquals(setOf(newAlias.id), strings(R.string.pref_key_local_alias_remotes))
        }

    private fun string(resId: Int): String = context.getString(resId)

    private fun prefixKey(remoteId: String): String =
        context.getString(R.string.pref_key_renamed_remote_prefix, remoteId)

    private fun accessibleLocationsKey(): String = context.getString(R.string.pref_key_accessible_storage_locations)

    private fun strings(resId: Int): Set<String> = prefs.getStringSet(context.getString(resId), emptySet()).orEmpty()

    private fun aliasConfig(alias: LocalAliasDescriptor): Map<String, String> =
        mapOf("type" to "alias", "remote" to alias.path)
}
