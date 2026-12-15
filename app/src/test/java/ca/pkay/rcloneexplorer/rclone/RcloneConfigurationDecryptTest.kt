package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class RcloneConfigurationDecryptTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val configFile: File get() = File(context.filesDir, "rclone.conf")
    private val oldConfig = "[old]\ntype = local\n"
    private val decryptedConfig = "[decrypted]\ntype = local\n"

    @Before
    fun setUp() {
        configFile.writeText(oldConfig)
        deleteDecryptTemps()
    }

    @After
    fun tearDown() {
        configFile.delete()
        deleteDecryptTemps()
    }

    @Test
    fun decryptConfigReplacesLiveConfigWithStagedOutput() =
        runBlocking {
            val capturedEnv = mutableListOf<List<String>>()
            val configuration =
                configuration(
                    exitCode = 0,
                    stdout = decryptedConfig,
                    onCommand = { _, env -> capturedEnv += env.toList() },
                )

            val result = configuration.decryptConfig("secret")

            assertTrue(result)
            assertEquals(decryptedConfig, configFile.readText())
            assertTrue(capturedEnv.single().contains("RCLONE_CONFIG_PASS=secret"))
            assertTrue(decryptTemps().isEmpty())
        }

    @Test
    fun failedDecryptExecutionPreservesLiveConfig() =
        runBlocking {
            val configuration =
                configuration(
                    exitCode = 1,
                    stderr = "unable to decrypt configuration: incorrect password",
                )

            val result = configuration.decryptConfig("wrong")

            assertFalse(result)
            assertEquals(oldConfig, configFile.readText())
            assertTrue(decryptTemps().isEmpty())
        }

    @Test
    fun failedDecryptedWritePreservesLiveConfig() =
        runBlocking {
            val runner =
                RcloneProcessRunner(
                    context,
                    ProcessExecutor { _, _ -> ProcessBuilder("sh", "-c", "printf '%s' '$decryptedConfig'").start() },
                )
            val configuration =
                RcloneConfiguration(
                    context,
                    runner,
                    writeDecryptedOutput = { _, _ -> throw IOException("disk full") },
                )

            val result = configuration.decryptConfig("secret")

            assertFalse(result)
            assertEquals(oldConfig, configFile.readText())
            assertTrue(decryptTemps().isEmpty())
        }

    @Test
    fun failedDecryptedReplacementPreservesLiveConfig() =
        runBlocking {
            val configuration =
                configuration(
                    exitCode = 0,
                    stdout = decryptedConfig,
                    replaceFileOperation = { _, _ -> throw IOException("rename failed") },
                )

            val result = configuration.decryptConfig("secret")

            assertFalse(result)
            assertEquals(oldConfig, configFile.readText())
            assertTrue(decryptTemps().isEmpty())
        }

    @Test
    fun runtimeFailureDuringDecryptedWritePreservesLiveConfig() =
        runBlocking {
            val runner =
                RcloneProcessRunner(
                    context,
                    ProcessExecutor { _, _ -> ProcessBuilder("sh", "-c", "printf '%s' '$decryptedConfig'").start() },
                )
            val configuration =
                RcloneConfiguration(
                    context,
                    runner,
                    writeDecryptedOutput = { _, _ -> throw IllegalStateException("writer crashed") },
                )

            val result = configuration.decryptConfig("secret")

            assertFalse(result)
            assertEquals(oldConfig, configFile.readText())
            assertTrue(decryptTemps().isEmpty())
        }

    @Test
    fun runtimeFailureDuringDecryptedReplacementPreservesLiveConfig() =
        runBlocking {
            val configuration =
                configuration(
                    exitCode = 0,
                    stdout = decryptedConfig,
                    replaceFileOperation = { _, _ -> throw IllegalStateException("replacement crashed") },
                )

            val result = configuration.decryptConfig("secret")

            assertFalse(result)
            assertEquals(oldConfig, configFile.readText())
            assertTrue(decryptTemps().isEmpty())
        }

    private fun configuration(
        exitCode: Int,
        stdout: String = "",
        stderr: String = "",
        onCommand: (Array<String>, Array<String>) -> Unit = { _, _ -> },
        replaceFileOperation: ((File, File) -> Unit)? = null,
    ): RcloneConfiguration {
        val runner =
            RcloneProcessRunner(
                context,
                ProcessExecutor { args, env ->
                    onCommand(args, env)
                    val escapedOut = stdout.replace("'", "'\\''")
                    val escapedErr = stderr.replace("'", "'\\''")
                    val script =
                        "printf '%s' '$escapedOut'; " +
                            "printf '%s' '$escapedErr' >&2; exit $exitCode"
                    ProcessBuilder("sh", "-c", script).start()
                },
            )
        return if (replaceFileOperation == null) {
            RcloneConfiguration(context, runner)
        } else {
            RcloneConfiguration(context, runner, replaceFileOperation = replaceFileOperation)
        }
    }

    private fun decryptTemps(): List<File> =
        context.filesDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone.conf.decrypt-") }
            .orEmpty()

    private fun deleteDecryptTemps() {
        decryptTemps().forEach { it.delete() }
    }
}
