package ca.pkay.rcloneexplorer.onboarding

import android.content.Context
import androidx.annotation.IdRes

internal fun onboardingResourceIdTag(
    context: Context,
    @IdRes id: Int,
): String = "${context.packageName}:id/${context.resources.getResourceEntryName(id)}"
