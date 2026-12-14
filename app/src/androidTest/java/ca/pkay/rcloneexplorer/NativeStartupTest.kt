package ca.pkay.rcloneexplorer

import android.system.Os
import android.system.OsConstants
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class NativeStartupTest {
    @Test(timeout = 30000) fun extractedBinaryStarts() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val executable = File(app.applicationInfo.nativeLibraryDir, "librclone.so")
        assertTrue(executable.canExecute())
        val process = ProcessBuilder(executable.absolutePath, "version").redirectErrorStream(true).start()
        try {
            val output = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals(0, process.waitFor())
            assertTrue(output.contains("rclone"))
        } finally {
            process.destroy()
        }
    }

    @Test(timeout = 30000) fun startsOn16kPages() {
        assumeTrue("Requires a 16 KB system image", Os.sysconf(OsConstants._SC_PAGESIZE) == 16384L)
        extractedBinaryStarts()
    }
}
