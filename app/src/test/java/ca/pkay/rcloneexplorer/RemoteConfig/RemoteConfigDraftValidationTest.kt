@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.Rclone.Companion.RCLONE_CONFIG_NAME_KEY
import ca.pkay.rcloneexplorer.rclone.ProviderOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteConfigDraftValidationTest {
    private fun option(
        name: String,
        configure: ProviderOption.() -> Unit = {},
    ): ProviderOption {
        val option = ProviderOption()
        option.name = name
        option.help = "$name help"
        option.type = "string"
        option.apply(configure)
        return option
    }

    private fun state(
        options: List<ProviderOption> = emptyList(),
        optionMap: HashMap<String, String>? = null,
        providerTitle: String = "local",
    ) = initialRemoteConfigFormState(providerTitle, options, optionMap)

    @Test
    fun filteredAdvancedCredentialStaysVisibleWhileBeingReentered() {
        val options =
            listOf(
                option("url"),
                option("pass") {
                    isPassword = true
                    advanced = true
                },
                option("other") { advanced = true },
            )
        val original =
            state(options)
                .updateRemoteName("backup")
                .updateFieldValue("pass", "discarded")
                .updateQuery("url")
        val restored = state(options).restoreDraft(original.toDraft())

        assertNull(restored.values["pass"])
        assertEquals(listOf("url", "pass"), visibleNames(restored))
        assertNull(restored.prepareSubmission().command)

        val typing = restored.updateFieldValue("pass", "a")
        assertTrue(typing.missingRequiredFields.isEmpty())
        assertEquals(listOf("url", "pass"), visibleNames(typing.updateQuery("url")))
        assertEquals(listOf("url"), visibleNames(typing.updateQuery("ur")))
        assertNotNull(typing.prepareSubmission().command)
    }

    @Test
    fun failedSubmissionRevealsOnlyMissingInputsOutsideCurrentFilter() {
        val options =
            listOf(
                option("path") {
                    required = true
                    advanced = true
                },
                option("other"),
            )
        val form = state(options).updateQuery("none")
        val failed = form.withValidationErrors(form.prepareSubmission().missingRequiredFields)

        assertTrue(visibleNames(form).isEmpty())
        assertEquals(listOf("path"), visibleNames(failed))
        assertTrue(RCLONE_CONFIG_NAME_KEY in failed.revealedFields)
        assertEquals("none", failed.query)
        assertFalse(failed.showAdvanced)
        assertEquals(listOf("path"), visibleNames(state(options).restoreDraft(failed.toDraft())))
    }

    @Test
    fun filterChangesPreserveStillMissingRevealsAndClearResolvedOnes() {
        val options =
            listOf(
                option("path") {
                    required = true
                    advanced = true
                },
                option("url") {
                    required = true
                    advanced = true
                },
                option("other") { advanced = true },
            )
        val form = state(options).updateQuery("none")
        val failed = form.withValidationErrors(form.prepareSubmission().missingRequiredFields)
        val allMissing = setOf(RCLONE_CONFIG_NAME_KEY, "path", "url")
        assertEquals(allMissing, failed.revealedFields)

        val queryChanged = failed.updateQuery("still-none")
        assertEquals(allMissing, queryChanged.missingRequiredFields)
        assertEquals(allMissing, queryChanged.revealedFields)
        assertEquals(listOf("path", "url"), visibleNames(queryChanged))

        val advancedChanged = failed.toggleAdvancedOptions()
        assertTrue(advancedChanged.showAdvanced)
        assertEquals(allMissing, advancedChanged.revealedFields)

        val pathResolved = failed.updateFieldValue("path", "/tmp")
        val expectedRemaining = setOf(RCLONE_CONFIG_NAME_KEY, "url")
        assertEquals(expectedRemaining, pathResolved.missingRequiredFields)
        val pathResolvedQuery = pathResolved.updateQuery("still-none")
        assertEquals(expectedRemaining, pathResolvedQuery.revealedFields)
        assertEquals(listOf("url"), visibleNames(pathResolvedQuery))
        assertEquals(expectedRemaining, pathResolved.toggleAdvancedOptions().revealedFields)
    }

    @Test
    fun filterChangeAfterCredentialRestoreKeepsMissingReentryRevealed() {
        val options =
            listOf(
                option("url"),
                option("pass") {
                    isPassword = true
                    advanced = true
                },
            )
        val original =
            state(options)
                .updateRemoteName("backup")
                .updateFieldValue("pass", "discarded")
                .updateQuery("url")
        val restored = state(options).restoreDraft(original.toDraft())
        assertEquals(setOf("pass"), restored.missingRequiredFields)
        assertEquals(setOf("pass"), restored.revealedFields)

        val queryChanged = restored.updateQuery("still-none")
        assertEquals(setOf("pass"), queryChanged.missingRequiredFields)
        assertEquals(setOf("pass"), queryChanged.revealedFields)
        assertEquals(listOf("pass"), visibleNames(queryChanged))

        val advancedChanged = restored.toggleAdvancedOptions()
        assertEquals(setOf("pass"), advancedChanged.revealedFields)

        val reentered = restored.updateFieldValue("pass", "a")
        assertTrue(reentered.missingRequiredFields.isEmpty())
        assertTrue(reentered.updateQuery("other").revealedFields.isEmpty())
        assertTrue(reentered.toggleAdvancedOptions().revealedFields.isEmpty())
    }

    @Test
    fun inactiveCancellationPreservesDisplayedValidationErrors() {
        val options =
            listOf(
                option("path") {
                    required = true
                    advanced = true
                },
            )
        val base = state(options).updateQuery("none")
        val failed = base.withValidationErrors(base.prepareSubmission().missingRequiredFields)
        val restored = base.restoreDraft(failed.toDraft())

        val cancelledInactive = restored.cancellingSubmission(wasActive = restored.isSubmitting)
        assertEquals(restored.missingRequiredFields, cancelledInactive.missingRequiredFields)
        assertEquals(restored.revealedFields, cancelledInactive.revealedFields)
        assertFalse(cancelledInactive.isSubmitting)
        assertFalse(cancelledInactive.submissionInterrupted)

        val cancelledActive = restored.startingSubmission(useOauth = false).cancellingSubmission(wasActive = true)
        assertTrue(cancelledActive.submissionInterrupted)
        assertFalse(cancelledActive.isSubmitting)
        assertTrue(cancelledActive.missingRequiredFields.isEmpty())
    }

    private fun visibleNames(form: RemoteConfigFormState): List<String> =
        visibleProviderOptions(form.options, form.query, form.showAdvanced, form.revealedFields).map { it.name }

    @Test
    fun createDraftRestoreRequiresCredentialReentryAndBlocksEmptySubmission() {
        val options =
            listOf(
                option("url") { required = true },
                option("pass") {
                    isPassword = true
                    required = true
                },
            )
        val typed =
            state(options, providerTitle = "webdav")
                .updateRemoteName("backup")
                .updateFieldValue("url", "http://example.invalid")
                .updateFieldValue("pass", "typed-secret")

        val draft = typed.toDraft()
        assertEquals(setOf("pass"), draft.credentialReentryFields)
        assertFalse(draft.values.containsKey("pass"))
        assertFalse(draft.values.containsValue("typed-secret"))

        val restored = state(options, providerTitle = "webdav").restoreDraft(draft)
        assertEquals("backup", restored.remoteName)
        assertEquals("http://example.invalid", restored.values["url"])
        assertNull(restored.values["pass"])
        assertEquals(setOf("pass"), restored.credentialReentryFields)
        assertTrue(restored.missingRequiredFields().contains("pass"))

        val blocked = restored.prepareSubmission()
        assertNull(blocked.command)
        assertEquals(setOf("pass"), blocked.missingRequiredFields)

        val reentered = restored.updateFieldValue("pass", "reentered-secret")
        assertTrue(reentered.credentialReentryFields.isEmpty())
        assertTrue(reentered.missingRequiredFields().isEmpty())
        val prepared = reentered.prepareSubmission()
        assertNotNull(prepared.command)
        val optionsList = prepared.command!!.options
        assertEquals("reentered-secret", optionsList[optionsList.indexOf("pass") + 1])
    }

    @Test
    fun createDraftDoesNotRequireReentryForCredentialClearedByUser() {
        val options = listOf(option("pass") { isPassword = true })
        val typedThenCleared =
            state(options, providerTitle = "webdav")
                .updateRemoteName("backup")
                .updateFieldValue("pass", "typed-secret")
                .updateFieldValue("pass", "")
        val draft = typedThenCleared.toDraft()

        assertTrue(draft.credentialReentryFields.isEmpty())
        val restored = state(options, providerTitle = "webdav").restoreDraft(draft)
        assertEquals("", restored.values["pass"])
        assertTrue(restored.credentialReentryFields.isEmpty())
        assertTrue(restored.missingRequiredFields().isEmpty())
        assertNotNull(restored.prepareSubmission().command)
    }

    @Test
    fun optionalCredentialClearedFromCreateDraftStillRequiresReentry() {
        val options = listOf(option("pass") { isPassword = true })
        val typed =
            state(options, providerTitle = "webdav")
                .updateRemoteName("backup")
                .updateFieldValue("pass", "typed-secret")
        val restored = state(options, providerTitle = "webdav").restoreDraft(typed.toDraft())

        assertFalse(options.single().required)
        assertEquals(setOf("pass"), restored.credentialReentryFields)
        assertEquals(setOf("pass"), restored.missingRequiredFields())
        assertNull(restored.prepareSubmission().command)

        val reentered = restored.updateFieldValue("pass", "typed-again")
        assertTrue(reentered.missingRequiredFields().isEmpty())
        assertNotNull(reentered.prepareSubmission().command)
    }

    @Test
    fun validationReportsMissingRemoteNameAndRequiredOptions() {
        val options =
            listOf(
                option("url") { required = true },
                option("token") {
                    isPassword = true
                    required = true
                },
            )
        val empty = state(options, providerTitle = "webdav")
        assertEquals(
            setOf(RCLONE_CONFIG_NAME_KEY, "url", "token"),
            empty.missingRequiredFields(),
        )
        assertNull(empty.prepareSubmission().command)

        val partial =
            empty
                .updateRemoteName("backup")
                .updateFieldValue("url", "http://example.invalid")
        assertEquals(setOf("token"), partial.missingRequiredFields())
        assertNull(partial.prepareSubmission().command)

        val complete = partial.updateFieldValue("token", "token-value")
        assertTrue(complete.missingRequiredFields().isEmpty())
        val prepared = complete.prepareSubmission()
        assertNotNull(prepared.command)
        assertEquals(RemoteConfigOperation.CREATE, prepared.command!!.operation)
        assertEquals(
            listOf("backup", "webdav", "url", "http://example.invalid", "token", "token-value"),
            prepared.command!!.options,
        )
    }

    @Test
    fun editDraftRestoreRequiresReentryForUnchangedAndEditedSecrets() {
        val options =
            listOf(
                option("url") { required = true },
                option("pass") {
                    isPassword = true
                    required = true
                },
            )
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "type" to "webdav",
                "url" to "http://old.invalid",
                "pass" to "existing-obscured-pass",
            )
        val edit = state(options, config, providerTitle = "webdav")

        val editedUrl = edit.updateFieldValue("url", "http://new.invalid")
        val unchangedSecretDraft = editedUrl.toDraft()
        assertFalse(unchangedSecretDraft.values.containsKey("pass"))
        assertEquals(setOf("pass"), unchangedSecretDraft.credentialReentryFields)
        val restoredWithUnchangedSecret =
            state(options, config, providerTitle = "webdav").restoreDraft(unchangedSecretDraft)
        assertEquals("http://new.invalid", restoredWithUnchangedSecret.values["url"])
        assertNull(restoredWithUnchangedSecret.values["pass"])
        assertEquals(setOf("pass"), restoredWithUnchangedSecret.credentialReentryFields)
        assertEquals(setOf("pass"), restoredWithUnchangedSecret.missingRequiredFields)
        assertNull(restoredWithUnchangedSecret.prepareSubmission().command)

        val reenteredUnchangedSecret =
            restoredWithUnchangedSecret.updateFieldValue("pass", "reentered-obscured-pass")
        assertTrue(reenteredUnchangedSecret.missingRequiredFields.isEmpty())
        val prepared = reenteredUnchangedSecret.prepareSubmission()
        assertNotNull(prepared.command)
        val optionsList = prepared.command!!.options
        assertEquals(RemoteConfigOperation.UPDATE, prepared.command!!.operation)
        assertEquals("reentered-obscured-pass", optionsList[optionsList.indexOf("pass") + 1])

        val editedSecret = edit.updateFieldValue("pass", "new-clear-secret")
        val editedDraft = editedSecret.toDraft()
        assertFalse(editedDraft.values.containsKey("pass"))
        assertEquals(setOf("pass"), editedDraft.credentialReentryFields)
        val restoredWithClearedSecret =
            state(options, config, providerTitle = "webdav").restoreDraft(editedDraft)
        assertNull(restoredWithClearedSecret.values["pass"])
        assertEquals(setOf("pass"), restoredWithClearedSecret.credentialReentryFields)
        assertEquals(setOf("pass"), restoredWithClearedSecret.missingRequiredFields)
        assertNull(restoredWithClearedSecret.prepareSubmission().command)

        val reenteredSecret = restoredWithClearedSecret.updateFieldValue("pass", "reentered-clear-secret")
        assertTrue(reenteredSecret.missingRequiredFields.isEmpty())
        val reenteredCommand = reenteredSecret.prepareSubmission().command
        assertNotNull(reenteredCommand)
        val reenteredOptions = reenteredCommand!!.options
        assertEquals("reentered-clear-secret", reenteredOptions[reenteredOptions.indexOf("pass") + 1])
    }

    @Test
    fun failedValidationErrorsSurviveRestoreAndOnlyClearWhenFieldsBecomeValid() {
        val options =
            listOf(
                option("url") { required = true },
                option("pass") {
                    isPassword = true
                    required = true
                },
            )
        val invalid = state(options, providerTitle = "webdav")
        val failed = invalid.withValidationErrors(invalid.prepareSubmission().missingRequiredFields)
        assertEquals(setOf(RCLONE_CONFIG_NAME_KEY, "url", "pass"), failed.missingRequiredFields)

        val restored = invalid.restoreDraft(failed.toDraft())
        assertEquals(setOf(RCLONE_CONFIG_NAME_KEY, "url", "pass"), restored.missingRequiredFields)

        val blankName = restored.updateRemoteName("")
        assertEquals(setOf(RCLONE_CONFIG_NAME_KEY, "url", "pass"), blankName.missingRequiredFields)
        val named = restored.updateRemoteName("backup")
        assertEquals(setOf("url", "pass"), named.missingRequiredFields)
        val blankUrl = named.updateFieldValue("url", "")
        assertEquals(setOf("url", "pass"), blankUrl.missingRequiredFields)
        val validUrl = blankUrl.updateFieldValue("url", "http://example.invalid")
        assertEquals(setOf("pass"), validUrl.missingRequiredFields)
        val whitespaceSecret = validUrl.updateFieldValue("pass", "   ")
        assertEquals(setOf("pass"), whitespaceSecret.missingRequiredFields)
        val complete = whitespaceSecret.updateFieldValue("pass", "secret")
        assertTrue(complete.missingRequiredFields.isEmpty())
    }

    @Test
    fun restoredCredentialFieldShowsRequiredErrorUntilNonBlankReentry() {
        val optionalPass = option("pass") { isPassword = true }
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "type" to "webdav",
                "pass" to "existing-obscured-pass",
            )
        val restored =
            state(listOf(optionalPass), config, providerTitle = "webdav")
                .restoreDraft(state(listOf(optionalPass), config, providerTitle = "webdav").toDraft())

        assertEquals(setOf("pass"), restored.credentialReentryFields)
        assertEquals(setOf("pass"), restored.missingRequiredFields)
        assertEquals(setOf("pass"), restored.missingRequiredFields())

        val blank = restored.updateFieldValue("pass", "")
        assertEquals(setOf("pass"), blank.credentialReentryFields)
        assertEquals(setOf("pass"), blank.missingRequiredFields)
        assertNull(blank.prepareSubmission().command)

        val whitespace = restored.updateFieldValue("pass", "   ")
        assertEquals(setOf("pass"), whitespace.credentialReentryFields)
        assertEquals(setOf("pass"), whitespace.missingRequiredFields)
        assertNull(whitespace.prepareSubmission().command)

        val reentered = whitespace.updateFieldValue("pass", "new-secret")
        assertTrue(reentered.credentialReentryFields.isEmpty())
        assertTrue(reentered.missingRequiredFields.isEmpty())
        assertNotNull(reentered.prepareSubmission().command)
    }

    @Test
    fun sensitiveCredentialPatternCoversAlternateSecretNames() {
        val state = state(emptyList(), providerTitle = "webdav")

        assertTrue(state.isSensitiveOptionKey("pass"))
        assertTrue(state.isSensitiveOptionKey("password"))
        assertTrue(state.isSensitiveOptionKey("hashed_password"))
        assertTrue(state.isSensitiveOptionKey("passwd"))
        assertTrue(state.isSensitiveOptionKey("client_secret"))
        assertTrue(state.isSensitiveOptionKey("service_credentials"))
        assertTrue(state.isSensitiveOptionKey("api_key"))
        assertTrue(state.isSensitiveOptionKey("private_key"))
        assertTrue(state.isSensitiveOptionKey("key"))
        assertTrue(state.isSensitiveOptionKey("apikey"))
        assertTrue(state.isSensitiveOptionKey("key_pem"))
        assertTrue(state.isSensitiveOptionKey("auth_key"))
        assertTrue(state.isSensitiveOptionKey("ssh_passphrase"))
        assertTrue(state.isSensitiveOptionKey("refresh_token"))
        assertFalse(state.isSensitiveOptionKey("url"))
        assertFalse(state.isSensitiveOptionKey("user"))
    }

    @Test
    fun restoringEditDraftNeverReloadsUntrackedSecretFromCurrentConfig() {
        val options =
            listOf(
                option("url") { required = true },
                option("pass") { isPassword = true },
            )
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "type" to "webdav",
                "url" to "http://old.invalid",
                "pass" to "existing-obscured-pass",
            )
        val draft =
            RemoteConfigFormDraft(
                remoteName = "backup",
                values =
                    linkedMapOf(
                        RCLONE_CONFIG_NAME_KEY to "backup",
                        "url" to "http://new.invalid",
                    ),
                query = "",
                showAdvanced = false,
                sizeSuffixInputs = emptyMap(),
            )

        val restored = state(options, config, providerTitle = "webdav").restoreDraft(draft)

        assertEquals("http://new.invalid", restored.values["url"])
        assertNull(restored.values["pass"])
        assertEquals(setOf("pass"), restored.credentialReentryFields)
        assertEquals(setOf("pass"), restored.missingRequiredFields)
        assertNull(restored.prepareSubmission().command)
    }

    @Test
    fun editDraftRestorePreservesExplicitlyClearedOptionalSecretAndBlocksClearedRequiredSecret() {
        val optionalPass = option("pass") { isPassword = true }
        val optionalConfig: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "type" to "webdav",
                "pass" to "existing-obscured-pass",
            )
        val clearedOptional =
            state(listOf(optionalPass), optionalConfig, providerTitle = "webdav")
                .updateFieldValue("pass", "")
        val optionalDraft = clearedOptional.toDraft()
        assertTrue(optionalDraft.credentialReentryFields.isEmpty())
        assertTrue(optionalDraft.discardedSecretFields.contains("pass"))

        val restoredOptional =
            state(listOf(optionalPass), optionalConfig, providerTitle = "webdav").restoreDraft(optionalDraft)
        assertEquals("", restoredOptional.values["pass"])
        assertTrue(restoredOptional.credentialReentryFields.isEmpty())
        assertTrue(restoredOptional.missingRequiredFields().isEmpty())
        val optionalCommand = restoredOptional.prepareSubmission().command
        assertNotNull(optionalCommand)
        val optionalOptions = optionalCommand!!.options
        assertEquals("", optionalOptions[optionalOptions.indexOf("pass") + 1])

        val requiredPass =
            option("pass") {
                isPassword = true
                required = true
            }
        val clearedRequired =
            state(listOf(requiredPass), optionalConfig, providerTitle = "webdav")
                .updateFieldValue("pass", "")
        val requiredDraft = clearedRequired.toDraft()
        assertTrue(requiredDraft.credentialReentryFields.isEmpty())
        val restoredRequired =
            state(listOf(requiredPass), optionalConfig, providerTitle = "webdav").restoreDraft(requiredDraft)
        assertEquals("", restoredRequired.values["pass"])
        assertEquals(setOf("pass"), restoredRequired.missingRequiredFields())
        assertNull(restoredRequired.prepareSubmission().command)
    }

    @Test
    fun restoredUnsubmittedBlankFormDoesNotShowValidationErrorsUntilSave() {
        val options =
            listOf(
                option("url") { required = true },
                option("pass") {
                    isPassword = true
                    required = true
                },
            )
        val blank = state(options, providerTitle = "webdav")
        assertTrue(blank.missingRequiredFields.isEmpty())

        val restored = blank.restoreDraft(blank.toDraft())

        assertTrue(restored.missingRequiredFields.isEmpty())
        assertEquals(setOf(RCLONE_CONFIG_NAME_KEY, "url", "pass"), restored.prepareSubmission().missingRequiredFields)
        val failed = restored.withValidationErrors(restored.prepareSubmission().missingRequiredFields)
        assertEquals(
            setOf(RCLONE_CONFIG_NAME_KEY, "url", "pass"),
            failed.restoreDraft(failed.toDraft()).missingRequiredFields,
        )
    }

    @Test
    fun oauthEditDraftExcludesManagedTokenFromReentryAndSaveGating() {
        val options =
            listOf(
                option("scope") {
                    required = true
                    default = "drive"
                },
                option("client_id"),
            )
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "oauth-backup",
                "type" to "drive",
                "scope" to "drive",
                "client_id" to "client-id",
                "token" to """{"access_token":"managed-access","refresh_token":"managed-refresh"}""",
            )
        val edit = state(options, config, providerTitle = "drive")
        val draft = edit.updateFieldValue("scope", "drive.readonly").toDraft()

        assertFalse(draft.values.containsKey("token"))
        assertFalse(draft.values.containsValue(config["token"]))
        assertFalse(draft.credentialReentryFields.contains("token"))
        assertTrue(draft.discardedSecretFields.none { it == "token" })

        val editBase: HashMap<String, String> =
            linkedMapOf(RCLONE_CONFIG_NAME_KEY to "oauth-backup")
        val restored = state(options, editBase, providerTitle = "drive").restoreDraft(draft)
        assertTrue(restored.isEdit)
        assertTrue(restored.nameLocked)
        assertEquals("drive.readonly", restored.values["scope"])
        assertEquals("client-id", restored.values["client_id"])
        assertNull(restored.values["token"])
        assertTrue(restored.credentialReentryFields.isEmpty())
        assertTrue(restored.missingRequiredFields.isEmpty())

        val prepared = restored.prepareSubmission()
        assertNotNull(prepared.command)
        assertEquals(RemoteConfigOperation.UPDATE, prepared.command!!.operation)
        val optionsList = prepared.command!!.options
        assertEquals("false", optionsList[optionsList.indexOf("config_refresh_token") + 1])
        assertEquals("drive.readonly", optionsList[optionsList.indexOf("scope") + 1])
        assertEquals("client-id", optionsList[optionsList.indexOf("client_id") + 1])
        assertFalse(optionsList.contains("token"))
        assertFalse(optionsList.any { it.contains("managed-access") || it.contains("managed-refresh") })
    }

    @Test
    fun oauthEditDraftStillRequiresReentryForEditableSensitiveOption() {
        val options =
            listOf(
                option("scope") { required = true },
                option("client_secret") {
                    isPassword = true
                    required = true
                },
            )
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "oauth-backup",
                "type" to "drive",
                "scope" to "drive",
                "client_secret" to "existing-client-secret",
                "token" to "managed-token",
            )
        val draft = state(options, config, providerTitle = "drive").toDraft()

        assertEquals(setOf("client_secret"), draft.credentialReentryFields)
        assertFalse(draft.credentialReentryFields.contains("token"))
        val editBase: HashMap<String, String> =
            linkedMapOf(RCLONE_CONFIG_NAME_KEY to "oauth-backup")
        val restored = state(options, editBase, providerTitle = "drive").restoreDraft(draft)
        assertTrue(restored.isEdit)
        assertTrue(restored.nameLocked)
        assertEquals(setOf("client_secret"), restored.missingRequiredFields)
        assertNull(restored.values["token"])
        assertNull(restored.prepareSubmission().command)

        val reentered = restored.updateFieldValue("client_secret", "new-client-secret")
        val command = reentered.prepareSubmission().command
        assertNotNull(command)
        val optionsList = command!!.options
        assertEquals("new-client-secret", optionsList[optionsList.indexOf("client_secret") + 1])
        assertEquals("false", optionsList[optionsList.indexOf("config_refresh_token") + 1])
        assertFalse(optionsList.contains("token"))
    }
}
