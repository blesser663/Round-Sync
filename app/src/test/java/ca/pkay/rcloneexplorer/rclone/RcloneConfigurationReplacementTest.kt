package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class RcloneConfigurationReplacementTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val configFile: File get() = File(context.filesDir, "rclone.conf")
    private val oldConfig = "[old]\ntype = local\n"

    @Before
    fun setUp() {
        configFile.writeText(oldConfig)
    }

    @After
    fun tearDown() {
        configFile.delete()
        context.filesDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone.conf-import-") }
            ?.forEach { it.delete() }
    }

    @Test
    fun failedCopyReplacementPreservesExistingConfigAndCleansStaging() {
        val uri = sourceUri("[new]\ntype = local\n")
        val configuration =
            configuration(
                exitCode = 0,
                replaceFileOperation = { _, _ -> throw IOException("rename failed") },
            )

        assertThrows(IOException::class.java) {
            runBlocking { configuration.copyConfigFile(uri) }
        }
        assertEquals(oldConfig, configFile.readText())
        assertTrue(importTemps().isEmpty())
    }

    @Test
    fun failedStagedConfigImportPreservesExistingConfigAndCleansStaging() {
        val staged =
            File(context.cacheDir, "staged-import-${System.nanoTime()}.conf").apply {
                writeText("[new]\ntype = local\n")
            }
        try {
            val configuration =
                configuration(
                    exitCode = 0,
                    replaceFileOperation = { _, _ -> throw IOException("rename failed") },
                )

            assertThrows(IOException::class.java) {
                runBlocking { configuration.importStagedConfigCancellable(staged) }
            }
            assertEquals(oldConfig, configFile.readText())
            assertTrue(importTemps().isEmpty())
        } finally {
            staged.delete()
        }
    }

    @Test
    fun replacingMissingStagedFilePreservesExistingConfig() {
        val configuration = configuration(exitCode = 0)
        val missingStaged = File(context.filesDir, "missing-staged-${System.nanoTime()}.conf")

        assertThrows(IOException::class.java) {
            configuration.replaceConfigFile(missingStaged)
        }
        assertEquals(oldConfig, configFile.readText())
    }

    @Test
    fun copyConfigFileReplacesConfigAndCleansStaging() =
        runBlocking {
            val newConfig = "[new]\ntype = local\n"
            val configuration = configuration(exitCode = 0)

            assertTrue(configuration.copyConfigFile(sourceUri(newConfig)))

            assertEquals(newConfig, configFile.readText())
            assertTrue(importTemps().isEmpty())
        }

    @Test
    fun legacyEncryptedConfigImportRemainsSupported() =
        runBlocking {
            val encrypted =
                "# Encrypted rclone configuration File\n\nRCLONE_ENCRYPT_V0:\n" +
                    android.util.Base64.encodeToString(
                        ByteArray(64) { index -> (index + 1).toByte() },
                        android.util.Base64.NO_WRAP,
                    )
            val configuration =
                configuration(
                    exitCode = 1,
                    stderr =
                        "Failed to load config file: unable to decrypt configuration and not allowed " +
                            "to ask for password - set RCLONE_CONFIG_PASS to your configuration password",
                )

            assertTrue(configuration.copyConfigFile(sourceUri(encrypted)))
            assertEquals(encrypted, configFile.readText())
            assertTrue(importTemps().isEmpty())
        }

    private fun sourceUri(content: String): Uri {
        val uri = Uri.parse("content://ca.pkay.rcloneexplorer.test.source/${System.nanoTime()}.conf")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            ByteArrayInputStream(content.toByteArray(Charsets.UTF_8))
        }
        return uri
    }

    private fun configuration(
        exitCode: Int,
        stderr: String = "",
        replaceFileOperation: ((File, File) -> Unit)? = null,
    ): RcloneConfiguration {
        val runner =
            RcloneProcessRunner(
                context,
                ProcessExecutor { _, _ ->
                    val escaped = stderr.replace("'", "'\\''")
                    ProcessBuilder("sh", "-c", "printf '%s' '$escaped' >&2; exit $exitCode").start()
                },
            )
        return if (replaceFileOperation == null) {
            RcloneConfiguration(context, runner)
        } else {
            RcloneConfiguration(context, runner, replaceFileOperation = replaceFileOperation)
        }
    }

    private fun importTemps(): List<File> =
        context.filesDir
            .listFiles()
            ?.filter { it.name.startsWith("rclone.conf-import-") }
            .orEmpty()
}
