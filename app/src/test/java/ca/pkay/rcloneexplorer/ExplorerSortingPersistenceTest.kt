package ca.pkay.rcloneexplorer

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.util.ExplorerSorting
import ca.pkay.rcloneexplorer.util.SORT_ORDER_PREF_KEY
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExplorerSortingPersistenceTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val preferences
        get() = PreferenceManager.getDefaultSharedPreferences(context)

    @Before
    fun setUp() {
        preferences.edit().clear().commit()
    }

    @Test
    fun missingPreferenceFallsBackToAlphaAscending() {
        assertEquals(SortOrder.ALPHA_ASCENDING, ExplorerSorting.readSortOrder(preferences))
    }

    @Test
    fun positiveSortTokenRoundTripsThroughLegacyPreferenceKey() {
        ExplorerSorting.writeSortOrder(context, SortOrder.SIZE_DESCENDING)

        assertEquals(SortOrder.SIZE_DESCENDING, preferences.getInt(SORT_ORDER_PREF_KEY, -1))
        assertEquals(SortOrder.SIZE_DESCENDING, ExplorerSorting.readSortOrder(preferences))
    }

    @Test
    fun nonPositiveSortTokenDoesNotOverwriteStoredPreference() {
        ExplorerSorting.writeSortOrder(preferences, SortOrder.MOD_TIME_ASCENDING)
        ExplorerSorting.writeSortOrder(preferences, 0)
        ExplorerSorting.writeSortOrder(preferences, -1)

        assertEquals(SortOrder.MOD_TIME_ASCENDING, ExplorerSorting.readSortOrder(preferences))
    }
}
