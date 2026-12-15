package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.rclone.ProviderOption
import java.util.Locale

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

internal fun buildConfigOptions(state: RemoteConfigFormState): ArrayList<String> {
    val options = ArrayList<String>()
    options.add(state.remoteName)
    options.add(state.providerTitle)

    if (state.isEdit && state.useOauth) {
        options.add("config_refresh_token")
        options.add("false")
    }
    for ((key, value) in state.values) {
        options.add(key)
        options.add(value)
    }
    return options
}

internal fun Map<String, String>.withValue(
    key: String,
    value: String,
): Map<String, String> {
    val updated = LinkedHashMap(this)
    updated[key] = value
    return updated
}
