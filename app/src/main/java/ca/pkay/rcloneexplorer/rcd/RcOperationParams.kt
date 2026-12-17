@file:Suppress("VariableNaming", "ktlint:standard:backing-property-naming")

package ca.pkay.rcloneexplorer.rcd

import java.util.HashMap

/** Marker interface for RC request parameters. */
internal interface RcOpParam

internal class NoParamRcOpParam : RcOpParam

internal class CacheExpireRcOpParam(
    @JvmField var remote: String,
    @JvmField var withData: Boolean,
) : RcOpParam

internal class CacheFetchRcOpParam(
    @JvmField var chunks: String,
    @JvmField var file: String,
) : RcOpParam

internal class ConfigCreateRcOpParam(
    @JvmField var name: String,
    @JvmField var type: String,
    @JvmField var parameters: HashMap<String, String>,
) : RcOpParam

internal class SyncRcOpParam(
    @JvmField var srcFs: String,
    @JvmField var dstFs: String,
) : RcOpParam {
    @JvmField
    var _async = true
}

internal class CopyRcOpParam(
    @JvmField var srcFs: String,
    @JvmField var dstFs: String,
) : RcOpParam {
    @JvmField
    var _async = true
}

internal class CopyFileRcOpParam(
    @JvmField var srcRemote: String,
    @JvmField var srcFs: String,
    @JvmField var dstRemote: String,
    @JvmField var dstFs: String,
) : RcOpParam {
    @JvmField
    var _async = true
}

internal class MoveRcOpParam(
    @JvmField var srcFs: String,
    @JvmField var dstFs: String,
    @JvmField var deleteEmptySrcDirs: Boolean,
    @JvmField var createEmptySrcDirs: Boolean = false,
) : RcOpParam {
    @JvmField
    var _async = true

    companion object {
        /**
         * Directory moves must recreate empty source directories at the destination and remove
         * them from the source, including on backends that fall back to copy/delete semantics.
         */
        fun forDirectoryMove(
            srcFs: String,
            dstFs: String,
        ): MoveRcOpParam =
            MoveRcOpParam(
                srcFs = srcFs,
                dstFs = dstFs,
                deleteEmptySrcDirs = true,
                createEmptySrcDirs = true,
            )
    }
}

internal class MoveFileRcOpParam(
    @JvmField var srcFs: String,
    @JvmField var srcRemote: String,
    @JvmField var dstFs: String,
    @JvmField var dstRemote: String,
) : RcOpParam {
    @JvmField
    var _async = true
}

internal class DeleteRcOpParam(
    @JvmField var fs: String,
) : RcOpParam

internal class DeleteFileRcOpParam(
    @JvmField var fs: String,
    @JvmField var remote: String,
) : RcOpParam {
    @JvmField
    var _async = true
}

internal class FsInfoRcOpParam(
    @JvmField var fs: String,
) : RcOpParam

internal class ListRcOpParam(
    @JvmField var fs: String,
    @JvmField var remote: String,
) : RcOpParam

internal class MkDirRcOpParam(
    @JvmField var fs: String,
    @JvmField var remote: String,
) : RcOpParam

internal class RmDirRcOpParam(
    @JvmField var fs: String,
    @JvmField var remote: String,
) : RcOpParam

internal class PurgeRcOpParam(
    @JvmField var fs: String,
    @JvmField var remote: String,
) : RcOpParam {
    @JvmField
    var _async = true
}

internal class RmDirsRcOpParam(
    @JvmField var fs: String,
    @JvmField var remote: String,
    @JvmField var leaveRoot: Boolean = false,
) : RcOpParam

internal class PublicLinkRcOpParam(
    @JvmField var fs: String,
    @JvmField var remote: String,
) : RcOpParam

internal class JobStatusRcOpParam(
    @JvmField var jobid: Int,
) : RcOpParam

internal class AboutRcOpParam(
    @JvmField var fs: String,
) : RcOpParam
