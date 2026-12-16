@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

internal fun RemoteConfigFormState.startingSubmission(useOauth: Boolean): RemoteConfigFormState =
    copy(
        isSubmitting = true,
        authInProgress = useOauth,
        submissionInterrupted = false,
        missingRequiredFields = emptySet(),
    )

internal fun RemoteConfigFormState.finishingSubmission(): RemoteConfigFormState =
    copy(
        isSubmitting = false,
        authInProgress = false,
        submissionInterrupted = false,
        missingRequiredFields = emptySet(),
    )

internal fun RemoteConfigFormState.cancellingSubmission(wasActive: Boolean): RemoteConfigFormState =
    copy(
        isSubmitting = false,
        authInProgress = false,
        submissionInterrupted = submissionInterrupted || wasActive,
        missingRequiredFields =
            if (wasActive) {
                emptySet()
            } else {
                missingRequiredFields
            },
    )

internal fun RemoteConfigFormState.withValidationErrors(missingRequiredFields: Set<String>): RemoteConfigFormState =
    copy(missingRequiredFields = missingRequiredFields, revealedFields = missingRequiredFields)
