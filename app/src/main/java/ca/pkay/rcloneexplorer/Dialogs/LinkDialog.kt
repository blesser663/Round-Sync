package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncCard
import es.dmoral.toasty.Toasty

class LinkDialog : DialogFragment() {
    private val key = "ca.pkay.rcexplorer.LinkDialog.LINK_URL"

    fun setLinkUrl(url: String?) = apply { options.putString(key, url) }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val url = savedInstanceState?.getString(key) ?: arguments?.getString(key)
        return composeDialog {
            val context = LocalContext.current
            val copyLinkLabel = stringResource(R.string.agent2_copy_link)
            DialogTitle(stringResource(R.string.public_link))
            RoundSyncCard(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                            .clickable(
                                enabled = url != null,
                                onClickLabel = copyLinkLabel,
                                role = Role.Button,
                            ) {
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                if (clipboard != null && url != null) {
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Copied link", url))
                                    Toasty
                                        .info(
                                            context,
                                            context.getString(R.string.link_copied_to_clipboard),
                                            Toast.LENGTH_SHORT,
                                            true,
                                        ).show()
                                }
                            }.padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = url.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            color =
                                if (url != null) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                        )
                    }
                }
            }
            DialogButtons(
                negativeText = null,
                positiveText = stringResource(R.string.ok),
                onNegative = {},
                onPositive = { dismiss() },
            )
        }
    }
}
