package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.widget.ImageView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.FLog
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.signature.ObjectKey
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.file.FileAccessError

private const val TAG = "ExplorerThumbnails"

private val THUMBNAIL_SIZE = 24.dp

/**
 * Shared, immutable Glide options so every row does not rebuild the same request options.
 * A fractional `.thumbnail(0.1f)` preload is deliberately omitted: requests are already
 * overridden to the tiny row size, so a second placeholder decode would only add work.
 */
private val baseThumbnailOptions: RequestOptions =
    RequestOptions()
        .centerCrop()
        .diskCacheStrategy(DiskCacheStrategy.ALL)
        .placeholder(R.drawable.ic_file)
        .error(R.drawable.ic_file)

/** Cache key for a thumbnail; changes whenever the remote file identity or metadata changes. */
internal data class ThumbnailSignature(
    val remoteName: String?,
    val path: String,
    val modTime: Long,
    val size: Long,
    val sizePx: Int,
)

internal fun thumbnailSignatureFor(
    item: FileItem,
    sizePx: Int,
): ThumbnailSignature =
    ThumbnailSignature(
        remoteName = item.remote?.name,
        path = item.path,
        modTime = item.modTime,
        size = item.size,
        sizePx = sizePx,
    )

internal fun serverThumbnailUrl(
    serverParams: Array<String>,
    path: String,
): String {
    val hiddenPath = serverParams[0]
    val serverPort = serverParams[1].toInt()
    return "http://127.0.0.1:$serverPort/$hiddenPath/$path"
}

@Composable
internal fun ExplorerRowIconContent(
    item: FileItem,
    thumbnailEligible: Boolean,
    thumbnailSignature: String?,
    thumbnailParamsProvider: () -> Array<String>,
    iconTint: Color,
) {
    val context = LocalContext.current
    val remote = item.remote
    if (thumbnailEligible && thumbnailSignature != null && remote != null) {
        val thumbnailSizePx = with(LocalDensity.current) { THUMBNAIL_SIZE.roundToPx() }
        AndroidView(
            factory = { ctx ->
                ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = null
                }
            },
            update = { imageView ->
                val signature = thumbnailSignatureFor(item, thumbnailSizePx)
                if (imageView.tag != signature) {
                    clearThumbnail(imageView)
                    imageView.tag = signature
                    imageView.setImageResource(R.drawable.ic_file)
                    val target = ThumbnailTarget(context, imageView, signature, thumbnailSizePx)
                    if (remote.type == RemoteItem.SAFW) {
                        bindSafThumbnail(target, item.path)
                    } else {
                        bindServerThumbnail(target, item.path, thumbnailParamsProvider)
                    }
                }
            },
            onRelease = { imageView ->
                clearThumbnail(imageView)
            },
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Icon(
            painter =
                painterResource(
                    if (item.isDir) R.drawable.ic_folder else R.drawable.ic_file,
                ),
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Suppress("TooGenericExceptionCaught")
private fun clearThumbnail(imageView: ImageView) {
    imageView.tag = null
    try {
        Glide.with(imageView.context).clear(imageView)
    } catch (e: Exception) {
        FLog.w(TAG, "clearThumbnail: failed to clear thumbnail request", e)
    }
}

private class ThumbnailTarget(
    val context: Context,
    val imageView: ImageView,
    val signature: ThumbnailSignature,
    val sizePx: Int,
)

private fun bindSafThumbnail(
    target: ThumbnailTarget,
    path: String,
) {
    try {
        val contentUri = SafAccessProvider.getDirectServer(target.context).getDocumentUri("/" + path)
        Glide
            .with(target.context)
            .load(contentUri)
            .apply(baseThumbnailOptions)
            .override(target.sizePx, target.sizePx)
            .signature(ObjectKey(target.signature))
            .into(target.imageView)
    } catch (e: FileAccessError) {
        FLog.e(TAG, "bindSafThumbnail: SAF error", e)
        target.imageView.setImageResource(R.drawable.ic_file)
    }
}

private fun bindServerThumbnail(
    target: ThumbnailTarget,
    path: String,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val url = serverThumbnailUrl(thumbnailParamsProvider(), path)
    Glide
        .with(target.context)
        .load(GlideUrl(url))
        .apply(baseThumbnailOptions)
        .override(target.sizePx, target.sizePx)
        .signature(ObjectKey(target.signature))
        .into(target.imageView)
}
