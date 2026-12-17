package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSectionCard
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
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .widthIn(max = 600.dp)
                                            .fillMaxSize(),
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
            }
        setContentView(content)
    }

    private fun openLink(url: String) {
        ActivityHelper.tryStartActivity(this, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}

@Composable
internal fun AboutContent(
    versionName: String,
    onOpenLink: (String) -> Unit,
    onChangelog: () -> Unit,
    onContributors: () -> Unit,
    onLibraries: () -> Unit,
) {
    val context = LocalContext.current
    var rcloneVersion by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        rcloneVersion =
            withContext(Dispatchers.IO) {
                context.appContainer.rclone.getRcloneVersion()
            }
    }
    val githubAppUrl = stringResource(R.string.github_app_url)
    val githubIssueUrl = stringResource(R.string.github_issue_url)
    val githubAuthorUrl = stringResource(R.string.github_author_url)
    val githubOldMaintainerUrl = stringResource(R.string.github_old_maintainer_url)
    val githubMaintainerUrl = stringResource(R.string.github_maintainer_url)

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = RoundSyncSpacing.PageHorizontal)
                .padding(bottom = 16.dp),
    ) {
        AboutCard(modifier = Modifier.padding(top = 16.dp)) {
            AboutInfoRow(
                label = stringResource(R.string.app_version),
                value = versionName,
                icon = R.drawable.ic_info_outline,
            )
            AboutInfoRow(
                label = stringResource(R.string.rclone_version),
                value = rcloneVersion,
                icon = R.drawable.ic_info_outline,
            )
        }
        Spacer(Modifier.height(16.dp))
        AboutCard {
            AboutActionRow(
                label = stringResource(R.string.changelog),
                icon = R.drawable.ic_changelog,
                onClick = onChangelog,
            )
            AboutActionRow(
                label = stringResource(R.string.license_and_contributors),
                icon = R.drawable.ic_contributor,
                onClick = onContributors,
            )
            AboutActionRow(
                label = stringResource(R.string.credits_libraries),
                icon = R.drawable.ic_libraries,
                onClick = onLibraries,
            )
            AboutActionRow(
                label = stringResource(R.string.star_on_github),
                icon = R.drawable.ic_mark_github,
                onClick = { onOpenLink(githubAppUrl) },
            )
            AboutActionRow(
                label = stringResource(R.string.report_a_bug),
                icon = R.drawable.ic_bug_report,
                onClick = { onOpenLink(githubIssueUrl) },
            )
        }
        Spacer(Modifier.height(16.dp))
        AboutCard {
            AboutSection(
                heading = stringResource(R.string.maintainer),
                name = stringResource(R.string.maintainer_name),
                onFollow = { onOpenLink(githubMaintainerUrl) },
            )
        }
        Spacer(Modifier.height(16.dp))
        AboutCard {
            AboutSection(
                heading = stringResource(R.string.old_maintainer),
                name = stringResource(R.string.old_maintainer_name),
                onFollow = { onOpenLink(githubOldMaintainerUrl) },
            )
        }
        Spacer(Modifier.height(16.dp))
        AboutCard {
            AboutSection(
                heading = stringResource(R.string.author),
                name = stringResource(R.string.author_name),
                onFollow = { onOpenLink(githubAuthorUrl) },
            )
        }
    }
}

@Composable
private fun AboutCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    RoundSyncSectionCard(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    ) {
        content()
    }
}

@Composable
private fun AboutInfoRow(
    label: String,
    value: String,
    icon: Int,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (value.isNotEmpty()) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = RoundSyncTokens.colors.secondaryText,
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
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = RoundSyncSpacing.ListRowMinHeight)
                .clickable(onClick = onClick)
                .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun AboutSection(
    heading: String,
    name: String,
    onFollow: () -> Unit,
) {
    Text(
        text = heading,
        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = RoundSyncTokens.colors.secondaryText,
    )
    AboutInfoRow(
        label = name,
        value = "",
        icon = R.drawable.ic_person_outline,
    )
    AboutActionRow(
        label = stringResource(R.string.follow_on_github),
        icon = R.drawable.ic_mark_github,
        onClick = onFollow,
    )
}
