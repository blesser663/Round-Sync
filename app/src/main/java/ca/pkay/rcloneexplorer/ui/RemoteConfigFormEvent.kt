package ca.pkay.rcloneexplorer.ui

internal sealed interface RemoteConfigFormEvent {
    data class RemoteNameChanged(
        val value: String,
    ) : RemoteConfigFormEvent

    data class FieldValueChanged(
        val name: String,
        val value: String,
    ) : RemoteConfigFormEvent

    data class SizeSuffixNumberChanged(
        val name: String,
        val value: String,
    ) : RemoteConfigFormEvent

    data class SizeSuffixSuffixChanged(
        val name: String,
        val value: String,
    ) : RemoteConfigFormEvent

    data object ToggleAdvancedOptions : RemoteConfigFormEvent

    data object Next : RemoteConfigFormEvent

    data object CancelAuth : RemoteConfigFormEvent
}
