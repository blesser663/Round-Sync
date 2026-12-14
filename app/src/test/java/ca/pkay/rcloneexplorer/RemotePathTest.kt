package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigHelper.resolvePath
import org.junit.Assert.assertEquals
import org.junit.Test

class RemotePathTest {
    @Test
    fun onlyTheSelectedRootMarkerIsRemoved() {
        assertEquals("cloud:", resolvePath("//cloud", "cloud", null))
        assertEquals("cloud:photos/a b", resolvePath("photos/a b", "cloud", null))
        assertEquals("cloud://other", resolvePath("//other", "cloud", null))
        assertEquals("/storage/", resolvePath("//local", "local", "/storage"))
        assertEquals("/storage/photos", resolvePath("photos", "local", "/storage"))
    }
}
