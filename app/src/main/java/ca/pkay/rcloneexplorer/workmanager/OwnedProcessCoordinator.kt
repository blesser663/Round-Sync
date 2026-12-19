package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Database.ConfigurationGenerationGate

/**
 * Shared launch, retention, watch and cleanup coordinator for worker-owned
 * rclone processes.
 *
 * Process spawn preparation and generation validation run under
 * [ConfigurationGenerationGate], while the actual spawn executes outside the
 * gate. The retained reference and ownership lease follow the same bounded
 * cleanup contract as [watchProcess] and [ProcessOwnershipRegistry].
 */
internal class OwnedProcessCoordinator(
    private val registryProvider: () -> ProcessOwnershipRegistry,
    private val isRequestGenerationCurrent: suspend () -> Boolean,
) {
    @Volatile
    private var retainedProcess: Process? = null

    val hasRetainedProcessReference: Boolean
        get() = retainedProcess != null

    val retainedProcessOrNull: Process?
        get() = retainedProcess

    suspend fun acquire(ownershipKey: String): ProcessOwnershipRegistry.Lease? =
        registryProvider().acquire(ownershipKey)

    /**
     * Validates the request generation, runs [prepare] inside the configuration
     * gate, and invokes the returned spawn action outside the gate.
     *
     * [LaunchResult.Skipped] means no spawn was attempted; [LaunchResult.Spawned]
     * carries the process returned by the spawn action, including `null` when
     * the underlying rclone launch failed.
     */
    suspend fun launch(
        onStaleConfiguration: () -> Unit,
        prepare: suspend () -> (() -> Process?)?,
    ): LaunchResult {
        val action =
            ConfigurationGenerationGate.withLock {
                if (isRequestGenerationCurrent()) {
                    prepare()
                } else {
                    onStaleConfiguration()
                    null
                }
            }
        return action?.let { LaunchResult.Spawned(it.invoke()) } ?: LaunchResult.Skipped
    }

    fun retain(process: Process) {
        retainedProcess = process
    }

    fun clearRetainedIfGone(
        process: Process,
        cleanupExited: Boolean,
    ) {
        if (retainedProcess === process && (cleanupExited || !process.isProcessAlive())) {
            retainedProcess = null
        }
    }

    /**
     * Attaches the retained process to [lease]. On attach failure the process is
     * terminated with bounded cleanup and the result is recorded on the lease so
     * a surviving child remains tracked as unresolved.
     */
    suspend fun attach(
        process: Process,
        lease: ProcessOwnershipRegistry.Lease,
    ): AttachResult {
        if (lease.attach(process)) {
            return AttachResult(attached = true, cleanupExited = false)
        }
        val exited = registryProvider().destroyAndAwait(process)
        lease.recordCleanup(exited)
        return AttachResult(attached = false, cleanupExited = exited)
    }

    suspend fun cancelAndRecordCleanup(
        process: Process,
        lease: ProcessOwnershipRegistry.Lease,
    ) {
        val exited = registryProvider().destroyAndAwait(process)
        lease.recordCleanup(exited)
    }

    suspend fun <T> watch(
        process: Process,
        lease: ProcessOwnershipRegistry.Lease,
        block: suspend (Process) -> T,
    ): T {
        val registry = registryProvider()
        return watchProcess(
            process,
            destroyGraceMillis = registry.graceMillis,
            forceKiller = registry.forceKiller,
            forceWaitMillis = registry.forceWaitMillis,
            onCleanupResult = { exited -> lease.recordCleanup(exited) },
        ) {
            block(process)
        }
    }

    /**
     * Settles the retained process and optional lease. Returns `true` only when
     * a live process remains unresolved after bounded cleanup; in that case the
     * retained reference is kept for safety. Otherwise the reference and unused
     * lease are released.
     */
    suspend fun settle(lease: ProcessOwnershipRegistry.Lease?): Boolean {
        val process = retainedProcess
        if (process == null) {
            lease?.releaseIfUnused()
            return false
        }
        val residual = registryProvider().settleProcess(process, lease)
        if (!residual) {
            retainedProcess = null
        }
        return residual
    }

    internal data class AttachResult(
        val attached: Boolean,
        val cleanupExited: Boolean,
    )

    internal sealed interface LaunchResult {
        data object Skipped : LaunchResult

        data class Spawned(
            val process: Process?,
        ) : LaunchResult
    }
}
