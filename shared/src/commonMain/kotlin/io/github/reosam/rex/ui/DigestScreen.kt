package io.github.reosam.rex.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.DigestIssue
import io.github.reosam.rex.data.ageLabel
import io.github.reosam.rex.data.readingTimeLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/**
 * Digest: this week's issue of posts from Digest-level blogs, grouped by blog, newest blog first, filling in
 * as posts arrive; then the past 12 weeks' issues by date, each opened by tapping its week. No counts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DigestScreen(
    rex: RexApp,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenPost: (entryId: Long, weekStart: Long) -> Unit,
    onOpenBlog: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var issues by remember { mutableStateOf<List<DigestIssue>?>(null) }
    var now by remember { mutableStateOf(rex.now()) }
    // How often the Digest comes out can change under this screen: another device's choice, taken in
    val taken by rex.settingsTaken.collectAsState()
    LaunchedEffect(taken) {
        rex.repo.digestChanges().collect {
            val built = withContext(Dispatchers.IO) { rex.repo.digest() }
            now = rex.now()
            issues = built
        }
    }
    var openWeek by rememberSaveable { mutableStateOf<Long?>(null) }
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = modifier.fillMaxSize()) {
        val list = issues ?: return@PullToRefreshBox
        val current = list.first()
        LazyColumn(Modifier.fillMaxSize().testTag("digestList"), contentPadding = PaddingValues(vertical = 4.dp)) {
            item(key = "thisWeek") {
                val period = rex.repo.digestPeriod
                WeekHeader("${period.thisIssue.replaceFirstChar { it.uppercase() }}, ${rex.repo.weekLabel(current.weekStart)}",
                    Modifier.testTag("digestThisWeek"))
            }
            if (current.blogs.isEmpty()) {
                item(key = "thisWeekEmpty") {
                    Text(
                        "Nothing from your Digest blogs yet ${rex.repo.digestPeriod.thisIssue}.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            } else {
                issueItems(current, now, onOpenPost, onOpenBlog)
            }
            item(key = "pastDivider") {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                Text(
                    "Past issues", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            for (issue in list.drop(1)) {
                val open = openWeek == issue.weekStart
                item(key = "week-${issue.weekStart}") {
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = issue.blogs.isNotEmpty()) {
                            openWeek = if (open) null else issue.weekStart
                        }.padding(horizontal = 16.dp, vertical = 12.dp).testTag("digestWeek-${issue.weekStart}"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(rex.repo.weekLabel(issue.weekStart), style = MaterialTheme.typography.titleSmall)
                        Text(
                            when {
                                issue.blogs.isEmpty() -> "Nothing in that issue"
                                open -> "Hide"
                                else -> "Show"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (open) issueItems(issue, now, onOpenPost, onOpenBlog)
            }
        }
    }
}

private fun LazyListScope.issueItems(
    issue: DigestIssue,
    now: Long,
    onOpenPost: (entryId: Long, weekStart: Long) -> Unit,
    onOpenBlog: (Long) -> Unit,
) {
    items(issue.blogs, key = { "w${issue.weekStart}-b${it.feedId}" }) { blog ->
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("digestBlog-${issue.weekStart}-${blog.feedId}")) {
            Text(
                blog.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clickable { onOpenBlog(blog.feedId) }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )
            for (post in blog.posts) {
                PostWithMenu(post.id, post.title, ageLabel(now, post.published), post.read, Modifier.testTag("digestPost-${post.id}"),
                    length = readingTimeLabel(post.length), onHideLikeThis = null) {
                    onOpenPost(post.id, issue.weekStart)
                }
            }
        }
    }
}

@Composable
private fun WeekHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
