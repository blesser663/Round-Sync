package ca.pkay.rcloneexplorer.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

internal data class TestWriteGate(
    val started: CompletableDeferred<Unit> = CompletableDeferred(),
    val release: CompletableDeferred<Unit> = CompletableDeferred(),
)

/**
 * Deterministic in-memory preferences store whose writes can fail on demand.
 *
 * Enqueued per-write outcomes take precedence over [failUpdates], so tests can exercise
 * rapid serialized toggles and later recovery without relying on timing.
 */
internal class TestPreferencesDataStore(
    initial: Preferences = emptyPreferences(),
) : DataStore<Preferences> {
    private val state = MutableStateFlow(initial)
    private val outcomes = ArrayDeque<Boolean>()
    private var nextGate: TestWriteGate? = null
    val updateAttempts = AtomicInteger()

    @Volatile
    var failUpdates: Boolean = false

    override val data: Flow<Preferences> = state

    fun enqueueWrite(succeeds: Boolean) {
        synchronized(outcomes) {
            outcomes.addLast(succeeds)
        }
    }

    fun gateNextWrite(): TestWriteGate {
        val gate = TestWriteGate()
        synchronized(outcomes) {
            nextGate = gate
        }
        return gate
    }

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        updateAttempts.incrementAndGet()
        val gate =
            synchronized(outcomes) {
                nextGate.also { nextGate = null }
            }
        gate?.started?.complete(Unit)
        gate?.release?.await()
        val succeeds =
            synchronized(outcomes) {
                if (outcomes.isEmpty()) {
                    !failUpdates
                } else {
                    outcomes.removeFirst()
                }
            }
        if (!succeeds) {
            throw IOException("settings storage unavailable")
        }
        val updated = transform(state.value)
        state.value = updated
        return updated
    }
}
