@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import android.os.Bundle

internal data class RemoteConfigFormDraft(
    val remoteName: String,
    val values: Map<String, String>,
    val query: String,
    val showAdvanced: Boolean,
    val sizeSuffixInputs: Map<String, SizeSuffixParts>,
)

internal fun RemoteConfigFormState.toDraft(): RemoteConfigFormDraft =
    RemoteConfigFormDraft(
        remoteName = remoteName,
        values = LinkedHashMap(values),
        query = query,
        showAdvanced = showAdvanced,
        sizeSuffixInputs = LinkedHashMap(sizeSuffixInputs),
    )

internal fun RemoteConfigFormState.restoreDraft(draft: RemoteConfigFormDraft): RemoteConfigFormState =
    copy(
        remoteName = draft.remoteName,
        values = LinkedHashMap(draft.values),
        query = draft.query,
        showAdvanced = draft.showAdvanced,
        sizeSuffixInputs = LinkedHashMap(draft.sizeSuffixInputs),
    )

internal fun RemoteConfigFormState.startingSubmission(useOauth: Boolean): RemoteConfigFormState =
    copy(isSubmitting = true, authInProgress = useOauth)

internal fun RemoteConfigFormState.finishingSubmission(): RemoteConfigFormState =
    copy(isSubmitting = false, authInProgress = false)

internal fun RemoteConfigFormDraft.writeToBundle(outState: Bundle) {
    outState.putString(STATE_REMOTE_NAME, remoteName)
    outState.putString(STATE_QUERY, query)
    outState.putBoolean(STATE_SHOW_ADVANCED, showAdvanced)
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
    )
}

private const val STATE_REMOTE_NAME = "remote_name"
private const val STATE_QUERY = "query"
private const val STATE_SHOW_ADVANCED = "show_advanced"
private const val STATE_VALUE_KEYS = "value_keys"
private const val STATE_VALUE_VALUES = "value_values"
private const val STATE_SIZE_KEYS = "size_keys"
private const val STATE_SIZE_NUMBERS = "size_numbers"
private const val STATE_SIZE_SUFFIXES = "size_suffixes"
