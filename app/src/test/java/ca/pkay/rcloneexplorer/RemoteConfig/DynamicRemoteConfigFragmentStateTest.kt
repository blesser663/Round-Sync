@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class DynamicRemoteConfigFragmentStateTest {
    @Test
    fun draftBundleRoundTripPreservesEditsAndSizeSuffixes() {
        val draft =
            RemoteConfigFormDraft(
                remoteName = "backup",
                values = linkedMapOf("scope" to "drive.file", "bwlimit" to "10M"),
                query = "scope",
                showAdvanced = true,
                sizeSuffixInputs = linkedMapOf("bwlimit" to SizeSuffixParts("10", "M")),
            )
        val bundle = Bundle()

        draft.writeToBundle(bundle)

        assertEquals(draft, bundle.readRemoteConfigDraft())
    }

    @Test
    fun emptySavedStateHasNoDraft() {
        assertNull(Bundle().readRemoteConfigDraft())
    }

    @Test
    fun fragmentArgumentsRestoreEditModeAcrossRecreation() {
        val optionMap: HashMap<String, String> =
            linkedMapOf(
                "rclone_remote_name" to "backup",
                "type" to "webdav",
                "url" to "http://example.invalid",
            )
        val original = DynamicRemoteConfigFragment("webdav", optionMap)

        val recreated = DynamicRemoteConfigFragment()
        recreated.arguments = Bundle(original.requireArguments())

        assertTrue(recreated.isEditConfig())
        assertFalse(DynamicRemoteConfigFragment("webdav").isEditConfig())
    }
}
