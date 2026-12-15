package ca.pkay.rcloneexplorer.Services

import android.util.SparseArray
import ca.pkay.rcloneexplorer.RcloneRcd
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RcdServiceTest {
    @Test
    fun waitOnlineReturnsFalseWithoutThrowingWhenNoRcdWasStarted() {
        val service = Robolectric.buildService(RcdService::class.java).create().get()
        assertFalse(service.waitOnline(0))
    }

    @Test
    fun lateJobsUpdateDoesNotReviveShutdownService() {
        val controller = Robolectric.buildService(RcdService::class.java).create()
        val service = controller.get()
        controller.destroy()
        assertTrue(service.isShutdown())

        service.onRcdJobsUpdate(SparseArray<RcloneRcd.JobStatusResponse>())

        assertTrue(service.isShutdown())
    }
}
