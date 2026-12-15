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
)

internal fun RemoteConfigFormState.toDraft(): RemoteConfigFormDraft =
    RemoteConfigFormDraft(
        remoteName = remoteName,
        // Saved instance state can leave the process; keep credentials and tokens out
        // of the bundle. Edit forms reload original secret values from their arguments.
        values = LinkedHashMap(values.filterKeys { !isSensitiveOptionKey(it) }),
        query = query,
        showAdvanced = showAdvanced,
        sizeSuffixInputs = LinkedHashMap(sizeSuffixInputs),
        submissionInterrupted = submissionInterrupted || isSubmitting,
    )

internal fun RemoteConfigFormState.restoreDraft(draft: RemoteConfigFormDraft): RemoteConfigFormState =
    copy(
        remoteName = draft.remoteName,
        values = LinkedHashMap(values).apply { putAll(draft.values) },
        query = draft.query,
        showAdvanced = draft.showAdvanced,
        sizeSuffixInputs = LinkedHashMap(draft.sizeSuffixInputs),
        submissionInterrupted = draft.submissionInterrupted,
    )

internal fun RemoteConfigFormState.startingSubmission(useOauth: Boolean): RemoteConfigFormState =
    copy(
        isSubmitting = true,
        authInProgress = useOauth,
        submissionInterrupted = false,
    )

internal fun RemoteConfigFormState.finishingSubmission(): RemoteConfigFormState =
    copy(
        isSubmitting = false,
        authInProgress = false,
        submissionInterrupted = false,
    )

internal fun RemoteConfigFormState.cancellingSubmission(wasActive: Boolean): RemoteConfigFormState =
    copy(
        isSubmitting = false,
        authInProgress = false,
        submissionInterrupted = submissionInterrupted || wasActive,
    )

private fun RemoteConfigFormState.isSensitiveOptionKey(key: String): Boolean {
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
    )
}

private const val STATE_REMOTE_NAME = "remote_name"
private const val STATE_QUERY = "query"
private const val STATE_SHOW_ADVANCED = "show_advanced"
private const val STATE_SUBMISSION_INTERRUPTED = "submission_interrupted"
private const val STATE_VALUE_KEYS = "value_keys"
private const val STATE_VALUE_VALUES = "value_values"
private const val STATE_SIZE_KEYS = "size_keys"
private const val STATE_SIZE_NUMBERS = "size_numbers"
private const val STATE_SIZE_SUFFIXES = "size_suffixes"
