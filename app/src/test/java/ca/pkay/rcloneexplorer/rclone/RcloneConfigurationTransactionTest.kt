package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class RcloneConfigurationTransactionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val configFile: File get() = File(context.filesDir, "rclone.conf")
    private val oldConfig = "[old]\ntype = local\n"
    private val newConfig = "[new]\ntype = local\n"
    private val decryptedConfig = "[decrypted]\ntype = local\n"

    @Before
    fun setUp() {
        configFile.writeText(oldConfig)
    }

    @After
    fun tearDown() {
        configFile.delete()
        context.filesDir
            .listFiles()
            ?.filter { file ->
                file.name.startsWith("rclone.conf-import-") ||
                    file.name.startsWith("rclone.conf-zip-") ||
                    file.name.startsWith("rclone.conf.decrypt-")
            }?.forEach { it.delete() }
    }

    @Test
    fun deleteRemoteOnMainWaitsCancellablyForReconnectAndCompletesAfterRelease() {
        withMainDispatcher {
            runBlocking {
                waitCancellablyThenComplete(
                    expectedCommand = { command -> command.contains("delete") && command.contains("saf") },
                    operation = { rclone -> rclone.deleteRemote("saf") },
                    verifyCompletion = { result -> assertEquals(Unit, result) },
                )
            }
        }
    }

    @Test
    fun decryptConfigOnMainWaitsCancellablyForReconnectAndCompletesAfterRelease() {
        withMainDispatcher {
            runBlocking {
                waitCancellablyThenComplete(
                    expectedCommand = { command -> command.contains("show") },
                    operation = { rclone -> rclone.decryptConfig("secret") },
                    verifyCompletion = { result ->
                        assertEquals(true, result)
                        assertEquals(decryptedConfig, configFile.readText())
                    },
                    processForCommand = { command ->
                        if (command.contains("show")) OutputProcess(decryptedConfig) else OutputProcess()
                    },
                )
            }
        }
    }

    @Test
    fun copyConfigFileOnMainWaitsCancellablyForReconnectAndCompletesAfterRelease() {
        withMainDispatcher {
            runBlocking {
                val uri = contentUri(newConfig.toByteArray(), "conf")
                waitCancellablyThenComplete(
                    expectedCommand = { command -> command.contains("listremotes") },
                    operation = { rclone -> rclone.copyConfigFile(uri) },
                    verifyCompletion = { result ->
                        assertEquals(true, result)
                        assertEquals(newConfig, configFile.readText())
                    },
                )
            }
        }
    }

    @Test
    fun copyConfigFileFromZipOnMainWaitsCancellablyForReconnectAndCompletesAfterRelease() {
        withMainDispatcher {
            runBlocking {
                val uri = contentUri(zipWithConfig(newConfig), "zip")
                waitCancellablyThenComplete(
                    expectedCommand = { command -> command.contains("listremotes") },
                    operation = { rclone -> rclone.copyConfigFileFromZip(uri) },
                    verifyCompletion = { result ->
                        assertEquals(true, result)
                        assertEquals(newConfig, configFile.readText())
                    },
                )
            }
        }
    }

    private suspend fun waitCancellablyThenComplete(
        expectedCommand: (List<String>) -> Boolean,
        operation: suspend (Rclone) -> Any?,
        verifyCompletion: (Any?) -> Unit,
        processForCommand: (List<String>) -> Process = { OutputProcess() },
    ) = coroutineScope {
        val releaseReconnect = CountDownLatch(1)
        val reconnectProcess =
            OutputProcess(
                waitAction = {
                    if (releaseReconnect.await(5, TimeUnit.SECONDS)) 0 else 1
                },
            )
        val commands = Collections.synchronizedList(mutableListOf<List<String>>())
        val rclone =
            Rclone(
                context,
                ProcessExecutor { args, _ ->
                    val command = args.toList()
                    commands += command
                    if (command.contains("reconnect")) {
                        reconnectProcess
                    } else {
                        processForCommand(command)
                    }
                },
            )
        val remote = RemoteItem("drive", "drive")
        val reconnect =
            async(Dispatchers.Default) {
                rclone.reconnectRemote(remote) { process ->
                    runInterruptible { process.waitFor() }
                }
            }
        assertTrue(reconnectProcess.waitStarted.await(5, TimeUnit.SECONDS))
        val mainScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        try {
            val cancelled = mainScope.async { operation(rclone) }
            assertMainThreadResponsive()
            assertTrue("Operation must wait for the active reconnect transaction", !cancelled.isCompleted)
            withTimeout(2_000) { cancelled.cancelAndJoin() }
            assertTrue(
                "Cancelled operation must not spawn config commands",
                commands.none { command -> !command.contains("reconnect") },
            )

            releaseReconnect.countDown()
            assertEquals(0, withTimeout(5_000) { reconnect.await() })

            val completed = mainScope.async { operation(rclone) }
            assertMainThreadResponsive()
            val result = withTimeout(5_000) { completed.await() }
            assertTrue("Expected command was not spawned", commands.any(expectedCommand))
            verifyCompletion(result)
        } finally {
            releaseReconnect.countDown()
            mainScope.cancel()
        }
    }

    private suspend fun assertMainThreadResponsive() {
        withTimeout(2_000) {
            withContext(Dispatchers.Main) { Unit }
        }
    }

    private fun withMainDispatcher(block: () -> Unit) {
        val mainDispatcher = SingleThreadDispatcher()
        Dispatchers.setMain(mainDispatcher)
        try {
            block()
        } finally {
            Dispatchers.resetMain()
            mainDispatcher.close()
        }
    }

    private fun contentUri(
        bytes: ByteArray,
        suffix: String,
    ): Uri {
        val uri = Uri.parse("content://ca.pkay.rcloneexplorer.test.source/${System.nanoTime()}.$suffix")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            ByteArrayInputStream(bytes)
        }
        return uri
    }

    private fun zipWithConfig(config: String): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("rclone.conf"))
            zip.write(config.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    private class SingleThreadDispatcher : CoroutineDispatcher() {
        private val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "test-main") }

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            executor.execute(block)
        }

        fun close() {
            executor.shutdownNow()
        }
    }

    private class OutputProcess(
        private val outputText: String = "",
        private val waitAction: () -> Int = { 0 },
    ) : Process() {
        val waitStarted = CountDownLatch(1)
        val destroyed = AtomicBoolean(false)

        override fun waitFor(): Int {
            waitStarted.countDown()
            return waitAction()
        }

        override fun destroy() {
            destroyed.set(true)
        }

        override fun exitValue(): Int = 0

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(outputText.toByteArray())

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    }
}
