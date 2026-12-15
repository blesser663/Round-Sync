package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.preferences.setServeAllowRemoteAccess
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
                    lifecycleScope.launch {
                        // Let the write finish even though dismissing the dialog ends its lifecycle.
                        withContext(NonCancellable) {
                            settingsStore.setServeAllowRemoteAccess(allowRemoteAccess)
                        }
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
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    Box(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ServeProtocolSection(
                selectedProtocol = state.selectedProtocol,
                onProtocolChange = { onStateChange(state.copy(selectedProtocol = it)) },
            )
            ServeRemoteAccessToggle(
                allowRemoteAccess = state.allowRemoteAccess,
                onAllowRemoteChange = { checked ->
                    onStateChange(state.copy(allowRemoteAccess = checked))
                    val messageRes =
                        if (checked) {
                            R.string.serve_dialog_remote_notice_enabled
                        } else {
                            R.string.serve_dialog_remote_notice_disabled
                        }
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(context.getString(messageRes))
                    }
                },
            )
            ServeAuthenticationSection(
                user = state.user,
                password = state.password,
                onUserChange = { onStateChange(state.copy(user = it)) },
                onPasswordChange = { onStateChange(state.copy(password = it)) },
            )
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun ServeProtocolSection(
    selectedProtocol: Int,
    onProtocolChange: (Int) -> Unit,
) {
    Column(modifier = Modifier.selectableGroup()) {
        serveProtocolOptions.forEach { option ->
            DialogRadioOption(
                label = stringResource(option.labelRes),
                selected = selectedProtocol == option.protocol,
                onClick = { onProtocolChange(option.protocol) },
            )
        }
    }
}

@Composable
private fun ServeRemoteAccessToggle(
    allowRemoteAccess: Boolean,
    onAllowRemoteChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(
                    value = allowRemoteAccess,
                    role = Role.Checkbox,
                    onValueChange = onAllowRemoteChange,
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = allowRemoteAccess,
            onCheckedChange = null,
        )
        Text(
            text = stringResource(R.string.allow_remote_access),
            modifier = Modifier.padding(start = 8.dp),
        )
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
    Text(
        text = stringResource(R.string.authentication),
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.titleMedium,
    )
    OutlinedTextField(
        value = user,
        onValueChange = onUserChange,
        label = { Text(stringResource(R.string.pref_proxy_user)) },
        supportingText = { Text(stringResource(R.string.optional)) },
        singleLine = true,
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
            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                Icon(
                    painter =
                        painterResource(
                            if (passwordVisible) {
                                R.drawable.ic_visibility_off_agent2
                            } else {
                                R.drawable.ic_visibility_agent2
                            },
                        ),
                    contentDescription =
                        stringResource(
                            if (passwordVisible) {
                                R.string.agent2_hide_password
                            } else {
                                R.string.agent2_show_password
                            },
                        ),
                )
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}
