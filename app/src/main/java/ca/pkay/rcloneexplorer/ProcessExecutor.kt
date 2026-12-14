package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.util.Diagnostics
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One cancellation handle per invocation. Never reuse a cancelled request. */
internal class ProcessRequest {
    @Volatile private var cancelled = false
    @Volatile private var child: Process? = null

    fun cancel() {
        cancelled = true
        child?.destroy()
    }

    fun attach(process: Process) {
        child = process
        if (cancelled) process.destroy()
    }

    fun detach() {
        child = null
    }

    fun checkActive() {
        if (cancelled) throw InterruptedException()
    }
}

internal class ProcessExecutor(
    private val spawn: (Array<String>, Array<String>) -> Process = { args, env ->
        Runtime.getRuntime().exec(args, env)
    }
) {
    data class Output(val code: Int, val text: String, val diagnostic: String) {
        fun accepted(localListing: Boolean = false) = code == 0 || (localListing && code == 6)
    }

    // The caller owns stdin, stdout and termination for streaming transfers.
    fun stream(args: Array<String>, env: Array<String>) = spawn(args, env)

    // Daemons have no interactive streams. Drain both for their complete lifetime.
    fun daemon(args: Array<String>, env: Array<String>): Process {
        val child = spawn(args, env)
        for (source in listOf(child.inputStream, child.errorStream)) {
            drains.execute {
                try {
                    source.use {
                        val buffer = ByteArray(8192)
                        while (it.read(buffer) >= 0) Unit
                    }
                } catch (_: IOException) {
                    // The service may have stopped the child.
                }
            }
        }
        return child
    }

    fun capture(
        args: Array<String>,
        env: Array<String> = emptyArray(),
        request: ProcessRequest = ProcessRequest(),
        timeoutMillis: Long = 120000
    ): Output {
        request.checkActive()
        val child = spawn(args, env)
        request.attach(child)
        val timedOut = AtomicBoolean()
        val watchdog = timers.schedule({
            timedOut.set(true)
            child.destroy()
        }, timeoutMillis, TimeUnit.MILLISECONDS)
        val diagnostic = drains.submit<String> {
            child.errorStream.bufferedReader().use { source ->
                val prefix = StringBuilder()
                val buffer = CharArray(4096)
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    prefix.append(buffer, 0, minOf(count, 4096 - prefix.length))
                }
                Diagnostics.sanitize(prefix.toString())
            }
        }
        try {
            child.outputStream.close()
            val output = child.inputStream.bufferedReader().use { it.readText() }
            val code = child.waitFor()
            request.checkActive()
            if (timedOut.get()) throw IOException("Native command timed out")
            return Output(code, output, try {
                diagnostic.get(2, TimeUnit.SECONDS)
            } catch (_: java.util.concurrent.ExecutionException) {
                ""
            } catch (_: java.util.concurrent.TimeoutException) {
                ""
            })
        } finally {
            watchdog.cancel(false)
            request.detach()
            child.destroy()
            diagnostic.cancel(true)
        }
    }

    private companion object {
        val drains = Executors.newCachedThreadPool()
        val timers = Executors.newSingleThreadScheduledExecutor()
    }
}
