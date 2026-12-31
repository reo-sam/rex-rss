package io.github.reosam.rex.ui

import io.github.reosam.rex.data.EmptyHome
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.HomeBlog
import io.github.reosam.rex.data.HomeSection
import io.github.reosam.rex.data.ageLabel
import io.github.reosam.rex.data.readingTimeLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** How much a read title is dimmed. Dimmed, never hidden. */
const val READ_ALPHA = 0.45f

/**
 * Space above and below a post's title under its blog's name, on Home and in the Digest: closer than on a blog's own
 * page ([PostRow]'s own), so that a blog's posts read as one group, and still a row a finger finds.
 */
val GROUPED_POST_PADDING = 5.dp

/** Space under a blog's last post on Home and in the Digest; with that above the next name, clearly more than inside. */
val BLOG_GROUP_END = 4.dp

/**
 * Home: Front blogs pinned first, then one card per Shelf blog, newest-publishing first, each with its latest
 * posts and their ages, then the collapsed Older section. Digest and Quiet blogs are not here.
 * The blog's name has no age of its own: it would always equal its first post's.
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
    /** How to fetch now, for the empty Home: "pull down", or the desktop's pointer to Settings. */
    refreshHint: String = "pull down",
    /** "Hide posts like this…" from a post's menu; null: no menu. */
    onHideLikeThis: ((Long) -> Unit)? = null,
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
                val reason = remember(list) { rex.repo.emptyHomeReason() }
                Text(when {
                    refreshing -> "Fetching your blogs…"
                    reason == EmptyHome.AllAway -> "All is quiet here. Every blog is on Digest or Quiet: Digest blogs " +
                        "come together in the Digest tab, Quiet ones wait on their own pages. Move a blog to Front or " +
                        "Shelf in Levels to see it here."
                    reason == EmptyHome.NoPostsYet -> "No posts yet. ${refreshHint.replaceFirstChar { it.uppercase() }} to fetch."
                    rex.isPhoneOnly -> "No blogs yet. Add a blog or import OPML in Settings, then $refreshHint to fetch."
                    else -> "No blogs yet. ${refreshHint.replaceFirstChar { it.uppercase() }} to sync."
                },
                    modifier = Modifier.testTag("homeEmpty"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> HomeList(list, now, onOpenPost, onOpenBlog, onHideLikeThis = onHideLikeThis)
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
    onHideLikeThis: ((Long) -> Unit)? = null,
) {
    val cards = blogs.filter { it.section != HomeSection.Older }
    val older = blogs.filter { it.section == HomeSection.Older }
    val lastFront = cards.lastOrNull { it.section == HomeSection.Front }?.feedId
    var olderOpen by rememberSaveable { mutableStateOf(false) }
    LazyColumn(modifier.fillMaxSize().testTag("homeList"), contentPadding = PaddingValues(vertical = 4.dp)) {
        items(cards, key = { it.feedId }) { blog ->
            BlogCard(blog, now, onOpenPost, onOpenBlog, onHideLikeThis)
            // Front blogs are set apart from the recency list by a stronger line
            if (blog.feedId == lastFront && cards.last().feedId != lastFront) {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp).testTag("frontEnd"), thickness = 2.dp,
                    color = MaterialTheme.colorScheme.outline)
            } else {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
        if (older.isNotEmpty()) {
            item(key = "olderHeader") {
                Row(
                    Modifier.fillMaxWidth().clickable { olderOpen = !olderOpen }
                        .padding(horizontal = 16.dp, vertical = 14.dp).testTag("olderSection"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Older", style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Text(if (olderOpen) "Hide" else "Show", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
            if (olderOpen) {
                items(older, key = { "older-${it.feedId}" }) { blog -> OlderRow(blog, now, onOpenBlog) }
            }
        }
    }
}

/** A dormant Shelf blog in the Older section: its name and how long since it last posted. */
@Composable
private fun OlderRow(blog: HomeBlog, now: Long, onOpenBlog: (Long) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onOpenBlog(blog.feedId) }
            .padding(horizontal = 16.dp, vertical = 10.dp).testTag("older-${blog.feedId}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(blog.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = READ_ALPHA), modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Text(blog.lastPublished?.let { ageLabel(now, it) } ?: "no posts", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BlogCard(
    blog: HomeBlog,
    now: Long,
    onOpenPost: (Long) -> Unit,
    onOpenBlog: (Long) -> Unit,
    onHideLikeThis: ((Long) -> Unit)?,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = BLOG_GROUP_END).testTag("blog-${blog.feedId}")) {
        BlogName(blog.title, blog.icon, Modifier.testTag("blogName-${blog.feedId}")) { onOpenBlog(blog.feedId) }
        if (blog.posts.isEmpty()) {
            Text(
                "No posts yet",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = GROUPED_POST_PADDING),
            )
        }
        for (post in blog.posts) {
            PostWithMenu(post.id, post.title, ageLabel(now, post.published), post.read, Modifier.testTag("post-${post.id}"),
                length = readingTimeLabel(post.length), onHideLikeThis = onHideLikeThis, padding = GROUPED_POST_PADDING) {
                onOpenPost(post.id)
            }
        }
    }
}

/**
 * A blog's name over its posts, on Home and in the Digest: a label in the accent colour, smaller than the titles
 * under it, with its space above and hardly any below, so it belongs to them. Before it stands the blog's [icon]
 * ([BlogIcon]). Tapping it, that space included, opens the blog's page.
 */
@Composable
fun BlogName(title: String, icon: Long?, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BlogIcon(title, icon)
        Spacer(Modifier.width(BLOG_ICON_GAP))
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier.weight(1f),
        )
    }
}

/**
 * A post title with its age; [dimmed] once read, and only then, on every screen: the age already says how old a
 * post is. Shared with the blog page and Digest. [length], a long post's reading time ("14 min"), goes before the age.
 */
@Composable
fun PostRow(
    title: String,
    age: String,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
    length: String? = null,
    /** The post's menu, by long press or right click; null: none. */
    onMenu: (() -> Unit)? = null,
    /** Above and below the title; the whole of it can be tapped. */
    padding: Dp = 7.dp,
    onClick: () -> Unit,
) {
    val alpha = if (dimmed) READ_ALPHA else 1f
    val clicks = if (onMenu == null) Modifier.clickable(onClick = onClick)
    else Modifier.combinedClickable(onClick = onClick, onLongClick = onMenu).onSecondaryClick(onMenu)
    Row(
        modifier.fillMaxWidth().then(clicks).padding(horizontal = 16.dp, vertical = padding),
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
        Text(if (length != null) "$length \u00B7 $age" else age, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
    }
}
