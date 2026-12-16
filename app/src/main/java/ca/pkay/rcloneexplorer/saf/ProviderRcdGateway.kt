package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd

/** The subset of rcd operations the SAF provider needs, isolated for testability. */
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
}

internal interface ProviderRcdGateway {
    fun acquire(): ProviderRcdClient?

    fun notifyUseIfReady() {}
}

/** Adapts the shared [RcdSession] to the provider operation interface. */
internal class RcdSessionGateway(
    private val session: RcdSession,
) : ProviderRcdGateway {
    override fun acquire(): ProviderRcdClient? = session.acquire()?.let(::RcloneRcdClient)

    override fun notifyUseIfReady() {
        session.notifyUseIfReady()
    }
}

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
    ) = rcd.moveFile(srcRemoteName, srcPath, dstRemoteName, dstPath, handler)

    override fun deleteFile(
        remoteName: String,
        path: String,
        handler: RcloneRcd.JobStatusHandler,
    ) = rcd.deleteFile(remoteName, path, handler)

    override fun purge(
        remoteName: String,
        path: String,
        handler: RcloneRcd.JobStatusHandler,
    ) = rcd.purge(remoteName, path, handler)

    override fun copy(
        srcFs: String,
        dstFs: String,
        handler: RcloneRcd.JobStatusHandler,
    ) = rcd.copy(srcFs, dstFs, handler)

    override fun copyFile(
        srcRemoteName: String,
        srcPath: String,
        dstRemoteName: String,
        dstPath: String,
        handler: RcloneRcd.JobStatusHandler,
    ) = rcd.copyFile(srcRemoteName, srcPath, dstRemoteName, dstPath, handler)

    override fun move(
        srcFs: String,
        dstFs: String,
        handler: RcloneRcd.JobStatusHandler,
    ) = rcd.move(srcFs, dstFs, handler)
}
