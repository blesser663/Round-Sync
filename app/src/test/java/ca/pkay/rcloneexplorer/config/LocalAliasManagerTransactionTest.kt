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
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class LocalAliasManagerTransactionTest {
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

    private fun string(resId: Int): String = context.getString(resId)

    private fun prefixKey(remoteId: String): String =
        context.getString(R.string.pref_key_renamed_remote_prefix, remoteId)

    private fun accessibleLocationsKey(): String = context.getString(R.string.pref_key_accessible_storage_locations)

    private fun strings(resId: Int): Set<String> = prefs.getStringSet(context.getString(resId), emptySet()).orEmpty()

    private fun aliasConfig(alias: LocalAliasDescriptor): Map<String, String> =
        mapOf("type" to "alias", "remote" to alias.path)
}
