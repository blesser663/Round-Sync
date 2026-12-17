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

class RemoteConfigRestoredSearchValidationTest {
    private fun option(
        name: String,
        configure: ProviderOption.() -> Unit = {},
    ): ProviderOption =
        ProviderOption().apply {
            this.name = name
            help = "$name help"
            type = "string"
            configure()
        }

    private fun state(
        options: List<ProviderOption>,
        config: HashMap<String, String>,
    ) = initialRemoteConfigFormState("drive", options, config)

    private fun options(): List<ProviderOption> =
        listOf(
            option("url") { required = true },
            option("scope") { default = "drive" },
            option("pass") {
                isPassword = true
                advanced = true
            },
            option("other") { advanced = true },
        )

    private fun draft(options: List<ProviderOption>): RemoteConfigFormDraft {
        val config: HashMap<String, String> =
            linkedMapOf(
                RCLONE_CONFIG_NAME_KEY to "oauth-backup",
                "type" to "drive",
                "url" to "http://old.invalid",
                "scope" to "drive",
                "pass" to "existing-pass",
                "token" to """{"access_token":"managed-access"}""",
                "client_secret" to "managed-client-secret",
            )
        return state(options, config)
            .updateFieldValue("url", "http://new.invalid")
            .updateQuery("url")
            .toDraft()
    }

    @Test
    fun restoredEditWithActiveSearchCollapsedAdvancedAndManagedSecretsKeepsAttentionFieldsVisible() {
        val options = options()
        val draft = draft(options)

        assertFalse(draft.showAdvanced)
        assertEquals("url", draft.query)
        assertFalse(draft.values.containsKey("token"))
        assertFalse(draft.values.containsKey("client_secret"))
        assertEquals(setOf("pass"), draft.credentialReentryFields)

        val editBase: HashMap<String, String> =
            linkedMapOf(RCLONE_CONFIG_NAME_KEY to "oauth-backup")
        val restored = state(options, editBase).restoreDraft(draft)

        assertEquals("url", restored.query)
        assertFalse(restored.showAdvanced)
        assertEquals("http://new.invalid", restored.values["url"])
        assertNull(restored.values["pass"])
        assertNull(restored.values["token"])
        assertNull(restored.values["client_secret"])
        assertEquals(setOf("pass"), restored.credentialReentryFields)
        assertEquals(setOf("pass"), restored.missingRequiredFields)
        assertEquals(setOf("pass"), restored.revealedFields)
        assertEquals(
            listOf("url", "pass"),
            visibleProviderOptions(
                restored.options,
                restored.query,
                restored.showAdvanced,
                restored.revealedFields,
            ).map { it.name },
        )

        val blocked = restored.prepareSubmission()
        assertNull(blocked.command)
        assertEquals(setOf("pass"), blocked.missingRequiredFields)

        val reentered = restored.updateFieldValue("pass", "reentered-pass")
        val prepared = reentered.prepareSubmission()
        assertNotNull(prepared.command)
        val commandOptions = prepared.command!!.options
        assertEquals("http://new.invalid", commandOptions[commandOptions.indexOf("url") + 1])
        assertEquals("drive", commandOptions[commandOptions.indexOf("scope") + 1])
        assertEquals("reentered-pass", commandOptions[commandOptions.indexOf("pass") + 1])
        assertFalse(commandOptions.contains("token"))
        assertFalse(commandOptions.contains("client_secret"))
        assertFalse(
            commandOptions.any {
                it.contains("managed-access") || it.contains("managed-client-secret")
            },
        )
    }
}
