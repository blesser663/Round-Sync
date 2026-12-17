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
 *
 * Imports persist a pending target generation before they mutate the live
 * configuration, database or preferences. If the process dies before the import
 * completes, the next process recovers the pending marker and advances to the
 * target generation, so queued work created for the replaced configuration is
 * rejected even when the new state was already written.
 */
@Suppress("TooManyFunctions")
object ConfigurationGeneration {
    const val PREFERENCES_NAME = "configuration_generation"
    const val KEY_GENERATION = "generation"
    const val KEY_PENDING_GENERATION = "pending_generation"
    const val KEY_RECONCILIATION_PENDING = "reconciliation_pending"
    const val REQUEST_KEY = "CONFIG_GENERATION"

    private val lock = Any()

    fun current(context: Context): Long =
        synchronized(lock) {
            preferences(context).getLong(KEY_GENERATION, 0L)
        }

    fun requestedGeneration(storedGeneration: Long?): Long = storedGeneration ?: 0L

    fun isCurrent(
        context: Context,
        storedGeneration: Long?,
    ): Boolean = current(context) == requestedGeneration(storedGeneration)

    /**
     * Persists the target generation before an import mutates live state. The
     * marker is written in the same durable SharedPreferences file as the
     * generation so recovery can commit the advance atomically.
     */
    @Throws(IOException::class)
    fun beginImport(
        context: Context,
        previousGeneration: Long,
    ): Long =
        synchronized(lock) {
            val preferences = preferences(context)
            val current = preferences.getLong(KEY_GENERATION, 0L)
            val target = maxOf(current, previousGeneration) + 1L
            val committed =
                preferences
                    .edit()
                    .putLong(KEY_PENDING_GENERATION, target)
                    .commit()
            if (!committed) {
                throw IOException("Unable to persist pending configuration generation")
            }
            target
        }

    /**
     * Commits the pending generation and clears the marker atomically.
     */
    @Throws(IOException::class)
    fun completeImport(context: Context): Long =
        synchronized(lock) {
            val preferences = preferences(context)
            val current = preferences.getLong(KEY_GENERATION, 0L)
            val pending =
                if (preferences.contains(KEY_PENDING_GENERATION)) {
                    preferences.getLong(KEY_PENDING_GENERATION, current + 1L)
                } else {
                    current + 1L
                }
            val next = maxOf(current, pending)
            val committed =
                preferences
                    .edit()
                    .putLong(KEY_GENERATION, next)
                    .remove(KEY_PENDING_GENERATION)
                    .putBoolean(KEY_RECONCILIATION_PENDING, true)
                    .commit()
            if (!committed) {
                throw IOException("Unable to persist configuration generation")
            }
            next
        }

    /**
     * Recovers an import that was interrupted by process death by advancing to
     * the pending target generation and clearing the marker atomically. Recovery
     * is idempotent: if no marker is present the current generation is returned.
     */
    @Throws(IOException::class)
    fun recoverPending(context: Context): Long =
        synchronized(lock) {
            val preferences = preferences(context)
            recoverPendingLocked(preferences) ?: preferences.getLong(KEY_GENERATION, 0L)
        }

    /**
     * Recovers a pending import marker and returns the committed target
     * generation, or `null` when no marker was present. Callers use the return
     * value to trigger post-recovery work (for example trigger reconciliation)
     * exactly once while recovery remains idempotent after the marker clears.
     */
    @Throws(IOException::class)
    fun recoverPendingIfPresent(context: Context): Long? =
        synchronized(lock) {
            recoverPendingLocked(preferences(context))
        }

    @Throws(IOException::class)
    private fun recoverPendingLocked(preferences: SharedPreferences): Long? {
        val current = preferences.getLong(KEY_GENERATION, 0L)
        if (!preferences.contains(KEY_PENDING_GENERATION)) {
            return null
        }
        val pending = preferences.getLong(KEY_PENDING_GENERATION, current + 1L)
        val next = maxOf(current, pending)
        val committed =
            preferences
                .edit()
                .putLong(KEY_GENERATION, next)
                .remove(KEY_PENDING_GENERATION)
                .putBoolean(KEY_RECONCILIATION_PENDING, true)
                .commit()
        if (!committed) {
            throw IOException("Unable to recover configuration generation")
        }
        return next
    }

    /**
     * Returns whether the configuration was replaced or recovered and trigger
     * reconciliation has not yet completed durably. The marker is separate from
     * the import pending-generation marker so process death after a successful
     * import or recovery cannot skip trigger reconciliation.
     */
    fun isReconciliationPending(context: Context): Boolean =
        synchronized(lock) {
            preferences(context).getBoolean(KEY_RECONCILIATION_PENDING, false)
        }

    /** Durably records that trigger reconciliation is required. */
    @Throws(IOException::class)
    fun markReconciliationPending(context: Context) {
        synchronized(lock) {
            val committed =
                preferences(context)
                    .edit()
                    .putBoolean(KEY_RECONCILIATION_PENDING, true)
                    .commit()
            if (!committed) {
                throw IOException("Unable to persist pending configuration reconciliation")
            }
        }
    }

    /**
     * Clears the reconciliation marker only after trigger reconciliation
     * succeeded. A failed commit keeps the marker so a later startup or worker
     * retries idempotent reconciliation.
     */
    @Throws(IOException::class)
    fun clearReconciliationPending(context: Context) {
        synchronized(lock) {
            val preferences = preferences(context)
            if (!preferences.contains(KEY_RECONCILIATION_PENDING)) {
                return
            }
            val committed =
                preferences
                    .edit()
                    .remove(KEY_RECONCILIATION_PENDING)
                    .commit()
            if (!committed) {
                throw IOException("Unable to clear pending configuration reconciliation")
            }
        }
    }

    @Throws(IOException::class)
    fun advance(context: Context): Long =
        synchronized(lock) {
            val preferences = preferences(context)
            val next = preferences.getLong(KEY_GENERATION, 0L) + 1L
            write(preferences, next)
            next
        }

    /**
     * Restores a captured generation and clears any pending import marker. Used
     * only when an in-process import fails and every live-state restore
     * succeeded. Incomplete rollbacks must leave the pending marker in place so
     * recovery advances to the attempted import generation fail-closed.
     */
    @Throws(IOException::class)
    fun restore(
        context: Context,
        generation: Long,
    ) {
        synchronized(lock) {
            val preferences = preferences(context)
            val committed =
                preferences
                    .edit()
                    .putLong(KEY_GENERATION, generation)
                    .remove(KEY_PENDING_GENERATION)
                    .commit()
            if (!committed) {
                throw IOException("Unable to persist configuration generation")
            }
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
