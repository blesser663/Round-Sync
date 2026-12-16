package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.Rclone.Companion.RCLONE_CONFIG_NAME_KEY
import ca.pkay.rcloneexplorer.rclone.ProviderOption

internal data class RemoteConfigFormState(
    val providerTitle: String,
    val options: List<ProviderOption>,
    val values: Map<String, String>,
    val remoteName: String,
    val isEdit: Boolean,
    val nameLocked: Boolean,
    val useOauth: Boolean,
    val showAdvanced: Boolean = false,
    val query: String = "",
    val sizeSuffixInputs: Map<String, SizeSuffixParts> = emptyMap(),
    val authInProgress: Boolean = false,
    val isSubmitting: Boolean = false,
    val submissionInterrupted: Boolean = false,
    val credentialReentryFields: Set<String> = emptySet(),
    val missingRequiredFields: Set<String> = emptySet(),
    val discardedSecretFields: Set<String> = emptySet(),
    // Keep revealed inputs mounted while the user types, even when the first character clears the error.
    val revealedFields: Set<String> = emptySet(),
)

internal fun initialRemoteConfigFormState(
    providerTitle: String,
    options: List<ProviderOption>,
    optionMap: HashMap<String, String>?,
): RemoteConfigFormState {
    val values = LinkedHashMap<String, String>()
    if (optionMap != null) {
        values.putAll(optionMap)
    }
    val sizeSuffixInputs =
        options
            .filter { providerOptionFieldKind(it) == ProviderOptionFieldKind.SIZE_SUFFIX }
            .associate { option ->
                option.name to parseSizeSuffix(values[option.name].orEmpty())
            }
    return RemoteConfigFormState(
        providerTitle = providerTitle,
        options = options,
        values = values,
        remoteName = values[RCLONE_CONFIG_NAME_KEY].orEmpty(),
        isEdit = optionMap != null,
        nameLocked = values.containsKey(RCLONE_CONFIG_NAME_KEY),
        useOauth = isOauthProvider(providerTitle),
        sizeSuffixInputs = sizeSuffixInputs,
    )
}

internal fun RemoteConfigFormState.updateRemoteName(remoteName: String): RemoteConfigFormState {
    val keepError =
        RCLONE_CONFIG_NAME_KEY in missingRequiredFields && remoteName.isBlank()
    return copy(
        remoteName = remoteName,
        missingRequiredFields =
            if (keepError) {
                missingRequiredFields
            } else {
                missingRequiredFields - RCLONE_CONFIG_NAME_KEY
            },
    )
}

internal fun RemoteConfigFormState.updateQuery(query: String): RemoteConfigFormState =
    if (query == this.query) {
        this
    } else {
        copy(query = query, revealedFields = retainedRequiredReveals())
    }

internal fun RemoteConfigFormState.toggleAdvancedOptions(): RemoteConfigFormState =
    copy(showAdvanced = !showAdvanced, revealedFields = retainedRequiredReveals())

private fun RemoteConfigFormState.retainedRequiredReveals(): Set<String> =
    revealedFields intersect missingRequiredFields

internal fun RemoteConfigFormState.updateFieldValue(
    optionName: String,
    value: String,
): RemoteConfigFormState {
    val isEditableSecret = isEditableSensitiveOptionKey(optionName)
    val updatedDiscardedSecrets =
        if (isEditableSecret) {
            discardedSecretFields + optionName
        } else {
            discardedSecretFields
        }
    val updatedReentry =
        if (isEditableSecret && value.isNotBlank()) {
            credentialReentryFields - optionName
        } else {
            credentialReentryFields
        }
    val updated =
        copy(
            values = values.withValue(optionName, value),
            discardedSecretFields = updatedDiscardedSecrets,
            credentialReentryFields = updatedReentry,
        )
    val keepError =
        optionName in missingRequiredFields &&
            updated.missingRequiredFields().contains(optionName)
    return updated.copy(
        missingRequiredFields =
            if (keepError) {
                missingRequiredFields
            } else {
                missingRequiredFields - optionName
            },
    )
}

internal fun RemoteConfigFormState.updateSizeSuffixNumber(
    optionName: String,
    number: String,
): RemoteConfigFormState {
    val current = sizeSuffixParts(optionName)
    val next = current.copy(number = number)
    val updated =
        copy(
            values = values.withValue(optionName, number + current.suffix),
            sizeSuffixInputs = sizeSuffixInputs + (optionName to next),
        )
    return updated.withClearedFieldErrorIfValid(optionName)
}

internal fun RemoteConfigFormState.updateSizeSuffixSuffix(
    optionName: String,
    suffix: String,
): RemoteConfigFormState {
    val current = sizeSuffixParts(optionName)
    val next = current.copy(suffix = suffix)
    val updated =
        copy(
            values = values.withValue(optionName, current.number + suffix),
            sizeSuffixInputs = sizeSuffixInputs + (optionName to next),
        )
    return updated.withClearedFieldErrorIfValid(optionName)
}

private fun RemoteConfigFormState.withClearedFieldErrorIfValid(optionName: String): RemoteConfigFormState {
    val keepError =
        optionName in missingRequiredFields &&
            missingRequiredFields().contains(optionName)
    return copy(
        missingRequiredFields =
            if (keepError) {
                missingRequiredFields
            } else {
                missingRequiredFields - optionName
            },
    )
}
