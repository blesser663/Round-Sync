package ca.pkay.rcloneexplorer.util

import android.app.PendingIntent

object FlagsUtil {
    fun getFlagImmutable(flag: Int = 0): Int = flag or PendingIntent.FLAG_IMMUTABLE
}
