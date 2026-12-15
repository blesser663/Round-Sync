@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import android.os.Bundle
import java.util.Locale

internal data class RemoteConfigFormDraft(
    val remoteName: String,
    val values: Map<String, String>,
    val query: String,
    val showAdvanced: Boolean,
    val sizeSuffixInputs: Map<String, SizeSuffixParts>,
    val submissionInterrupted: Boolean = false,
    val credentialReentryFields: Set<String> = emptySet(),
    val discardedSecretFields: Set<String> = emptySet(),
)

internal fun RemoteConfigFormState.toDraft(): RemoteConfigFormDraft {
    val secretFieldsToDiscard =
        LinkedHashSet<String>().apply {
            addAll(discardedSecretFields)
            addAll(credentialReentryFields)
            if (!isEdit) {
                addAll(values.keys.filter { isSensitiveOptionKey(it) })
            }
        }
    val reentryFields =
        LinkedHashSet<String>().apply {
            addAll(credentialReentryFields)
            if (isEdit) {
                discardedSecretFields
                    .filter { values[it]?.isNotBlank() == true }
                    .forEach(::add)
            } else {
                values
                    .filter { (key, value) -> value.isNotBlank() && isSensitiveOptionKey(key) }
                    .keys
                    .forEach(::add)
            }
        }
    return RemoteConfigFormDraft(
        remoteName = remoteName,
        // Saved instance state can leave the process; keep credentials and tokens out
        // of the bundle. Edit forms reload unchanged secret values from their arguments.
        // Secret values that cannot be persisted are tracked by field name only so the
        // restored form requires explicit re-entry without storing the secret.
        values = LinkedHashMap(values.filterKeys { !isSensitiveOptionKey(it) }),
        query = query,
        showAdvanced = showAdvanced,
        sizeSuffixInputs = LinkedHashMap(sizeSuffixInputs),
        submissionInterrupted = submissionInterrupted || isSubmitting,
        credentialReentryFields = reentryFields,
        discardedSecretFields = secretFieldsToDiscard,
    )
}

internal fun RemoteConfigFormState.restoreDraft(draft: RemoteConfigFormDraft): RemoteConfigFormState {
    val restoredValues =
        LinkedHashMap(values).apply {
            putAll(draft.values)
            draft.discardedSecretFields.forEach { field ->
                if (field in draft.credentialReentryFields) {
                    remove(field)
                } else {
                    // Preserve an explicit clear instead of reloading the stored secret.
                    put(field, "")
                }
            }
            draft.credentialReentryFields.forEach { remove(it) }
        }
    return copy(
        remoteName = draft.remoteName,
        values = restoredValues,
        query = draft.query,
        showAdvanced = draft.showAdvanced,
        sizeSuffixInputs = LinkedHashMap(draft.sizeSuffixInputs),
        submissionInterrupted = draft.submissionInterrupted,
        credentialReentryFields = draft.credentialReentryFields,
        missingRequiredFields = emptySet(),
        discardedSecretFields = draft.discardedSecretFields,
    )
}

internal fun RemoteConfigFormState.startingSubmission(useOauth: Boolean): RemoteConfigFormState =
    copy(
        isSubmitting = true,
        authInProgress = useOauth,
        submissionInterrupted = false,
        missingRequiredFields = emptySet(),
    )

internal fun RemoteConfigFormState.finishingSubmission(): RemoteConfigFormState =
    copy(
        isSubmitting = false,
        authInProgress = false,
        submissionInterrupted = false,
        missingRequiredFields = emptySet(),
    )

internal fun RemoteConfigFormState.cancellingSubmission(wasActive: Boolean): RemoteConfigFormState =
    copy(
        isSubmitting = false,
        authInProgress = false,
        submissionInterrupted = submissionInterrupted || wasActive,
        missingRequiredFields = emptySet(),
    )

internal fun RemoteConfigFormState.withValidationErrors(missingRequiredFields: Set<String>): RemoteConfigFormState =
    copy(missingRequiredFields = missingRequiredFields)

internal fun RemoteConfigFormState.isSensitiveOptionKey(key: String): Boolean {
    val normalized = key.lowercase(Locale.ROOT)
    return options.any { it.name == key && it.isPassword } ||
        normalized == "pass" ||
        normalized == "password" ||
        normalized.contains("secret") ||
        normalized.endsWith("_pass") ||
        normalized.endsWith("token")
}

internal fun RemoteConfigFormDraft.writeToBundle(outState: Bundle) {
    outState.putString(STATE_REMOTE_NAME, remoteName)
    outState.putString(STATE_QUERY, query)
    outState.putBoolean(STATE_SHOW_ADVANCED, showAdvanced)
    outState.putBoolean(STATE_SUBMISSION_INTERRUPTED, submissionInterrupted)
    outState.putStringArrayList(
        STATE_CREDENTIAL_REENTRY_FIELDS,
        ArrayList(credentialReentryFields),
    )
    outState.putStringArrayList(
        STATE_DISCARDED_SECRET_FIELDS,
        ArrayList(discardedSecretFields),
    )
    outState.putStringArrayList(STATE_VALUE_KEYS, ArrayList(values.keys))
    outState.putStringArrayList(STATE_VALUE_VALUES, ArrayList(values.values))
    val sizeNames = ArrayList(sizeSuffixInputs.keys)
    outState.putStringArrayList(STATE_SIZE_KEYS, sizeNames)
    outState.putStringArrayList(
        STATE_SIZE_NUMBERS,
        ArrayList(sizeNames.map { sizeSuffixInputs.getValue(it).number }),
    )
    outState.putStringArrayList(
        STATE_SIZE_SUFFIXES,
        ArrayList(sizeNames.map { sizeSuffixInputs.getValue(it).suffix }),
    )
}

internal fun Bundle.readRemoteConfigDraft(): RemoteConfigFormDraft? {
    val remoteName = getString(STATE_REMOTE_NAME) ?: return null
    val keys = getStringArrayList(STATE_VALUE_KEYS).orEmpty()
    val values = getStringArrayList(STATE_VALUE_VALUES).orEmpty()
    val restoredValues = LinkedHashMap<String, String>()
    keys.forEachIndexed { index, key ->
        restoredValues[key] = values.getOrElse(index) { "" }
    }
    val sizeNames = getStringArrayList(STATE_SIZE_KEYS).orEmpty()
    val sizeNumbers = getStringArrayList(STATE_SIZE_NUMBERS).orEmpty()
    val sizeSuffixes = getStringArrayList(STATE_SIZE_SUFFIXES).orEmpty()
    val sizeSuffixInputs = LinkedHashMap<String, SizeSuffixParts>()
    sizeNames.forEachIndexed { index, name ->
        sizeSuffixInputs[name] =
            SizeSuffixParts(
                number = sizeNumbers.getOrElse(index) { "" },
                suffix = sizeSuffixes.getOrElse(index) { "" },
            )
    }
    return RemoteConfigFormDraft(
        remoteName = remoteName,
        values = restoredValues,
        query = getString(STATE_QUERY).orEmpty(),
        showAdvanced = getBoolean(STATE_SHOW_ADVANCED),
        sizeSuffixInputs = sizeSuffixInputs,
        submissionInterrupted = getBoolean(STATE_SUBMISSION_INTERRUPTED),
        credentialReentryFields =
            LinkedHashSet(
                getStringArrayList(STATE_CREDENTIAL_REENTRY_FIELDS).orEmpty(),
            ),
        discardedSecretFields =
            LinkedHashSet(
                getStringArrayList(STATE_DISCARDED_SECRET_FIELDS).orEmpty(),
            ),
    )
}

private const val STATE_REMOTE_NAME = "remote_name"
private const val STATE_QUERY = "query"
private const val STATE_SHOW_ADVANCED = "show_advanced"
private const val STATE_SUBMISSION_INTERRUPTED = "submission_interrupted"
private const val STATE_CREDENTIAL_REENTRY_FIELDS = "credential_reentry_fields"
private const val STATE_DISCARDED_SECRET_FIELDS = "discarded_secret_fields"
private const val STATE_VALUE_KEYS = "value_keys"
private const val STATE_VALUE_VALUES = "value_values"
private const val STATE_SIZE_KEYS = "size_keys"
private const val STATE_SIZE_NUMBERS = "size_numbers"
private const val STATE_SIZE_SUFFIXES = "size_suffixes"
