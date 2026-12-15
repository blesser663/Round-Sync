package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.Rclone.Companion.RCLONE_CONFIG_NAME_KEY
import ca.pkay.rcloneexplorer.rclone.ProviderOption
import java.util.Locale

internal enum class ProviderOptionFieldKind {
    TEXT,
    PASSWORD,
    DROPDOWN,
    BOOLEAN,
    INTEGER,
    SIZE_SUFFIX,
}

internal data class SizeSuffixParts(
    val number: String,
    val suffix: String,
)

internal val SIZE_SUFFIX_OPTIONS = listOf("P", "T", "G", "M", "K", "B")

private val SIZE_SUFFIX_REGEX = Regex("\\d*(p|t|g|m|k|b)")

private val OAUTH_PROVIDERS =
    setOf(
        "box",
        "dropbox",
        "pcloud",
        "yandex",
        "drive",
        "google photos",
        "onedrive",
    )

internal fun isOauthProvider(providerName: String?): Boolean =
    providerName != null && providerName in OAUTH_PROVIDERS

internal fun providerOptionFieldKind(option: ProviderOption): ProviderOptionFieldKind =
    when (option.type) {
        "string" -> {
            when {
                option.isPassword -> ProviderOptionFieldKind.PASSWORD
                option.examples.isNotEmpty() && option.type != "CommaSepList" -> ProviderOptionFieldKind.DROPDOWN
                else -> ProviderOptionFieldKind.TEXT
            }
        }

        "bool" -> ProviderOptionFieldKind.BOOLEAN
        "int" -> ProviderOptionFieldKind.INTEGER
        "SizeSuffix" -> ProviderOptionFieldKind.SIZE_SUFFIX
        else -> ProviderOptionFieldKind.TEXT
    }

internal fun parseSizeSuffix(value: String): SizeSuffixParts {
    if (!SIZE_SUFFIX_REGEX.matches(value.lowercase())) {
        return SizeSuffixParts(number = "", suffix = "")
    }
    return SizeSuffixParts(
        number = value.substring(0, value.length - 1),
        suffix = value.substring(value.length - 1),
    )
}

internal fun visibleProviderOptions(
    options: List<ProviderOption>,
    query: String,
    showAdvanced: Boolean,
): List<ProviderOption> =
    options.filter { option ->
        val advancedVisible = !option.advanced || showAdvanced
        val queryVisible =
            query.isBlank() ||
                option.name.contains(query, true) ||
                option.help.contains(query, true)
        advancedVisible && queryVisible
    }

internal fun isRemoteNameFieldVisible(
    query: String,
    titleLabel: String,
): Boolean = query.isBlank() || titleLabel.contains(query, true)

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

internal fun RemoteConfigFormState.updateRemoteName(remoteName: String): RemoteConfigFormState =
    copy(remoteName = remoteName)

internal fun RemoteConfigFormState.updateQuery(query: String): RemoteConfigFormState =
    copy(query = query)

internal fun RemoteConfigFormState.toggleAdvancedOptions(): RemoteConfigFormState =
    copy(showAdvanced = !showAdvanced)

internal fun RemoteConfigFormState.updateFieldValue(
    optionName: String,
    value: String,
): RemoteConfigFormState =
    copy(values = values.withValue(optionName, value))

internal fun RemoteConfigFormState.updateSizeSuffixNumber(
    optionName: String,
    number: String,
): RemoteConfigFormState {
    val current = sizeSuffixParts(optionName)
    val next = current.copy(number = number)
    return copy(
        values = values.withValue(optionName, number + current.suffix),
        sizeSuffixInputs = sizeSuffixInputs + (optionName to next),
    )
}

internal fun RemoteConfigFormState.updateSizeSuffixSuffix(
    optionName: String,
    suffix: String,
): RemoteConfigFormState {
    val current = sizeSuffixParts(optionName)
    val next = current.copy(suffix = suffix)
    return copy(
        values = values.withValue(optionName, current.number + suffix),
        sizeSuffixInputs = sizeSuffixInputs + (optionName to next),
    )
}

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

private fun Map<String, String>.withValue(
    key: String,
    value: String,
): Map<String, String> {
    val updated = LinkedHashMap(this)
    updated[key] = value
    return updated
}
