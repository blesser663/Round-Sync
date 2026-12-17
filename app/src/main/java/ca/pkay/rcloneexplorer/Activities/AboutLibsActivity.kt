package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RuntimeConfiguration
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
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            items(credits, key = { it.name }) { credit ->
                LibraryCreditRow(credit = credit, onOpenLink = onOpenLink)
            }
            item {
                IconAttributionFooter(onOpenLink = onOpenLink)
            }
        }
    }
}

@Composable
private fun LibraryCreditRow(
    credit: LibraryCredit,
    onOpenLink: (String) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = RoundSyncSpacing.ListRowMinHeight)
                .clickable { onOpenLink(credit.url) }
                .padding(horizontal = RoundSyncSpacing.PageHorizontal, vertical = 8.dp),
    ) {
        Text(
            text = credit.name,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = credit.licence,
            style = MaterialTheme.typography.bodySmall,
            color = RoundSyncTokens.colors.secondaryText,
            modifier = Modifier.clickable { onOpenLink(credit.licenceUrl) },
        )
    }
}

@Composable
private fun IconAttributionFooter(onOpenLink: (String) -> Unit) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = RoundSyncSpacing.ExtraLarge),
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.app_icon_made_by),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(R.string.smashicons),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
            modifier =
                Modifier
                    .clickable { onOpenLink("https://www.flaticon.com/authors/smashicons") }
                    .padding(horizontal = RoundSyncSpacing.ExtraSmall),
        )
        Text(
            text = stringResource(R.string.from),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(R.string.flaticon),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
            modifier =
                Modifier
                    .clickable { onOpenLink("https://www.flaticon.com/") }
                    .padding(horizontal = RoundSyncSpacing.ExtraSmall),
        )
    }
}
