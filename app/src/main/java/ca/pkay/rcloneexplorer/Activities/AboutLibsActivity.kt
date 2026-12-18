package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.designsystem.RoundSyncAdaptiveContent
import ca.pkay.rcloneexplorer.designsystem.RoundSyncGroupedList
import ca.pkay.rcloneexplorer.designsystem.RoundSyncListRow
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTopAppBar
import ca.pkay.rcloneexplorer.ui.RoundSyncHostTheme
import ca.pkay.rcloneexplorer.util.ActivityHelper

class AboutLibsActivity : AppCompatActivity() {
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
                        LibraryCreditsContent(
                            credits = libraryCredits,
                            onBack = { onBackPressedDispatcher.onBackPressed() },
                            onOpenLink = ::openLink,
                        )
                    }
                }
            }
        setContentView(content)
    }

    private fun openLink(url: String) {
        ActivityHelper.tryStartActivity(
            this,
            Intent(Intent.ACTION_VIEW, Uri.parse(url)),
        )
    }
}

@Composable
internal fun LibraryCreditsContent(
    credits: List<LibraryCredit>,
    onBack: () -> Unit,
    onOpenLink: (String) -> Unit,
) {
    Scaffold(
        topBar = {
            RoundSyncTopAppBar(
                title = stringResource(R.string.credits_libraries),
                onBack = onBack,
            )
        },
    ) { padding ->
        RoundSyncAdaptiveContent(
            modifier = Modifier.padding(padding),
            maxWidth = RoundSyncSpacing.ListContentMaxWidth,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = RoundSyncSpacing.PageHorizontal)
                        .padding(top = RoundSyncSpacing.Medium, bottom = RoundSyncSpacing.Large),
                verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Medium),
            ) {
                Text(
                    text = stringResource(R.string.about_libraries_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = RoundSyncTokens.colors.secondaryText,
                    modifier = Modifier.padding(horizontal = RoundSyncSpacing.ExtraSmall),
                )
                RoundSyncGroupedList(modifier = Modifier.fillMaxWidth()) {
                    credits.forEachIndexed { index, credit ->
                        LibraryCreditRow(
                            credit = credit,
                            onOpenLink = onOpenLink,
                            showDivider = index < credits.lastIndex,
                        )
                    }
                }
                RoundSyncGroupedList(modifier = Modifier.fillMaxWidth()) {
                    IconAttributionFooter(onOpenLink = onOpenLink)
                }
            }
        }
    }
}

@Composable
private fun LibraryCreditRow(
    credit: LibraryCredit,
    onOpenLink: (String) -> Unit,
    showDivider: Boolean,
) {
    RoundSyncListRow(
        title = credit.name,
        subtitle = credit.licence,
        leadingIconRes = R.drawable.ic_libraries,
        showDivider = showDivider,
        trailingContent = {
            IconButton(onClick = { onOpenLink(credit.licenceUrl) }) {
                Icon(
                    painter = painterResource(R.drawable.ic_wave8_open_in_new),
                    contentDescription =
                        stringResource(R.string.about_open_license, credit.licence),
                    tint = RoundSyncTokens.colors.secondaryText,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
        onClick = { onOpenLink(credit.url) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IconAttributionFooter(onOpenLink: (String) -> Unit) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = RoundSyncSpacing.Medium),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.app_icon_made_by),
            style = MaterialTheme.typography.bodyMedium,
            color = RoundSyncTokens.colors.secondaryText,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(RoundSyncSpacing.ExtraSmall))
        FlowRow(
            horizontalArrangement = Arrangement.Center,
            verticalArrangement = Arrangement.Center,
        ) {
            FooterLink(
                text = stringResource(R.string.smashicons),
                onClick = { onOpenLink("https://www.flaticon.com/authors/smashicons") },
            )
            Text(
                text = stringResource(R.string.from),
                style = MaterialTheme.typography.bodyMedium,
                color = RoundSyncTokens.colors.secondaryText,
                modifier = Modifier.padding(horizontal = RoundSyncSpacing.ExtraSmall),
            )
            FooterLink(
                text = stringResource(R.string.flaticon),
                onClick = { onOpenLink("https://www.flaticon.com/") },
            )
        }
    }
}

@Composable
private fun FooterLink(
    text: String,
    onClick: () -> Unit,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
        textAlign = TextAlign.Center,
        modifier =
            Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = RoundSyncSpacing.ExtraSmall, vertical = 12.dp),
    )
}
