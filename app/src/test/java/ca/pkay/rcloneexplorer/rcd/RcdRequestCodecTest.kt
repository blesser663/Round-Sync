package ca.pkay.rcloneexplorer.rcd

import ca.pkay.rcloneexplorer.RcloneRcd
import com.fasterxml.jackson.core.type.TypeReference
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RcdRequestCodecTest {
    private val codec = RcdRequestCodec()

    private fun response(
        code: Int,
        body: String,
    ): Response =
        Response
            .Builder()
            .request(Request.Builder().url("http://localhost/").build())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code >= 400) "Error" else "OK")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    @Test
    fun encodesAsyncOperationsAndPathParameters() {
        val encoded = String(codec.encode("sync/sync", SyncRcOpParam("src:", "dst:")))
        assertTrue(encoded.contains("\"srcFs\":\"src:\""))
        assertTrue(encoded.contains("\"dstFs\":\"dst:\""))
        assertTrue(encoded.contains("\"_async\":true"))

        assertEquals("drive:", RcdPathFormatter.remoteNameAsFs("drive"))
        assertEquals("", RcdPathFormatter.pathAsPath("drive", "//drive"))
        assertEquals("folder/file.txt", RcdPathFormatter.pathAsPath("drive", "folder/file.txt"))
    }

    @Test
    fun encodesDirectoryMoveWithEmptyDirectoryFlags() {
        val encoded =
            String(
                codec.encode(
                    "sync/move",
                    MoveRcOpParam.forDirectoryMove("src:", "dst:"),
                ),
            )
        assertTrue(encoded.contains("\"srcFs\":\"src:\""))
        assertTrue(encoded.contains("\"dstFs\":\"dst:\""))
        assertTrue(encoded.contains("\"deleteEmptySrcDirs\":true"))
        assertTrue(encoded.contains("\"createEmptySrcDirs\":true"))
    }

    @Test
    fun decodesListItemTimestampsAndMetadata() {
        val item =
            codec.decode(
                response(
                    200,
                    """{"Path":"docs/a.txt","Name":"a.txt","MimeType":"text/plain",""" +
                        """"Size":42,"ModTime":"2026-12-14T10:11:12Z","IsDir":false}""",
                ),
                RcloneRcd.ListItem::class.java,
            )
        assertEquals("docs/a.txt", item.path)
        assertEquals("a.txt", item.name)
        assertEquals(42L, item.size)
        assertEquals(
            java.time.Instant
                .parse("2026-12-14T10:11:12Z")
                .toEpochMilli(),
            item.lastModified,
        )
        assertEquals(false, item.isDir)
    }

    @Test
    fun decodesGenericConfigDump() {
        val remotes =
            codec.decode(
                response(200, """{"drive":{"type":"drive"}}"""),
                object : TypeReference<Map<String, RcloneRcd.ConfigDumpRemote>>() {},
            )
        assertEquals("drive", remotes.getValue("drive").type)
    }

    @Test
    fun errorResponseBecomesRcdOpException() {
        val failure =
            assertThrows(RcloneRcd.RcdOpException::class.java) {
                codec.decode(
                    response(500, """{"error":"boom","path":"sync/sync","status":500}"""),
                    RcloneRcd.ListRemotesResponse::class.java,
                )
            }
        assertEquals("boom", failure.getError())
    }
}
