@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import java.util.Locale

private val SENSITIVE_KEY_SUBSTRINGS =
    listOf(
        "password",
        "passwd",
        "passphrase",
        "secret",
        "credential",
        "apikey",
        "key_pem",
    )

private val SENSITIVE_KEY_SUFFIXES = listOf("_key", "_pass", "token")

internal fun RemoteConfigFormState.isEditableOptionKey(key: String): Boolean = options.any { it.name == key }

internal fun RemoteConfigFormState.isEditableSensitiveOptionKey(key: String): Boolean =
    isEditableOptionKey(key) && isSensitiveOptionKey(key)

internal fun RemoteConfigFormState.isManagedSensitiveOptionKey(key: String): Boolean =
    isSensitiveOptionKey(key) && !isEditableOptionKey(key)

internal fun RemoteConfigFormState.isSensitiveOptionKey(key: String): Boolean {
    val normalized = key.lowercase(Locale.ROOT)
    return options.any { it.name == key && it.isPassword } ||
        normalized == "pass" ||
        normalized == "key" ||
        SENSITIVE_KEY_SUBSTRINGS.any { normalized.contains(it) } ||
        SENSITIVE_KEY_SUFFIXES.any { normalized.endsWith(it) }
}
