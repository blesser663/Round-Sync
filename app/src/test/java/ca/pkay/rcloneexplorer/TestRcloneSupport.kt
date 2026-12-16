package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.process.ProcessExecutor
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger

/** Replaces the application container's lazy rclone instance for Robolectric tests. */
internal fun installTestRclone(
    application: RoundSyncApplication,
    rclone: Rclone,
) {
    val container = application.container
    val delegateField = AppContainer::class.java.getDeclaredField("rclone\$delegate")
    delegateField.isAccessible = true
    val lazy = delegateField.get(container) as Lazy<*>
    val valueField = lazy.javaClass.getDeclaredField("_value")
    valueField.isAccessible = true
    valueField.set(lazy, rclone)
}

/** Executes [rclone] against the current application container until Robolectric resets it. */
internal fun installTestProcessExecutor(executor: ProcessExecutor): Rclone {
    val application =
        androidx.test.core.app.ApplicationProvider
            .getApplicationContext<RoundSyncApplication>()
    val rclone = Rclone(application, executor)
    installTestRclone(application, rclone)
    return rclone
}

internal class TestProcess(
    private val exitCode: Int = 0,
    private val outputText: String = "",
    private val errorText: String = "",
    private val onWait: () -> Unit = {},
) : Process() {
    val destroyCount = AtomicInteger()

    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

    override fun getInputStream(): InputStream = ByteArrayInputStream(outputText.toByteArray())

    override fun getErrorStream(): InputStream = ByteArrayInputStream(errorText.toByteArray())

    override fun waitFor(): Int {
        onWait()
        return exitCode
    }

    override fun exitValue(): Int = exitCode

    override fun destroy() {
        destroyCount.incrementAndGet()
    }
}
