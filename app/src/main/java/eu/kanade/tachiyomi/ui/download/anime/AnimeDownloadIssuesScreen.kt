package eu.kanade.tachiyomi.ui.download.anime

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.util.Screen
import eu.kanade.presentation.util.relativeTimeSpanString
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadIssue
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadIssueLog
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * The last anime download failures, newest first: each video that failed, and each download that
 * gave up, also after it left the queue.
 */
class AnimeDownloadIssuesScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val issueLog = remember { Injekt.get<AnimeDownloadIssueLog>() }
        val issues by issueLog.issues.collectAsState()

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(TLMR.strings.label_recent_download_issues),
                    navigateUp = navigator::pop,
                    actions = {
                        if (issues.isNotEmpty()) {
                            AppBarActions(
                                persistentListOf(
                                    AppBar.OverflowAction(
                                        title = stringResource(TLMR.strings.action_clear_download_issues),
                                        onClick = issueLog::clear,
                                    ),
                                ),
                            )
                        }
                    },
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { contentPadding ->
            if (issues.isEmpty()) {
                EmptyScreen(
                    stringRes = TLMR.strings.download_issues_empty,
                    modifier = Modifier.padding(contentPadding),
                )
            } else {
                LazyColumn(contentPadding = contentPadding) {
                    itemsIndexed(issues) { index, issue ->
                        if (index > 0) HorizontalDivider()
                        DownloadIssueItem(issue)
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadIssueItem(issue: AnimeDownloadIssue) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
    ) {
        Text(
            text = "${issue.animeTitle} - ${issue.episodeName}",
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
        )
        // Shown like a failed download in the queue
        Text(
            text = issue.failure.reason,
            color = MaterialTheme.colorScheme.error,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
        )
        if (issue.failure.failedVideos.isNotEmpty()) {
            Text(
                text = stringResource(TLMR.strings.download_failed_videos, issue.failure.failedVideos.joinToString()),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        val outcome = when (issue.outcome) {
            AnimeDownloadIssue.Outcome.NEXT_VIDEO -> TLMR.strings.download_issue_next_video
            AnimeDownloadIssue.Outcome.RETRIED -> TLMR.strings.download_issue_retried
            AnimeDownloadIssue.Outcome.FAILED -> TLMR.strings.download_issue_failed
        }
        Text(
            text = listOf(relativeTimeSpanString(issue.time), issue.sourceName, stringResource(outcome))
                .joinToString(" · "),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
