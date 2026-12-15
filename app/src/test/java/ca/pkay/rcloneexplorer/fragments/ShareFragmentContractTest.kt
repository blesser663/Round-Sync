package ca.pkay.rcloneexplorer.fragments

import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.Fragments.ShareFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShareFragmentContractTest {
    private val remote = RemoteItem("drive", "drive")

    @Test
    fun newInstanceParcelsRemoteArgument() {
        val fragment = ShareFragment.newInstance(remote)

        assertEquals(remote, fragment.arguments?.getParcelable<RemoteItem>("remote_param"))
    }

    @Test
    fun onAttachRejectsHostThatDoesNotHandleDestinationSelection() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).create().get()
        val fragment = ShareFragment.newInstance(remote)

        val failure =
            assertThrows(RuntimeException::class.java) {
                activity
                    .supportFragmentManager
                    .beginTransaction()
                    .add(fragment, "share")
                    .commitNow()
            }

        assertTrue(failure.message.orEmpty().contains("OnShareDestinationSelected"))
    }
}
