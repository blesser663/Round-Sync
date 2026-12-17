package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.widget.ImageView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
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
        AndroidView(
            factory = { ctx ->
                ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = null
                }
            },
            update = { imageView ->
                if (imageView.tag != thumbnailSignature) {
                    clearThumbnail(imageView)
                    imageView.tag = thumbnailSignature
                    imageView.setImageResource(R.drawable.ic_file)
                    if (remote.type == RemoteItem.SAFW) {
                        bindSafThumbnail(context, imageView, item)
                    } else {
                        bindServerThumbnail(context, imageView, item, thumbnailParamsProvider)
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
        Glide.with(imageView.context.applicationContext).clear(imageView)
    } catch (e: Exception) {
        FLog.w(TAG, "clearThumbnail: failed to clear thumbnail request", e)
    }
}

private fun bindSafThumbnail(
    context: Context,
    imageView: ImageView,
    item: FileItem,
) {
    try {
        val contentUri = SafAccessProvider.getDirectServer(context).getDocumentUri("/" + item.path)
        Glide
            .with(context)
            .load(contentUri)
            .apply(thumbnailOptions(item))
            .thumbnail(0.1f)
            .into(imageView)
    } catch (e: FileAccessError) {
        FLog.e(TAG, "bindSafThumbnail: SAF error", e)
        imageView.setImageResource(R.drawable.ic_file)
    }
}

private fun bindServerThumbnail(
    context: Context,
    imageView: ImageView,
    item: FileItem,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val serverParams = thumbnailParamsProvider()
    val hiddenPath = serverParams[0]
    val serverPort = serverParams[1].toInt()
    val url = "http://127.0.0.1:$serverPort/$hiddenPath/${item.path}"
    Glide
        .with(context.applicationContext)
        .load(GlideUrl(url))
        .apply(thumbnailOptions(item))
        .thumbnail(0.1f)
        .into(imageView)
}

private fun thumbnailOptions(item: FileItem): RequestOptions =
    RequestOptions()
        .signature(ObjectKey(listOf(item.remote?.name, item.path, item.modTime, item.size)))
        .centerCrop()
        .diskCacheStrategy(DiskCacheStrategy.ALL)
        .placeholder(R.drawable.ic_file)
