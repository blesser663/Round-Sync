package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class RcloneConfigurationValidationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val createdFiles = mutableListOf<File>()

    @After
    fun tearDown() {
        createdFiles.forEach { it.delete() }
    }

    @Test
    fun validConfigIsAcceptedAndRunsWithExplicitConfigPath() {
        val path = writeConfig("valid.conf", "[drive]\ntype = local\n")
        val commands = mutableListOf<List<String>>()
        val configuration =
            configuration(
                exitCode = 0,
                onCommand = { args, _ -> commands += args.toList() },
            )

        assertEquals(ConfigValidation.VALID, configuration.validateConfig(path.absolutePath))
        assertTrue(configuration.isValidConfig(path.absolutePath))
        val command = commands.first()
        assertTrue(command.contains("--ask-password=false"))
        assertTrue(command.contains("--config"))
        assertTrue(command.contains(path.absolutePath))
        assertTrue(command.contains("-vvv"))
        assertTrue(command.contains("listremotes"))
    }

    @Test
    fun malformedIniErrorMarkersAreClassifiedAsMalformed() {
        val messages =
            listOf(
                "could not parse line: [broken",
                "empty section name not allowed",
            )
        messages.forEachIndexed { index, message ->
            val path = writeConfig("malformed-$index.conf", "[broken\n")
            val configuration = configuration(exitCode = 1, stderr = message)

            val result = configuration.validateConfig(path.absolutePath)

            assertEquals(ConfigValidation.MALFORMED, result)
            assertFalse(configuration.isValidConfig(path.absolutePath))
        }
    }

    @Test
    fun unexpectedNonzeroExitWithoutParseMarkerIsExecutionError() {
        val path = writeConfig("unexpected-exit.conf", "[drive]\ntype = local\n")
        val failures =
            listOf(
                1 to "unexpected backend failure",
                2 to "",
                125 to "failed to initialize process",
            )
        failures.forEach { (exitCode, stderr) ->
            val configuration = configuration(exitCode = exitCode, stderr = stderr)

            assertEquals(
                ConfigValidation.EXECUTION_ERROR,
                configuration.validateConfig(path.absolutePath),
            )
            assertFalse(configuration.isValidConfig(path.absolutePath))
        }
    }

    @Test
    fun processLaunchFailureIsExecutionError() {
        val path = writeConfig("launch-failure.conf", "[drive]\ntype = local\n")
        val runner =
            RcloneProcessRunner(
                context,
                ProcessExecutor { _, _ -> throw IOException("unable to spawn rclone") },
            )
        val configuration = RcloneConfiguration(context, runner)

        assertEquals(ConfigValidation.EXECUTION_ERROR, configuration.validateConfig(path.absolutePath))
        assertFalse(configuration.isValidConfig(path.absolutePath))
    }

    @Test
    fun encryptedLegacyConfigIsAcceptedWhenNativeReportsEncryption() {
        val content = encryptedConfigContent()
        val path = writeConfig("encrypted.conf", content)
        val configuration =
            configuration(
                exitCode = 1,
                stderr =
                    "Failed to load config file: unable to decrypt configuration and not allowed " +
                        "to ask for password - set RCLONE_CONFIG_PASS to your configuration password",
            )

        assertEquals(ConfigValidation.ENCRYPTED, configuration.validateConfig(path.absolutePath))
        assertTrue(configuration.isValidConfig(path.absolutePath))
    }

    @Test
    fun encryptedLiveConfigIsDetectedByEncryptionInspection() {
        val configFile = File(context.filesDir, "rclone.conf")
        val previous = if (configFile.exists()) configFile.readBytes() else null
        try {
            configFile.writeText(encryptedConfigContent())
            val configuration =
                configuration(
                    exitCode = 1,
                    stderr = "unable to decrypt configuration",
                )

            assertTrue(configuration.isConfigEncrypted())
        } finally {
            if (previous == null) configFile.delete() else configFile.writeBytes(previous)
        }
    }

    @Test
    fun encryptedConfigWithUnexpectedFailureIsExecutionError() {
        val path = writeConfig("encrypted-crash", encryptedConfigContent())
        val configuration = configuration(exitCode = 1, stderr = "segmentation fault")

        assertEquals(ConfigValidation.EXECUTION_ERROR, configuration.validateConfig(path.absolutePath))
        assertFalse(configuration.isValidConfig(path.absolutePath))
    }

    @Test
    fun malformedEncryptedPayloadsAreRejectedWithoutExecutingRclone() {
        val cases =
            listOf(
                "RCLONE_ENCRYPT_V0:\nnot-valid-base64!\n",
                "RCLONE_ENCRYPT_V0:\nAAAA\n",
                "RCLONE_ENCRYPT_V1:\nAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA\n",
            )
        cases.forEachIndexed { index, content ->
            val path = writeConfig("bad-encrypted-$index.conf", content)
            val spawns = AtomicInteger()
            val configuration =
                configuration(
                    exitCode = 0,
                    onCommand = { _, _ -> spawns.incrementAndGet() },
                )

            assertEquals(ConfigValidation.MALFORMED, configuration.validateConfig(path.absolutePath))
            assertFalse(configuration.isValidConfig(path.absolutePath))
            assertEquals(0, spawns.get())
        }
    }

    @Test
    fun malformedEncryptedPayloadsReportedByNativeAreMalformed() {
        val messages =
            listOf(
                "failed to load base64 encoded data: illegal base64 data",
                "configuration data too short",
                "unsupported configuration encryption - update rclone for support",
            )
        messages.forEachIndexed { index, message ->
            val path = writeConfig("native-bad-encrypted-$index.conf", encryptedConfigContent())
            val configuration = configuration(exitCode = 1, stderr = message)

            assertEquals(ConfigValidation.MALFORMED, configuration.validateConfig(path.absolutePath))
            assertFalse(configuration.isValidConfig(path.absolutePath))
        }
    }

    @Test
    fun executionErrorInRawLogIsNotTreatedAsEncrypted() {
        val path = writeConfig("encrypted-runtime-failure.conf", encryptedConfigContent())
        val runner =
            RcloneProcessRunner(
                context,
                ProcessExecutor { args, _ ->
                    val logIndex = args.indexOf("--log-file")
                    val logFile = if (logIndex >= 0) File(args[logIndex + 1]) else null
                    val script =
                        if (logFile == null) {
                            "printf '%s' 'permission denied /secret/rclone.conf password=secret' >&2; exit 1"
                        } else {
                            "printf '%s' 'CRITICAL: permission denied /secret/rclone.conf password=secret' " +
                                "> '${shellQuote(logFile.absolutePath)}'; " +
                                "printf '%s' 'permission denied /secret/rclone.conf password=secret' >&2; exit 1"
                        }
                    ProcessBuilder("sh", "-c", script).start()
                },
            )
        val configuration = RcloneConfiguration(context, runner)

        assertEquals(ConfigValidation.EXECUTION_ERROR, configuration.validateConfig(path.absolutePath))
        assertFalse(configuration.isValidConfig(path.absolutePath))
    }

    @Test
    fun missingConfigPathIsRejectedWithoutExecutingRclone() {
        val spawns = AtomicInteger()
        val configuration =
            configuration(
                exitCode = 0,
                onCommand = { _, _ -> spawns.incrementAndGet() },
            )
        val missing = File(context.cacheDir, "missing-${System.nanoTime()}.conf")

        assertEquals(ConfigValidation.MALFORMED, configuration.validateConfig(missing.absolutePath))
        assertFalse(configuration.isValidConfig(missing.absolutePath))
        assertEquals(0, spawns.get())
    }

    private fun configuration(
        exitCode: Int,
        stdout: String = "",
        stderr: String = "",
        onCommand: (Array<String>, Array<String>) -> Unit = { _, _ -> },
    ): RcloneConfiguration {
        val runner =
            RcloneProcessRunner(
                context,
                ProcessExecutor { args, env ->
                    onCommand(args, env)
                    val script =
                        "printf '%s' '${shellQuote(stdout)}'; " +
                            "printf '%s' '${shellQuote(stderr)}' >&2; exit $exitCode"
                    ProcessBuilder("sh", "-c", script).start()
                },
            )
        return RcloneConfiguration(context, runner)
    }

    private fun writeConfig(
        name: String,
        content: String,
    ): File =
        File(context.cacheDir, "${System.nanoTime()}-$name").also {
            it.writeText(content)
            createdFiles += it
        }

    private fun encryptedConfigContent(): String =
        "# Encrypted rclone configuration File\n\nRCLONE_ENCRYPT_V0:\n" +
            Base64.encodeToString(
                ByteArray(64) { index -> (index + 1).toByte() },
                Base64.NO_WRAP,
            )

    private fun shellQuote(value: String): String = value.replace("'", "'\\''")
}
