package ca.pkay.rcloneexplorer.config

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
    fun refreshHoldsConfigTransactionUntilReconciliationCompletes() =
        runBlocking {
            val createEntered = CountDownLatch(1)
            val createGate = CountDownLatch(1)
            val operations = FakeAliasOperations(createGate = createGate, createEntered = createEntered)
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val manager = LocalAliasManager(context, operations) { listOf(newAlias) }

            val refreshJob = launch(Dispatchers.IO) { manager.refreshLocalAliases() }
            assertTrue(createEntered.await(2, TimeUnit.SECONDS))

            val competingWaiting = CountDownLatch(1)
            val competingEntered = AtomicBoolean(false)
            val competingJob =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction(onWait = { competingWaiting.countDown() }) {
                        competingEntered.set(true)
                    }
                }
            assertTrue(competingWaiting.await(2, TimeUnit.SECONDS))
            assertFalse(
                "Alias reconciliation must hold the config transaction until it finishes",
                competingEntered.get(),
            )

            createGate.countDown()
            refreshJob.join()
            competingJob.join()
            assertTrue(competingEntered.get())
            assertEquals(listOf("create:new", "delete:old"), operations.events)
            assertEquals(aliasConfig(newAlias), operations.configs[newAlias.id])
            assertFalse(oldAlias.id in operations.configs)
        }

    @Test
    fun failedReconciliationRollsBackInsideConfigTransaction() =
        runBlocking {
            val rollbackEntered = CountDownLatch(1)
            val rollbackGate = CountDownLatch(1)
            val operations =
                FakeAliasOperations(
                    failOnCreate = secondAlias.id,
                    deleteGate = rollbackGate,
                    deleteEntered = rollbackEntered,
                )
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val manager = LocalAliasManager(context, operations) { listOf(newAlias, secondAlias) }

            val refreshJob = launch(Dispatchers.IO) { manager.refreshLocalAliases() }
            assertTrue(rollbackEntered.await(2, TimeUnit.SECONDS))
            assertEquals(
                listOf("create:new", "create:second", "delete:new"),
                operations.events,
            )

            val competingWaiting = CountDownLatch(1)
            val competingEntered = AtomicBoolean(false)
            val competingJob =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction(onWait = { competingWaiting.countDown() }) {
                        competingEntered.set(true)
                    }
                }
            assertTrue(competingWaiting.await(2, TimeUnit.SECONDS))
            assertFalse(
                "Rollback must stay inside the active config transaction",
                competingEntered.get(),
            )

            rollbackGate.countDown()
            refreshJob.join()
            competingJob.join()
            assertTrue(competingEntered.get())
            assertEquals(aliasConfig(oldAlias), operations.configs[oldAlias.id])
            assertNull(operations.configs[newAlias.id])
            assertNull(operations.configs[secondAlias.id])
            assertTrue("delete:old" !in operations.events)
        }

    @Test
    fun rcloneAliasOperationsHoldConfigTransactionForEveryNativeWrite() =
        runBlocking {
            val harness = AliasCommandHarness()
            harness.configs[oldAlias.id] = aliasConfig(oldAlias)
            val rclone = Rclone(context, harness.executor())
            val operations = RcloneLocalAliasOperations(rclone)
            val updatedOldAlias = oldAlias.copy(path = "/old-updated")

            val writeOperations: List<Pair<String, suspend () -> Boolean>> =
                listOf(
                    "create" to { operations.createAlias(newAlias) },
                    "update" to { operations.updateAlias(updatedOldAlias) },
                    "restoreExisting" to { operations.restoreAlias(oldAlias.id, aliasConfig(oldAlias)) },
                    "restoreMissing" to { operations.restoreAlias(secondAlias.id, aliasConfig(secondAlias)) },
                    "delete" to { operations.deleteAlias(oldAlias.id) },
                )

            writeOperations.forEach { (name, operation) ->
                val started = harness.prepareBlockingMutation()
                val result = async(Dispatchers.Default) { operation() }
                assertTrue("$name did not start its native write", started.await(2, TimeUnit.SECONDS))

                val competingWaiting = CountDownLatch(1)
                val competingEntered = AtomicBoolean(false)
                val competingJob =
                    launch(Dispatchers.Default) {
                        ConfigFileCoordinator.withTransaction(onWait = { competingWaiting.countDown() }) {
                            competingEntered.set(true)
                        }
                    }
                assertTrue(competingWaiting.await(2, TimeUnit.SECONDS))
                assertFalse(
                    "$name must hold the config transaction while its process runs",
                    competingEntered.get(),
                )

                harness.releaseBlockingMutation()
                assertTrue("$name failed", withTimeout(5_000) { result.await() })
                competingJob.join()
                assertTrue(competingEntered.get())
            }

            assertEquals(
                listOf(
                    "create:${newAlias.id}",
                    "update:${oldAlias.id}",
                    "update:${oldAlias.id}",
                    "create:${secondAlias.id}",
                    "delete:${oldAlias.id}",
                ),
                harness.mutations,
            )
        }

    @Test
    fun cancellingRefreshDuringConfigReadDestroysProcessAndReleasesConfigTransaction() =
        runBlocking {
            val dumpStarted = CountDownLatch(1)
            val dumpProcess =
                DestroyAwareProcess { process ->
                    dumpStarted.countDown()
                    while (!process.destroyed.get()) {
                        try {
                            Thread.sleep(10)
                        } catch (_: InterruptedException) {
                            // Simulate a native wait that ignores interruption until destroyed.
                        }
                    }
                    1
                }
            val rclone = Rclone(context, ProcessExecutor { _, _ -> dumpProcess })
            val manager = LocalAliasManager(context, RcloneLocalAliasOperations(rclone)) { listOf(newAlias) }

            val outcome = CompletableDeferred<Throwable?>()
            val refreshJob =
                launch(Dispatchers.Default) {
                    try {
                        manager.refreshLocalAliases()
                        outcome.complete(null)
                    } catch (throwable: Throwable) {
                        outcome.complete(throwable)
                    }
                }
            assertTrue(dumpStarted.await(2, TimeUnit.SECONDS))
            withTimeout(2_000) { refreshJob.cancelAndJoin() }

            assertTrue(withTimeout(2_000) { outcome.await() } is CancellationException)
            assertTrue(dumpProcess.destroyed.get())
            val lockAvailable =
                withTimeoutOrNull(1_000) {
                    ConfigFileCoordinator.withTransaction { "available" }
                }
            assertEquals("available", lockAvailable)
            assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_local_alias_remotes))
            assertEquals(oldAlias.name, prefs.getString(prefixKey(oldAlias.id), null))
            assertNull(prefs.getString(prefixKey(newAlias.id), null))
        }

    @Test
    fun aliasProcessCaptureTimeoutDestroysStuckProcess() =
        runBlocking {
            val process =
                DestroyAwareProcess {
                    while (!it.destroyed.get()) {
                        try {
                            Thread.sleep(10)
                        } catch (_: InterruptedException) {
                            // Wait for the timeout path to destroy the process.
                        }
                    }
                    1
                }

            val failure =
                runCatching {
                    AliasProcessSupport.capture(process, timeoutMillis = 100)
                }.exceptionOrNull()

            assertTrue("Expected timeout failure but got $failure", failure is IOException)
            assertTrue(process.destroyed.get())
        }

    @Test
    fun rcloneConfigDumpFailurePreservesExistingAliasState() =
        runBlocking {
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ -> OutputProcess(outputText = "not-json") },
                )
            val manager = LocalAliasManager(context, RcloneLocalAliasOperations(rclone)) { listOf(oldAlias) }

            manager.refreshLocalAliases()

            assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_local_alias_remotes))
            assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_renamed_remotes))
            assertEquals(oldAlias.name, prefs.getString(prefixKey(oldAlias.id), null))
            assertNull(prefs.getString(accessibleLocationsKey(), null))
        }

    @Test
    fun desiredAliasesAreResolvedInsideConfigTransaction() =
        runBlocking {
            val transactionEntered = CompletableDeferred<Unit>()
            val releaseTransaction = CompletableDeferred<Unit>()
            val holder =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction {
                        transactionEntered.complete(Unit)
                        releaseTransaction.await()
                    }
                }
            transactionEntered.await()

            val providerCalled = CompletableDeferred<Unit>()
            var desired = listOf(oldAlias)
            var locations = listOf("/before")
            val operations = FakeAliasOperations()
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            val manager =
                LocalAliasManager(
                    context,
                    operations,
                    accessibleLocationsProvider = { locations },
                    desiredAliasesProvider = {
                        providerCalled.complete(Unit)
                        desired
                    },
                )
            val refreshJob = launch(Dispatchers.IO) { manager.refreshLocalAliases() }

            assertNull(withTimeoutOrNull(500) { providerCalled.await() })
            desired = listOf(newAlias)
            locations = listOf("/after")
            releaseTransaction.complete(Unit)
            holder.join()
            refreshJob.join()

            assertTrue(providerCalled.isCompleted)
            assertNull(operations.configs[oldAlias.id])
            assertEquals(aliasConfig(newAlias), operations.configs[newAlias.id])
            assertEquals(setOf(newAlias.id), strings(R.string.pref_key_local_alias_remotes))
            assertEquals("/after", prefs.getString(accessibleLocationsKey(), null))
        }

    @Test
    fun accessibleLocationMarkerUsesSnapshotCapturedBeforeAliasMutations() =
        runBlocking {
            val createEntered = CountDownLatch(1)
            val createGate = CountDownLatch(1)
            val operations = FakeAliasOperations(createGate = createGate, createEntered = createEntered)
            operations.configs[oldAlias.id] = aliasConfig(oldAlias)
            var locations = listOf("/before")
            val manager =
                LocalAliasManager(
                    context,
                    operations,
                    accessibleLocationsProvider = { locations },
                    desiredAliasesProvider = { listOf(newAlias) },
                )
            val refreshJob = launch(Dispatchers.IO) { manager.refreshLocalAliases() }
            assertTrue(createEntered.await(2, TimeUnit.SECONDS))

            locations = listOf("/changed-during-mutation")
            createGate.countDown()
            refreshJob.join()

            assertEquals("/before", prefs.getString(accessibleLocationsKey(), null))
            assertEquals(aliasConfig(newAlias), operations.configs[newAlias.id])
            assertNull(operations.configs[oldAlias.id])
        }

    @Test
    fun cancellationDuringUpdateRollsBackAndRethrows() {
        val operations = FakeAliasOperations(cancelOnUpdate = oldAlias.id)
        operations.configs[oldAlias.id] = aliasConfig(oldAlias)
        val updatedAlias = oldAlias.copy(path = "/updated")
        val manager = LocalAliasManager(context, operations) { listOf(updatedAlias) }

        val failure =
            runCatching {
                runBlocking { manager.refreshLocalAliases() }
            }.exceptionOrNull()

        assertTrue("Expected cancellation but got $failure", failure is CancellationException)
        assertEquals(aliasConfig(oldAlias), operations.configs[oldAlias.id])
        assertEquals(listOf("update:old", "restore:old"), operations.events)
        assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_local_alias_remotes))
        assertEquals(oldAlias.name, prefs.getString(prefixKey(oldAlias.id), null))
        assertNull(prefs.getString(accessibleLocationsKey(), null))
    }

    @Test
    fun cancellingRefreshDuringNativeUpdateDestroysProcessRollsBackAndReleasesTransaction() =
        runBlocking {
            val updateStarted = CountDownLatch(1)
            val updateProcess =
                DestroyAwareProcess { process ->
                    updateStarted.countDown()
                    while (!process.destroyed.get()) {
                        try {
                            Thread.sleep(10)
                        } catch (_: InterruptedException) {
                            // Wait for cancellation to destroy the process.
                        }
                    }
                    1
                }
            val updateSpawns = AtomicInteger()
            val configs = mutableMapOf(oldAlias.id to aliasConfig(oldAlias))
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { args, _ ->
                        val configIndex = args.indexOf("config")
                        val task = args[configIndex + 1]
                        when (task) {
                            "dump" -> {
                                OutputProcess(
                                    JSONObject()
                                        .apply {
                                            configs.forEach { (id, values) -> put(id, JSONObject(values)) }
                                        }.toString(),
                                )
                            }

                            "update" -> {
                                if (updateSpawns.getAndIncrement() == 0) updateProcess else OutputProcess()
                            }

                            else -> {
                                OutputProcess()
                            }
                        }
                    },
                )
            val updatedAlias = oldAlias.copy(path = "/updated")
            val manager = LocalAliasManager(context, RcloneLocalAliasOperations(rclone)) { listOf(updatedAlias) }

            val refreshJob = launch(Dispatchers.Default) { manager.refreshLocalAliases() }
            assertTrue(updateStarted.await(2, TimeUnit.SECONDS))
            withTimeout(2_000) { refreshJob.cancelAndJoin() }

            assertTrue(updateProcess.destroyed.get())
            assertTrue(updateSpawns.get() >= 2)
            val lockAvailable =
                withTimeoutOrNull(1_000) {
                    ConfigFileCoordinator.withTransaction { "available" }
                }
            assertEquals("available", lockAvailable)
            assertEquals(setOf(oldAlias.id), strings(R.string.pref_key_local_alias_remotes))
            assertEquals(oldAlias.name, prefs.getString(prefixKey(oldAlias.id), null))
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

    private class AliasCommandHarness {
        val configs = mutableMapOf<String, Map<String, String>>()
        val mutations = mutableListOf<String>()

        @Volatile
        private var started = CountDownLatch(0)

        @Volatile
        private var release = CountDownLatch(0)

        fun prepareBlockingMutation(): CountDownLatch {
            started = CountDownLatch(1)
            release = CountDownLatch(1)
            return started
        }

        fun releaseBlockingMutation() {
            release.countDown()
        }

        fun executor(): ProcessExecutor =
            ProcessExecutor { args, _ ->
                val configIndex = args.indexOf("config")
                val task = args[configIndex + 1]
                val remoteId = args.getOrNull(configIndex + 2)
                if (task == "dump") {
                    val dump =
                        synchronized(configs) {
                            JSONObject()
                                .apply {
                                    configs.forEach { (id, values) -> put(id, JSONObject(values)) }
                                }.toString()
                        }
                    OutputProcess(dump)
                } else {
                    mutations += "$task:$remoteId"
                    val startedLatch = started
                    val releaseLatch = release
                    OutputProcess(
                        waitAction = {
                            startedLatch.countDown()
                            releaseLatch.await(5, TimeUnit.SECONDS)
                            if (task == "delete" && remoteId != null) {
                                synchronized(configs) { configs.remove(remoteId) }
                            }
                            0
                        },
                    )
                }
            }
    }

    private class OutputProcess(
        private val outputText: String = "",
        private val waitAction: () -> Int = { 0 },
    ) : Process() {
        private val output = ByteArrayInputStream(outputText.toByteArray())

        override fun waitFor(): Int = waitAction()

        override fun exitValue(): Int = 0

        override fun destroy() = Unit

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = output

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    }

    private class DestroyAwareProcess(
        private val waitAction: (DestroyAwareProcess) -> Int,
    ) : Process() {
        val destroyed = AtomicBoolean(false)

        override fun waitFor(): Int = waitAction(this)

        override fun destroy() {
            destroyed.set(true)
        }

        override fun exitValue(): Int = 0

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream("{}".toByteArray())

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    }

    @Suppress("LongParameterList")
    private class FakeAliasOperations(
        val failOnCreate: String? = null,
        val cancelOnCreate: String? = null,
        val failOnDelete: String? = null,
        val cancelOnDelete: String? = null,
        val cancelOnUpdate: String? = null,
        val configFailureOn: String? = null,
        private val createGate: CountDownLatch? = null,
        private val createEntered: CountDownLatch? = null,
        private val deleteGate: CountDownLatch? = null,
        private val deleteEntered: CountDownLatch? = null,
    ) : LocalAliasOperations {
        val configs = mutableMapOf<String, Map<String, String>>()
        val events = mutableListOf<String>()
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)

        override suspend fun configOf(remoteId: String): Map<String, String>? {
            if (remoteId == configFailureOn) {
                error("config read failed for $remoteId")
            }
            return configs[remoteId]
        }

        override suspend fun createAlias(alias: LocalAliasDescriptor): Boolean {
            val current = active.incrementAndGet()
            maxActive.accumulateAndGet(current) { previous, value -> maxOf(previous, value) }
            try {
                events += "create:${alias.id}"
                if (alias.id == cancelOnCreate) {
                    throw CancellationException("cancelled during create")
                }
                createEntered?.countDown()
                createGate?.await(2, TimeUnit.SECONDS)
                if (alias.id == failOnCreate) return false
                configs[alias.id] = mapOf("type" to "alias", "remote" to alias.path)
                return true
            } finally {
                active.decrementAndGet()
            }
        }

        override suspend fun updateAlias(alias: LocalAliasDescriptor): Boolean {
            events += "update:${alias.id}"
            if (alias.id == cancelOnUpdate) {
                throw CancellationException("cancelled during update")
            }
            configs[alias.id] = mapOf("type" to "alias", "remote" to alias.path)
            return true
        }

        override suspend fun deleteAlias(remoteId: String): Boolean {
            events += "delete:$remoteId"
            if (remoteId == cancelOnDelete) {
                throw CancellationException("cancelled during delete")
            }
            if (remoteId == failOnDelete) return false
            deleteEntered?.countDown()
            deleteGate?.await(2, TimeUnit.SECONDS)
            configs.remove(remoteId)
            return true
        }

        override suspend fun restoreAlias(
            remoteId: String,
            config: Map<String, String>,
        ): Boolean {
            events += "restore:$remoteId"
            configs[remoteId] = config
            return true
        }
    }
}
