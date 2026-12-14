package de.felixnuesse.extract.updates

import org.junit.Assert.*
import org.junit.Test

class ForkReleaseTest {
    @Test fun onlyMatchingPublishedReleaseAssetsAreEligible() {
        val universal = "roundsync_v2.6.0-oss-universal-release.apk"
        val native = "roundsync_v2.6.0-oss-x86-release.apk"
        val assets = setOf(native, universal)
        assertEquals(native, ForkRelease.asset("v2.6.0", "oss", listOf("x86"), assets))
        assertEquals(universal, ForkRelease.asset("v2.6.0", "oss", emptyList(), assets))
        assertNull(ForkRelease.asset("v2.6.0", "rs", emptyList(), assets))
        assertNull(ForkRelease.asset("../", "oss", emptyList(), assets))
    }
}
