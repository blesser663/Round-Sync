package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncOutputCoordinatorTest {
    private class FakeObserver(
        var current: Boolean = true,
    ) : SyncOutputObserver {
        val staleMarks = mutableListOf<String>()
        var destroys = 0
        val progress = mutableListOf<JSONObject>()
        var exitCode = 0
        var awaitExitCalled = false
        var progressFailure: JSONException? = null

        override suspend fun isRequestGenerationCurrent(): Boolean = current

        override fun onStaleConfiguration() {
            staleMarks += "stale"
        }

        override fun destroyProcess() {
            destroys++
        }

        override suspend fun onProgress(record: JSONObject) {
            progressFailure?.let {
                progressFailure = null
                throw it
            }
            progress += record
        }

        override suspend fun awaitExitCode(): Int {
            awaitExitCalled = true
            return exitCode
        }
    }

    private class RecordingLogging : SyncOutputLogging {
        val raw = mutableListOf<String>()
        val malformed = mutableListOf<Pair<String, Throwable>>()
        val readFailures = mutableListOf<IOException>()
        val interrupts = mutableListOf<InterruptedException>()

        override fun rawLine(line: String) {
            raw += line
        }

        override fun malformed(
            line: String,
            error: Throwable,
        ) {
            malformed += line to error
        }

        override fun readFailure(error: IOException) {
            readFailures += error
        }

        override fun interrupted(error: InterruptedException) {
            interrupts += error
        }
    }

    private fun streamOf(vararg lines: String): InputStream =
        ByteArrayInputStream(lines.joinToString("") { "$it\n" }.toByteArray(Charsets.UTF_8))

    @Test
    fun successfulStreamClassifiesLinesAndLogsMalformedAndErrorRecords() =
        runBlocking {
            val observer = FakeObserver()
            val logging = RecordingLogging()
            val errorLine = """{"level":"error","msg":"permission denied"}"""
            val malformedLine = "not json"

            val result =
                SyncOutputCoordinator(observer, logging).watch(
                    streamOf(
                        """{"level":"info","msg":"Using config file"}""",
                        malformedLine,
                        """{"level":"info","stats":{"bytes":12,"totalBytes":24}}""",
                        errorLine,
                    ),
                )

            assertEquals(SyncOutputResult.ExitedSuccessfully, result)
            assertTrue(observer.awaitExitCalled)
            assertEquals(2, observer.progress.size)
            assertEquals(malformedLine, logging.malformed.single().first)
            assertTrue(logging.malformed.single().second is JSONException)
            assertEquals(listOf(errorLine), logging.raw)
            assertTrue(logging.readFailures.isEmpty())
            assertTrue(logging.interrupts.isEmpty())
            assertTrue(observer.staleMarks.isEmpty())
            assertEquals(0, observer.destroys)
        }

    @Test
    fun nonZeroExitReportsFailureWithoutStaleOrInterrupt() =
        runBlocking {
            val observer = FakeObserver().apply { exitCode = 1 }
            val logging = RecordingLogging()

            val result =
                SyncOutputCoordinator(observer, logging).watch(ByteArrayInputStream(ByteArray(0)))

            assertEquals(SyncOutputResult.ExitedWithFailure, result)
            assertTrue(observer.awaitExitCalled)
            assertTrue(observer.staleMarks.isEmpty())
            assertEquals(0, observer.destroys)
            assertTrue(logging.malformed.isEmpty())
        }

    @Test
    fun staleConfigurationMidStreamStopsReadingDestroysAndSkipsExitWait() =
        runBlocking {
            val observer = FakeObserver()
            val logging = RecordingLogging()
            val lines =
                object : InputStream() {
                    private val lines =
                        listOf(
                            "{\"level\":\"info\",\"stats\":null}\n".toByteArray(),
                            "{\"level\":\"info\",\"stats\":null}\n".toByteArray(),
                        )
                    private var lineIndex = 0
                    private var offset = 0

                    override fun read(): Int {
                        val one = ByteArray(1)
                        val count = read(one, 0, 1)
                        return if (count <= 0) -1 else one[0].toInt() and 0xFF
                    }

                    override fun read(
                        buffer: ByteArray,
                        byteOffset: Int,
                        length: Int,
                    ): Int {
                        while (lineIndex < lines.size && offset >= lines[lineIndex].size) {
                            lineIndex++
                            offset = 0
                        }
                        if (lineIndex >= lines.size) return -1
                        if (lineIndex == 1 && offset == 0) {
                            observer.current = false
                        }
                        val current = lines[lineIndex]
                        val count = minOf(length, current.size - offset)
                        System.arraycopy(current, offset, buffer, byteOffset, count)
                        offset += count
                        return count
                    }
                }

            val result = SyncOutputCoordinator(observer, logging).watch(lines)

            assertEquals(SyncOutputResult.StaleConfiguration, result)
            assertEquals(1, observer.progress.size)
            assertEquals(listOf("stale"), observer.staleMarks)
            assertEquals(1, observer.destroys)
            assertFalse(observer.awaitExitCalled)
            assertTrue(logging.malformed.isEmpty())
        }

    @Test
    fun progressParseFailureLogsRawLineAndContinues() =
        runBlocking {
            val observer =
                FakeObserver().apply {
                    progressFailure = JSONException("bad stats")
                }
            val logging = RecordingLogging()
            val progressLine = """{"level":"info","stats":{"bytes":1}}"""

            val result =
                SyncOutputCoordinator(observer, logging).watch(
                    streamOf(progressLine, """{"level":"info","stats":{"bytes":2}}"""),
                )

            assertEquals(SyncOutputResult.ExitedSuccessfully, result)
            assertEquals(listOf(progressLine), logging.raw)
            assertEquals(progressLine, logging.malformed.single().first)
            assertTrue(logging.malformed.single().second is JSONException)
            assertEquals(1, observer.progress.size)
            assertEquals(
                2,
                observer.progress
                    .single()
                    .getJSONObject("stats")
                    .getInt("bytes"),
            )
            assertTrue(observer.awaitExitCalled)
        }

    @Test
    fun readFailureReturnsReadFailedAndLogsFailure() =
        runBlocking {
            val observer = FakeObserver()
            val logging = RecordingLogging()
            val failingStream =
                object : InputStream() {
                    override fun read(): Int = throw IOException("stream closed")
                }

            val result = SyncOutputCoordinator(observer, logging).watch(failingStream)

            assertEquals(SyncOutputResult.ReadFailed, result)
            assertEquals("stream closed", logging.readFailures.single().message)
            assertFalse(observer.awaitExitCalled)
            assertTrue(observer.progress.isEmpty())
        }

    @Test
    fun interruptedObservationRestoresInterruptFlagAndReportsInterrupted() =
        runBlocking {
            val observer = FakeObserver()
            val logging = RecordingLogging()
            val interruptedStream =
                object : InputStream() {
                    override fun read(): Int = throw InterruptedException("cancelled")
                }

            val result = SyncOutputCoordinator(observer, logging).watch(interruptedStream)

            assertEquals(SyncOutputResult.Interrupted, result)
            assertEquals("cancelled", logging.interrupts.single().message)
            assertTrue(Thread.currentThread().isInterrupted)
            Thread.interrupted()
            assertFalse(observer.awaitExitCalled)
        }

    @Test
    fun coroutineCancellationFromExitWaitPropagatesInsteadOfBecomingFailure() =
        runBlocking {
            val observer =
                object : SyncOutputObserver by FakeObserver() {
                    override suspend fun awaitExitCode(): Int = throw CancellationException("worker stopped")
                }
            val logging = RecordingLogging()

            val failure =
                runCatching {
                    SyncOutputCoordinator(observer, logging).watch(ByteArrayInputStream(ByteArray(0)))
                }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            assertTrue(logging.readFailures.isEmpty())
            assertTrue(logging.interrupts.isEmpty())
        }
}
