package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncAdaptiveContent
import ca.pkay.rcloneexplorer.designsystem.RoundSyncGroupedList
import ca.pkay.rcloneexplorer.designsystem.RoundSyncListDivider
import ca.pkay.rcloneexplorer.designsystem.RoundSyncListRow
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTopAppBar
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AboutActivity : AppCompatActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val content =
            ComposeView(this).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    RoundSyncHostTheme {
                        Scaffold(
                            topBar = {
                                RoundSyncTopAppBar(
                                    title = stringResource(R.string.title_activity_about),
                                    onBack = { onBackPressedDispatcher.onBackPressed() },
                                )
                            },
                        ) { padding ->
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .padding(padding),
                            ) {
                                AboutContent(
                                    versionName = BuildConfig.VERSION_NAME,
                                    onOpenLink = ::openLink,
                                    onChangelog = {
                                        startActivity(
                                            Intent(this@AboutActivity, ChangelogActivity::class.java),
                                        )
                                    },
                                    onContributors = {
                                        startActivity(Intent(this@AboutActivity, ContributorActivity::class.java))
                                    },
                                    onLibraries = {
                                        startActivity(
                                            Intent(this@AboutActivity, AboutLibsActivity::class.java),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        setContentView(content)
    }

    private fun openLink(url: String) {
        ActivityHelper.tryStartActivity(this, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}

@Suppress("LongParameterList")
@Composable
internal fun AboutContent(
    versionName: String,
    onOpenLink: (String) -> Unit,
    onChangelog: () -> Unit,
    onContributors: () -> Unit,
    onLibraries: () -> Unit,
    rcloneVersionOverride: String? = null,
) {
    val context = LocalContext.current
    var rcloneVersion by remember(rcloneVersionOverride) { mutableStateOf(rcloneVersionOverride.orEmpty()) }
    var rcloneVersionLoaded by remember(rcloneVersionOverride) { mutableStateOf(rcloneVersionOverride != null) }
    LaunchedEffect(rcloneVersionOverride) {
        if (rcloneVersionOverride == null) {
            rcloneVersion =
                withContext(Dispatchers.IO) {
                    context.appContainer.rclone.getRcloneVersion()
                }
            rcloneVersionLoaded = true
        }
    }
    val rcloneVersionDisplay =
        when {
            rcloneVersion.isNotBlank() -> rcloneVersion
            rcloneVersionLoaded -> "—"
            else -> stringResource(R.string.about_version_pending)
        }

    RoundSyncAdaptiveContent(maxWidth = RoundSyncSpacing.FormContentMaxWidth) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = RoundSyncSpacing.PageHorizontal)
                    .padding(top = RoundSyncSpacing.Medium, bottom = RoundSyncSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Medium),
        ) {
            AboutHero()
            AboutVersionSection(
                versionName = versionName,
                rcloneVersionDisplay = rcloneVersionDisplay,
            )
            AboutNavigationSection(
                onChangelog = onChangelog,
                onContributors = onContributors,
                onLibraries = onLibraries,
            )
            AboutSupportSection(onOpenLink = onOpenLink)
            AboutMaintainersSection(onOpenLink = onOpenLink)
        }
    }
}

@Composable
private fun AboutVersionSection(
    versionName: String,
    rcloneVersionDisplay: String,
) {
    RoundSyncGroupedList(modifier = Modifier.fillMaxWidth()) {
        AboutInfoRow(
            label = stringResource(R.string.app_version),
            value = versionName,
            icon = R.drawable.ic_info_outline,
        )
        RoundSyncListDivider(startIndent = 60.dp)
        AboutInfoRow(
            label = stringResource(R.string.rclone_version),
            value = rcloneVersionDisplay,
            icon = R.drawable.ic_terminal,
        )
    }
}

@Composable
private fun AboutNavigationSection(
    onChangelog: () -> Unit,
    onContributors: () -> Unit,
    onLibraries: () -> Unit,
) {
    RoundSyncGroupedList(modifier = Modifier.fillMaxWidth()) {
        AboutActionRow(
            label = stringResource(R.string.changelog),
            icon = R.drawable.ic_changelog,
            onClick = onChangelog,
            showDivider = true,
        )
        AboutActionRow(
            label = stringResource(R.string.license_and_contributors),
            icon = R.drawable.ic_contributor,
            onClick = onContributors,
            showDivider = true,
        )
        AboutActionRow(
            label = stringResource(R.string.credits_libraries),
            icon = R.drawable.ic_libraries,
            onClick = onLibraries,
        )
    }
}

@Composable
private fun AboutSupportSection(onOpenLink: (String) -> Unit) {
    val githubAppUrl = stringResource(R.string.github_app_url)
    val githubIssueUrl = stringResource(R.string.github_issue_url)
    RoundSyncGroupedList(modifier = Modifier.fillMaxWidth()) {
        AboutActionRow(
            label = stringResource(R.string.star_on_github),
            icon = R.drawable.ic_mark_github,
            onClick = { onOpenLink(githubAppUrl) },
            showDivider = true,
        )
        AboutActionRow(
            label = stringResource(R.string.report_a_bug),
            icon = R.drawable.ic_bug_report,
            onClick = { onOpenLink(githubIssueUrl) },
        )
    }
}

@Composable
private fun AboutMaintainersSection(onOpenLink: (String) -> Unit) {
    val githubAuthorUrl = stringResource(R.string.github_author_url)
    val githubOldMaintainerUrl = stringResource(R.string.github_old_maintainer_url)
    val githubMaintainerUrl = stringResource(R.string.github_maintainer_url)
    RoundSyncGroupedList(modifier = Modifier.fillMaxWidth()) {
        MaintainerRow(
            heading = stringResource(R.string.maintainer),
            name = stringResource(R.string.maintainer_name),
            onFollow = { onOpenLink(githubMaintainerUrl) },
        )
        RoundSyncListDivider(startIndent = 60.dp)
        MaintainerRow(
            heading = stringResource(R.string.old_maintainer),
            name = stringResource(R.string.old_maintainer_name),
            onFollow = { onOpenLink(githubOldMaintainerUrl) },
        )
        RoundSyncListDivider(startIndent = 60.dp)
        MaintainerRow(
            heading = stringResource(R.string.author),
            name = stringResource(R.string.author_name),
            onFollow = { onOpenLink(githubAuthorUrl) },
        )
    }
}

@Composable
private fun AboutHero() {
    val colors = RoundSyncTokens.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = RoundSyncSpacing.ExtraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.softAccent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_rclone_logo),
                contentDescription = null,
                tint = colors.onSoftAccent,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.width(RoundSyncSpacing.Medium))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.app_description),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.secondaryText,
            )
        }
    }
}

@Composable
private fun AboutInfoRow(
    label: String,
    value: String,
    icon: Int,
) {
    val colors = RoundSyncTokens.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.softAccent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (value.isNotEmpty()) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.secondaryText,
                )
            }
        }
    }
}

@Composable
private fun AboutActionRow(
    label: String,
    icon: Int,
    onClick: () -> Unit,
    showDivider: Boolean = false,
) {
    RoundSyncListRow(
        title = label,
        leadingIconRes = icon,
        showChevron = true,
        showDivider = showDivider,
        onClick = onClick,
    )
}

@Composable
private fun MaintainerRow(
    heading: String,
    name: String,
    onFollow: () -> Unit,
) {
    val colors = RoundSyncTokens.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onFollow)
                .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.softAccent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_person_outline),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = heading,
                style = MaterialTheme.typography.labelSmall,
                color = colors.secondaryText,
            )
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.follow_on_github),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_wave8_chevron_right),
            contentDescription = null,
            tint = colors.secondaryText,
            modifier = Modifier.size(20.dp),
        )
    }
}
