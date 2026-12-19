package ca.pkay.rcloneexplorer.config

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class ConfigBackupHelpersTest {
    @Test
    fun isZipMagicRecognizesAllSupportedLocalHeaderSignatures() {
        assertTrue(ConfigBackupSourceInspector.isZipMagic(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)))
        assertTrue(ConfigBackupSourceInspector.isZipMagic(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 5, 6)))
        assertTrue(ConfigBackupSourceInspector.isZipMagic(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 7, 8)))
    }

    @Test
    fun isZipMagicRejectsOtherSignatures() {
        assertFalse(ConfigBackupSourceInspector.isZipMagic(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 5)))
        assertFalse(ConfigBackupSourceInspector.isZipMagic(byteArrayOf('P'.code.toByte(), 'X'.code.toByte(), 3, 4)))
        assertFalse(ConfigBackupSourceInspector.isZipMagic(byteArrayOf(0, 0, 3, 4)))
    }

    @Test
    fun hasZipSuffixMatchesZipIgnoringCase() {
        assertTrue(ConfigBackupSourceInspector.hasZipSuffix(Uri.parse("content://provider/backup.zip")))
        assertTrue(ConfigBackupSourceInspector.hasZipSuffix(Uri.parse("content://provider/backup.ZIP")))
        assertFalse(ConfigBackupSourceInspector.hasZipSuffix(Uri.parse("content://provider/backup.zip.part")))
        assertFalse(ConfigBackupSourceInspector.hasZipSuffix(Uri.parse("content://provider/backup")))
        assertFalse(ConfigBackupSourceInspector.hasZipSuffix(Uri.parse("content://provider")))
    }

    @Test
    fun hasZipMagicReadsHeaderAndRejectsShortFiles() =
        runBlocking {
            val zipHeader = File.createTempFile("config-backup-magic-", ".bin")
            val shortFile = File.createTempFile("config-backup-short-", ".bin")
            try {
                zipHeader.writeBytes(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4, 0))
                shortFile.writeBytes(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3))
                assertTrue(ConfigBackupSourceInspector.hasZipMagic(zipHeader))
                assertFalse(ConfigBackupSourceInspector.hasZipMagic(shortFile))
            } finally {
                zipHeader.delete()
                shortFile.delete()
            }
        }

    @Test
    fun failureRulesMapJsonAndIllegalArgumentErrorsToInvalidJson() {
        assertFailure(ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON, JSONException("bad json"))
        assertFailure(ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON, IllegalArgumentException("bad payload"))
        assertFailure(ConfigBackupManager.ImportFailure.UNSPECIFIED, IOException("io failure"))
        assertFailure(ConfigBackupManager.ImportFailure.UNSPECIFIED, SecurityException("denied"))
    }

    private fun assertFailure(
        expected: ConfigBackupManager.ImportFailure,
        error: Exception,
    ) {
        assertEquals(expected, ConfigBackupFailureRules.reason(error))
    }
}
