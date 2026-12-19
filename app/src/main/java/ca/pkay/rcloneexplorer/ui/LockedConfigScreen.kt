package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncIntroPanel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing

internal const val LOCKED_CONFIG_UNLOCK_TAG = "locked_config_unlock"

/**
 * Full-screen locked configuration surface. Uses safeDrawing insets so system bars, display
 * cutouts and gesture areas never obscure the lock message or unlock action. The password prompt
 * is hosted in its own dialog window, which handles software keyboard avoidance separately.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun LockedConfigScreen(
    onUnlockClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val screenTag =
        remember(context) {
            "${context.packageName}:id/${context.resources.getResourceEntryName(R.id.locked_config)}"
        }
    Surface(
        modifier =
            modifier
                .fillMaxSize()
                .testTag(screenTag)
                .semantics { testTagsAsResourceId = true },
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Consume touches across the whole surface, including system-bar/cutout strips.
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .pointerInput(Unit) {
                            detectTapGestures { }
                        },
            )
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = RoundSyncSpacing.Large, vertical = RoundSyncSpacing.Large),
                contentAlignment = Alignment.Center,
            ) {
                RoundSyncIntroPanel(
                    title = stringResource(R.string.configuration_is_password_protected),
                    iconRes = R.drawable.ic_lock,
                ) {
                    RoundSyncButton(
                        text = stringResource(R.string.press_to_unlock),
                        onClick = onUnlockClick,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag(LOCKED_CONFIG_UNLOCK_TAG),
                    )
                }
            }
        }
    }
}
