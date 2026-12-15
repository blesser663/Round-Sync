@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

internal class RemoteConfigTestProcess(
    private val exitCode: Int = 0,
    private val outputText: String = "",
    private val errorText: String = "",
    private val waitAction: () -> Int = { exitCode },
) : Process() {
    private val destroyCount = AtomicInteger()
    val waitThread = AtomicReference<Thread?>()
    val waitStarted = java.util.concurrent.CountDownLatch(1)

    val destroyed: Boolean
        get() = destroyCount.get() > 0

    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

    override fun getInputStream(): InputStream = ByteArrayInputStream(outputText.toByteArray())

    override fun getErrorStream(): InputStream = ByteArrayInputStream(errorText.toByteArray())

    override fun waitFor(): Int {
        waitThread.set(Thread.currentThread())
        waitStarted.countDown()
        return waitAction()
    }

    override fun exitValue(): Int = exitCode

    override fun destroy() {
        destroyCount.incrementAndGet()
    }
}
