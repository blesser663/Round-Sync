package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.Rclone.Companion.RCLONE_CONFIG_NAME_KEY
import ca.pkay.rcloneexplorer.rclone.ProviderOption
import java.util.Locale

enum class RemoteConfigOperation {
    CREATE,
    UPDATE,
}

internal data class RemoteConfigCommand(
    val operation: RemoteConfigOperation,
    val options: ArrayList<String>,
)

internal fun RemoteConfigFormState.sizeSuffixParts(optionName: String): SizeSuffixParts =
    sizeSuffixInputs[optionName] ?: parseSizeSuffix(values[optionName].orEmpty())

internal fun RemoteConfigFormState.textValue(option: ProviderOption): String =
    if (values.containsKey(option.name)) {
        values[option.name].orEmpty()
    } else {
        option.default
    }

internal fun RemoteConfigFormState.booleanValue(option: ProviderOption): Boolean =
    if (values.containsKey(option.name)) {
        values[option.name].orEmpty().toBoolean()
    } else {
        option.default.lowercase(Locale.ROOT).toBoolean()
    }

internal data class RemoteConfigSubmissionPreparation(
    val command: RemoteConfigCommand?,
    val missingRequiredFields: Set<String>,
)

internal fun RemoteConfigFormState.missingRequiredFields(): Set<String> {
    val missing = linkedSetOf<String>()
    if (remoteName.isBlank()) {
        missing += RCLONE_CONFIG_NAME_KEY
    }
    options.forEach { option ->
        if (option.required && !hasRequiredValue(option)) {
            missing += option.name
        }
    }
    credentialReentryFields.forEach { field ->
        if (values[field].isNullOrBlank()) {
            missing += field
        }
    }
    return missing
}

private fun RemoteConfigFormState.hasRequiredValue(option: ProviderOption): Boolean =
    when (providerOptionFieldKind(option)) {
        ProviderOptionFieldKind.BOOLEAN -> true
        else -> textValue(option).isNotBlank()
    }

internal fun RemoteConfigFormState.prepareSubmission(): RemoteConfigSubmissionPreparation {
    val missing = missingRequiredFields()
    return if (missing.isEmpty()) {
        RemoteConfigSubmissionPreparation(
            command = buildConfigCommand(this),
            missingRequiredFields = emptySet(),
        )
    } else {
        RemoteConfigSubmissionPreparation(
            command = null,
            missingRequiredFields = missing,
        )
    }
}

internal fun buildConfigCommand(state: RemoteConfigFormState): RemoteConfigCommand {
    val operation =
        if (state.isEdit) {
            RemoteConfigOperation.UPDATE
        } else {
            RemoteConfigOperation.CREATE
        }
    val options = ArrayList<String>()
    options.add(state.remoteName)
    if (operation == RemoteConfigOperation.CREATE) {
        options.add(state.providerTitle)
    }

    if (operation == RemoteConfigOperation.UPDATE && state.useOauth) {
        options.add("config_refresh_token")
        options.add("false")
    }
    for ((key, value) in state.values) {
        // These are application/config metadata, not provider options. Passing
        // rclone_remote_name would persist a bogus key in rclone.conf.
        if (key == RCLONE_CONFIG_NAME_KEY || key == "type") {
            continue
        }
        options.add(key)
        options.add(value)
    }
    return RemoteConfigCommand(operation = operation, options = options)
}

internal fun buildConfigOptions(state: RemoteConfigFormState): ArrayList<String> = buildConfigCommand(state).options

internal fun Map<String, String>.withValue(
    key: String,
    value: String,
): Map<String, String> {
    val updated = LinkedHashMap(this)
    updated[key] = value
    return updated
}
