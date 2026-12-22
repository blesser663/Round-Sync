@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Database

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes task and filter mutations with manual approval verification and
 * native process launch so an edit cannot commit between the final approval
 * check and spawning rclone.
 *
 * Lock order is always [ConfigurationGenerationGate] before this gate when
 * both are needed.
 */
object TaskFilterConfigurationGate {
    private val mutex = Mutex()

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}
