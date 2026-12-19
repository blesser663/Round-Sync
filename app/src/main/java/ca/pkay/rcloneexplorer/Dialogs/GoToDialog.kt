package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncCard
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

class GoToDialog : DialogFragment() {
    interface Callbacks {
        fun onRootClicked(isSetAsDefault: Boolean)

        fun onHomeClicked(isSetAsDefault: Boolean)
    }

    private var isDefaultChecked by mutableStateOf(false)

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        isDefaultChecked = savedInstanceState?.getBoolean(KEY_CHECKED) ?: false
        val listener = host<Callbacks>()
        return composeDialog {
            DialogTitle(stringResource(R.string.dialog_go_to_title))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GoToDestination(
                    iconRes = R.drawable.ic_pound,
                    label = stringResource(R.string.sftp_root),
                    onClickLabel = stringResource(R.string.agent2_go_to_root),
                    onClick = {
                        dismiss()
                        listener.onRootClicked(isDefaultChecked)
                    },
                    modifier = Modifier.weight(1f),
                )
                GoToDestination(
                    iconRes = R.drawable.ic_home,
                    label = stringResource(R.string.sftp_home),
                    onClickLabel = stringResource(R.string.agent2_go_to_home),
                    onClick = {
                        dismiss()
                        listener.onHomeClicked(isDefaultChecked)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            RoundSyncCard(modifier = Modifier.fillMaxWidth()) {
                DialogToggleRow(
                    label = stringResource(R.string.set_default_for_all_sftp_ssh_remotes),
                    checked = isDefaultChecked,
                    onCheckedChange = { isDefaultChecked = it },
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_CHECKED, isDefaultChecked)
    }

    companion object {
        private const val KEY_CHECKED = "agent2_go_to_checked"
    }
}

@Composable
private fun GoToDestination(
    iconRes: Int,
    label: String,
    onClickLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.shapes.medium
    Surface(
        modifier =
            modifier
                .defaultMinSize(minHeight = 92.dp)
                .clip(shape)
                .clickable(
                    role = Role.Button,
                    onClickLabel = onClickLabel,
                    onClick = onClick,
                ),
        shape = shape,
        color = RoundSyncTokens.colors.softAccent,
        contentColor = MaterialTheme.colorScheme.primary,
        border = BorderStroke(1.dp, RoundSyncTokens.colors.border.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}
