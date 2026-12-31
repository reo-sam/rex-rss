package io.github.reosam.rex.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.BlogPost
import io.github.reosam.rex.data.FilteredPost
import io.github.reosam.rex.data.Rule
import io.github.reosam.rex.data.RuleSuggestion
import androidx.compose.material3.OutlinedCard
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import io.github.reosam.rex.data.ageLabel
import io.github.reosam.rex.data.readingTimeLabel
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Posts loaded per page on the blog page. */
const val BLOG_PAGE_SIZE = 50

/** Every post of one blog, newest first, read ones dimmed, loading more while scrolling. Its level is set here too. */
@Composable
fun BlogScreen(
    rex: RexApp,
    feedId: Long,
    onOpenPost: (Long) -> Unit,
    onOpenSite: (String) -> Unit,
    /**
     * Unsubscribes, with Undo offered by the caller. With Miniflux the page asks first when saved posts would go.
     * Null hides it.
     */
    onUnsubscribe: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** "Hide posts like this…" from a post's menu; null: no menu. */
    onHideLikeThis: ((Long) -> Unit)? = null,
    /** This blog's own rules, in Filters; null hides the row. */
    onOpenFilters: (() -> Unit)? = null,
) {
    val feed = remember(feedId) { rex.repo.feed(feedId) }
    var posts by remember(feedId) { mutableStateOf<List<BlogPost>>(emptyList()) }
    var wanted by rememberSaveable(feedId) { mutableIntStateOf(BLOG_PAGE_SIZE) }
    var loadedOnce by remember(feedId) { mutableStateOf(false) }
    var exhausted by remember(feedId) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val returning = listState.returns()
    val now = remember { rex.now() }
    var alwaysFull by remember(feedId) { mutableStateOf(rex.repo.alwaysFull(feedId)) }
    var level by remember(feedId) { mutableStateOf(rex.repo.level(feedId)) }
    var levelMenuOpen by remember(feedId) { mutableStateOf(false) }
    // Phone-only mode: why the blog isn't being fetched, if it isn't; refreshed with its posts
    var fetchProblem by remember(feedId) { mutableStateOf(rex.repo.fetchProblem(feedId)) }
    var filtered by remember(feedId) { mutableStateOf<List<FilteredPost>>(emptyList()) }
    var filteredOpen by rememberSaveable(feedId) { mutableStateOf(false) }
    var editing by remember(feedId) { mutableStateOf<Rule?>(null) }
    var ownRules by remember(feedId) { mutableStateOf(0) }
    var suggestion by remember(feedId) { mutableStateOf<RuleSuggestion?>(null) }
    // Unsubscribe with Miniflux: the saved posts are being counted, and those the question is about
    val scope = rememberCoroutineScope()
    var counting by remember(feedId) { mutableStateOf(false) }
    var savedToGo by remember(feedId) { mutableIntStateOf(0) }

    // Reload the loaded range when posts change (read status, sync) or more are wanted
    LaunchedEffect(feedId, wanted) {
        rex.repo.blogChanges(feedId).collect {
            val loaded = withContext(Dispatchers.IO) { rex.repo.blogPage(feedId, wanted, 0) }
            // Another device can change these while the page is open
            val levelNow = withContext(Dispatchers.IO) { rex.repo.level(feedId) }
            val alwaysFullNow = withContext(Dispatchers.IO) { rex.repo.alwaysFull(feedId) }
            val problemNow = withContext(Dispatchers.IO) { rex.repo.fetchProblem(feedId) }
            val filteredNow = withContext(Dispatchers.IO) { rex.repo.filteredPosts(feedId) }
            val rulesNow = withContext(Dispatchers.IO) { rex.repo.rules().count { it.feedId == feedId } }
            val suggestionNow = withContext(Dispatchers.IO) { rex.repo.waitingSuggestion(feedId) }
            // All at once: the place the page was left at is found only in the whole of it
            exhausted = loaded.size < wanted
            posts = loaded
            level = levelNow
            alwaysFull = alwaysFullNow
            fetchProblem = problemNow
            filtered = filteredNow
            ownRules = rulesNow
            suggestion = suggestionNow
            loadedOnce = true
        }
    }
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            last >= listState.layoutInfo.totalItemsCount - 10
        }
    }
    LaunchedEffect(nearEnd, exhausted, posts.size) {
        if (nearEnd && !exhausted && posts.size >= wanted) wanted += BLOG_PAGE_SIZE
    }

    if (returning && !loadedOnce) return
    LazyColumn(modifier.fillMaxSize().testTag("blogList"), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                val site = feed?.siteUrl.orEmpty()
                if (site.isNotBlank()) {
                    TextButton(onClick = { onOpenSite(site) }, modifier = Modifier.testTag("openSite")) {
                        Text(site.removePrefix("https://").removePrefix("http://").trimEnd('/'),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                fetchProblem?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(vertical = 6.dp).testTag("fetchProblem"))
                }
                Box {
                    Row(
                        Modifier.fillMaxWidth().clickable { levelMenuOpen = true }.padding(vertical = 10.dp)
                            .testTag("blogLevel"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Level", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(level.label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("blogLevelValue"))
                    }
                    LevelMenu(level, levelMenuOpen, onDismiss = { levelMenuOpen = false }) {
                        levelMenuOpen = false
                        rex.repo.setLevel(feedId, it)
                        level = it
                    }
                }
                Row(
                    Modifier.fillMaxWidth()
                        .toggleable(value = alwaysFull, role = Role.Switch) {
                            alwaysFull = it
                            rex.repo.setAlwaysFull(feedId, it)
                        }
                        .padding(vertical = 4.dp)
                        .testTag("alwaysFull"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Always load full article", style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f))
                    Switch(checked = alwaysFull, onCheckedChange = null)
                }
                if (onOpenFilters != null) {
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = onOpenFilters).padding(vertical = 10.dp)
                            .testTag("blogFilters"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Filters", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(
                            when (ownRules) { 0 -> "None"; 1 -> "1 rule"; else -> "$ownRules rules" },
                            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("blogFiltersValue"),
                        )
                    }
                }
                if (onUnsubscribe != null) {
                    TextButton(
                        onClick = {
                            if (rex.isPhoneOnly) onUnsubscribe() else scope.launch {
                                counting = true
                                val saved = rex.savedPosts(feedId)
                                counting = false
                                if (saved == 0) onUnsubscribe() else savedToGo = saved
                            }
                        },
                        enabled = !counting,
                        modifier = Modifier.testTag("unsubscribe"),
                    ) {
                        Text("Unsubscribe", color = MaterialTheme.colorScheme.error)
                    }
                    if (savedToGo > 0) {
                        AlertDialog(
                            onDismissRequest = { savedToGo = 0 },
                            title = { Text("Unsubscribe from ${feed?.title.orEmpty()}?") },
                            text = {
                                Text(if (savedToGo == 1) "Its 1 saved post goes too, on your server as well."
                                    else "Its $savedToGo saved posts go too, on your server as well.")
                            },
                            confirmButton = {
                                TextButton(onClick = { savedToGo = 0; onUnsubscribe() }, modifier = Modifier.testTag("confirmUnsubscribe")) {
                                    Text("Unsubscribe", color = MaterialTheme.colorScheme.error)
                                }
                            },
                            dismissButton = { TextButton(onClick = { savedToGo = 0 }) { Text("Cancel") } },
                        )
                    }
                }
                suggestion?.let { s ->
                    SuggestionCard(s, onHide = { rex.repo.answerSuggestion(s.id, hide = true) },
                        onNo = { rex.repo.answerSuggestion(s.id, hide = false) })
                }
                if (posts.isEmpty() && exhausted && filtered.isEmpty()) {
                    Text("No posts yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        items(posts, key = { it.id }) { post ->
            PostWithMenu(post.id, post.title, ageLabel(now, post.published), post.read, Modifier.testTag("blogPost-${post.id}"),
                length = readingTimeLabel(post.length), onHideLikeThis = onHideLikeThis) {
                onOpenPost(post.id)
            }
        }
        // Posts rules hide: at the foot of the list, once every other post is loaded
        if (filtered.isNotEmpty() && exhausted) {
            item(key = "filteredHeader") {
                Row(
                    Modifier.fillMaxWidth().clickable { filteredOpen = !filteredOpen }
                        .padding(horizontal = 16.dp, vertical = 12.dp).testTag("filteredHeader"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Filtered", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(
                        if (filteredOpen) "Hide" else "${filtered.size} ${if (filtered.size == 1) "post" else "posts"}",
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("filteredCount"),
                    )
                }
            }
            if (filteredOpen) {
                items(filtered, key = { "f-${it.post.id}" }) { f ->
                    FilteredRow(f, ageLabel(now, f.post.published), onOpen = { onOpenPost(f.post.id) },
                        onRule = { editing = f.rule })
                }
            }
        }
    }
    editing?.let { rule -> EditRule(rex, rule, onDismiss = { editing = null }, blogFeedId = feedId) }
}

/** A hidden post on the blog page, with a chip naming the rule that hid it; the chip opens the rule. */
@Composable
fun FilteredRow(f: FilteredPost, age: String, onOpen: () -> Unit, onRule: () -> Unit) {
    Column(Modifier.testTag("filteredPost-${f.post.id}")) {
        PostRow(f.post.title, age, f.post.read, length = readingTimeLabel(f.post.length), onClick = onOpen)
        Row(Modifier.padding(start = 16.dp, bottom = 4.dp)) {
            AssistChip(elevation = flatAssistChipElevation(), onClick = onRule, label = { Text(f.rule.label) }, modifier = Modifier.testTag("ruleChip-${f.post.id}"))
            Spacer(Modifier.width(8.dp))
        }
    }
}

/** A rule the thumbs-downs suggest, waiting on the blog's page until it is answered. */
@Composable
fun SuggestionCard(s: RuleSuggestion, onHide: () -> Unit, onNo: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("suggestion")) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(s.message, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 8.dp))
            Row {
                TextButton(onClick = onHide, modifier = Modifier.testTag("suggestionHide")) { Text("Hide") }
                TextButton(onClick = onNo, modifier = Modifier.testTag("suggestionNo")) { Text("No") }
            }
        }
    }
}
