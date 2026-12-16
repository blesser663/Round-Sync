package ca.pkay.rcloneexplorer.fragments

import ca.pkay.rcloneexplorer.Fragments.RemoteFolderPickerFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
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
    }

    @Test
    fun newInstanceParcelsRemoteAndInitialPathInArguments() {
        val fragment = RemoteFolderPickerFragment.newInstance(remote, "//drive/initial")

        assertEquals(remote, fragment.arguments?.getParcelable<RemoteItem>("remote_param"))
        assertEquals("//drive/initial", fragment.arguments?.getString("initial_path"))
        assertEquals(setOf("remote_param", "initial_path"), fragment.arguments?.keySet())
    }
}
