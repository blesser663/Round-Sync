package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerRestoredState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFolderPickerStartupPlannerTest {
    @Test
    fun nonSftpIgnoresStoredDefaultsExplicitRootAndMasksRestoredRoot() {
        val resolution =
            RemoteFolderPickerStartupPlanner.resolve(
                RemoteFolderPickerStartupInput(
                    isSftp = false,
                    goToDefaultSetPreference = true,
                    startAtRootPreference = true,
                    hasExplicitStartAtRoot = true,
                    explicitStartAtRoot = true,
                    restored = RemoteFolderPickerRestoredState(path = "//drive/a", startAtRoot = true),
                ),
            )

        assertFalse(resolution.goToDefaultSet)
        assertFalse(resolution.startAtRoot)
        assertFalse(resolution.showGoToDialogOnCreate)
        assertEquals("//drive/a", resolution.restored?.path)
        assertNull(resolution.restored?.startAtRoot)
    }

    @Test
    fun sftpStoredDefaultRootPreferenceSuppressesInitialDialogAndKeepsRestoration() {
        val resolution =
            RemoteFolderPickerStartupPlanner.resolve(
                RemoteFolderPickerStartupInput(
                    isSftp = true,
                    goToDefaultSetPreference = true,
                    startAtRootPreference = true,
                    restored = RemoteFolderPickerRestoredState(path = "//drive/a", startAtRoot = false),
                ),
            )

        assertTrue(resolution.goToDefaultSet)
        assertTrue(resolution.startAtRoot)
        assertFalse(resolution.showGoToDialogOnCreate)
        assertEquals(false, resolution.restored?.startAtRoot)
    }

    @Test
    fun explicitStartAtRootOverridesStoredPreferenceAndSuppressesInitialDialog() {
        val rootResolution =
            RemoteFolderPickerStartupPlanner.resolve(
                RemoteFolderPickerStartupInput(
                    isSftp = true,
                    goToDefaultSetPreference = true,
                    startAtRootPreference = false,
                    hasExplicitStartAtRoot = true,
                    explicitStartAtRoot = true,
                ),
            )
        val homeResolution =
            RemoteFolderPickerStartupPlanner.resolve(
                RemoteFolderPickerStartupInput(
                    isSftp = true,
                    goToDefaultSetPreference = true,
                    startAtRootPreference = true,
                    hasExplicitStartAtRoot = true,
                    explicitStartAtRoot = false,
                ),
            )

        assertTrue(rootResolution.startAtRoot)
        assertFalse(rootResolution.showGoToDialogOnCreate)
        assertFalse(homeResolution.startAtRoot)
        assertFalse(homeResolution.showGoToDialogOnCreate)
        assertTrue(homeResolution.goToDefaultSet)
    }

    @Test
    fun sftpWithoutStoredDefaultExplicitRootOrSavedStateShowsGoToDialog() {
        val resolution =
            RemoteFolderPickerStartupPlanner.resolve(
                RemoteFolderPickerStartupInput(isSftp = true),
            )

        assertFalse(resolution.goToDefaultSet)
        assertFalse(resolution.startAtRoot)
        assertTrue(resolution.showGoToDialogOnCreate)
        assertNull(resolution.restored)
    }

    @Test
    fun savedInstanceStateSuppressesSftpGoToDialog() {
        val resolution =
            RemoteFolderPickerStartupPlanner.resolve(
                RemoteFolderPickerStartupInput(
                    isSftp = true,
                    hasSavedInstanceState = true,
                ),
            )

        assertFalse(resolution.showGoToDialogOnCreate)
    }

    @Test
    fun sftpRestorationKeepsStartAtRoot() {
        val resolution =
            RemoteFolderPickerStartupPlanner.resolve(
                RemoteFolderPickerStartupInput(
                    isSftp = true,
                    restored = RemoteFolderPickerRestoredState(path = "//drive", startAtRoot = true),
                    hasSavedInstanceState = true,
                ),
            )

        assertEquals(true, resolution.restored?.startAtRoot)
    }
}
