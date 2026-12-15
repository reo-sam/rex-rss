package io.github.reosam.rex.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.HomeBlog
import io.github.reosam.rex.data.ageLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** How much a read title is dimmed. Dimmed, never hidden. */
const val READ_ALPHA = 0.45f

/**
 * Home: one card per blog, newest-publishing blog first, each with its latest posts and their ages.
 * Reads only the local database. No counts anywhere.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    rex: RexApp,
    postsPerBlog: Int,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenPost: (Long) -> Unit,
    onOpenBlog: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var blogs by remember { mutableStateOf<List<HomeBlog>?>(null) }
    var now by remember { mutableStateOf(rex.now()) }
    LaunchedEffect(postsPerBlog) {
        rex.repo.homeChanges().collect {
            val built = withContext(Dispatchers.IO) { rex.repo.home(postsPerBlog) }
            now = rex.now()
            blogs = built
        }
    }
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = modifier.fillMaxSize()) {
        val list = blogs
        when {
            list == null -> Unit
            list.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(if (refreshing) "Fetching your blogs…" else "No blogs yet. Pull down to sync.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> HomeList(list, now, onOpenPost, onOpenBlog)
        }
    }
}

@Composable
fun HomeList(
    blogs: List<HomeBlog>,
    now: Long,
    onOpenPost: (Long) -> Unit,
    onOpenBlog: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier.fillMaxSize().testTag("homeList"), contentPadding = PaddingValues(vertical = 4.dp)) {
        items(blogs, key = { it.feedId }) { blog ->
            BlogCard(blog, now, onOpenPost, onOpenBlog)
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.surfaceVariant)
        }
    }
}

@Composable
private fun BlogCard(blog: HomeBlog, now: Long, onOpenPost: (Long) -> Unit, onOpenBlog: (Long) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("blog-${blog.feedId}")) {
        Row(
            Modifier.fillMaxWidth().clickable { onOpenBlog(blog.feedId) }.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                blog.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            blog.lastPublished?.let {
                Spacer(Modifier.width(12.dp))
                Text(ageLabel(now, it), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (blog.posts.isEmpty()) {
            Text(
                "No posts yet",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        for (post in blog.posts) {
            PostRow(post.title, ageLabel(now, post.published), post.read, Modifier.testTag("post-${post.id}")) {
                onOpenPost(post.id)
            }
        }
    }
}

/** A post title with its age; dimmed once read. Shared with the blog page. */
@Composable
fun PostRow(title: String, age: String, read: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val alpha = if (read) READ_ALPHA else 1f
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            title.ifBlank { "(untitled)" },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Text(age, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
    }
}
