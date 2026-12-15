@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class OauthHelperDirectTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val binary: String
        get() = context.applicationInfo.nativeLibraryDir + "/librclone.so"

    private val configFile: String
        get() = context.filesDir.path + "/rclone.conf"

    private fun plainCommand(args: List<String>): List<String> = listOf(binary, "--config", configFile) + args

    @Test
    fun createUsesConfigCreateExactlyOnce() =
        runBlocking {
            val commands = mutableListOf<List<String>>()
            val processes = mutableListOf<RemoteConfigTestProcess>()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { args, _ ->
                        commands += args.toList()
                        RemoteConfigTestProcess().also { processes += it }
                    },
                )
            val options = arrayListOf("backup", "drive", "scope", "drive")

            val result =
                OauthHelper.createOptionsWithOauth(
                    RemoteConfigOperation.CREATE,
                    options,
                    rclone,
                    context,
                )

            assertTrue(result)
            assertEquals(1, commands.size)
            assertEquals(
                plainCommand(
                    listOf("config", "create", "backup", "drive", "scope", "drive", "--obscure"),
                ),
                commands.single(),
            )
            assertTrue(processes.single().destroyed)
        }

    @Test
    fun updateUsesConfigUpdateExactlyOnceWithoutObscure() =
        runBlocking {
            val commands = mutableListOf<List<String>>()
            val processes = mutableListOf<RemoteConfigTestProcess>()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { args, _ ->
                        commands += args.toList()
                        RemoteConfigTestProcess().also { processes += it }
                    },
                )
            val options =
                arrayListOf(
                    "backup",
                    "config_refresh_token",
                    "false",
                    "client_id",
                    "dummy-id",
                    "pass",
                    "new-secret",
                )

            val result =
                OauthHelper.createOptionsWithOauth(
                    RemoteConfigOperation.UPDATE,
                    options,
                    rclone,
                    context,
                )

            assertTrue(result)
            assertEquals(1, commands.size)
            val args = commands.single()
            assertEquals(
                plainCommand(
                    listOf(
                        "config",
                        "update",
                        "backup",
                        "config_refresh_token",
                        "false",
                        "client_id",
                        "dummy-id",
                        "pass",
                        "new-secret",
                    ),
                ),
                args,
            )
            assertFalse(args.contains("--obscure"))
            assertFalse(args.contains("create"))
            assertTrue(processes.single().destroyed)
        }

    @Test
    fun startingSecondOAuthAttemptStopsFirstProcess() =
        runBlocking {
            val firstWaitStarted = CountDownLatch(1)
            val firstProcessRef = AtomicReference<RemoteConfigTestProcess?>()
            val firstProcess =
                RemoteConfigTestProcess(
                    waitAction = {
                        firstWaitStarted.countDown()
                        while (!(firstProcessRef.get()?.destroyed ?: false)) {
                            Thread.sleep(10)
                        }
                        1
                    },
                )
            firstProcessRef.set(firstProcess)
            val secondProcess = RemoteConfigTestProcess()
            val commands = mutableListOf<List<String>>()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { args, _ ->
                        commands += args.toList()
                        if (commands.size == 1) firstProcess else secondProcess
                    },
                )
            val firstOutcome = CompletableDeferred<Boolean>()

            val firstJob =
                launch(Dispatchers.Default) {
                    firstOutcome.complete(
                        OauthHelper.createOptionsWithOauth(
                            RemoteConfigOperation.CREATE,
                            arrayListOf("first", "drive", "scope", "drive"),
                            rclone,
                            context,
                        ),
                    )
                }
            assertTrue(firstWaitStarted.await(5, TimeUnit.SECONDS))

            val secondResult =
                OauthHelper.createOptionsWithOauth(
                    RemoteConfigOperation.UPDATE,
                    arrayListOf("second", "config_refresh_token", "false", "scope", "drive.file"),
                    rclone,
                    context,
                )

            assertTrue(secondResult)
            assertFalse(withTimeout(5_000) { firstOutcome.await() })
            assertTrue(firstProcess.destroyed)
            assertEquals(2, commands.size)
            withTimeout(5_000) { firstJob.join() }
        }

    @Test
    fun oauthAttemptHoldsConfigTransactionUntilProcessExits() =
        runBlocking {
            val waitStarted = CountDownLatch(1)
            val releaseProcess = CountDownLatch(1)
            val blockingProcess =
                RemoteConfigTestProcess(
                    waitAction = {
                        waitStarted.countDown()
                        releaseProcess.await(5, TimeUnit.SECONDS)
                        0
                    },
                )
            val rclone = Rclone(context, ProcessExecutor { _, _ -> blockingProcess })
            val outcome = CompletableDeferred<Boolean>()
            val oauthJob =
                launch(Dispatchers.Default) {
                    outcome.complete(
                        OauthHelper.createOptionsWithOauth(
                            RemoteConfigOperation.CREATE,
                            arrayListOf("backup", "drive", "scope", "drive"),
                            rclone,
                            context,
                        ),
                    )
                }
            assertTrue(waitStarted.await(5, TimeUnit.SECONDS))

            val competingEntered = CountDownLatch(1)
            val competingJob =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction {
                        competingEntered.countDown()
                    }
                }
            assertFalse(competingEntered.await(200, TimeUnit.MILLISECONDS))

            releaseProcess.countDown()
            withTimeout(5_000) { oauthJob.join() }
            assertTrue(withTimeout(5_000) { outcome.await() })
            assertTrue(competingEntered.await(5, TimeUnit.SECONDS))
            withTimeout(5_000) { competingJob.join() }
        }

    @Test
    fun failedOauthCommandReturnsFalse() =
        runBlocking {
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ -> RemoteConfigTestProcess(exitCode = 1) },
                )

            val result =
                OauthHelper.createOptionsWithOauth(
                    RemoteConfigOperation.UPDATE,
                    arrayListOf("backup", "scope", "drive"),
                    rclone,
                    context,
                )

            assertFalse(result)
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
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ -> blockingProcess },
                )
            val outcome = CompletableDeferred<Throwable?>()

            val job =
                launch(Dispatchers.Default) {
                    try {
                        OauthHelper.createOptionsWithOauth(
                            RemoteConfigOperation.CREATE,
                            arrayListOf("backup", "drive", "scope", "drive"),
                            rclone,
                            context,
                        )
                        outcome.complete(null)
                    } catch (throwable: Throwable) {
                        outcome.complete(throwable)
                    }
                }
            assertTrue(waitStarted.await(5, TimeUnit.SECONDS))
            withTimeout(5_000) { job.cancelAndJoin() }

            assertTrue(withTimeout(5_000) { outcome.await() } is CancellationException)
            assertTrue(blockingProcess.destroyed)
        }
}
