package ca.pkay.rcloneexplorer.workmanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncOutputPolicyTest {
    @Test
    fun errorRecordIsProgressAndMarkedForRawLogging() {
        val line = """{"level":"error","msg":"permission denied","object":"photos/a.jpg"}"""

        val result = SyncOutputPolicy.classify(line)

        assertTrue(result is SyncOutputPolicy.Classification.Progress)
        val progress = result as SyncOutputPolicy.Classification.Progress
        assertTrue(progress.isError)
        assertEquals("permission denied", progress.record.getString("msg"))
        assertEquals("photos/a.jpg", progress.record.getString("object"))
    }

    @Test
    fun statsRecordWithoutErrorLevelIsProgress() {
        val line = """{"level":"info","msg":"Copied","stats":{"bytes":12,"totalBytes":24}}"""

        val result = SyncOutputPolicy.classify(line)

        assertTrue(result is SyncOutputPolicy.Classification.Progress)
        val progress = result as SyncOutputPolicy.Classification.Progress
        assertFalse(progress.isError)
        assertEquals(12, progress.record.getJSONObject("stats").getInt("bytes"))
        assertEquals(24, progress.record.getJSONObject("stats").getInt("totalBytes"))
    }

    @Test
    fun errorRecordWithStatsKeepsErrorFlag() {
        val line = """{"level":"error","msg":"failed","stats":{"errors":1}}"""

        val result = SyncOutputPolicy.classify(line)

        assertTrue(result is SyncOutputPolicy.Classification.Progress)
        val progress = result as SyncOutputPolicy.Classification.Progress
        assertTrue(progress.isError)
        assertEquals(1, progress.record.getJSONObject("stats").getInt("errors"))
    }

    @Test
    fun nonErrorRecordsWithoutStatsAreIgnored() {
        val ignoredLines =
            listOf(
                """{"level":"info","msg":"Using config file"}""",
                """{"level":"warning","msg":"skipped"}""",
                """{"msg":"no level or stats"}""",
                "{}",
            )

        for (line in ignoredLines) {
            assertEquals(
                "Expected $line to be ignored",
                SyncOutputPolicy.Classification.Ignored,
                SyncOutputPolicy.classify(line),
            )
        }
    }

    @Test
    fun presentNullStatsKeyIsStillTreatedAsProgress() {
        val result = SyncOutputPolicy.classify("""{"level":"info","stats":null}""")

        assertTrue(result is SyncOutputPolicy.Classification.Progress)
        val progress = result as SyncOutputPolicy.Classification.Progress
        assertFalse(progress.isError)
        assertTrue(progress.record.has("stats"))
    }

    @Test
    fun malformedJsonLinesReportParseFailure() {
        val malformedLines =
            listOf(
                "",
                "not json",
                "{\"level\":\"info",
            )

        for (line in malformedLines) {
            val result = SyncOutputPolicy.classify(line)
            assertTrue(
                "Expected $line to be malformed",
                result is SyncOutputPolicy.Classification.Malformed,
            )
        }
    }
}
