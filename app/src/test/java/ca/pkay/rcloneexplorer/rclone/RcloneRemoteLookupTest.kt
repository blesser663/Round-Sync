package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@Suppress("DEPRECATION")
@RunWith(RobolectricTestRunner::class)
class RcloneRemoteLookupTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPreferences() {
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .clear()
            .commit()
    }

    @After
    fun clearInterruptFlag() {
        Thread.interrupted()
    }

    private fun catalogRemote(executor: ProcessExecutor): RcloneRemote =
        RcloneRemote(context, RcloneProcessRunner(context, executor))

    private fun outputProcess(
        output: String,
        exitCode: Int = 0,
    ): Process {
        val escaped = output.replace("'", "'\\''")
        return ProcessBuilder("sh", "-c", "printf '%s' '$escaped'; exit $exitCode").start()
    }

    private fun dumpExecutor(
        output: String,
        exitCode: Int = 0,
    ): ProcessExecutor = ProcessExecutor { _, _ -> outputProcess(output, exitCode) }

    private fun lookup(
        catalog: RcloneRemote,
        remoteName: String,
    ): RemoteLookupResult = runBlocking { catalog.lookupRemote(remoteName) }

    private fun assertLookupFailure(result: RemoteLookupResult) {
        assertTrue("expected failure but was $result", result is RemoteLookupResult.Failure)
    }

    private fun lookupFound(
        output: String,
        remoteName: String,
    ): RemoteItem {
        val result = lookup(catalogRemote(dumpExecutor(output)), remoteName)
        assertTrue("expected found but was $result", result is RemoteLookupResult.Found)
        return (result as RemoteLookupResult.Found).remote
    }

    private fun wrapperChainJson(wrapperCount: Int): String {
        val types = listOf("crypt", "alias", "cache")
        val entries = ArrayList<String>()
        for (index in 0 until wrapperCount) {
            val next = if (index + 1 < wrapperCount) "w${index + 1}" else "base"
            val type = types[index % types.size]
            entries.add("\"w$index\":{\"type\":\"$type\",\"remote\":\"$next:path\"}")
        }
        entries.add("\"base\":{\"type\":\"drive\"}")
        return entries.joinToString(prefix = "{", postfix = "}", separator = ",")
    }

    @Test
    fun nonzeroConfigDumpExitReturnsFailure() {
        val catalog = catalogRemote(dumpExecutor("""{"local":{"type":"local"}}""", exitCode = 1))

        assertLookupFailure(lookup(catalog, "local"))
    }

    @Test
    fun invalidTopLevelJsonReturnsFailure() {
        val catalog = catalogRemote(dumpExecutor("{not valid json"))

        assertLookupFailure(lookup(catalog, "local"))
    }

    @Test
    fun configDumpIoExceptionReturnsFailure() {
        val catalog =
            catalogRemote(
                ProcessExecutor { _, _ -> throw IOException("config dump failed") },
            )

        assertLookupFailure(lookup(catalog, "local"))
    }

    @Test
    fun configDumpInterruptedExceptionReturnsFailureAndRestoresInterruptFlag() {
        val catalog =
            catalogRemote(
                ProcessExecutor { _, _ -> throw InterruptedException("interrupted") },
            )

        val result = lookup(catalog, "local")

        assertLookupFailure(result)
        assertTrue(Thread.currentThread().isInterrupted)
    }

    @Test
    fun malformedRemoteEntryReturnsFailure() {
        val catalog = catalogRemote(dumpExecutor("""{"local":"not-an-object"}"""))

        assertLookupFailure(lookup(catalog, "local"))
    }

    @Test
    fun malformedEntryInMixedCatalogMarksParseIncompleteAndFailsClosed() {
        val catalog =
            catalogRemote(
                dumpExecutor("""{"local":{"type":"local"},"broken":"not-an-object"}"""),
            )

        assertLookupFailure(lookup(catalog, "local"))
        assertLookupFailure(lookup(catalog, "broken"))
    }

    @Test
    fun missingRemoteTypeReturnsFailure() {
        val catalog = catalogRemote(dumpExecutor("""{"local":{"path":"/tmp"}}"""))

        assertLookupFailure(lookup(catalog, "local"))
    }

    @Test
    fun invalidAliasTargetReturnsFailure() {
        val invalidTarget = catalogRemote(dumpExecutor("""{"alias":{"type":"alias","remote":"missing:path"}}"""))
        val invalidSyntax = catalogRemote(dumpExecutor("""{"alias":{"type":"alias","remote":"not-a-target"}}"""))

        assertLookupFailure(lookup(invalidTarget, "alias"))
        assertLookupFailure(lookup(invalidSyntax, "alias"))
    }

    @Test
    fun unrelatedInvalidEntryInMixedCatalogDoesNotBlockValidLocalTarget() {
        val catalog =
            catalogRemote(
                dumpExecutor("""{"local":{"type":"local"},"broken":{"path":"/tmp"}}"""),
            )

        val remote = lookup(catalog, "local")
        assertTrue("expected found but was $remote", remote is RemoteLookupResult.Found)
        assertEquals("local", (remote as RemoteLookupResult.Found).remote.name)
    }

    @Test
    fun unrelatedBrokenAliasDoesNotBlockValidManagedLocalTarget() {
        val catalog =
            catalogRemote(
                dumpExecutor(
                    """{"local":{"type":"local"},"broken":{"type":"alias","remote":"missing:path"}}""",
                ),
            )

        val result = lookup(catalog, "local")

        assertTrue("expected found but was $result", result is RemoteLookupResult.Found)
        assertEquals(RemoteItem.LOCAL, (result as RemoteLookupResult.Found).remote.type)
    }

    @Test
    fun invalidTargetInMixedCatalogStillFailsClosed() {
        val catalog =
            catalogRemote(
                dumpExecutor("""{"local":{"path":"/tmp"},"other":{"type":"local"}}"""),
            )

        val result = lookup(catalog, "local")

        assertLookupFailure(result)
        assertTrue((result as RemoteLookupResult.Failure).reason.contains("invalid"))
    }

    @Test
    fun absentRemoteAfterSuccessfulDumpIsMissing() {
        val catalog = catalogRemote(dumpExecutor("""{"local":{"type":"local"}}"""))

        val result = lookup(catalog, "absent")

        assertSame(RemoteLookupResult.Missing, result)
    }

    @Test
    fun validManagedLocalRemoteIsFound() {
        val remote = lookupFound("""{"local":{"type":"local"}}""", "local")

        assertEquals("local", remote.name)
        assertEquals(RemoteItem.LOCAL, remote.type)
        assertFalse(remote.isPathAlias)
        assertFalse(remote.isAlias)
        assertFalse(remote.isCrypt)
        assertFalse(remote.isCache)
    }

    @Test
    fun validPathAliasLocalRemoteIsFound() {
        val aliasId = "5d44cd8d-397c-4107-b79b-17f2b6a071e8"
        val remote =
            lookupFound(
                """{"$aliasId":{"type":"alias","remote":"/storage/emulated/0"}}""",
                aliasId,
            )

        assertEquals(aliasId, remote.name)
        assertEquals(RemoteItem.LOCAL, remote.type)
        assertTrue(remote.isPathAlias)
    }

    @Test
    fun validAliasCryptCacheChainResolvesWrapperFlags() {
        val output =
            """
            {
              "cryptChain":{"type":"crypt","remote":"aliasChain:path"},
              "aliasChain":{"type":"alias","remote":"cacheChain:path"},
              "cacheChain":{"type":"cache","remote":"base:path"},
              "base":{"type":"drive"}
            }
            """.trimIndent()
        val remote = lookupFound(output, "cryptChain")

        assertEquals("cryptChain", remote.name)
        assertEquals(RemoteItem.GOOGLE_DRIVE, remote.type)
        assertTrue(remote.isCrypt)
        assertTrue(remote.isAlias)
        assertTrue(remote.isCache)
        assertFalse(remote.isPathAlias)
    }

    @Test
    fun validCryptChainToLocalPathKeepsPathAliasFlags() {
        val remote =
            lookupFound(
                """{"secret":{"type":"crypt","remote":"/storage/emulated/0"}}""",
                "secret",
            )

        assertEquals("secret", remote.name)
        assertEquals(RemoteItem.LOCAL, remote.type)
        assertTrue(remote.isCrypt)
        assertTrue(remote.isPathAlias)
    }

    @Test
    fun selfAndMutualWrapperCyclesAreInvalidEntries() {
        val cycles =
            listOf(
                """{"aliasLoop":{"type":"alias","remote":"aliasLoop:path"}}""" to "aliasLoop",
                """{"cryptLoop":{"type":"crypt","remote":"cryptLoop:path"}}""" to "cryptLoop",
                """{"cacheLoop":{"type":"cache","remote":"cacheLoop:path"}}""" to "cacheLoop",
                """{"a":{"type":"alias","remote":"b:path"},"b":{"type":"alias","remote":"a:path"}}""" to "a",
                """{"a":{"type":"crypt","remote":"b:path"},"b":{"type":"crypt","remote":"a:path"}}""" to "a",
                """{"a":{"type":"cache","remote":"b:path"},"b":{"type":"cache","remote":"a:path"}}""" to "a",
            )
        for ((json, key) in cycles) {
            assertLookupFailure(lookup(catalogRemote(dumpExecutor(json)), key))
        }

        val mixed =
            catalogRemote(
                dumpExecutor(
                    """{"local":{"type":"local"},"loop":{"type":"alias","remote":"loop:path"}}""",
                ),
            )
        assertLookupFailure(lookup(mixed, "loop"))
        assertTrue(lookup(mixed, "local") is RemoteLookupResult.Found)
        assertEquals(listOf("local"), mixed.remotes.map { it.name })
    }

    @Test
    fun wrapperChainWithinDepthLimitResolvesAndOverDepthFailsClosed() {
        val allowed = lookupFound(wrapperChainJson(8), "w0")
        assertEquals(RemoteItem.GOOGLE_DRIVE, allowed.type)
        assertTrue(allowed.isCrypt)
        assertTrue(allowed.isAlias)
        assertTrue(allowed.isCache)
        assertFalse(allowed.isPathAlias)

        val overDepth = catalogRemote(dumpExecutor(wrapperChainJson(9)))
        assertLookupFailure(lookup(overDepth, "w0"))
    }

    @Test
    fun cryptAndCacheInvalidTargetsFailClosed() {
        val cases =
            listOf(
                """{"secret":{"type":"crypt","remote":"missing:path"}}""" to "secret",
                """{"secret":{"type":"crypt"}}""" to "secret",
                """{"secret":{"type":"crypt","remote":"not-a-target"}}""" to "secret",
                """{"cache":{"type":"cache","remote":"missing:path"}}""" to "cache",
                """{"cache":{"type":"cache","remote":"not-a-target"}}""" to "cache",
                """{"secret":{"type":"crypt","remote":"broken:path"},"broken":{"path":"/tmp"}}""" to "secret",
            )
        for ((json, key) in cases) {
            assertLookupFailure(lookup(catalogRemote(dumpExecutor(json)), key))
        }
    }

    @Test
    fun boundedHasRemotesMatchesCatalogResults() =
        runBlocking {
            assertTrue(catalogRemote(dumpExecutor("""{"local":{"type":"local"}}""")).hasRemotes())
            assertFalse(catalogRemote(dumpExecutor("{}")).hasRemotes())
            assertFalse(catalogRemote(dumpExecutor("{not valid json")).hasRemotes())
            assertFalse(catalogRemote(dumpExecutor("""{"local":{"type":"local"}}""", exitCode = 1)).hasRemotes())
        }

    @Test
    fun boundedLoadRemotesDistinguishesPopulatedEmptyAndFailedCatalogs() =
        runBlocking {
            val populated =
                catalogRemote(dumpExecutor("""{"local":{"type":"local"}}"""))
                    .loadRemotesCancellable()
            assertTrue(populated is RemoteCatalogResult.Success)
            assertEquals(
                listOf("local"),
                (populated as RemoteCatalogResult.Success).remotes.map { it.name },
            )

            val empty =
                catalogRemote(dumpExecutor("{}"))
                    .loadRemotesCancellable()
            assertTrue(empty is RemoteCatalogResult.Success)
            assertTrue((empty as RemoteCatalogResult.Success).remotes.isEmpty())

            val invalidJson =
                catalogRemote(dumpExecutor("{not valid json"))
                    .loadRemotesCancellable()
            assertTrue(invalidJson is RemoteCatalogResult.Failure)

            val incomplete =
                catalogRemote(
                    dumpExecutor("""{"local":{"type":"local"},"broken":"not-an-object"}"""),
                ).loadRemotesCancellable()
            assertTrue(incomplete is RemoteCatalogResult.Failure)

            val exitFailure =
                catalogRemote(
                    dumpExecutor("""{"local":{"type":"local"}}""", exitCode = 1),
                ).loadRemotesCancellable()
            assertTrue(exitFailure is RemoteCatalogResult.Failure)
        }

    @Test(timeout = 10_000)
    fun boundedHasRemotesTimesOutAndDestroysChildProcess() =
        runBlocking {
            val started = CountDownLatch(1)
            val child = ProcessBuilder("sleep", "30").start()
            val catalog =
                catalogRemote(
                    ProcessExecutor { _, _ ->
                        started.countDown()
                        child
                    },
                )
            try {
                val result = catalog.hasRemotes(timeoutMillis = 100)
                assertFalse(result)
                assertTrue(started.await(2, TimeUnit.SECONDS))
                assertTrue(child.waitFor(2, TimeUnit.SECONDS))
            } finally {
                child.destroy()
            }
        }

    @Test(timeout = 10_000)
    fun boundedLoadRemotesTimesOutAndDestroysChildProcess() =
        runBlocking {
            val started = CountDownLatch(1)
            val child = ProcessBuilder("sleep", "30").start()
            val catalog =
                catalogRemote(
                    ProcessExecutor { _, _ ->
                        started.countDown()
                        child
                    },
                )
            try {
                val result = catalog.loadRemotesCancellable(timeoutMillis = 100)
                assertTrue(result is RemoteCatalogResult.Failure)
                assertTrue(started.await(2, TimeUnit.SECONDS))
                assertTrue(child.waitFor(2, TimeUnit.SECONDS))
            } finally {
                child.destroy()
            }
        }

    @Test(timeout = 10_000)
    fun cancelingLoadRemotesDestroysChildProcess() =
        runBlocking {
            val started = CountDownLatch(1)
            val child = ProcessBuilder("sleep", "30").start()
            val catalog =
                catalogRemote(
                    ProcessExecutor { _, _ ->
                        started.countDown()
                        child
                    },
                )
            try {
                val job =
                    launch(Dispatchers.Default) {
                        runCatching { catalog.loadRemotesCancellable() }
                    }
                assertTrue(started.await(3, TimeUnit.SECONDS))
                withTimeout(3_000) { job.cancelAndJoin() }
                assertTrue(child.waitFor(2, TimeUnit.SECONDS))
            } finally {
                child.destroy()
            }
        }

    @Test(timeout = 10_000)
    fun cancelingCatalogLookupDestroysChildProcess() =
        runBlocking {
            val started = CountDownLatch(1)
            val child = ProcessBuilder("sleep", "30").start()
            val catalog =
                catalogRemote(
                    ProcessExecutor { _, _ ->
                        started.countDown()
                        child
                    },
                )
            try {
                val job =
                    launch(Dispatchers.Default) {
                        runCatching { catalog.lookupRemote("local") }
                    }
                assertTrue(started.await(3, TimeUnit.SECONDS))
                withTimeout(3_000) { job.cancelAndJoin() }
                assertTrue(child.waitFor(2, TimeUnit.SECONDS))
            } finally {
                child.destroy()
            }
        }
}
