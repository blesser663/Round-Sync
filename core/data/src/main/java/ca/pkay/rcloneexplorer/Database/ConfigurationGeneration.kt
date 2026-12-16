@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Database

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * Durable revision of the stored configuration and task database.
 *
 * Queued WorkManager requests capture the generation when they are enqueued and
 * are rejected if it no longer matches the current generation. Generation `0`
 * is the implicit identity of requests created by older app versions that do
 * not carry a generation key; the first successful import advances the
 * generation, making those legacy requests stale. The value is stored in its
 * own SharedPreferences file so preference backups and restores cannot alter it.
 */
object ConfigurationGeneration {
    const val PREFERENCES_NAME = "configuration_generation"
    const val KEY_GENERATION = "generation"
    const val REQUEST_KEY = "CONFIG_GENERATION"

    private val lock = Any()

    fun current(context: Context): Long = preferences(context).getLong(KEY_GENERATION, 0L)

    fun requestedGeneration(storedGeneration: Long?): Long = storedGeneration ?: 0L

    fun isCurrent(
        context: Context,
        storedGeneration: Long?,
    ): Boolean = current(context) == requestedGeneration(storedGeneration)

    @Throws(IOException::class)
    fun advance(context: Context): Long =
        synchronized(lock) {
            val preferences = preferences(context)
            val next = preferences.getLong(KEY_GENERATION, 0L) + 1L
            write(preferences, next)
            next
        }

    /**
     * Ensures a committed import advances past [previousGeneration] exactly once,
     * even when a custom database importer did not update the generation itself.
     */
    @Throws(IOException::class)
    fun ensureAdvancedFrom(
        context: Context,
        previousGeneration: Long,
    ): Long =
        synchronized(lock) {
            val preferences = preferences(context)
            val current = preferences.getLong(KEY_GENERATION, 0L)
            if (current > previousGeneration) {
                return current
            }
            val next = previousGeneration + 1L
            write(preferences, next)
            next
        }

    @Throws(IOException::class)
    fun restore(
        context: Context,
        generation: Long,
    ) {
        synchronized(lock) {
            write(preferences(context), generation)
        }
    }

    fun resetForTest(context: Context) {
        synchronized(lock) {
            preferences(context).edit().clear().commit()
        }
    }

    private fun write(
        preferences: SharedPreferences,
        generation: Long,
    ) {
        if (!preferences.edit().putLong(KEY_GENERATION, generation).commit()) {
            throw IOException("Unable to persist configuration generation")
        }
    }

    private fun preferences(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
}

/**
 * Serializes configuration replacement with the short worker critical sections
 * that validate a request generation and load its task or launch its process.
 * Active transfers do not hold this lock while running, so an import can cancel
 * them without waiting for the transfer to finish.
 */
object ConfigurationGenerationGate {
    private val mutex = Mutex()

    /**
     * The gate is not reentrant: callers that are already inside a locked
     * section must call the corresponding `...Locked` helper instead of
     * acquiring the gate again.
     */
    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}
