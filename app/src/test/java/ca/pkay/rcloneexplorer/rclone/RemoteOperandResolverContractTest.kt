package ca.pkay.rcloneexplorer.rclone

import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteOperandResolverContractTest {
    @Test
    fun sftpHomeAndRootResolveToDistinctOperandsLabelsAndDirectionsMatchPlanner() {
        assertEquals(
            RemoteOperandResolution.Resolved("files:photos", RemoteRootLabel.HOME),
            RemoteOperandResolver.resolveSftp("files", "/photos", rootMode = false),
        )
        assertEquals(
            RemoteOperandResolution.Resolved("files:/photos", RemoteRootLabel.FILESYSTEM_ROOT),
            RemoteOperandResolver.resolveSftp("files", "/photos", rootMode = true),
        )
        assertEquals(
            RemoteOperandResolution.Resolved("files:", RemoteRootLabel.HOME),
            RemoteOperandResolver.resolveSftp("files", "/", rootMode = false),
        )
        assertEquals(
            RemoteOperandResolution.Resolved("files:/", RemoteRootLabel.FILESYSTEM_ROOT),
            RemoteOperandResolver.resolveSftp("files", "/", rootMode = true),
        )
    }

    @Test
    fun ambiguousLegacySftpPathRequiresReselectionWhileUnambiguousLegacyPathsStayUsable() {
        assertEquals(
            RemoteOperandResolution.ReselectionRequired,
            RemoteOperandResolver.resolveSftp("files", "/photos", rootMode = null),
        )
        assertEquals(
            RemoteOperandResolution.Resolved("files:/", RemoteRootLabel.FILESYSTEM_ROOT),
            RemoteOperandResolver.resolveSftp("files", "/", rootMode = null),
        )
        assertEquals(
            RemoteOperandResolution.Resolved("files:photos", RemoteRootLabel.HOME),
            RemoteOperandResolver.resolveSftp("files", "photos", rootMode = null),
        )
        assertTrue(
            RemoteOperandResolver.resolveSftp("files", "../escape", rootMode = true) is
                RemoteOperandResolution.Invalid,
        )
    }
}
