package ca.pkay.rcloneexplorer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
internal fun explorerResourceTag(id: Int): String {
    val context = LocalContext.current
    return remember(context, id) { resourceTag(context, id) }
}

private fun resourceTag(
    context: Context,
    id: Int,
): String = "${context.packageName}:id/${context.resources.getResourceEntryName(id)}"
