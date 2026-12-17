@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import android.os.Bundle
import ca.pkay.rcloneexplorer.Rclone.Companion.RCLONE_CONFIG_NAME_KEY
import ca.pkay.rcloneexplorer.rclone.ProviderOption
import kotlinx.coroutines.runBlocking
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
                providerTitle = "drive",
                options = listOf(passOption),
                values =
                    linkedMapOf(
                        "pass" to "typed-secret",
                        "token" to "managed-oauth-token",
                        "url" to "http://example.invalid",
                    ),
                remoteName = "backup",
                isEdit = true,
                nameLocked = true,
                useOauth = true,
            )
        val bundle = Bundle()

        val draft = state.toDraft()
        draft.writeToBundle(bundle)

        val serializedValues = bundle.getStringArrayList("value_values").orEmpty()
        assertFalse(serializedValues.contains("typed-secret"))
        assertFalse(serializedValues.contains("managed-oauth-token"))
        bundle.assertOmitsStrings("typed-secret", "managed-oauth-token")
        assertFalse(draft.credentialReentryFields.contains("token"))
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
    fun editProcessDeathBundleRoundTripRequiresReentryForUnchangedSecret() {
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

        bundle.assertOmitsStrings("existing-obscured-pass", "http://old.invalid")
        val draft = bundle.readRemoteConfigDraft()!!
        assertEquals(setOf("pass"), draft.credentialReentryFields)

        val restored = initialRemoteConfigFormState("webdav", options, config).restoreDraft(draft)
        assertEquals("http://new.invalid", restored.values["url"])
        assertNull(restored.values["pass"])
        assertEquals(setOf("pass"), restored.credentialReentryFields)
        assertTrue(restored.missingRequiredFields.contains("pass"))
        val blocked = restored.prepareSubmission()
        assertNull(blocked.command)
        assertEquals(setOf("pass"), blocked.missingRequiredFields)

        val reentered = restored.updateFieldValue("pass", "reentered-secret")
        assertTrue(reentered.missingRequiredFields.isEmpty())
        val prepared = reentered.prepareSubmission()
        assertTrue(prepared.command != null)
        assertEquals(RemoteConfigOperation.UPDATE, prepared.command!!.operation)
        val optionsList = prepared.command!!.options
        assertEquals("reentered-secret", optionsList[optionsList.indexOf("pass") + 1])
    }

    @Test
    fun draftBundleRoundTripPreservesMissingRequiredFields() {
        val draft =
            RemoteConfigFormDraft(
                remoteName = "",
                values = emptyMap(),
                query = "",
                showAdvanced = false,
                sizeSuffixInputs = emptyMap(),
                missingRequiredFields = setOf("rclone_remote_name", "url", "pass"),
            )
        val bundle = Bundle()

        draft.writeToBundle(bundle)

        assertEquals(draft, bundle.readRemoteConfigDraft())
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
    fun fragmentArgumentsRestoreEditModeAcrossRecreationWithoutSecrets() {
        val optionMap: HashMap<String, String> =
            linkedMapOf(
                "rclone_remote_name" to "backup",
                "type" to "webdav",
                "url" to "http://example.invalid",
                "client_secret" to "existing-client-secret",
                "pass" to "existing-obscured-pass",
                "token" to "managed-oauth-token",
            )
        val original = DynamicRemoteConfigFragment("webdav", optionMap)
        val originalArguments = original.requireArguments()

        originalArguments.assertOmitsStrings(
            "existing-obscured-pass",
            "existing-client-secret",
            "managed-oauth-token",
        )
        assertFalse(originalArguments.containsKey("option_values"))
        assertFalse(originalArguments.containsKey("option_keys"))
        assertEquals("backup", originalArguments.getString("edit_remote_name"))
        assertTrue(originalArguments.getBoolean("edit_mode"))

        val recreated = DynamicRemoteConfigFragment()
        recreated.arguments = Bundle(originalArguments)

        assertTrue(recreated.isEditConfig())
        assertFalse(DynamicRemoteConfigFragment("webdav").isEditConfig())
    }

    @Test
    fun recreatedEditFragmentWithSavedDraftRestoresWithoutReloadingConfig() =
        runBlocking {
            val urlOption =
                ProviderOption().apply {
                    name = "url"
                    type = "string"
                    required = true
                }
            val passOption =
                ProviderOption().apply {
                    name = "pass"
                    type = "string"
                    isPassword = true
                    required = true
                }
            val options = listOf(urlOption, passOption)
            val config: HashMap<String, String> =
                linkedMapOf(
                    RCLONE_CONFIG_NAME_KEY to "backup",
                    "type" to "webdav",
                    "url" to "http://old.invalid",
                    "pass" to "existing-obscured-pass",
                    "token" to "managed-token",
                )
            val draft =
                initialRemoteConfigFormState("webdav", options, config)
                    .updateFieldValue("url", "http://new.invalid")
                    .toDraft()

            val plan =
                planRemoteConfigLoad(
                    providerTitle = "webdav",
                    options = options,
                    context =
                        RemoteConfigLoadContext(
                            isEdit = true,
                            editRemoteName = "backup",
                            inMemoryOptionMap = null,
                            savedDraft = draft,
                        ),
                )

            assertTrue(plan is RemoteConfigLoadPlan.Ready)
            var loaderCalls = 0
            val restored =
                resolveRemoteConfigLoadPlan(plan) {
                    loaderCalls++
                    error("config reload must not run when a draft exists")
                }

            assertEquals(0, loaderCalls)
            assertTrue(restored.isEdit)
            assertTrue(restored.nameLocked)
            assertEquals("backup", restored.remoteName)
            assertEquals("http://new.invalid", restored.values["url"])
            assertNull(restored.values["pass"])
            assertNull(restored.values["token"])
            assertEquals(setOf("pass"), restored.credentialReentryFields)
            assertEquals(setOf("pass"), restored.missingRequiredFields)
            assertNull(restored.prepareSubmission().command)
        }

    private fun formOption(
        name: String,
        configure: ProviderOption.() -> Unit = {},
    ): ProviderOption =
        ProviderOption().apply {
            this.name = name
            type = "string"
            configure()
        }

    private fun managedSearchOptions(): List<ProviderOption> =
        listOf(
            formOption("url") { required = true },
            formOption("scope"),
            formOption("pass") {
                isPassword = true
                advanced = true
            },
        )

    private fun managedSearchDraft(
        options: List<ProviderOption>,
        managedToken: String,
        managedClientSecret: String,
    ): RemoteConfigFormDraft {
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "type" to "drive",
                "url" to "http://old.invalid",
                "scope" to "drive",
                "pass" to "existing-obscured-pass",
                "token" to managedToken,
                "client_secret" to managedClientSecret,
            )
        return initialRemoteConfigFormState("drive", options, config)
            .updateFieldValue("url", "http://new.invalid")
            .updateQuery("url")
            .toDraft()
    }

    private fun assertManagedSecretsAbsent(
        values: Collection<String>,
        managedToken: String,
        managedClientSecret: String,
    ) {
        assertFalse(values.any { it.contains(managedToken) || it.contains(managedClientSecret) })
        assertFalse(values.contains("token"))
        assertFalse(values.contains("client_secret"))
    }

    private fun assertManagedSearchRestored(
        restored: RemoteConfigFormState,
        managedToken: String,
        managedClientSecret: String,
    ) {
        assertEquals("url", restored.query)
        assertFalse(restored.showAdvanced)
        assertEquals("http://new.invalid", restored.values["url"])
        assertNull(restored.values["token"])
        assertNull(restored.values["client_secret"])
        assertManagedSecretsAbsent(restored.values.values, managedToken, managedClientSecret)
        assertEquals(setOf("pass"), restored.credentialReentryFields)
        assertEquals(setOf("pass"), restored.missingRequiredFields)
        assertEquals(
            listOf("url", "pass"),
            visibleProviderOptions(
                restored.options,
                restored.query,
                restored.showAdvanced,
                restored.revealedFields,
            ).map { it.name },
        )
    }

    @Test
    fun recreatedEditFragmentWithActiveSearchCollapsedAdvancedAndManagedOptionRestoresSafely() =
        runBlocking {
            val managedToken = "managed-token"
            val managedClientSecret = "managed-client-secret"
            val options = managedSearchOptions()
            val draft = managedSearchDraft(options, managedToken, managedClientSecret)
            val bundle = Bundle()

            draft.writeToBundle(bundle)

            bundle.assertOmitsStrings("existing-obscured-pass", managedToken, managedClientSecret)
            assertManagedSecretsAbsent(bundle.allStrings(), managedToken, managedClientSecret)
            val plan =
                planRemoteConfigLoad(
                    providerTitle = "drive",
                    options = options,
                    context =
                        RemoteConfigLoadContext(
                            isEdit = true,
                            editRemoteName = "backup",
                            inMemoryOptionMap = null,
                            savedDraft = bundle.readRemoteConfigDraft()!!,
                        ),
                )
            val restored = resolveRemoteConfigLoadPlan(plan) { error("config reload must not run") }
            assertManagedSearchRestored(restored, managedToken, managedClientSecret)

            val command =
                restored
                    .updateFieldValue("pass", "reentered-secret")
                    .prepareSubmission()
                    .command
            assertTrue(command != null)
            assertEquals(RemoteConfigOperation.UPDATE, command!!.operation)
            assertManagedSecretsAbsent(command.options, managedToken, managedClientSecret)
        }

    @Test
    fun recreatedEditFragmentWithSavedDraftAndInMemoryManagedOptionsRestoresWithoutSecrets() =
        runBlocking {
            val managedToken = "managed-in-memory-token"
            val managedClientSecret = "managed-in-memory-client-secret"
            val options = managedSearchOptions()
            val inMemoryOptionMap: HashMap<String, String> =
                linkedMapOf(
                    RCLONE_CONFIG_NAME_KEY to "backup",
                    "type" to "drive",
                    "url" to "http://old.invalid",
                    "scope" to "drive",
                    "pass" to "existing-obscured-pass",
                    "token" to managedToken,
                    "client_secret" to managedClientSecret,
                )
            val draft = managedSearchDraft(options, managedToken, managedClientSecret)

            val plan =
                planRemoteConfigLoad(
                    providerTitle = "drive",
                    options = options,
                    context =
                        RemoteConfigLoadContext(
                            isEdit = true,
                            editRemoteName = "backup",
                            inMemoryOptionMap = inMemoryOptionMap,
                            savedDraft = draft,
                        ),
                )

            assertTrue(plan is RemoteConfigLoadPlan.Ready)
            val restored = resolveRemoteConfigLoadPlan(plan) { error("config reload must not run") }
            assertTrue(restored.isEdit)
            assertTrue(restored.nameLocked)
            assertEquals("backup", restored.remoteName)
            assertManagedSearchRestored(restored, managedToken, managedClientSecret)
            assertFalse(restored.values.values.any { it.contains("existing-obscured-pass") })

            val command =
                restored
                    .updateFieldValue("pass", "reentered-secret")
                    .prepareSubmission()
                    .command
            assertTrue(command != null)
            assertEquals(RemoteConfigOperation.UPDATE, command!!.operation)
            assertManagedSecretsAbsent(command.options, managedToken, managedClientSecret)
        }

    @Test
    fun recreatedEditFragmentWithoutDraftLoadsConfigAsynchronously() {
        val options =
            listOf(
                ProviderOption().apply {
                    name = "url"
                    type = "string"
                },
            )
        val plan =
            planRemoteConfigLoad(
                providerTitle = "webdav",
                options = options,
                context =
                    RemoteConfigLoadContext(
                        isEdit = true,
                        editRemoteName = "backup",
                        inMemoryOptionMap = null,
                        savedDraft = null,
                    ),
            )

        assertTrue(plan is RemoteConfigLoadPlan.LoadEditConfig)
        plan as RemoteConfigLoadPlan.LoadEditConfig
        assertEquals("backup", plan.remoteName)
        assertEquals("webdav", plan.providerTitle)
    }
}
