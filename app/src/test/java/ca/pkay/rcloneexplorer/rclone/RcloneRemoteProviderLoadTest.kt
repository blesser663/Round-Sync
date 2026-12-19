package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RcloneRemoteProviderLoadTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val cacheFile: File get() = File(context.cacheDir, "rclone.provider.${BuildConfig.VERSION_CODE}")
    private val providersJson =
        """
        [
          {"Name":"webdav","Description":"WebDAV","Prefix":"webdav","Options":[]},
          {"Name":"s3","Description":"Amazon S3","Prefix":"s3","Options":[]}
        ]
        """.trimIndent()

    @Before
    fun setUp() {
        cacheFile.deleteRecursively()
        ShadowToast.reset()
    }

    @After
    fun tearDown() {
        cacheFile.deleteRecursively()
        Thread.interrupted()
    }

    private fun catalogRemote(
        executor: ProcessExecutor,
        ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    ): RcloneRemote =
        RcloneRemote(
            context,
            RcloneProcessRunner(context, executor),
            ioDispatcher = ioDispatcher,
        )

    private fun outputProcess(
        output: String,
        exitCode: Int = 0,
    ): Process {
        val escaped = output.replace("'", "'\\''")
        return ProcessBuilder("sh", "-c", "printf '%s' '$escaped'; exit $exitCode").start()
    }

    @Test
    fun loadProvidersRunsOnInjectedDispatcherAndWritesLegacyCacheFormat() {
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "provider-load-io") }
        val dispatcher = executor.asCoroutineDispatcher()
        val processThread = AtomicReference<String>()
        try {
            val catalog =
                catalogRemote(
                    ProcessExecutor { _, _ ->
                        processThread.set(Thread.currentThread().name)
                        outputProcess(providersJson)
                    },
                    ioDispatcher = dispatcher,
                )
            val callerThread = Thread.currentThread().name

            val result = runBlocking { catalog.loadProviders() }

            assertEquals(listOf("webdav", "s3"), result.providers.map { it.name })
            assertNull(result.failure)
            assertFalse(result.notifyUser)
            assertTrue(processThread.get().startsWith("provider-load-io"))
            assertTrue(callerThread != processThread.get())
            assertTrue(cacheFile.isFile)
            assertEquals(JSONArray(providersJson).toString(4), cacheFile.readText())

            var processInvoked = false
            val cachedCatalog =
                catalogRemote(
                    ProcessExecutor { _, _ ->
                        processInvoked = true
                        error("cache should be used without invoking rclone")
                    },
                    ioDispatcher = dispatcher,
                )
            val cached = runBlocking { cachedCatalog.loadProviders() }
            assertFalse(processInvoked)
            assertEquals(listOf("webdav", "s3"), cached.providers.map { it.name })
            assertNull(cached.failure)
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun commandFailureReturnsEmptyProvidersAndDefersUserNotificationToUi() {
        val catalog =
            catalogRemote(
                ProcessExecutor { _, _ -> outputProcess("", exitCode = 1) },
            )

        val result = runBlocking { catalog.loadProviders() }

        assertTrue(result.providers.isEmpty())
        assertEquals(ProviderLoadFailure.COMMAND_FAILED, result.failure)
        assertTrue(result.notifyUser)
        val silent = runBlocking { catalog.loadProviders(silent = true) }
        assertFalse(silent.notifyUser)
        assertTrue(catalog.getProviders(false).isEmpty())
        assertNull(ShadowToast.getLatestToast())
    }

    @Test
    fun unreadableProviderCacheReturnsEmptyProvidersAndRequestsNotification() {
        assertTrue(cacheFile.mkdir())
        try {
            val catalog =
                catalogRemote(
                    ProcessExecutor { _, _ -> error("cache exists, rclone must not run") },
                )

            val result = runBlocking { catalog.loadProviders() }

            assertTrue(result.providers.isEmpty())
            assertEquals(ProviderLoadFailure.CACHE_READ_FAILED, result.failure)
            assertTrue(result.notifyUser)
            assertNull(ShadowToast.getLatestToast())
        } finally {
            cacheFile.deleteRecursively()
        }
    }

    @Test
    fun malformedProviderCacheStillPropagatesJsonException() {
        cacheFile.writeText("not-json")
        val catalog =
            catalogRemote(
                ProcessExecutor { _, _ -> error("cache exists, rclone must not run") },
            )

        try {
            runBlocking { catalog.loadProviders() }
            fail("Expected malformed provider cache to throw JSONException")
        } catch (_: JSONException) {
            // Preserve the existing corrupt-cache propagation contract.
        }
    }

    @Test(timeout = 15_000)
    fun concurrentProviderLoadsSerializeCacheWork() =
        runBlocking {
            val executor = Executors.newFixedThreadPool(2)
            val dispatcher = executor.asCoroutineDispatcher()
            val processStarted = CountDownLatch(1)
            val releaseProcess = CountDownLatch(1)
            val invocations = AtomicInteger()
            try {
                val catalog =
                    catalogRemote(
                        ProcessExecutor { _, _ ->
                            if (invocations.incrementAndGet() == 1) {
                                processStarted.countDown()
                                assertTrue(releaseProcess.await(5, TimeUnit.SECONDS))
                            }
                            outputProcess(providersJson)
                        },
                        ioDispatcher = dispatcher,
                    )
                val first = async(Dispatchers.Default) { catalog.loadProviders() }
                assertTrue(processStarted.await(5, TimeUnit.SECONDS))
                val second = async(Dispatchers.Default) { catalog.loadProviders() }
                delay(150)

                assertEquals(1, invocations.get())
                releaseProcess.countDown()
                val firstResult = first.await()
                val secondResult = second.await()

                assertEquals(listOf("webdav", "s3"), firstResult.providers.map { it.name })
                assertEquals(listOf("webdav", "s3"), secondResult.providers.map { it.name })
                assertNull(firstResult.failure)
                assertNull(secondResult.failure)
                assertEquals(1, invocations.get())
                assertEquals(JSONArray(providersJson).toString(4), cacheFile.readText())
                val leftoverTemps =
                    context.cacheDir
                        .listFiles()
                        .orEmpty()
                        .filter { it.name.startsWith("${cacheFile.name}.") && it.name.endsWith(".tmp") }
                assertTrue(leftoverTemps.isEmpty())
            } finally {
                releaseProcess.countDown()
                dispatcher.close()
                executor.shutdownNow()
            }
        }

    @Test(timeout = 10_000)
    fun cancellingLoadProvidersDestroysChildProcessBeforeWritingCache() {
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
            runBlocking {
                val job =
                    launch(Dispatchers.Default) {
                        runCatching { catalog.loadProviders() }
                    }
                assertTrue(started.await(3, TimeUnit.SECONDS))
                withTimeout(3_000) { job.cancelAndJoin() }
                assertTrue(child.waitFor(2, TimeUnit.SECONDS))
                assertFalse(cacheFile.exists())
            }
        } finally {
            child.destroy()
        }
    }
}
