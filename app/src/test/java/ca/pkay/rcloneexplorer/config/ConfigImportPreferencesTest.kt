package ca.pkay.rcloneexplorer.config

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConfigImportPreferencesTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
    }

    @After
    fun tearDown() {
        prefs.edit().clear().commit()
    }

    @Test
    fun clearRemovesLegacyRemotePreferencesAndKeepsOtherValues() =
        runBlocking {
            val legacyKeys = legacyKeys()
            prefs
                .edit()
                .apply {
                    legacyKeys.forEach { key -> putStringSet(key, setOf("old")) }
                    putString("unrelated_pref", "keep")
                    putBoolean(context.getString(R.string.pref_key_enable_saf), true)
                }.commit()

            assertTrue(ConfigImportPreferences.clear(context, prefs))

            legacyKeys.forEach { key -> assertFalse(prefs.contains(key)) }
            assertEquals("keep", prefs.getString("unrelated_pref", null))
            assertTrue(prefs.getBoolean(context.getString(R.string.pref_key_enable_saf), false))
        }

    @Test
    fun clearUsesDurableCommitAndReportsCommitFailure() =
        runBlocking {
            val failingPreferences = FailingCommitPreferences()

            assertFalse(ConfigImportPreferences.clear(context, failingPreferences))

            assertEquals(legacyKeys(), failingPreferences.removedKeys)
            assertTrue(failingPreferences.commitCalled)
            assertFalse(failingPreferences.applyCalled)
        }

    private fun legacyKeys(): List<String> =
        listOf(
            R.string.shared_preferences_pinned_remotes,
            R.string.shared_preferences_drawer_pinned_remotes,
            R.string.shared_preferences_hidden_remotes,
            R.string.pref_key_accessible_storage_locations,
        ).map(context::getString)

    private class FailingCommitPreferences : SharedPreferences {
        val removedKeys = mutableListOf<String>()
        var commitCalled = false
        var applyCalled = false

        override fun getAll(): MutableMap<String, *> = mutableMapOf<String, Any>()

        override fun getString(
            key: String?,
            defValue: String?,
        ): String? = defValue

        override fun getStringSet(
            key: String?,
            defValues: MutableSet<String>?,
        ): MutableSet<String>? = defValues

        override fun getInt(
            key: String?,
            defValue: Int,
        ): Int = defValue

        override fun getLong(
            key: String?,
            defValue: Long,
        ): Long = defValue

        override fun getFloat(
            key: String?,
            defValue: Float,
        ): Float = defValue

        override fun getBoolean(
            key: String?,
            defValue: Boolean,
        ): Boolean = defValue

        override fun contains(key: String?): Boolean = false

        override fun edit(): SharedPreferences.Editor = FailingEditor()

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        private inner class FailingEditor : SharedPreferences.Editor {
            override fun putString(
                key: String?,
                value: String?,
            ): SharedPreferences.Editor = this

            override fun putStringSet(
                key: String?,
                values: MutableSet<String>?,
            ): SharedPreferences.Editor = this

            override fun putInt(
                key: String?,
                value: Int,
            ): SharedPreferences.Editor = this

            override fun putLong(
                key: String?,
                value: Long,
            ): SharedPreferences.Editor = this

            override fun putFloat(
                key: String?,
                value: Float,
            ): SharedPreferences.Editor = this

            override fun putBoolean(
                key: String?,
                value: Boolean,
            ): SharedPreferences.Editor = this

            override fun remove(key: String?): SharedPreferences.Editor {
                key?.let { removedKeys += it }
                return this
            }

            override fun clear(): SharedPreferences.Editor = this

            override fun commit(): Boolean {
                commitCalled = true
                return false
            }

            override fun apply() {
                applyCalled = true
            }
        }
    }
}
