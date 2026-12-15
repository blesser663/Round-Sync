@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rclone.ProviderOption
import ca.pkay.rcloneexplorer.rclone.RcloneConfigReadException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RemoteConfigEditLoadTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun editConfigLoadRunsOffCallerThreadAndReturnsSelectedConfig() =
        runBlocking {
            val spawnThread = AtomicReference<Thread?>()
            val commands = mutableListOf<List<String>>()
            val process =
                RemoteConfigTestProcess(
                    outputText =
                        """{"backup":{"type":"webdav","url":"http://example.invalid",""" +
                            """"pass":"obscured-pass","token":"managed-token"}}""",
                )
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { args, _ ->
                        spawnThread.set(Thread.currentThread())
                        commands += args.toList()
                        process
                    },
                )
            val callerThread = Thread.currentThread()

            val loaded = loadRemoteConfigForEdit(rclone, "backup")

            assertNotEquals(callerThread, spawnThread.get())
            assertNotEquals(callerThread, process.waitThread.get())
            assertEquals("http://example.invalid", loaded["url"])
            assertEquals("obscured-pass", loaded["pass"])
            assertEquals("managed-token", loaded["token"])
            assertEquals("backup", loaded["rclone_remote_name"])
            assertEquals("dump", commands.single()[commands.single().indexOf("config") + 1])
        }

    @Test(timeout = 10_000)
    fun cancellingEditConfigLoadDestroysPendingProcess() =
        runBlocking {
            val process =
                RemoteConfigTestProcess(
                    waitAction = {
                        Thread.sleep(60_000)
                        0
                    },
                )
            val rclone = Rclone(context, ProcessExecutor { _, _ -> process })
            val outcome = CompletableDeferred<Throwable?>()
            val job =
                launch(Dispatchers.Default) {
                    try {
                        loadRemoteConfigForEdit(rclone, "backup")
                        outcome.complete(null)
                    } catch (throwable: Throwable) {
                        outcome.complete(throwable)
                    }
                }
            assertTrue(process.waitStarted.await(5, TimeUnit.SECONDS))

            withTimeout(5_000) { job.cancelAndJoin() }

            assertTrue(withTimeout(5_000) { outcome.await() } is CancellationException)
            assertTrue(process.destroyed)
        }

    @Test
    fun failedEditConfigLoadSurfacesConfigReadException() =
        runBlocking {
            val process = RemoteConfigTestProcess(exitCode = 1, errorText = "dump failed")
            val rclone = Rclone(context, ProcessExecutor { _, _ -> process })

            val failure =
                runCatching {
                    loadRemoteConfigForEdit(rclone, "backup")
                }.exceptionOrNull()

            assertTrue(failure is RcloneConfigReadException)
            assertTrue(process.destroyed)
        }

    @Test
    fun missingEditConfigSurfacesConfigReadExceptionWithoutReturningEmptyForm() =
        runBlocking {
            val process = RemoteConfigTestProcess(outputText = """{"other":{"type":"local"}}""")
            val rclone = Rclone(context, ProcessExecutor { _, _ -> process })

            val failure =
                runCatching {
                    loadRemoteConfigForEdit(rclone, "backup")
                }.exceptionOrNull()

            assertTrue(failure is RcloneConfigReadException)
        }

    @Test
    fun missingEditRemoteNameFailsWithoutSpawningProcess() =
        runBlocking {
            val spawns = AtomicInteger()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ ->
                        spawns.incrementAndGet()
                        RemoteConfigTestProcess()
                    },
                )

            val failure =
                runCatching {
                    loadRemoteConfigForEdit(rclone, " ")
                }.exceptionOrNull()

            assertTrue(failure is RcloneConfigReadException)
            assertEquals(0, spawns.get())
        }

    @Test
    fun loadPlanPropagatesFailureInsteadOfLeavingLoadingState() =
        runBlocking {
            val released = CountDownLatch(1)
            val plan =
                RemoteConfigLoadPlan.LoadEditConfig(
                    providerTitle = "webdav",
                    options = emptyList(),
                    remoteName = "backup",
                )

            val failure =
                runCatching {
                    resolveRemoteConfigLoadPlan(plan) {
                        released.countDown()
                        throw RcloneConfigReadException("failed")
                    }
                }.exceptionOrNull()

            assertTrue(failure is RcloneConfigReadException)
            assertEquals(0, released.count)
        }

    @Test
    fun savedDraftRestoreDoesNotInvokeEditConfigLoader() =
        runBlocking {
            val draft =
                RemoteConfigFormDraft(
                    remoteName = "backup",
                    values =
                        linkedMapOf(
                            "url" to "http://draft.invalid",
                            "type" to "webdav",
                        ),
                    query = "",
                    showAdvanced = false,
                    sizeSuffixInputs = emptyMap(),
                    credentialReentryFields = setOf("pass"),
                )
            val passOption =
                ProviderOption().apply {
                    name = "pass"
                    type = "string"
                    isPassword = true
                    required = true
                }
            val plan =
                planRemoteConfigLoad(
                    providerTitle = "webdav",
                    options = listOf(passOption),
                    context =
                        RemoteConfigLoadContext(
                            isEdit = true,
                            editRemoteName = "backup",
                            inMemoryOptionMap = null,
                            savedDraft = draft,
                        ),
                )
            var loaderCalls = 0

            val restored =
                resolveRemoteConfigLoadPlan(plan) {
                    loaderCalls++
                    error("loader should not run for a saved draft")
                }

            assertEquals(0, loaderCalls)
            assertEquals("http://draft.invalid", restored.values["url"])
            assertNull(restored.credentialReentryFields.firstOrNull { it != "pass" })
            assertTrue(restored.credentialReentryFields.contains("pass"))
            assertFalse(restored.missingRequiredFields.contains("token"))
        }
}
