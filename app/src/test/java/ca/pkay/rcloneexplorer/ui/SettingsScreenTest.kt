package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Settings.SettingsFragment
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsScreenTest {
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

    private fun launchSettings(
        status: SystemAccessStatus = SystemAccessStatus.Loading,
        onCategorySelected: (Int) -> Unit = {},
        onBackupAction: (String) -> Unit = {},
        onSystemAccessSelected: () -> Unit = {},
        onAboutSelected: () -> Unit = {},
    ): ShellHostActivity =
        launch {
            SettingsScreen(
                actions =
                    SettingsActions(
                        onCategorySelected = onCategorySelected,
                        onBackupAction = onBackupAction,
                        onSystemAccessSelected = onSystemAccessSelected,
                        onAboutSelected = onAboutSelected,
                    ),
                systemAccessStatus = status,
            )
        }

    private fun ShellHostActivity.nodes(): List<SemanticsNode> = composeView.semanticsNodes(merged = true)

    private fun ShellHostActivity.texts(): List<String> = nodes().flatMap { it.textValues() }

    private fun ShellHostActivity.row(titleRes: Int): SemanticsNode? {
        val title = getString(titleRes)
        return nodes().firstOrNull { node ->
            node.hasText(title) && node.config.contains(SemanticsActions.OnClick)
        }
    }

    private fun ShellHostActivity.assertHeading(text: String) {
        val node = nodes().firstOrNull { it.hasText(text) }
        assertNotNull("Expected heading '$text'", node)
        assertTrue(node!!.config.contains(SemanticsProperties.Heading))
    }

    private fun ShellHostActivity.assertSystemAccessSummary(
        titleRes: Int,
        expectedSummary: String,
    ): SemanticsNode {
        val node = row(titleRes)
        assertNotNull("Expected row '${getString(titleRes)}'", node)
        assertTrue(
            "Expected summary '$expectedSummary' in ${node!!.textValues()}",
            node.hasText(expectedSummary),
        )
        assertTrue(
            "Expected title '${getString(titleRes)}' in merged row",
            node.hasText(getString(titleRes)),
        )
        assertFalse(
            "Summary should not be duplicated through stateDescription",
            node.config.contains(SemanticsProperties.StateDescription),
        )
        return node
    }

    @Test
    fun homeShowsAppConfigurationAndAboutSectionsInOrder() {
        val activity = launchSettings(status = SystemAccessStatus.AllGranted)
        val expectedTitles =
            listOf(
                R.string.wave10_settings_section_app,
                R.string.settings_header_general,
                R.string.file_access,
                R.string.look_and_feel,
                R.string.notifications_pref_title,
                R.string.wave10_settings_system_access,
                R.string.logging_settings_header,
                R.string.wave10_settings_section_configuration,
                R.string.import_rclone_config,
                R.string.export_rclone_config,
                R.string.title_activity_about,
            )
        val nodes = activity.nodes()
        val indices =
            expectedTitles.map { titleRes ->
                val title = activity.getString(titleRes)
                val index = nodes.indexOfFirst { it.hasText(title) }
                assertTrue("Expected '$title' in Settings", index >= 0)
                index
            }
        assertEquals(
            "Settings sections and rows should follow the mockup order",
            indices.sorted(),
            indices,
        )
        assertEquals(expectedTitles.size, indices.distinct().size)
        activity.assertHeading(activity.getString(R.string.wave10_settings_section_app))
        activity.assertHeading(activity.getString(R.string.wave10_settings_section_configuration))
    }

    @Test
    fun rowsDispatchCategoryBackupSystemAccessAndAboutCallbacks() {
        var selectedCategory = -1
        var selectedBackup = ""
        var systemAccessClicks = 0
        var aboutClicks = 0
        val activity =
            launchSettings(
                status = SystemAccessStatus.AllGranted,
                onCategorySelected = { selectedCategory = it },
                onBackupAction = { selectedBackup = it },
                onSystemAccessSelected = { systemAccessClicks++ },
                onAboutSelected = { aboutClicks++ },
            )

        assertTrue(rowOrFail(activity, R.string.settings_header_general).click())
        assertEquals(SettingsFragment.GENERAL_SETTINGS, selectedCategory)

        assertTrue(rowOrFail(activity, R.string.file_access).click())
        assertEquals(SettingsFragment.FILE_ACCESS_SETTINGS, selectedCategory)

        assertTrue(rowOrFail(activity, R.string.look_and_feel).click())
        assertEquals(SettingsFragment.LOOK_AND_FEEL_SETTINGS, selectedCategory)

        assertTrue(rowOrFail(activity, R.string.notifications_pref_title).click())
        assertEquals(SettingsFragment.NOTIFICATION_SETTINGS, selectedCategory)

        assertTrue(rowOrFail(activity, R.string.logging_settings_header).click())
        assertEquals(SettingsFragment.LOGGING_SETTINGS, selectedCategory)

        assertTrue(rowOrFail(activity, R.string.import_rclone_config).click())
        assertEquals(MainActivity.MAIN_ACTIVITY_START_IMPORT, selectedBackup)

        assertTrue(rowOrFail(activity, R.string.export_rclone_config).click())
        assertEquals(MainActivity.MAIN_ACTIVITY_START_EXPORT, selectedBackup)

        assertTrue(rowOrFail(activity, R.string.wave10_settings_system_access).click())
        assertEquals(1, systemAccessClicks)

        assertTrue(rowOrFail(activity, R.string.title_activity_about).click())
        assertEquals(1, aboutClicks)
    }

    private fun rowOrFail(
        activity: ShellHostActivity,
        titleRes: Int,
    ): SemanticsNode {
        val row = activity.row(titleRes)
        assertNotNull("Expected row for ${activity.getString(titleRes)}", row)
        return row!!
    }

    @Test
    fun systemAccessRowShowsNeedAttentionSingularAndPluralSummaries() {
        val singularActivity = launchSettings(status = SystemAccessStatus.NeedsAttention(1))
        val singularSummary =
            singularActivity.resources.getQuantityString(
                R.plurals.wave10_settings_system_access_attention,
                1,
                1,
            )
        val singularNode =
            singularActivity.assertSystemAccessSummary(
                R.string.wave10_settings_system_access,
                singularSummary,
            )
        assertEquals(Role.Button, singularNode.config[SemanticsProperties.Role])

        val pluralActivity = launchSettings(status = SystemAccessStatus.NeedsAttention(2))
        val pluralSummary =
            pluralActivity.resources.getQuantityString(
                R.plurals.wave10_settings_system_access_attention,
                2,
                2,
            )
        val pluralNode =
            pluralActivity.assertSystemAccessSummary(
                R.string.wave10_settings_system_access,
                pluralSummary,
            )
        assertEquals(Role.Button, pluralNode.config[SemanticsProperties.Role])
        assertTrue(singularSummary != pluralSummary)
    }

    @Test
    fun systemAccessRowShowsAllGrantedLoadingAndUnavailableSummaries() {
        val grantedActivity = launchSettings(status = SystemAccessStatus.AllGranted)
        val allGranted = grantedActivity.getString(R.string.wave10_settings_system_access_all_granted)
        grantedActivity.assertSystemAccessSummary(
            R.string.wave10_settings_system_access,
            allGranted,
        )

        val loadingActivity = launchSettings(status = SystemAccessStatus.Loading)
        val loadingSummary = loadingActivity.getString(R.string.wave8_permissions_loading)
        loadingActivity.assertSystemAccessSummary(
            R.string.wave10_settings_system_access,
            loadingSummary,
        )

        val unavailableActivity = launchSettings(status = SystemAccessStatus.Unavailable)
        val unavailableSummary =
            unavailableActivity.getString(R.string.wave10_settings_system_access_unavailable)
        unavailableActivity.assertSystemAccessSummary(
            R.string.wave10_settings_system_access,
            unavailableSummary,
        )
    }

    @Test
    fun systemAccessStatusMapsPermissionFlagsToAttentionCount() {
        assertEquals(
            SystemAccessStatus.AllGranted,
            SystemAccessStatus.from(
                storageGranted = true,
                notificationsGranted = true,
                batteryOptimizationsExempt = true,
            ),
        )
        assertEquals(
            SystemAccessStatus.NeedsAttention(1),
            SystemAccessStatus.from(
                storageGranted = true,
                notificationsGranted = false,
                batteryOptimizationsExempt = true,
            ),
        )
        assertEquals(
            SystemAccessStatus.NeedsAttention(2),
            SystemAccessStatus.from(
                storageGranted = true,
                notificationsGranted = false,
                batteryOptimizationsExempt = false,
            ),
        )
        assertEquals(
            SystemAccessStatus.NeedsAttention(3),
            SystemAccessStatus.from(
                storageGranted = false,
                notificationsGranted = false,
                batteryOptimizationsExempt = false,
            ),
        )
    }

    @Test
    fun homeUsesMockupLabels() {
        val activity = launchSettings(status = SystemAccessStatus.AllGranted)
        assertEquals("File access", activity.getString(R.string.file_access))
        assertEquals("Look & feel", activity.getString(R.string.look_and_feel))
        assertEquals("Import configuration", activity.getString(R.string.import_rclone_config))
        assertEquals("Export configuration", activity.getString(R.string.export_rclone_config))
        assertEquals("General", activity.getString(R.string.settings_header_general))
        assertEquals("Notifications", activity.getString(R.string.notifications_pref_title))
        assertEquals("Logging", activity.getString(R.string.logging_settings_header))
        assertEquals("About", activity.getString(R.string.title_activity_about))
        assertEquals("System access", activity.getString(R.string.wave10_settings_system_access))
        assertEquals("App", activity.getString(R.string.wave10_settings_section_app))
        assertEquals("Configuration", activity.getString(R.string.wave10_settings_section_configuration))
        val texts = activity.texts()
        listOf(
            R.string.file_access,
            R.string.look_and_feel,
            R.string.import_rclone_config,
            R.string.export_rclone_config,
        ).forEach { titleRes ->
            assertTrue("Expected label '${activity.getString(titleRes)}'", texts.contains(activity.getString(titleRes)))
        }
    }

    @Test
    fun homeRowsHaveNoStaticSubtitlesExceptSystemAccessSummary() {
        val activity = launchSettings(status = SystemAccessStatus.AllGranted)
        val summary = activity.getString(R.string.wave10_settings_system_access_all_granted)
        settingsEntries.forEach { entry ->
            val row = rowOrFail(activity, entry.titleRes)
            val title = activity.getString(entry.titleRes)
            if (entry.destination == SettingsDestination.SystemAccess) {
                assertEquals(listOf(title, summary), row.textValues())
            } else {
                assertEquals(
                    "Row '$title' should only expose its title without a static subtitle",
                    listOf(title),
                    row.textValues(),
                )
            }
        }
        val legacySubtitles =
            listOf(
                R.string.generalSettingsDescription,
                R.string.fileAccessSettingsDescription,
                R.string.theminSettingsDescription,
                R.string.notificationSettingsDescription,
                R.string.loggingSettingsDescription,
                R.string.importSettingsDescription,
                R.string.exportSettingsDescription,
            ).map { activity.getString(it) }
        val texts = activity.texts()
        legacySubtitles.forEach { subtitle ->
            assertFalse("Unexpected static subtitle '$subtitle'", texts.contains(subtitle))
        }
    }

    @Test
    fun loadingStatusKeepsAllEntriesAccessible() {
        val activity = launchSettings(status = SystemAccessStatus.Loading)
        flushComposeTasks()
        settingsEntries.forEach { entry ->
            val row = activity.row(entry.titleRes)
            assertNotNull("Expected row for ${activity.getString(entry.titleRes)}", row)
            assertEquals(Role.Button, row!!.config[SemanticsProperties.Role])
            assertTrue(row.config.contains(SemanticsActions.OnClick))
        }
        activity.assertSystemAccessSummary(
            R.string.wave10_settings_system_access,
            activity.getString(R.string.wave8_permissions_loading),
        )
        assertTrue(activity.texts().contains(activity.getString(R.string.wave8_permissions_loading)))
    }
}
