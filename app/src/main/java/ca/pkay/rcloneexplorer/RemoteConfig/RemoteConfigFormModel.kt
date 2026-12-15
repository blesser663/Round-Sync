package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.rclone.ProviderOption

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

internal fun isOauthProvider(providerName: String?): Boolean = providerName != null && providerName in OAUTH_PROVIDERS

internal fun providerOptionFieldKind(option: ProviderOption): ProviderOptionFieldKind =
    when (option.type) {
        "string" -> {
            when {
                option.isPassword -> ProviderOptionFieldKind.PASSWORD
                option.examples.isNotEmpty() && option.type != "CommaSepList" -> ProviderOptionFieldKind.DROPDOWN
                else -> ProviderOptionFieldKind.TEXT
            }
        }

        "bool" -> {
            ProviderOptionFieldKind.BOOLEAN
        }

        "int" -> {
            ProviderOptionFieldKind.INTEGER
        }

        "SizeSuffix" -> {
            ProviderOptionFieldKind.SIZE_SUFFIX
        }

        else -> {
            ProviderOptionFieldKind.TEXT
        }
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
    revealedFields: Set<String> = emptySet(),
): List<ProviderOption> =
    options.filter { option ->
        val advancedVisible = !option.advanced || showAdvanced
        val queryVisible =
            query.isBlank() ||
                option.name.contains(query, true) ||
                option.help.contains(query, true)
        option.name in revealedFields || (advancedVisible && queryVisible)
    }

internal fun isRemoteNameFieldVisible(
    query: String,
    titleLabel: String,
): Boolean = query.isBlank() || titleLabel.contains(query, true)
