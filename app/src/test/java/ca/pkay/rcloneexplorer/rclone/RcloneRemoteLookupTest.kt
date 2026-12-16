package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.process.ProcessExecutor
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

    private fun assertLookupFailure(result: RemoteLookupResult) {
        assertTrue("expected failure but was $result", result is RemoteLookupResult.Failure)
    }

    private fun lookupFound(
        output: String,
        remoteName: String,
    ): RemoteItem {
        val result = catalogRemote(dumpExecutor(output)).lookupRemote(remoteName)
        assertTrue("expected found but was $result", result is RemoteLookupResult.Found)
        return (result as RemoteLookupResult.Found).remote
    }

    @Test
    fun nonzeroConfigDumpExitReturnsFailure() {
        val catalog = catalogRemote(dumpExecutor("""{"local":{"type":"local"}}""", exitCode = 1))

        assertLookupFailure(catalog.lookupRemote("local"))
    }

    @Test
    fun invalidTopLevelJsonReturnsFailure() {
        val catalog = catalogRemote(dumpExecutor("{not valid json"))

        assertLookupFailure(catalog.lookupRemote("local"))
    }

    @Test
    fun configDumpIoExceptionReturnsFailure() {
        val catalog =
            catalogRemote(
                ProcessExecutor { _, _ -> throw IOException("config dump failed") },
            )

        assertLookupFailure(catalog.lookupRemote("local"))
    }

    @Test
    fun configDumpInterruptedExceptionReturnsFailureAndRestoresInterruptFlag() {
        val catalog =
            catalogRemote(
                ProcessExecutor { _, _ -> throw InterruptedException("interrupted") },
            )

        val result = catalog.lookupRemote("local")

        assertLookupFailure(result)
        assertTrue(Thread.currentThread().isInterrupted)
    }

    @Test
    fun malformedRemoteEntryReturnsFailure() {
        val catalog = catalogRemote(dumpExecutor("""{"local":"not-an-object"}"""))

        assertLookupFailure(catalog.lookupRemote("local"))
    }

    @Test
    fun missingRemoteTypeReturnsFailure() {
        val catalog = catalogRemote(dumpExecutor("""{"local":{"path":"/tmp"}}"""))

        assertLookupFailure(catalog.lookupRemote("local"))
    }

    @Test
    fun invalidAliasTargetReturnsFailure() {
        val invalidTarget = catalogRemote(dumpExecutor("""{"alias":{"type":"alias","remote":"missing:path"}}"""))
        val invalidSyntax = catalogRemote(dumpExecutor("""{"alias":{"type":"alias","remote":"not-a-target"}}"""))

        assertLookupFailure(invalidTarget.lookupRemote("alias"))
        assertLookupFailure(invalidSyntax.lookupRemote("alias"))
    }

    @Test
    fun malformedEntryInMixedCatalogFailsLookupClosed() {
        val catalog =
            catalogRemote(
                dumpExecutor("""{"local":{"type":"local"},"broken":{"path":"/tmp"}}"""),
            )

        assertLookupFailure(catalog.lookupRemote("local"))
    }

    @Test
    fun absentRemoteAfterSuccessfulDumpIsMissing() {
        val catalog = catalogRemote(dumpExecutor("""{"local":{"type":"local"}}"""))

        val result = catalog.lookupRemote("absent")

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
}
