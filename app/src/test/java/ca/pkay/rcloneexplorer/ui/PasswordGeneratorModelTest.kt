package ca.pkay.rcloneexplorer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class PasswordGeneratorModelTest {
    @Test
    fun defaultStateMatchesLegacyLengthAndCharacterSets() {
        val state = PasswordGeneratorUiState()
        assertEquals(4, PASSWORD_MIN_LENGTH)
        assertEquals(16, PASSWORD_DEFAULT_LENGTH)
        assertEquals(128, PASSWORD_MAX_LENGTH)
        assertEquals(PASSWORD_DEFAULT_LENGTH, state.length)
        assertTrue(state.lowerCase)
        assertTrue(state.upperCase)
        assertTrue(state.numbers)
        assertTrue(state.specialChars)
        assertTrue(state.isValid)
        assertEquals("!@#\$%^&*()_-+{[}]:;,.?<>", PASSWORD_SPECIAL_CHARS)
    }

    @Test
    fun eachCharacterSetOnlyUsesItsCharacters() {
        assertGeneratedWith(
            PasswordGeneratorUiState(lowerCase = true, upperCase = false, numbers = false, specialChars = false),
            PASSWORD_LOWERCASE_CHARS,
        )
        assertGeneratedWith(
            PasswordGeneratorUiState(lowerCase = false, upperCase = true, numbers = false, specialChars = false),
            PASSWORD_UPPERCASE_CHARS,
        )
        assertGeneratedWith(
            PasswordGeneratorUiState(lowerCase = false, upperCase = false, numbers = true, specialChars = false),
            PASSWORD_NUMBER_CHARS,
        )
        assertGeneratedWith(
            PasswordGeneratorUiState(lowerCase = false, upperCase = false, numbers = false, specialChars = true),
            PASSWORD_SPECIAL_CHARS,
        )
    }

    @Test
    fun lengthIsClampedToSupportedRange() {
        assertEquals(
            PASSWORD_MIN_LENGTH,
            regeneratePassword(
                PasswordGeneratorUiState(length = 1),
                Random(1),
            ).length,
        )
        assertEquals(
            PASSWORD_MAX_LENGTH,
            regeneratePassword(
                PasswordGeneratorUiState(length = 999),
                Random(1),
            ).length,
        )
    }

    @Test
    fun noSelectedCharacterSetsProduceEmptyPasswordAndInvalidState() {
        val invalid =
            PasswordGeneratorUiState(
                lowerCase = false,
                upperCase = false,
                numbers = false,
                specialChars = false,
            )
        assertFalse(invalid.isValid)
        assertEquals("", regeneratePassword(invalid))
        val restored = invalid.copy(numbers = true)
        assertTrue(restored.isValid)
        val password = regeneratePassword(restored, Random(2))
        assertEquals(PASSWORD_DEFAULT_LENGTH, password.length)
        assertTrue(password.all { it in PASSWORD_NUMBER_CHARS })
    }

    private fun assertGeneratedWith(
        state: PasswordGeneratorUiState,
        allowedCharacters: String,
    ) {
        val password = regeneratePassword(state, Random(7))
        assertEquals(state.length, password.length)
        assertTrue(password.all { it in allowedCharacters })
    }
}
