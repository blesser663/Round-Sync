package ca.pkay.rcloneexplorer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PropertiesDialogModelsTest {
    @Test
    fun filePropertiesVisibilityMatchesLegacyRules() {
        assertTrue(shouldShowModifiedTime(isDir = true, directoryModifiedTimeSupported = true))
        assertFalse(shouldShowModifiedTime(isDir = true, directoryModifiedTimeSupported = false))
        assertTrue(shouldShowModifiedTime(isDir = false, directoryModifiedTimeSupported = false))
        assertTrue(shouldShowSize(isDir = false))
        assertFalse(shouldShowSize(isDir = true))
    }

    @Test
    fun onlySuccessfulHashesAreStored() {
        assertTrue(shouldStoreHash("abc123", "ERROR", "UNSUPPORTED"))
        assertFalse(shouldStoreHash("ERROR", "ERROR", "UNSUPPORTED"))
        assertFalse(shouldStoreHash("UNSUPPORTED", "ERROR", "UNSUPPORTED"))
    }

    @Test
    fun storageMetricsSelectLegacyDisplayMode() {
        assertEquals(StorageMetricsKind.FAILED, storageMetricsKind(-1, 0, 0))
        assertEquals(StorageMetricsKind.USED_ONLY, storageMetricsKind(5, -1, 0))
        assertEquals(StorageMetricsKind.USED_ONLY, storageMetricsKind(5, 10, -1))
        assertEquals(StorageMetricsKind.FULL_STATS, storageMetricsKind(5, 10, 2))
    }
}
