package ca.pkay.rcloneexplorer.RemoteConfig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class OauthHelperTest {
    private class FakeAttempt : OauthHelper.AuthAttempt {
        var stopped = false
        var stopCalls = 0

        override fun forceStop() {
            stopped = true
            stopCalls++
        }

        override fun isStopped(): Boolean = stopped
    }

    @Test
    fun acquiringNewAttemptStopsOldAttempt() {
        val token = OauthHelper.OauthProcessToken()
        val first = FakeAttempt()
        assertFalse(token.acquire(first))

        val second = FakeAttempt()
        assertTrue(token.acquire(second))
        assertTrue(first.stopped)
        assertFalse(second.stopped)

        assertTrue(token.forceRelease())
        assertTrue(second.stopped)
        assertFalse(token.forceRelease())
    }

    @Test
    fun releasingStoppedAttemptStillStopsUnderlyingProcessOnce() {
        val token = OauthHelper.OauthProcessToken()
        val attempt = FakeAttempt().apply { stopped = true }
        assertFalse(token.acquire(attempt))

        assertFalse(token.forceRelease())
        assertEquals(1, attempt.stopCalls)
        assertFalse(token.forceRelease())
        assertEquals(1, attempt.stopCalls)
    }
}
