package ca.pkay.rcloneexplorer.process

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BoundedDiagnosticBufferTest {
    @Test
    fun snapshotDropsLeadingPartialUtf8SequenceAfterTrimming() {
        val buffer = BoundedDiagnosticBuffer(capacity = 5)
        val text = "€a€".toByteArray(Charsets.UTF_8)

        buffer.append(text, 0, text.size)

        val snapshot = buffer.snapshot()
        assertEquals("a€", snapshot)
        assertFalse(snapshot.contains('\uFFFD'))
    }

    @Test
    fun snapshotDropsIncompleteTrailingUtf8Sequence() {
        val buffer = BoundedDiagnosticBuffer(capacity = 8)
        val text = "ab€".toByteArray(Charsets.UTF_8)

        buffer.append(text, 0, text.size - 1)

        assertEquals("ab", buffer.snapshot())
    }

    @Test
    fun snapshotWaitsForSplitCodePointAcrossAppendsUntilComplete() {
        val buffer = BoundedDiagnosticBuffer(capacity = 4)
        val text = "😀".toByteArray(Charsets.UTF_8)

        buffer.append(text, 0, 1)
        assertEquals("", buffer.snapshot())
        buffer.append(text, 1, 2)
        assertEquals("", buffer.snapshot())
        buffer.append(text, 3, 1)

        val snapshot = buffer.snapshot()
        assertEquals("😀", snapshot)
        assertFalse(snapshot.contains('\uFFFD'))
    }

    @Test
    fun snapshotStaysValidWhenTrimmingDropsACodePointLeadByte() {
        val buffer = BoundedDiagnosticBuffer(capacity = 4)
        val text = "a€b".toByteArray(Charsets.UTF_8)

        buffer.append(text, 0, text.size)

        val snapshot = buffer.snapshot()
        assertEquals("€b", snapshot)
        assertFalse(snapshot.contains('\uFFFD'))
    }
}
