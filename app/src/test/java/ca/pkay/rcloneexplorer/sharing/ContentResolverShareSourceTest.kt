package ca.pkay.rcloneexplorer.sharing

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
class ContentResolverShareSourceTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var source: ContentResolverShareSource

    @Before
    fun setUp() {
        FakeShareProvider.queryHandler = { null }
        Robolectric.setupContentProvider(FakeShareProvider::class.java, AUTHORITY)
        source = ContentResolverShareSource(context.contentResolver)
    }

    @After
    fun tearDown() {
        FakeShareProvider.queryHandler = { null }
    }

    private fun uri(path: String): Uri = Uri.parse("content://$AUTHORITY/$path")

    private fun displayNameCursor(name: String): Cursor =
        MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply {
            addRow(arrayOf(name))
        }

    @Test
    fun rejectsUriWithoutSchemeOrPath() {
        assertNull(source.resolveDisplayName(Uri.parse("relative-only.txt")))
        assertEquals("unnamed", source.resolveDisplayName(Uri.parse("content://")))
    }

    @Test
    fun resolvesDisplayNameFromContentResolverQuery() {
        val uri = uri("document/42")
        FakeShareProvider.queryHandler = { displayNameCursor("report.pdf") }

        assertEquals("report.pdf", source.resolveDisplayName(uri))
    }

    @Test
    fun nullCursorFallsBackToLastPathSegment() {
        val uri = uri("document/photo.jpg")
        FakeShareProvider.queryHandler = { null }

        assertEquals("photo.jpg", source.resolveDisplayName(uri))
    }

    @Test
    fun emptyOrBlankDisplayNameFallsBackToLastPathSegmentThenUnnamed() {
        val namedUri = uri("document/photo.jpg")
        FakeShareProvider.queryHandler = { MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)) }
        assertEquals("photo.jpg", source.resolveDisplayName(namedUri))

        FakeShareProvider.queryHandler = { displayNameCursor("   ") }
        assertEquals("photo.jpg", source.resolveDisplayName(namedUri))

        val noPathUri = Uri.parse("content://$AUTHORITY")
        assertEquals("unnamed", source.resolveDisplayName(noPathUri))
    }

    @Test
    fun securityExceptionFromQueryPropagatesForPermissionErrorClassification() {
        FakeShareProvider.queryHandler = { throw SecurityException("query denied") }

        assertThrows(SecurityException::class.java) {
            source.resolveDisplayName(uri("document/secret.txt"))
        }
    }

    @Test
    fun openInputStreamDelegatesAndPropagatesSecurityException() {
        val allowed = uri("document/allowed.txt")
        shadowOf(context.contentResolver).registerInputStreamSupplier(allowed) {
            ByteArrayInputStream("payload".toByteArray())
        }
        assertEquals("payload", source.openInputStream(allowed)!!.use { it.readBytes().decodeToString() })

        val denied = uri("document/denied.txt")
        shadowOf(context.contentResolver).registerInputStreamSupplier(denied) {
            throw SecurityException("open denied")
        }
        assertThrows(SecurityException::class.java) {
            source.openInputStream(denied)
        }
    }

    class FakeShareProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = queryHandler(uri)

        override fun getType(uri: Uri): String? = null

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? = null

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        companion object {
            @Volatile
            var queryHandler: (Uri) -> Cursor? = { null }
        }
    }

    companion object {
        private const val AUTHORITY = "ca.pkay.rcloneexplorer.sharing.test"
    }
}
