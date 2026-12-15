@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import android.os.Bundle
import ca.pkay.rcloneexplorer.Rclone.Companion.RCLONE_CONFIG_NAME_KEY
import ca.pkay.rcloneexplorer.rclone.ProviderOption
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
    fun activeSubmissionBundleRoundTripRestoresInterruptedMarker() {
        val draft =
            RemoteConfigFormDraft(
                remoteName = "backup",
                values = linkedMapOf("url" to "http://example.invalid"),
                query = "",
                showAdvanced = false,
                sizeSuffixInputs = emptyMap(),
                submissionInterrupted = true,
            )
        val bundle = Bundle()

        draft.writeToBundle(bundle)

        val restored = bundle.readRemoteConfigDraft()
        assertEquals(draft, restored)
        assertTrue(restored?.submissionInterrupted == true)
    }

    @Test
    fun bundleWriteDoesNotContainFilteredSecretValues() {
        val passOption =
            ProviderOption().apply {
                name = "pass"
                isPassword = true
            }
        val state =
            RemoteConfigFormState(
                providerTitle = "webdav",
                options = listOf(passOption),
                values = linkedMapOf("pass" to "typed-secret", "url" to "http://example.invalid"),
                remoteName = "backup",
                isEdit = false,
                nameLocked = false,
                useOauth = false,
            )
        val bundle = Bundle()

        state.toDraft().writeToBundle(bundle)

        val serializedValues = bundle.getStringArrayList("value_values").orEmpty()
        assertFalse(serializedValues.contains("typed-secret"))
        assertTrue(serializedValues.contains("http://example.invalid"))
    }

    @Test
    fun createProcessDeathBundleRoundTripPreservesReentryMarkerWithoutSecret() {
        val passOption =
            ProviderOption().apply {
                name = "pass"
                isPassword = true
                required = true
            }
        val options = listOf(passOption)
        val initial = initialRemoteConfigFormState("webdav", options, null)
        val typed =
            initial
                .updateRemoteName("backup")
                .updateFieldValue("pass", "typed-secret")
        val bundle = Bundle()

        typed.toDraft().writeToBundle(bundle)

        assertFalse(bundle.getStringArrayList("value_values").orEmpty().contains("typed-secret"))
        val draft = bundle.readRemoteConfigDraft()!!
        assertTrue(draft.credentialReentryFields.contains("pass"))

        val restored = initialRemoteConfigFormState("webdav", options, null).restoreDraft(draft)
        assertEquals("backup", restored.remoteName)
        assertNull(restored.values["pass"])
        assertEquals(setOf("pass"), restored.credentialReentryFields)
        assertNull(restored.prepareSubmission().command)
    }

    @Test
    fun editProcessDeathBundleRoundTripRetainsUnchangedSecretFromArguments() {
        val passOption =
            ProviderOption().apply {
                name = "pass"
                isPassword = true
                required = true
            }
        val urlOption =
            ProviderOption().apply {
                name = "url"
                help = "url help"
                type = "string"
                required = true
            }
        val options = listOf(urlOption, passOption)
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "type" to "webdav",
                "url" to "http://old.invalid",
                "pass" to "existing-obscured-pass",
            )
        val initial = initialRemoteConfigFormState("webdav", options, config)
        val edited = initial.updateFieldValue("url", "http://new.invalid")
        val bundle = Bundle()

        edited.toDraft().writeToBundle(bundle)

        assertFalse(bundle.getStringArrayList("value_values").orEmpty().contains("existing-obscured-pass"))
        val draft = bundle.readRemoteConfigDraft()!!
        assertTrue(draft.credentialReentryFields.isEmpty())

        val restored = initialRemoteConfigFormState("webdav", options, config).restoreDraft(draft)
        assertEquals("http://new.invalid", restored.values["url"])
        assertEquals("existing-obscured-pass", restored.values["pass"])
        assertTrue(restored.credentialReentryFields.isEmpty())
        val prepared = restored.prepareSubmission()
        assertTrue(prepared.command != null)
        assertEquals(RemoteConfigOperation.UPDATE, prepared.command!!.operation)
    }

    @Test
    fun editProcessDeathBundleRoundTripRequiresReentryForEditedSecret() {
        val passOption =
            ProviderOption().apply {
                name = "pass"
                isPassword = true
                required = true
            }
        val options = listOf(passOption)
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "type" to "webdav",
                "pass" to "existing-obscured-pass",
            )
        val initial = initialRemoteConfigFormState("webdav", options, config)
        val edited = initial.updateFieldValue("pass", "new-clear-secret")
        val bundle = Bundle()

        edited.toDraft().writeToBundle(bundle)

        assertFalse(bundle.getStringArrayList("value_values").orEmpty().contains("new-clear-secret"))
        assertFalse(bundle.getStringArrayList("value_values").orEmpty().contains("existing-obscured-pass"))
        val restored =
            initialRemoteConfigFormState(
                "webdav",
                options,
                config,
            ).restoreDraft(bundle.readRemoteConfigDraft()!!)
        assertNull(restored.values["pass"])
        assertEquals(setOf("pass"), restored.credentialReentryFields)
        assertNull(restored.prepareSubmission().command)

        val reentered = restored.updateFieldValue("pass", "reentered-secret")
        val prepared = reentered.prepareSubmission()
        assertTrue(prepared.command != null)
        assertEquals(RemoteConfigOperation.UPDATE, prepared.command!!.operation)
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
