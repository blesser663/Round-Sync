package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.Fragments.PermissionScreen
import ca.pkay.rcloneexplorer.Fragments.PermissionUiState
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PermissionScreenTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launch(content: @Composable () -> Unit): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.showContent {
                    RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                        content()
                    }
                }
            }

    private fun ShellHostActivity.nodes() = composeView.semanticsNodes(merged = true)

    private fun ShellHostActivity.texts() = nodes().flatMap { it.textValues() }

    private fun ShellHostActivity.findAction(labelRes: Int) =
        nodes().firstOrNull { node ->
            node.hasText(getString(labelRes)) &&
                node.config.contains(SemanticsActions.OnClick)
        }

    private fun ShellHostActivity.invokeAction(labelRes: Int) {
        val action = checkNotNull(findAction(labelRes))
        action.config[SemanticsActions.OnClick].action?.invoke()
    }

    @Test
    fun rowsStayInStableOrderAndExposePerPermissionCopy() {
        val state =
            PermissionUiState(
                storageGranted = true,
                notificationsGranted = false,
                batteryOptimizationsExempt = true,
            )
        val rows = permissionRows(state)
        assertEquals(
            listOf(
                PermissionType.NOTIFICATIONS,
                PermissionType.BATTERY_OPTIMIZATION,
                PermissionType.STORAGE,
            ),
            rows.map { it.type },
        )
        assertEquals(listOf(false, true, true), rows.map { it.granted })
        assertEquals(
            listOf(
                R.string.permissions_notifications_label,
                R.string.permissions_batteryoptimizations_label,
                R.string.permissions_storage_label,
            ),
            rows.map { it.titleRes },
        )
        assertEquals(
            listOf(
                R.string.permissions_notifications_description,
                R.string.permissions_batteryoptimizations_description,
                R.string.permissions_storage_description,
            ),
            rows.map { it.descriptionRes },
        )
        assertEquals(
            listOf(
                R.string.wave8_permissions_action_allow,
                R.string.wave8_permissions_action_review,
                R.string.wave8_permissions_action_grant,
            ),
            rows.map { it.actionLabelRes },
        )
        val summary = permissionSummary(state)
        assertFalse(summary.allGranted)
        assertEquals(1, summary.attentionCount)
        assertEquals(R.string.wave8_permissions_summary_attention_title, summary.titleRes)
        assertEquals(R.drawable.ic_twotone_error_24, summary.iconRes)
    }

    @Test
    fun summarySwitchesToGrantedToneOnlyWhenEveryPermissionIsGranted() {
        val attentionSummary = permissionSummary(PermissionUiState())
        assertFalse(attentionSummary.allGranted)
        assertEquals(3, attentionSummary.attentionCount)

        val grantedSummary =
            permissionSummary(
                PermissionUiState(
                    storageGranted = true,
                    notificationsGranted = true,
                    batteryOptimizationsExempt = true,
                ),
            )
        assertTrue(grantedSummary.allGranted)
        assertEquals(0, grantedSummary.attentionCount)
        assertEquals(R.string.wave8_permissions_summary_granted_title, grantedSummary.titleRes)
        assertEquals(R.drawable.ic_twotone_check_circle_24, grantedSummary.iconRes)
    }

    @Test
    fun loadingStateShowsAccessibleProgressLabel() {
        val activity =
            launch {
                PermissionScreen(
                    state = PermissionUiState(loading = true),
                    onRequestStorage = {},
                    onOpenNotificationSettings = {},
                    onRequestBatteryOptimizations = {},
                )
            }
        val loadingLabel = activity.getString(R.string.wave8_permissions_loading)
        assertTrue(
            activity.nodes().any { it.contentDescriptions().contains(loadingLabel) },
        )
        assertTrue(activity.texts().contains(loadingLabel))
    }

    @Test
    fun missingPermissionsExposeSummaryMergedRowsAndStatus() {
        val activity =
            launch {
                PermissionScreen(
                    state = PermissionUiState(),
                    onRequestStorage = {},
                    onOpenNotificationSettings = {},
                    onRequestBatteryOptimizations = {},
                )
            }
        val nodes = activity.nodes()
        val texts = activity.texts()
        val summaryTitle = activity.getString(R.string.wave8_permissions_summary_attention_title)
        assertTrue(texts.contains(summaryTitle))
        assertTrue(texts.contains(activity.getString(R.string.wave8_permissions_summary_attention_message)))
        val summaryHeading = nodes.firstOrNull { it.hasText(summaryTitle) }
        assertNotNull("Summary header should expose its title", summaryHeading)
        assertTrue(summaryHeading!!.config.contains(SemanticsProperties.Heading))
        assertTrue(
            "Summary header should announce permission changes",
            summaryHeading.config.contains(SemanticsProperties.LiveRegion) &&
                summaryHeading.config[SemanticsProperties.LiveRegion] == LiveRegionMode.Polite,
        )

        val needsAttention = activity.getString(R.string.wave8_permissions_status_needs_attention)
        val rowTitles =
            listOf(
                R.string.permissions_notifications_label,
                R.string.permissions_batteryoptimizations_label,
                R.string.permissions_storage_label,
            )
        rowTitles.forEach { titleRes ->
            val title = activity.getString(titleRes)
            val rowNode = nodes.firstOrNull { it.hasText(title) && it.hasText(needsAttention) }
            assertNotNull("Expected merged status row for '$title'", rowNode)
            assertTrue(
                "Permission title '$title' should be a heading",
                rowNode!!.config.contains(SemanticsProperties.Heading),
            )
        }

        listOf(
            R.string.permissions_notifications_description,
            R.string.permissions_batteryoptimizations_description,
            R.string.permissions_storage_description,
        ).forEach { descriptionRes ->
            assertTrue(
                "Expected description for ${activity.getString(descriptionRes)}",
                texts.contains(activity.getString(descriptionRes)),
            )
        }
    }

    @Test
    fun missingPermissionsExposeActionButtonsAndDispatchCallbacks() {
        var storageRequests = 0
        var notificationRequests = 0
        var batteryRequests = 0
        val activity =
            launch {
                PermissionScreen(
                    state = PermissionUiState(),
                    onRequestStorage = { storageRequests++ },
                    onOpenNotificationSettings = { notificationRequests++ },
                    onRequestBatteryOptimizations = { batteryRequests++ },
                )
            }
        val actionLabels =
            listOf(
                R.string.wave8_permissions_action_allow,
                R.string.wave8_permissions_action_review,
                R.string.wave8_permissions_action_grant,
            )
        actionLabels.forEach { labelRes ->
            val action = activity.findAction(labelRes)
            assertNotNull("Expected action for ${activity.getString(labelRes)}", action)
            assertEquals(Role.Button, action!!.config[SemanticsProperties.Role])
            assertTrue(action.hasText(activity.getString(labelRes)))
            assertFalse(
                "Button label should not be overridden by content description",
                action.config.contains(SemanticsProperties.ContentDescription),
            )
        }

        activity.invokeAction(R.string.wave8_permissions_action_allow)
        activity.invokeAction(R.string.wave8_permissions_action_review)
        activity.invokeAction(R.string.wave8_permissions_action_grant)
        assertEquals(1, notificationRequests)
        assertEquals(1, batteryRequests)
        assertEquals(1, storageRequests)
    }

    @Test
    fun allGrantedStateShowsGrantedRowsWithoutActions() {
        val activity =
            launch {
                PermissionScreen(
                    state =
                        PermissionUiState(
                            storageGranted = true,
                            notificationsGranted = true,
                            batteryOptimizationsExempt = true,
                        ),
                    onRequestStorage = {},
                    onOpenNotificationSettings = {},
                    onRequestBatteryOptimizations = {},
                )
            }
        val nodes = activity.nodes()
        val texts = activity.texts()
        val summaryTitle = activity.getString(R.string.wave8_permissions_summary_granted_title)
        assertTrue(texts.contains(summaryTitle))
        assertTrue(
            nodes.firstOrNull { it.hasText(summaryTitle) }!!.config.contains(SemanticsProperties.Heading),
        )
        val granted = activity.getString(R.string.wave8_permissions_status_granted)
        listOf(
            R.string.permissions_notifications_label,
            R.string.permissions_batteryoptimizations_label,
            R.string.permissions_storage_label,
        ).forEach { titleRes ->
            val rowNode = nodes.firstOrNull { it.hasText(activity.getString(titleRes)) && it.hasText(granted) }
            assertNotNull("Expected granted row for ${activity.getString(titleRes)}", rowNode)
        }
        listOf(
            R.string.wave8_permissions_action_allow,
            R.string.wave8_permissions_action_review,
            R.string.wave8_permissions_action_grant,
        ).forEach { labelRes ->
            assertNull(activity.findAction(labelRes))
        }
    }

    @Test
    fun summaryLiveRegionUpdatesWhenPermissionStateChanges() {
        val state = mutableStateOf(PermissionUiState())
        val activity =
            launch {
                PermissionScreen(
                    state = state.value,
                    onRequestStorage = {},
                    onOpenNotificationSettings = {},
                    onRequestBatteryOptimizations = {},
                )
            }
        val attentionTitle = activity.getString(R.string.wave8_permissions_summary_attention_title)
        assertTrue(activity.texts().contains(attentionTitle))

        state.value =
            PermissionUiState(
                storageGranted = true,
                notificationsGranted = true,
                batteryOptimizationsExempt = true,
            )
        flushComposeTasks(24)

        val grantedTitle = activity.getString(R.string.wave8_permissions_summary_granted_title)
        assertTrue(activity.texts().contains(grantedTitle))
        assertFalse(activity.texts().contains(attentionTitle))
    }
}
