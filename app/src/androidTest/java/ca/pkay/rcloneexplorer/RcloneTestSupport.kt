package ca.pkay.rcloneexplorer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import java.io.File

internal fun awaitRcloneProcess(
    process: Process?,
    label: String,
) {
    assertNotNull("$label did not start", process)
    val running = process!!
    val stdout = StringBuilder()
    val stderr = StringBuilder()
    val stdoutReader =
        Thread {
            running.inputStream.bufferedReader().use { reader ->
                reader.forEachLine { line ->
                    synchronized(stdout) { stdout.appendLine(line) }
                }
            }
        }
    val stderrReader =
        Thread {
            running.errorStream.bufferedReader().use { reader ->
                reader.forEachLine { line ->
                    synchronized(stderr) { stderr.appendLine(line) }
                }
            }
        }
    stdoutReader.start()
    stderrReader.start()
    val exitCode = running.waitFor()
    stdoutReader.join(5000)
    stderrReader.join(5000)
    running.destroy()
    assertEquals("$label stdout=$stdout stderr=$stderr", 0, exitCode)
}

internal fun restoreConfigFile(
    configFile: File,
    snapshot: ByteArray?,
) {
    if (snapshot == null) {
        configFile.delete()
    } else {
        configFile.parentFile?.mkdirs()
        configFile.writeBytes(snapshot)
    }
}
