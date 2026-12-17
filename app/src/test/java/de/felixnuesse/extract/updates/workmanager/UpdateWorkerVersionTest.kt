package de.felixnuesse.extract.updates.workmanager

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateWorkerVersionTest {
    @Test
    fun comparesFirstDifferingComponent() {
        assertTrue(isNewerVersion("1.2.4", "1.2.3"))
        assertFalse(isNewerVersion("1.2.3", "1.2.4"))
        assertFalse(isNewerVersion("1.2.3", "1.2.3"))
        assertTrue(isNewerVersion("2.0.0", "1.9.9"))
        assertTrue(isNewerVersion("1.10.0", "1.9.0"))
        assertFalse(isNewerVersion("1.9.0", "1.10.0"))
    }

    @Test
    fun treatsMissingTrailingComponentsAsZero() {
        assertFalse(isNewerVersion("1.2", "1.2.0"))
        assertFalse(isNewerVersion("1.2.0", "1.2"))
        assertTrue(isNewerVersion("1.2.1", "1.2"))
        assertTrue(isNewerVersion("1.2", "1.1.9"))
    }

    @Test
    fun handlesLeadingVAndPrereleaseSuffix() {
        assertTrue(isNewerVersion("v1.2.4", "1.2.3"))
        assertFalse(isNewerVersion("1.2.3-beta", "1.2.3"))
        assertFalse(isNewerVersion("1.2.3-beta", "1.2.4"))
    }

    @Test
    fun rejectsNonNumericComponents() {
        assertFalse(isNewerVersion("1.x.4", "1.2.3"))
        assertFalse(isNewerVersion("1.2.4", "1.x.3"))
        assertFalse(isNewerVersion("", "1.2.3"))
        assertFalse(isNewerVersion("1.2.3", ""))
    }
}
