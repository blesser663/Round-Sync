package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.Rclone.Companion.RCLONE_CONFIG_NAME_KEY
import ca.pkay.rcloneexplorer.rclone.OptionExampleItem
import ca.pkay.rcloneexplorer.rclone.ProviderOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteConfigFormModelTest {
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

    private fun ProviderOption.setExamples(vararg values: String) {
        examples.addAll(values.map { OptionExampleItem(it, "", "") })
    }

    private fun state(
        options: List<ProviderOption> = emptyList(),
        optionMap: HashMap<String, String>? = null,
        providerTitle: String = "local",
    ) = initialRemoteConfigFormState(providerTitle, options, optionMap)

    @Test
    fun mapsProviderOptionTypesToFormControls() {
        assertEquals(
            ProviderOptionFieldKind.PASSWORD,
            providerOptionFieldKind(option("pass") { isPassword = true }),
        )
        assertEquals(
            ProviderOptionFieldKind.DROPDOWN,
            providerOptionFieldKind(option("scope") { setExamples("drive", "photos") }),
        )
        assertEquals(
            ProviderOptionFieldKind.TEXT,
            providerOptionFieldKind(option("name")),
        )
        assertEquals(
            ProviderOptionFieldKind.BOOLEAN,
            providerOptionFieldKind(option("fast_list") { type = "bool" }),
        )
        assertEquals(
            ProviderOptionFieldKind.INTEGER,
            providerOptionFieldKind(option("chunk_size") { type = "int" }),
        )
        assertEquals(
            ProviderOptionFieldKind.SIZE_SUFFIX,
            providerOptionFieldKind(option("bwlimit") { type = "SizeSuffix" }),
        )
        listOf("CommaSepList", "Duration", "MultiEncoder", "unknown").forEach { type ->
            assertEquals(
                ProviderOptionFieldKind.TEXT,
                providerOptionFieldKind(option("generic") { this.type = type }),
            )
        }
    }

    @Test
    fun detectsOauthProviders() {
        listOf("box", "dropbox", "pcloud", "yandex", "drive", "google photos", "onedrive").forEach {
            assertTrue("$it should use OAuth", isOauthProvider(it))
        }
        listOf("local", "s3", "webdav", null).forEach {
            assertFalse("$it should not use OAuth", isOauthProvider(it))
        }
    }

    @Test
    fun parsesSizeSuffixAndKeepsSuffixCase() {
        assertEquals(SizeSuffixParts("10", "M"), parseSizeSuffix("10M"))
        assertEquals(SizeSuffixParts("1024", "k"), parseSizeSuffix("1024k"))
        assertEquals(SizeSuffixParts("", "P"), parseSizeSuffix("P"))
        assertEquals(SizeSuffixParts("", ""), parseSizeSuffix(""))
        assertEquals(SizeSuffixParts("", ""), parseSizeSuffix("10"))
        assertEquals(SizeSuffixParts("", ""), parseSizeSuffix("12.5M"))
        assertEquals(listOf("P", "T", "G", "M", "K", "B"), SIZE_SUFFIX_OPTIONS)
    }

    @Test
    fun visibleOptionsRespectAdvancedSearchAndProviderOrder() {
        val options =
            listOf(
                option("z_first") { help = "First option" },
                option("a_advanced") {
                    advanced = true
                    help = "Advanced match"
                },
                option("m_second") { help = "Second OPTION" },
            )

        assertEquals(
            listOf("z_first", "m_second"),
            visibleProviderOptions(options, "", showAdvanced = false).map { it.name },
        )
        assertEquals(
            listOf("z_first", "a_advanced", "m_second"),
            visibleProviderOptions(options, "", showAdvanced = true).map { it.name },
        )
        assertEquals(
            listOf("m_second"),
            visibleProviderOptions(options, "second", showAdvanced = false).map { it.name },
        )
        assertEquals(
            listOf("a_advanced"),
            visibleProviderOptions(options, "advanced", showAdvanced = true).map { it.name },
        )
        assertEquals(
            emptyList<String>(),
            visibleProviderOptions(options, "advanced", showAdvanced = false).map { it.name },
        )
    }

    @Test
    fun remoteNameFieldVisibilityMatchesTitleLabel() {
        assertTrue(isRemoteNameFieldVisible("", "Remote name"))
        assertTrue(isRemoteNameFieldVisible("   ", "Remote name"))
        assertTrue(isRemoteNameFieldVisible("remote", "Remote name"))
        assertTrue(isRemoteNameFieldVisible("NAME", "Remote name"))
        assertFalse(isRemoteNameFieldVisible("bucket", "Remote name"))
    }

    @Test
    fun createStateStartsEmptyAndUnlocked() {
        val sizeOption = option("bwlimit") { type = "SizeSuffix" }
        val form = state(listOf(sizeOption))

        assertFalse(form.isEdit)
        assertFalse(form.nameLocked)
        assertFalse(form.useOauth)
        assertEquals("", form.remoteName)
        assertTrue(form.values.isEmpty())
        assertEquals(SizeSuffixParts("", ""), form.sizeSuffixParts("bwlimit"))
    }

    @Test
    fun editStateCopiesConfigLocksNameAndRestoresSizeSuffix() {
        val options =
            listOf(
                option("name"),
                option("bwlimit") { type = "SizeSuffix" },
                option("scope") {
                    default = "drive"
                    setExamples("drive", "photos")
                },
            )
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "name" to "old-name",
                "bwlimit" to "10M",
                "scope" to "photos",
            )

        val form = state(options, config, providerTitle = "drive")

        assertTrue(form.isEdit)
        assertTrue(form.nameLocked)
        assertTrue(form.useOauth)
        assertEquals("backup", form.remoteName)
        assertEquals(SizeSuffixParts("10", "M"), form.sizeSuffixParts("bwlimit"))
        assertEquals("photos", form.textValue(options[2]))
        assertEquals("old-name", form.textValue(options[0]))
    }

    @Test
    fun textAndBooleanValuesPreferStoredValuesOverDefaults() {
        val text = option("name") { default = "default" }
        val checkbox =
            option("fast_list") {
                type = "bool"
                default = "true"
            }
        val initial = state(listOf(text, checkbox))

        assertEquals("default", initial.textValue(text))
        assertTrue(initial.booleanValue(checkbox))

        val edited =
            initial
                .updateFieldValue("name", "")
                .updateFieldValue("fast_list", "false")
        assertEquals("", edited.textValue(text))
        assertFalse(edited.booleanValue(checkbox))
    }

    @Test
    fun updatingValuesKeepsStateImmutable() {
        val initial = state()
        val updated = initial.updateFieldValue("scope", "drive.file")

        assertTrue(initial.values.isEmpty())
        assertEquals("drive.file", updated.values["scope"])
        assertEquals(updated.values, updated.updateFieldValue("scope", "drive.file").values)
    }

    @Test
    fun sizeSuffixUpdatesUseCurrentNumberAndSuffix() {
        val initial = state().updateSizeSuffixNumber("bwlimit", "10")
        assertEquals("10", initial.values["bwlimit"])
        assertEquals(SizeSuffixParts("10", ""), initial.sizeSuffixParts("bwlimit"))

        val withSuffix = initial.updateSizeSuffixSuffix("bwlimit", "M")
        assertEquals("10M", withSuffix.values["bwlimit"])
        assertEquals(SizeSuffixParts("10", "M"), withSuffix.sizeSuffixParts("bwlimit"))

        val editedNumber = withSuffix.updateSizeSuffixNumber("bwlimit", "20")
        assertEquals("20M", editedNumber.values["bwlimit"])
        assertEquals(SizeSuffixParts("20", "M"), editedNumber.sizeSuffixParts("bwlimit"))
        assertEquals("10M", withSuffix.values["bwlimit"])
    }

    @Test
    fun queryAndAdvancedToggleOnlyChangeViewState() {
        val initial = state(listOf(option("scope")))
        val filtered = initial.updateQuery("scope")
        assertEquals("scope", filtered.query)
        assertTrue(filtered.toggleAdvancedOptions().showAdvanced)
        assertFalse(filtered.showAdvanced)
        assertTrue(filtered.values.isEmpty())
    }

    @Test
    fun buildsCreateOptionsWithOnlyEnteredValues() {
        val form =
            state(providerTitle = "drive")
                .updateRemoteName("backup")
                .updateFieldValue("fast_list", "true")
                .updateFieldValue("scope", "drive.file")

        assertEquals(
            listOf("backup", "drive", "fast_list", "true", "scope", "drive.file"),
            buildConfigOptions(form),
        )
    }

    @Test
    fun buildsEditOauthUpdateOptionsWithRefreshTokenReset() {
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "type" to "drive",
                "client_id" to "id",
            )
        val form = state(optionMap = config, providerTitle = "drive")
        val command = buildConfigCommand(form)

        assertEquals(RemoteConfigOperation.UPDATE, command.operation)
        assertEquals(
            listOf(
                "backup",
                "config_refresh_token",
                "false",
                "client_id",
                "id",
            ),
            command.options,
        )
        assertEquals(command.options, buildConfigOptions(form))
    }

    @Test
    fun buildsEditNonOauthUpdateOptionsWithoutProviderTypeOrInternalKeys() {
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "type" to "webdav",
                "host" to "example.com",
            )
        val form = state(optionMap = config, providerTitle = "webdav")
        val command = buildConfigCommand(form)

        assertEquals(RemoteConfigOperation.UPDATE, command.operation)
        assertEquals(
            listOf(
                "backup",
                "host",
                "example.com",
            ),
            command.options,
        )
    }

    @Test
    fun buildsUpdateReplacingExistingValueOnceAndAddingNewOption() {
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "type" to "webdav",
                "host" to "old.example",
                "pass" to "old-obscured",
            )
        val form =
            state(optionMap = config, providerTitle = "webdav")
                .updateFieldValue("host", "new.example")
                .updateFieldValue("bearer_token", "dummy-token")
        val command = buildConfigCommand(form)

        assertEquals(RemoteConfigOperation.UPDATE, command.operation)
        assertEquals(
            listOf(
                "backup",
                "host",
                "new.example",
                "pass",
                "old-obscured",
                "bearer_token",
                "dummy-token",
            ),
            command.options,
        )
    }

    @Test
    fun draftRoundTripPreservesEditsAndSubmissionFailureClearsTransientState() {
        val sizeOption = option("bwlimit") { type = "SizeSuffix" }
        val options = listOf(sizeOption, option("scope"))
        val edited =
            state(options, providerTitle = "drive")
                .updateRemoteName("draft-remote")
                .updateFieldValue("scope", "drive.file")
                .updateSizeSuffixNumber("bwlimit", "10")
                .updateQuery("scope")
                .toggleAdvancedOptions()
        val submitting = edited.startingSubmission(useOauth = true)

        assertTrue(submitting.isSubmitting)
        assertTrue(submitting.authInProgress)

        val restored = state(options, providerTitle = "drive").restoreDraft(submitting.toDraft())
        assertEquals("draft-remote", restored.remoteName)
        assertTrue(restored.submissionInterrupted)
        assertEquals("drive.file", restored.values["scope"])
        assertEquals("10", restored.values["bwlimit"])
        assertEquals(SizeSuffixParts("10", ""), restored.sizeSuffixParts("bwlimit"))
        assertEquals("scope", restored.query)
        assertTrue(restored.showAdvanced)
        assertFalse(restored.isSubmitting)
        assertFalse(restored.authInProgress)

        val failed = submitting.finishingSubmission()
        assertFalse(failed.isSubmitting)
        assertFalse(failed.authInProgress)
        assertFalse(failed.submissionInterrupted)
        assertEquals("draft-remote", failed.remoteName)
        assertEquals("drive.file", failed.values["scope"])
        assertEquals("10", failed.values["bwlimit"])
    }

    @Test
    fun restoredInterruptedSubmissionSurfacesMarkerUntilRetryStarts() {
        val options = listOf(option("url"))
        val initial =
            state(
                options,
                providerTitle = "webdav",
            ).updateRemoteName("backup").updateFieldValue("url", "http://example.invalid")
        val active = initial.startingSubmission(useOauth = false)

        val restored = state(options, providerTitle = "webdav").restoreDraft(active.toDraft())

        assertTrue(active.isSubmitting)
        assertTrue(restored.submissionInterrupted)
        assertFalse(restored.isSubmitting)
        assertFalse(restored.authInProgress)
        assertEquals("backup", restored.remoteName)
        assertEquals("http://example.invalid", restored.values["url"])

        val retried = restored.startingSubmission(useOauth = true)
        assertFalse(retried.submissionInterrupted)
        assertTrue(retried.isSubmitting)
        assertTrue(retried.authInProgress)

        val interruptedAgain = retried.toDraft()
        assertTrue(interruptedAgain.submissionInterrupted)
    }

    @Test
    fun restoredInterruptionMarkerIsRetainedWithEmptyFilteredOptionsUntilRetry() {
        val options = listOf(option("url"))
        val active =
            state(options, providerTitle = "webdav")
                .updateRemoteName("backup")
                .updateFieldValue("url", "http://example.invalid")
                .updateQuery("no-matching-option")
                .startingSubmission(useOauth = false)
        val restored = state(options, providerTitle = "webdav").restoreDraft(active.toDraft())

        assertTrue(restored.submissionInterrupted)
        assertTrue(visibleProviderOptions(restored.options, restored.query, restored.showAdvanced).isEmpty())
        assertFalse(isRemoteNameFieldVisible(restored.query, "Remote name"))

        val retried = restored.startingSubmission(useOauth = false)
        assertFalse(retried.submissionInterrupted)
    }

    @Test
    fun cancellingRestoredInactiveSubmissionPreservesInterruptionMarkerUntilRetry() {
        val options = listOf(option("url"))
        val active =
            state(options, providerTitle = "webdav")
                .updateRemoteName("backup")
                .updateFieldValue("url", "http://example.invalid")
                .startingSubmission(useOauth = true)
        val restored = state(options, providerTitle = "webdav").restoreDraft(active.toDraft())

        val destroyedWhileInactive = restored.cancellingSubmission(wasActive = restored.isSubmitting)
        assertTrue(destroyedWhileInactive.submissionInterrupted)
        assertFalse(destroyedWhileInactive.isSubmitting)
        assertFalse(destroyedWhileInactive.authInProgress)

        val retried = destroyedWhileInactive.startingSubmission(useOauth = false)
        assertFalse(retried.submissionInterrupted)
        assertTrue(retried.isSubmitting)

        val cancelledWhileActive = active.cancellingSubmission(wasActive = true)
        assertTrue(cancelledWhileActive.submissionInterrupted)
        assertFalse(cancelledWhileActive.isSubmitting)
        assertFalse(cancelledWhileActive.authInProgress)
    }

    @Test
    fun draftOmitsPasswordsSecretsAndTokensButRestoresOtherFields() {
        val options =
            listOf(
                option("url"),
                option("pass") { isPassword = true },
            )
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "type" to "webdav",
                "url" to "http://old.invalid",
                "pass" to "existing-obscured-pass",
                "client_secret" to "existing-client-secret",
                "token" to "existing-token",
            )
        val edited =
            state(options, config, providerTitle = "webdav")
                .updateFieldValue("url", "http://new.invalid")
                .updateFieldValue("pass", "new-clear-pass")
                .updateFieldValue("client_secret", "new-client-secret")
                .updateFieldValue("token", "new-token")
                .updateFieldValue("bearer_token", "new-bearer-token")
                .updateFieldValue("refresh_token", "new-refresh-token")

        val draft = edited.toDraft()
        assertEquals(setOf("rclone_remote_name", "type", "url"), draft.values.keys)
        assertEquals("http://new.invalid", draft.values["url"])
        assertFalse(draft.values.containsValue("new-clear-pass"))
        assertFalse(draft.values.containsValue("new-client-secret"))
        assertFalse(draft.values.containsValue("new-token"))
        assertFalse(draft.values.containsValue("new-bearer-token"))
        assertFalse(draft.values.containsValue("new-refresh-token"))
        assertEquals(setOf("pass"), draft.credentialReentryFields)
        assertFalse(draft.credentialReentryFields.contains("token"))
        assertFalse(draft.credentialReentryFields.contains("client_secret"))
        assertFalse(draft.credentialReentryFields.contains("bearer_token"))
        assertFalse(draft.credentialReentryFields.contains("refresh_token"))

        val restored =
            state(options, config, providerTitle = "webdav")
                .restoreDraft(draft)
        assertEquals("http://new.invalid", restored.values["url"])
        assertNull(restored.values["pass"])
        assertNull(restored.values["client_secret"])
        assertNull(restored.values["token"])
        assertEquals(setOf("pass"), restored.credentialReentryFields)
        assertEquals(setOf("pass"), restored.missingRequiredFields)
        assertNull(restored.prepareSubmission().command)

        val create =
            state(options, providerTitle = "webdav")
                .updateRemoteName("fresh")
                .updateFieldValue("url", "http://fresh.invalid")
                .updateFieldValue("pass", "typed-pass")
        val restoredCreate =
            state(options, providerTitle = "webdav")
                .restoreDraft(create.toDraft())
        assertNull(restoredCreate.values["pass"])
        assertEquals("http://fresh.invalid", restoredCreate.values["url"])
        assertEquals(setOf("pass"), restoredCreate.credentialReentryFields)
    }

    @Test
    fun editDraftRestoreKeepsEditFlagsAndLockedRemoteName() {
        val options = listOf(option("host"))
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "backup",
                "type" to "webdav",
                "host" to "example.invalid",
            )
        val edit = state(options, config, providerTitle = "webdav")
        val restored = edit.restoreDraft(edit.updateFieldValue("host", "changed.invalid").toDraft())

        assertTrue(restored.isEdit)
        assertTrue(restored.nameLocked)
        assertEquals("backup", restored.remoteName)
        assertEquals("changed.invalid", restored.values["host"])
    }

    @Test
    fun buildsCreateCommandWithProviderTypeAndWithoutInternalKeys() {
        val form =
            state(providerTitle = "drive")
                .updateRemoteName("backup")
                .updateFieldValue("type", "bogus")
                .updateFieldValue(RCLONE_CONFIG_NAME_KEY, "bogus")
                .updateFieldValue("scope", "drive.file")
        val command = buildConfigCommand(form)

        assertEquals(RemoteConfigOperation.CREATE, command.operation)
        assertEquals(
            listOf("backup", "drive", "scope", "drive.file"),
            command.options,
        )
    }
}
