package ca.pkay.rcloneexplorer.fragments

import ca.pkay.rcloneexplorer.Fragments.RemoteFolderPickerFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteFolderPickerFragmentContractTest {
    private val remote = RemoteItem("drive", "drive")

    @Test
    fun resultKeysRemainStableForCallers() {
        assertEquals("remote_folder_picker_request", RemoteFolderPickerFragment.REQUEST_KEY)
        assertEquals("remote_folder_picker_path", RemoteFolderPickerFragment.RESULT_PATH)
        assertEquals("remote_folder_picker_remote", RemoteFolderPickerFragment.RESULT_REMOTE)
        assertEquals("remote_folder_picker_root_mode", RemoteFolderPickerFragment.RESULT_ROOT_MODE)
    }

    @Test
    fun newInstanceParcelsRemoteAndInitialPathInArguments() {
        val fragment = RemoteFolderPickerFragment.newInstance(remote, "//drive/initial")

        assertEquals(remote, fragment.arguments?.getParcelable<RemoteItem>("remote_param"))
        assertEquals("//drive/initial", fragment.arguments?.getString("initial_path"))
        assertEquals(setOf("remote_param", "initial_path"), fragment.arguments?.keySet())
    }

    @Test
    fun newInstanceWithRootModeRecordsExplicitModeAndLeavesLegacyAbsent() {
        val home = RemoteFolderPickerFragment.newInstance(remote, "/drive", false)
        assertTrue(home.arguments?.containsKey("start_at_root") == true)
        assertFalse(home.arguments?.getBoolean("start_at_root") == true)

        val root = RemoteFolderPickerFragment.newInstance(remote, "/", true)
        assertTrue(root.arguments?.getBoolean("start_at_root") == true)

        val legacy = RemoteFolderPickerFragment.newInstance(remote, "/drive", null)
        assertFalse(legacy.arguments?.containsKey("start_at_root") == true)
    }
}
