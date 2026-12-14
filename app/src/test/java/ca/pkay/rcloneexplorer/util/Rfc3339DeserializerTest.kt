package ca.pkay.rcloneexplorer.util

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.annotation.JsonDeserialize
import org.junit.Assert.assertEquals
import org.junit.Test

class Rfc3339DeserializerTest {
    class Entry {
        @field:JsonDeserialize(using = Rfc3339Deserializer::class)
        var timestamp: Long = -1L
    }

    private val mapper = ObjectMapper()

    private fun parse(value: String): Long =
        mapper.readValue("""{"timestamp":"$value"}""", Entry::class.java).timestamp

    @Test
    fun preservesMillisecondsAndOffsets() {
        assertEquals(1123L, parse("1970-01-01T00:00:01.123Z"))
        assertEquals(1123L, parse("1970-01-01T01:00:01.123+01:00"))
    }

    @Test
    fun malformedTimestampFallsBackToZero() {
        assertEquals(0L, parse("invalid"))
    }
}
