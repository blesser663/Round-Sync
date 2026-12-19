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

    private fun ShellHostActivity.assertNoSummaryBanner() {
        val summaryStrings =
            listOf(
                "wave8_permissions_summary_granted_title",
                "wave8_permissions_summary_granted_message",
                "wave8_permissions_summary_attention_title",
                "wave8_permissions_summary_attention_message",
            )
        val texts = texts()
        // Summary strings were removed from resources; ensure legacy copy never appears.
        listOf(
            "All permissions granted",
            "Round Sync has the access it needs.",
            "Permissions needed",
            "Some permissions still need your attention.",
        ).forEach { legacy ->
            assertFalse("Unexpected summary copy '$legacy'", texts.contains(legacy))
        }
        summaryStrings.forEach { name ->
            val id = resources.getIdentifier(name, "string", packageName)
            assertEquals("Summary resource '$name' should not be defined", 0, id)
        }
    }

    private fun ShellHostActivity.assertRowHeading(
        titleRes: Int,
        statusRes: Int,
    ) {
        val title = getString(titleRes)
        val status = getString(statusRes)
        val rowNode = nodes().firstOrNull { it.hasText(title) && it.hasText(status) }
        assertNotNull("Expected merged row '$title' with status '$status'", rowNode)
        assertTrue(
            "Permission row '$title' should be a heading",
            rowNode!!.config.contains(SemanticsProperties.Heading),
        )
        assertTrue(
            "Permission row '$title' status should be a polite live region",
            rowNode.config.contains(SemanticsProperties.LiveRegion) &&
                rowNode.config[SemanticsProperties.LiveRegion] == LiveRegionMode.Polite,
        )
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
        assertEquals(
            listOf(false, false, false),
            permissionRows(PermissionUiState()).map { it.granted },
        )
        assertEquals(
            listOf(true, true, true),
            permissionRows(
                PermissionUiState(
                    storageGranted = true,
                    notificationsGranted = true,
                    batteryOptimizationsExempt = true,
                ),
            ).map { it.granted },
        )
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
    fun mixedPermissionsExposeHeadingsStatusesDescriptionsAndNoSummaryBanner() {
        val activity =
            launch {
                PermissionScreen(
                    state =
                        PermissionUiState(
                            notificationsGranted = false,
                            batteryOptimizationsExempt = false,
                            storageGranted = true,
                        ),
                    onRequestStorage = {},
                    onOpenNotificationSettings = {},
                    onRequestBatteryOptimizations = {},
                )
            }
        activity.assertNoSummaryBanner()

        val needsAttention = R.string.wave8_permissions_status_needs_attention
        val granted = R.string.wave8_permissions_status_granted
        activity.assertRowHeading(R.string.permissions_notifications_label, needsAttention)
        activity.assertRowHeading(R.string.permissions_batteryoptimizations_label, needsAttention)
        activity.assertRowHeading(R.string.permissions_storage_label, granted)

        listOf(
            R.string.permissions_notifications_description,
            R.string.permissions_batteryoptimizations_description,
            R.string.permissions_storage_description,
        ).forEach { descriptionRes ->
            assertTrue(
                "Expected description for ${activity.getString(descriptionRes)}",
                activity.texts().contains(activity.getString(descriptionRes)),
            )
        }
        assertNotNull(activity.findAction(R.string.wave8_permissions_action_allow))
        assertNotNull(activity.findAction(R.string.wave8_permissions_action_review))
        assertNull(activity.findAction(R.string.wave8_permissions_action_grant))
        assertTrue(
            "Trailing actions should use concise mockup labels",
            activity.texts().contains(activity.getString(R.string.wave8_permissions_action_allow)) &&
                activity.texts().contains(activity.getString(R.string.wave8_permissions_action_review)),
        )
    }

    @Test
    fun missingPermissionsExposeTextActionsAndDispatchCallbacks() {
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
        activity.assertNoSummaryBanner()
        listOf(
            R.string.permissions_notifications_label,
            R.string.permissions_batteryoptimizations_label,
            R.string.permissions_storage_label,
        ).forEach { titleRes ->
            activity.assertRowHeading(titleRes, R.string.wave8_permissions_status_needs_attention)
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
        activity.assertNoSummaryBanner()
        listOf(
            R.string.permissions_notifications_label,
            R.string.permissions_batteryoptimizations_label,
            R.string.permissions_storage_label,
        ).forEach { titleRes ->
            activity.assertRowHeading(titleRes, R.string.wave8_permissions_status_granted)
        }
        listOf(
            R.string.wave8_permissions_action_allow,
            R.string.wave8_permissions_action_review,
            R.string.wave8_permissions_action_grant,
        ).forEach { labelRes ->
            assertNull(activity.findAction(labelRes))
            assertFalse(activity.texts().contains(activity.getString(labelRes)))
        }
    }

    @Test
    fun stateUpdatesReplaceStatusesAndActionsInPlace() {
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
        activity.assertRowHeading(
            R.string.permissions_notifications_label,
            R.string.wave8_permissions_status_needs_attention,
        )
        assertNotNull(activity.findAction(R.string.wave8_permissions_action_allow))

        state.value =
            PermissionUiState(
                storageGranted = true,
                notificationsGranted = true,
                batteryOptimizationsExempt = true,
            )
        flushComposeTasks(24)

        activity.assertNoSummaryBanner()
        val granted = activity.getString(R.string.wave8_permissions_status_granted)
        val needsAttention = activity.getString(R.string.wave8_permissions_status_needs_attention)
        assertTrue(activity.texts().contains(granted))
        assertFalse(activity.texts().contains(needsAttention))
        assertNull(activity.findAction(R.string.wave8_permissions_action_allow))
        activity.assertRowHeading(R.string.permissions_storage_label, R.string.wave8_permissions_status_granted)
    }
}
