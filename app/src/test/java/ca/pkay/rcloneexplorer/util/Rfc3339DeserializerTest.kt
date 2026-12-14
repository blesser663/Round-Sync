package ca.pkay.rcloneexplorer.util

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.annotation.JsonDeserialize
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class Rfc3339DeserializerTest {
    class Holder {
        @JvmField
        @field:JsonDeserialize(using = Rfc3339Deserializer::class)
        var time: Long = 0
    }

    private val mapper = ObjectMapper()

    @Test
    fun parsesUtcTimestampsWithFractionalSeconds() {
        val holder = mapper.readValue(
            "{\"time\":\"2026-12-14T10:11:12.123456789Z\"}", Holder::class.java
        )
        assertEquals(Instant.parse("2026-12-14T10:11:12.123456789Z").toEpochMilli(), holder.time)
    }

    @Test
    fun parsesOffsetTimestamps() {
        val holder = mapper.readValue(
            "{\"time\":\"2026-12-14T11:11:12+01:00\"}", Holder::class.java
        )
        assertEquals(Instant.parse("2026-12-14T10:11:12Z").toEpochMilli(), holder.time)
    }

    @Test
    fun fallsBackToZeroOnInvalidTimestamp() {
        val holder = mapper.readValue("{\"time\":\"not-a-time\"}", Holder::class.java)
        assertEquals(0L, holder.time)
    }
}
