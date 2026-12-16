package ca.pkay.rcloneexplorer

import android.os.Bundle
import ca.pkay.rcloneexplorer.Fragments.RemoteFolderPickerFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteFolderPickerFragmentTest {
    @Test
    fun requestAndResultKeysMatchCallerContract() {
        assertEquals("remote_folder_picker_request", RemoteFolderPickerFragment.REQUEST_KEY)
        assertEquals("remote_folder_picker_path", RemoteFolderPickerFragment.RESULT_PATH)
        assertEquals("remote_folder_picker_remote", RemoteFolderPickerFragment.RESULT_REMOTE)
    }

    @Test
    fun newInstanceStoresInitialPathAndRemoteInArgumentsForProcessRecreation() {
        val remote = RemoteItem("drive", "drive")
        val fragment = RemoteFolderPickerFragment.newInstance(remote, "/drive/folder")
        val args = fragment.requireArguments()
        assertEquals("/drive/folder", args.getString(RemoteFolderPickerFragment.ARG_INITIAL_PATH))
        assertNotNull(args.getParcelable<RemoteItem>(RemoteFolderPickerFragment.ARG_REMOTE))

        val restoredArgs = Bundle()
        restoredArgs.putAll(args)
        val recreated = RemoteFolderPickerFragment()
        recreated.arguments = restoredArgs
        assertEquals(
            "/drive/folder",
            recreated.requireArguments().getString(RemoteFolderPickerFragment.ARG_INITIAL_PATH),
        )
    }

    @Test
    fun setInitialPathUpdatesStoredArguments() {
        val remote = RemoteItem("drive", "drive")
        val fragment = RemoteFolderPickerFragment.newInstance(remote, "/")
        fragment.setInitialPath("/drive/other")
        assertEquals(
            "/drive/other",
            fragment.requireArguments().getString(RemoteFolderPickerFragment.ARG_INITIAL_PATH),
        )
    }
}
