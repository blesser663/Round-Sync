package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBanner
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncCard
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSectionLabel
import ca.pkay.rcloneexplorer.preferences.setServeAllowRemoteAccess
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch

private data class ServeDialogUiState(
    val selectedProtocol: Int = Rclone.SERVE_PROTOCOL_HTTP,
    val allowRemoteAccess: Boolean = false,
    val user: String = "",
    val password: String = "",
)

class ServeDialog : DialogFragment() {
    fun interface Callback {
        fun onServeOptionsSelected(
            protocol: Int,
            allowRemoteAccess: Boolean,
            user: String,
            password: String,
        )
    }

    private var formState by mutableStateOf(ServeDialogUiState())

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val settingsStore = requireContext().appContainer.settingsStore
        formState =
            ServeDialogUiState(
                selectedProtocol = savedInstanceState?.getInt(KEY_PROTOCOL) ?: Rclone.SERVE_PROTOCOL_HTTP,
                allowRemoteAccess =
                    savedInstanceState?.getBoolean(KEY_REMOTE)
                        ?: settingsStore.current().serveAllowRemoteAccess,
                user = savedInstanceState?.getString(KEY_USER).orEmpty(),
                password = savedInstanceState?.getString(KEY_PASS).orEmpty(),
            )

        return composeDialog {
            DialogTitle(stringResource(R.string.serve_dialog_title))
            ServeDialogBody(
                state = formState,
                onStateChange = { formState = it },
            )
            DialogButtons(
                negativeText = stringResource(R.string.cancel),
                positiveText = stringResource(R.string.ok),
                onNegative = { dismiss() },
                onPositive = {
                    val allowRemoteAccess = formState.allowRemoteAccess
                    // Detach the write from the dialog lifecycle so dismissing cannot drop it.
                    lifecycleScope.launch(NonCancellable) {
                        settingsStore.setServeAllowRemoteAccess(allowRemoteAccess)
                    }
                    host<Callback>().onServeOptionsSelected(
                        formState.selectedProtocol,
                        formState.allowRemoteAccess,
                        formState.user,
                        formState.password,
                    )
                    dismiss()
                },
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_PROTOCOL, formState.selectedProtocol)
        outState.putBoolean(KEY_REMOTE, formState.allowRemoteAccess)
        outState.putString(KEY_USER, formState.user)
        outState.putString(KEY_PASS, formState.password)
    }

    companion object {
        private const val KEY_PROTOCOL = "agent2_serve_protocol"
        private const val KEY_REMOTE = "agent2_serve_remote"
        private const val KEY_USER = "agent2_serve_user"
        private const val KEY_PASS = "agent2_serve_pass"
    }
}

@Composable
private fun ServeDialogBody(
    state: ServeDialogUiState,
    onStateChange: (ServeDialogUiState) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ServeProtocolSection(
            selectedProtocol = state.selectedProtocol,
            onProtocolChange = { onStateChange(state.copy(selectedProtocol = it)) },
        )
        RoundSyncCard(modifier = Modifier.fillMaxWidth()) {
            DialogToggleRow(
                label = stringResource(R.string.allow_remote_access),
                checked = state.allowRemoteAccess,
                onCheckedChange = { checked ->
                    onStateChange(state.copy(allowRemoteAccess = checked))
                },
            )
        }
        RoundSyncBanner(
            text =
                stringResource(
                    if (state.allowRemoteAccess) {
                        R.string.serve_dialog_remote_notice_enabled
                    } else {
                        R.string.serve_dialog_remote_notice_disabled
                    },
                ),
            tone =
                if (state.allowRemoteAccess) {
                    RoundSyncBannerTone.Warning
                } else {
                    RoundSyncBannerTone.Info
                },
            iconRes = R.drawable.ic_twotone_info_24,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        ServeAuthenticationSection(
            user = state.user,
            password = state.password,
            onUserChange = { onStateChange(state.copy(user = it)) },
            onPasswordChange = { onStateChange(state.copy(password = it)) },
        )
    }
}

@Composable
private fun ServeProtocolSection(
    selectedProtocol: Int,
    onProtocolChange: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        RoundSyncSectionLabel(stringResource(R.string.pick_a_protocol))
        RoundSyncCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                serveProtocolOptions.forEach { option ->
                    DialogRadioOption(
                        label = stringResource(option.labelRes),
                        selected = selectedProtocol == option.protocol,
                        onClick = { onProtocolChange(option.protocol) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ServeAuthenticationSection(
    user: String,
    password: String,
    onUserChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
) {
    var passwordVisible by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RoundSyncSectionLabel(stringResource(R.string.authentication))
        OutlinedTextField(
            value = user,
            onValueChange = onUserChange,
            label = { Text(stringResource(R.string.pref_proxy_user)) },
            supportingText = { Text(stringResource(R.string.optional)) },
            singleLine = true,
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                ),
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = { Text(stringResource(R.string.pref_proxy_password)) },
            supportingText = { Text(stringResource(R.string.optional)) },
            singleLine = true,
            visualTransformation =
                if (passwordVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
            trailingIcon = {
                DialogPasswordVisibilityIcon(
                    visible = passwordVisible,
                    onToggle = { passwordVisible = !passwordVisible },
                )
            },
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
