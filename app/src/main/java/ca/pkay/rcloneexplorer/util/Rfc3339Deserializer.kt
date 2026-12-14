package ca.pkay.rcloneexplorer.util

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.DeserializationContext
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.deser.std.StdDeserializer
import io.github.x0b.rfc3339parser.Rfc3339Strict
import java.io.IOException
import java.text.ParseException

class Rfc3339Deserializer : StdDeserializer<Long>(Long::class.javaObjectType) {
    private val timestamps = Rfc3339Strict()

    @Throws(IOException::class)
    override fun deserialize(parser: JsonParser, ctxt: DeserializationContext): Long {
        val node = parser.codec.readTree<JsonNode>(parser)
        return try {
            timestamps.parseCalendar(node.asText()).timeInMillis
        } catch (_: ParseException) {
            0L
        }
    }
}
