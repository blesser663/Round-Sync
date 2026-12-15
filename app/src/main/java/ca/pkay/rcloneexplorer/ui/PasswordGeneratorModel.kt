package ca.pkay.rcloneexplorer.ui

import java.security.SecureRandom
import java.util.Random

internal const val PASSWORD_MIN_LENGTH = 4
internal const val PASSWORD_DEFAULT_LENGTH = 16
internal const val PASSWORD_MAX_LENGTH = 128
internal const val PASSWORD_LOWERCASE_CHARS = "abcdefghijklmnopqrstuvwxyz"
internal const val PASSWORD_UPPERCASE_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
internal const val PASSWORD_NUMBER_CHARS = "0123456789"
internal const val PASSWORD_SPECIAL_CHARS = "!@#\$%^&*()_-+{[}]:;,.?<>"

internal data class PasswordGeneratorUiState(
    val password: String = "",
    val length: Int = PASSWORD_DEFAULT_LENGTH,
    val lowerCase: Boolean = true,
    val upperCase: Boolean = true,
    val numbers: Boolean = true,
    val specialChars: Boolean = true,
) {
    val isValid: Boolean
        get() = listOf(lowerCase, upperCase, numbers, specialChars).any { it }
}

internal fun regeneratePassword(
    state: PasswordGeneratorUiState,
    random: Random = SecureRandom(),
): String {
    if (!state.isValid) return ""
    val pool =
        buildString {
            if (state.lowerCase) append(PASSWORD_LOWERCASE_CHARS)
            if (state.upperCase) append(PASSWORD_UPPERCASE_CHARS)
            if (state.numbers) append(PASSWORD_NUMBER_CHARS)
            if (state.specialChars) append(PASSWORD_SPECIAL_CHARS)
        }
    val length = state.length.coerceIn(PASSWORD_MIN_LENGTH, PASSWORD_MAX_LENGTH)
    return buildString(length) {
        repeat(length) {
            append(pool[random.nextInt(pool.length)])
        }
    }
}
