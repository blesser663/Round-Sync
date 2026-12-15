@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.Rclone.Companion.RCLONE_CONFIG_NAME_KEY
import ca.pkay.rcloneexplorer.process.ProcessExecutor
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RemoteConfigCommandExecutionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val binary: String
        get() = context.applicationInfo.nativeLibraryDir + "/librclone.so"

    private val configFile: String
        get() = context.filesDir.path + "/rclone.conf"

    private fun plainCommand(args: List<String>): List<String> = listOf(binary, "--config", configFile) + args

    private class RecordingExecutor(
        val commands: MutableList<List<String>> = mutableListOf(),
        val processes: MutableList<RemoteConfigTestProcess> = mutableListOf(),
        val spawnThread: AtomicReference<Thread?> = AtomicReference(),
        val processFactory: () -> RemoteConfigTestProcess = { RemoteConfigTestProcess() },
    ) {
        val executor =
            ProcessExecutor { args, _ ->
                spawnThread.set(Thread.currentThread())
                commands += args.toList()
                processFactory().also { processes += it }
            }
    }

    @Test
    fun createSubmissionRunsExactlyOneConfigCreate() =
        runBlocking {
            val recorder = RecordingExecutor()
            val rclone = Rclone(context, recorder.executor)
            val form =
                initialRemoteConfigFormState("webdav", emptyList(), null)
                    .updateRemoteName("backup")
                    .updateFieldValue("url", "http://example.invalid")
                    .updateFieldValue("user", "alice")
            val command = buildConfigCommand(form)

            val result = executeRemoteConfigSubmission(command, false, rclone, context)

            assertTrue(result)
            assertEquals(1, recorder.commands.size)
            assertEquals(
                plainCommand(
                    listOf(
                        "config",
                        "create",
                        "backup",
                        "webdav",
                        "url",
                        "http://example.invalid",
                        "user",
                        "alice",
                        "--obscure",
                    ),
                ),
                recorder.commands.single(),
            )
        }

    @Test
    fun updateSubmissionRunsExactlyOneConfigUpdateWithoutCreateOrObscure() =
        runBlocking {
            val recorder = RecordingExecutor()
            val rclone = Rclone(context, recorder.executor)
            val optionMap =
                linkedMapOf(
                    RCLONE_CONFIG_NAME_KEY to "backup",
                    "type" to "webdav",
                    "url" to "http://old.invalid",
                    "pass" to "already-obscured-value",
                    "user" to "alice",
                ) as HashMap<String, String>
            val form =
                initialRemoteConfigFormState("webdav", emptyList(), optionMap)
                    .updateFieldValue("pass", "new-secret")
                    .updateFieldValue("bearer_token", "newly-entered")
            val command = buildConfigCommand(form)

            val result = executeRemoteConfigSubmission(command, false, rclone, context)

            assertTrue(result)
            assertEquals(1, recorder.commands.size)
            val args = recorder.commands.single()
            assertEquals(
                plainCommand(
                    listOf(
                        "config",
                        "update",
                        "backup",
                        "url",
                        "http://old.invalid",
                        "pass",
                        "new-secret",
                        "user",
                        "alice",
                        "bearer_token",
                        "newly-entered",
                    ),
                ),
                args,
            )
            assertFalse(args.contains("--obscure"))
            assertFalse(args.contains("create"))
        }

    @Test
    fun oauthCreateSubmissionRunsSingleConfigCreate() =
        runBlocking {
            val recorder = RecordingExecutor()
            val rclone = Rclone(context, recorder.executor)
            val command =
                buildConfigCommand(
                    initialRemoteConfigFormState(
                        providerTitle = "drive",
                        options = emptyList(),
                        optionMap = null,
                    ).updateRemoteName("oauth-backup")
                        .updateFieldValue("scope", "drive.file"),
                )

            val result = executeRemoteConfigSubmission(command, true, rclone, context)

            assertTrue(result)
            assertEquals(1, recorder.commands.size)
            assertEquals(
                plainCommand(
                    listOf(
                        "config",
                        "create",
                        "oauth-backup",
                        "drive",
                        "scope",
                        "drive.file",
                        "--obscure",
                    ),
                ),
                recorder.commands.single(),
            )
        }

    @Test
    fun oauthUpdateSubmissionRunsSingleConfigUpdateWithoutRefreshToken() =
        runBlocking {
            val recorder = RecordingExecutor()
            val rclone = Rclone(context, recorder.executor)
            val optionMap =
                linkedMapOf(
                    RCLONE_CONFIG_NAME_KEY to "oauth-backup",
                    "type" to "drive",
                    "client_id" to "dummy-id",
                    "scope" to "drive",
                ) as HashMap<String, String>
            val command =
                buildConfigCommand(
                    initialRemoteConfigFormState(
                        providerTitle = "drive",
                        options = emptyList(),
                        optionMap = optionMap,
                    ).updateFieldValue("scope", "drive.readonly"),
                )

            val result = executeRemoteConfigSubmission(command, true, rclone, context)

            assertTrue(result)
            assertEquals(1, recorder.commands.size)
            val args = recorder.commands.single()
            assertEquals(
                plainCommand(
                    listOf(
                        "config",
                        "update",
                        "oauth-backup",
                        "config_refresh_token",
                        "false",
                        "client_id",
                        "dummy-id",
                        "scope",
                        "drive.readonly",
                    ),
                ),
                args,
            )
            assertFalse(args.contains("--obscure"))
            assertFalse(args.contains("create"))
        }

    @Test
    fun failedNativeCommandReturnsFalse() =
        runBlocking {
            val recorder = RecordingExecutor(processFactory = { RemoteConfigTestProcess(exitCode = 1) })
            val rclone = Rclone(context, recorder.executor)
            val command =
                buildConfigCommand(
                    initialRemoteConfigFormState("webdav", emptyList(), null)
                        .updateRemoteName("backup")
                        .updateFieldValue("url", "http://example.invalid"),
                )

            assertFalse(executeRemoteConfigSubmission(command, false, rclone, context))
            assertEquals(1, recorder.commands.size)
        }

    @Test
    fun nativeStartAndWaitRunOffCallerThread() =
        runBlocking {
            val recorder = RecordingExecutor()
            val rclone = Rclone(context, recorder.executor)
            val callerThread = Thread.currentThread()
            val command =
                buildConfigCommand(
                    initialRemoteConfigFormState("webdav", emptyList(), null)
                        .updateRemoteName("backup")
                        .updateFieldValue("url", "http://example.invalid"),
                )

            assertTrue(executeRemoteConfigSubmission(command, false, rclone, context))

            assertNotEquals(callerThread, recorder.spawnThread.get())
            assertNotEquals(
                callerThread,
                recorder.processes
                    .single()
                    .waitThread
                    .get(),
            )
            assertEquals(1, recorder.commands.size)
        }

    @Test
    fun cancellationWhileWaitingDestroysProcess() =
        runBlocking {
            val waitStarted = CountDownLatch(1)
            val blockingProcess =
                RemoteConfigTestProcess(
                    waitAction = {
                        waitStarted.countDown()
                        Thread.sleep(60_000)
                        0
                    },
                )
            val recorder = RecordingExecutor(processFactory = { blockingProcess })
            val rclone = Rclone(context, recorder.executor)
            val command =
                buildConfigCommand(
                    initialRemoteConfigFormState("webdav", emptyList(), null).updateRemoteName("backup"),
                )
            val outcome = CompletableDeferred<Throwable?>()

            val job =
                launch(Dispatchers.Default) {
                    try {
                        executeRemoteConfigSubmission(command, false, rclone, context)
                        outcome.complete(null)
                    } catch (throwable: Throwable) {
                        outcome.complete(throwable)
                    }
                }
            assertTrue(waitStarted.await(5, TimeUnit.SECONDS))
            withTimeout(5_000) { job.cancelAndJoin() }

            assertTrue(withTimeout(5_000) { outcome.await() } is CancellationException)
            assertTrue(blockingProcess.destroyed)
            assertEquals(1, recorder.commands.size)
        }

    @Test
    fun cancellationWhileProcessIsStartingDestroysSpawnedProcess() =
        runBlocking {
            val spawnStarted = CountDownLatch(1)
            val releaseSpawn = CountDownLatch(1)
            val spawnedProcess = RemoteConfigTestProcess()
            val spawnThread = AtomicReference<Thread?>()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { args, _ ->
                        spawnThread.set(Thread.currentThread())
                        spawnStarted.countDown()
                        releaseSpawn.await(5, TimeUnit.SECONDS)
                        spawnedProcess
                    },
                )
            val command =
                buildConfigCommand(
                    initialRemoteConfigFormState("webdav", emptyList(), null).updateRemoteName("backup"),
                )
            val outcome = CompletableDeferred<Throwable?>()

            val job =
                launch(Dispatchers.Default) {
                    try {
                        executeRemoteConfigSubmission(command, false, rclone, context)
                        outcome.complete(null)
                    } catch (throwable: Throwable) {
                        outcome.complete(throwable)
                    }
                }
            assertTrue(spawnStarted.await(5, TimeUnit.SECONDS))
            job.cancel()
            releaseSpawn.countDown()
            withTimeout(5_000) { job.join() }

            assertTrue(withTimeout(5_000) { outcome.await() } is CancellationException)
            assertTrue(spawnedProcess.destroyed)
        }
}
