package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd

/** The subset of rcd operations the SAF provider needs, isolated for testability. */
@Suppress("TooManyFunctions")
internal interface ProviderRcdClient {
    fun list(
        remoteName: String,
        path: String,
    ): Array<RcloneRcd.ListItem>?

    fun mkDir(
        remoteName: String,
        path: String,
    )

    fun moveFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: RcloneRcd.JobStatusHandler,
    )

    fun deleteFile(
        remoteName: String,
        path: String,
        handler: RcloneRcd.JobStatusHandler,
    )

    fun purge(
        remoteName: String,
        path: String,
        handler: RcloneRcd.JobStatusHandler,
    )

    fun copy(
        srcFs: String,
        dstFs: String,
        handler: RcloneRcd.JobStatusHandler,
    )

    fun copyFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: RcloneRcd.JobStatusHandler,
    )

    fun move(
        srcFs: String,
        dstFs: String,
        handler: RcloneRcd.JobStatusHandler,
    )

    fun submitMoveFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: RcloneRcd.JobStatusHandler,
    ): Int? {
        moveFile(srcRemoteName, srcPath, dstRemoteName, dstPath, handler)
        return null
    }

    fun submitDeleteFile(
        remoteName: String,
        path: String,
        handler: RcloneRcd.JobStatusHandler,
    ): Int? {
        deleteFile(remoteName, path, handler)
        return null
    }

    fun submitPurge(
        remoteName: String,
        path: String,
        handler: RcloneRcd.JobStatusHandler,
    ): Int? {
        purge(remoteName, path, handler)
        return null
    }

    fun submitCopy(
        srcFs: String,
        dstFs: String,
        handler: RcloneRcd.JobStatusHandler,
    ): Int? {
        copy(srcFs, dstFs, handler)
        return null
    }

    fun submitCopyFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: RcloneRcd.JobStatusHandler,
    ): Int? {
        copyFile(srcRemoteName, srcPath, dstRemoteName, dstPath, handler)
        return null
    }

    fun submitMove(
        srcFs: String,
        dstFs: String,
        handler: RcloneRcd.JobStatusHandler,
    ): Int? {
        move(srcFs, dstFs, handler)
        return null
    }

    fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse? = null

    fun stopJob(jobId: Int): Boolean = false
}

internal data class AcquiredRcdClient(
    val client: ProviderRcdClient,
    val generation: Long,
)

internal interface ProviderRcdGateway {
    fun acquire(): ProviderRcdClient?

    val generation: Long get() = 0L

    fun acquireSession(): AcquiredRcdClient? {
        val client = acquire() ?: return null
        return AcquiredRcdClient(client, generation)
    }

    fun notifyUseIfReady() {}
}

/** Adapts the shared [RcdSession] to the provider operation interface. */
internal class RcdSessionGateway(
    private val session: RcdSession,
) : ProviderRcdGateway {
    override fun acquire(): ProviderRcdClient? = session.acquire()?.let(::RcloneRcdClient)

    override val generation: Long
        get() = session.generation

    override fun acquireSession(): AcquiredRcdClient? =
        session.acquireWithGeneration()?.let { (rcd, generation) ->
            AcquiredRcdClient(RcloneRcdClient(rcd), generation)
        }

    override fun notifyUseIfReady() {
        session.notifyUseIfReady()
    }
}

@Suppress("TooManyFunctions")
private class RcloneRcdClient(
    private val rcd: RcloneRcd,
) : ProviderRcdClient {
    override fun list(
        remoteName: String,
        path: String,
    ): Array<RcloneRcd.ListItem>? = rcd.list(remoteName, path)

    override fun mkDir(
        remoteName: String,
        path: String,
    ) = rcd.mkDir(remoteName, path)

    override fun moveFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: RcloneRcd.JobStatusHandler,
    ) {
        rcd.moveFile(srcRemoteName, srcPath, dstRemoteName, dstPath, handler)
    }

    override fun deleteFile(
        remoteName: String,
        path: String,
        handler: RcloneRcd.JobStatusHandler,
    ) {
        rcd.deleteFile(remoteName, path, handler)
    }

    override fun purge(
        remoteName: String,
        path: String,
        handler: RcloneRcd.JobStatusHandler,
    ) {
        rcd.purge(remoteName, path, handler)
    }

    override fun copy(
        srcFs: String,
        dstFs: String,
        handler: RcloneRcd.JobStatusHandler,
    ) {
        rcd.copy(srcFs, dstFs, handler)
    }

    override fun copyFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: RcloneRcd.JobStatusHandler,
    ) {
        rcd.copyFile(srcRemoteName, srcPath, dstRemoteName, dstPath, handler)
    }

    override fun move(
        srcFs: String,
        dstFs: String,
        handler: RcloneRcd.JobStatusHandler,
    ) {
        rcd.move(srcFs, dstFs, handler)
    }

    override fun submitMoveFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: RcloneRcd.JobStatusHandler,
    ): Int? = rcd.moveFile(srcRemoteName, srcPath, dstRemoteName, dstPath, handler)

    override fun submitDeleteFile(
        remoteName: String,
        path: String,
        handler: RcloneRcd.JobStatusHandler,
    ): Int? = rcd.deleteFile(remoteName, path, handler)

    override fun submitPurge(
        remoteName: String,
        path: String,
        handler: RcloneRcd.JobStatusHandler,
    ): Int? = rcd.purge(remoteName, path, handler)

    override fun submitCopy(
        srcFs: String,
        dstFs: String,
        handler: RcloneRcd.JobStatusHandler,
    ): Int? = rcd.copy(srcFs, dstFs, handler)

    override fun submitCopyFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: RcloneRcd.JobStatusHandler,
    ): Int? = rcd.copyFile(srcRemoteName, srcPath, dstRemoteName, dstPath, handler)

    override fun submitMove(
        srcFs: String,
        dstFs: String,
        handler: RcloneRcd.JobStatusHandler,
    ): Int? = rcd.move(srcFs, dstFs, handler)

    override fun jobStatus(jobId: Int): RcloneRcd.JobStatusResponse? = rcd.getJobStatus(jobId)

    override fun stopJob(jobId: Int): Boolean = rcd.stopJob(jobId)
}
