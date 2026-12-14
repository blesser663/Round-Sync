package ca.pkay.rcloneexplorer.util

import android.app.PendingIntent
import org.junit.Assert.assertEquals
import org.junit.Test

class FlagsUtilTest {
    @Test fun preservesCallerFlagsAndAddsImmutable() {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_ONE_SHOT
        assertEquals(PendingIntent.FLAG_IMMUTABLE, FlagsUtil.getFlagImmutable())
        assertEquals(flags or PendingIntent.FLAG_IMMUTABLE, FlagsUtil.getFlagImmutable(flags))
    }
}
