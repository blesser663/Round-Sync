package ca.pkay.rcloneexplorer.util

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.DeserializationContext
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.deser.std.StdDeserializer
import java.io.IOException
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

class Rfc3339Deserializer : StdDeserializer<Long>(Long::class.javaObjectType) {
    @Throws(IOException::class)
    override fun deserialize(parser: JsonParser, ctxt: DeserializationContext): Long {
        val node = parser.codec.readTree<JsonNode>(parser)
        return try {
            OffsetDateTime.parse(node.asText()).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            0L
        }
    }
}
