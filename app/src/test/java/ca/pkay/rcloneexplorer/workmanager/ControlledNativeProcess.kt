package ca.pkay.rcloneexplorer.workmanager

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic native-process test double. It ignores destroy signals until
 * explicitly exited or until a configured destroy/force call is reached, and
 * can hold a blocked reader open until its stream is closed.
 */
internal class ControlledNativeProcess(
    private val exitOnDestroyCall: Int = Int.MAX_VALUE,
    private val exitOnForceCall: Int = Int.MAX_VALUE,
    private val blockErrorStream: Boolean = false,
    private val initiallyExited: Boolean = false,
    private val exitCode: Int = 137,
) : Process() {
    val destroyCalls = AtomicInteger()
    val forceCalls = AtomicInteger()
    val errorReadStarted = CountDownLatch(1)
    val streamClosed = CountDownLatch(1)

    private val exitedLatch = CountDownLatch(1)
    private val output = ByteArrayOutputStream()
    private val empty = ByteArrayInputStream(ByteArray(0))

    @Volatile
    private var exited = false

    @Volatile
    private var closed = false

    @Volatile
    private var resultCode = exitCode

    private val error =
        if (blockErrorStream) {
            object : InputStream() {
                override fun read(): Int = awaitRelease()

                override fun read(
                    buffer: ByteArray,
                    offset: Int,
                    length: Int,
                ): Int = awaitRelease()

                override fun close() {
                    closed = true
                    streamClosed.countDown()
                    exitedLatch.countDown()
                }

                private fun awaitRelease(): Int {
                    errorReadStarted.countDown()
                    if (!closed && !exited) {
                        try {
                            exitedLatch.await(5, TimeUnit.SECONDS)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw IOException("interrupted")
                        }
                    }
                    return -1
                }
            }
        } else {
            empty
        }

    init {
        if (initiallyExited) markExited(exitCode)
    }

    override fun getOutputStream(): OutputStream = output

    override fun getInputStream(): InputStream = empty

    override fun getErrorStream(): InputStream = error

    override fun waitFor(): Int {
        try {
            exitedLatch.await()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return resultCode
    }

    override fun exitValue(): Int {
        if (exited) return resultCode
        throw IllegalThreadStateException()
    }

    override fun destroy() {
        val call = destroyCalls.incrementAndGet()
        if (call >= exitOnDestroyCall) {
            markExited(137)
        }
    }

    override fun destroyForcibly(): Process {
        val call = forceCalls.incrementAndGet()
        if (call >= exitOnForceCall) {
            markExited(137)
        }
        return this
    }

    fun markExited(code: Int = 137) {
        resultCode = code
        exited = true
        exitedLatch.countDown()
    }
}
