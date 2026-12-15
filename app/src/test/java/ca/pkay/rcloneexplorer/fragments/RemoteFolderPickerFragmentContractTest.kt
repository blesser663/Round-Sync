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
    }

    @Test
    fun newInstanceParcelsRemoteAndDoesNotPersistInitialPathInArguments() {
        val fragment = RemoteFolderPickerFragment.newInstance(remote, "//drive/initial")

        assertEquals(remote, fragment.arguments?.getParcelable<RemoteItem>("remote_param"))
        assertEquals(setOf("remote_param"), fragment.arguments?.keySet())
    }
}
