package io.github.reosam.rex.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.BlogRef
import io.github.reosam.rex.data.FoundPost
import io.github.reosam.rex.data.Rule
import io.github.reosam.rex.data.ServerPost
import io.github.reosam.rex.data.ageLabel
import io.github.reosam.rex.data.readingTimeLabel
import io.github.reosam.rex.data.matchBlogs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Posts a page at a time, in search results and the Everything view. */
private const val PAGE = 50

/** What the server's search answered for the current query. */
private sealed interface ServerAnswer {
    data object Asking : ServerAnswer
    data object Failed : ServerAnswer
    data class Found(val posts: List<ServerPost>) : ServerAnswer
}

/**
 * Search, opened from Home's top bar. Blogs that match come at once as [query] is typed, by title or
 * address; posts from the search index follow a moment later, title matches first; with Miniflux, the
 * server's own search adds the posts Rex doesn't keep under "More from your server".
 */
@Composable
fun SearchScreen(
    rex: RexApp,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenBlog: (Long) -> Unit,
    /** A post's id and its blog's. */
    onOpenPost: (Long, Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val allBlogs = remember { rex.repo.searchBlogs() }
    val blogs = remember(query, allBlogs) { matchBlogs(allBlogs, query) }
    val now = remember { rex.now() }
    val scope = rememberCoroutineScope()
    var posts by remember { mutableStateOf<List<FoundPost>>(emptyList()) }
    var postsFor by remember { mutableStateOf<String?>(null) }
    var exhausted by remember { mutableStateOf(false) }
    var server by remember { mutableStateOf<ServerAnswer?>(null) }
    var editing by remember { mutableStateOf<Rule?>(null) }
    var reload by remember { mutableStateOf(0) }
    val indexing = remember(postsFor) { rex.searchStillIndexing }
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    // Back from a post: as many results as were loaded are found again at once, and the list waits for them. What the
    // server found is asked for anew, so a place among those posts comes back as the end of Rex's own
    var loadedPosts by rememberSaveable { mutableIntStateOf(PAGE) }
    val awaiting = list.returns() && query.isNotBlank() && postsFor == null

    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // Posts from the index, once typing pauses
    LaunchedEffect(query, reload) {
        if (query.isBlank()) { posts = emptyList(); postsFor = null; exhausted = true; return@LaunchedEffect }
        if (!awaiting) delay(150)
        val want = if (awaiting) loadedPosts else PAGE
        val found = withContext(Dispatchers.IO) { rex.repo.searchPosts(query, want) }
        posts = found
        exhausted = found.size < want
        loadedPosts = maxOf(PAGE, found.size)
        postsFor = query
    }
    // The server's search, after a longer pause: each request costs the server a full-text query
    LaunchedEffect(query) {
        server = null
        if (query.isBlank() || rex.isPhoneOnly) return@LaunchedEffect
        delay(600)
        server = ServerAnswer.Asking
        server = try {
            rex.searchServer(query)?.let { ServerAnswer.Found(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ServerAnswer.Failed
        }
    }
    LoadMore(list, enabled = !exhausted && postsFor == query) {
        val more = withContext(Dispatchers.IO) { rex.repo.searchPosts(query, PAGE, posts.size) }
        posts = posts + more
        exhausted = more.size < PAGE
        loadedPosts = posts.size
    }

    Column(modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            placeholder = { Text("Search blogs and posts") },
            leadingIcon = { Icon(RexIcons.Search, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .focusRequester(focus).testTag("searchField"),
        )
        if (!awaiting) LazyColumn(Modifier.fillMaxSize().testTag("searchResults"), state = list,
            contentPadding = PaddingValues(bottom = 24.dp)) {
            if (blogs.isNotEmpty()) {
                item(key = "blogsHeader") { SectionHeader("Blogs") }
                items(blogs.take(20), key = { "b-${it.feedId}" }) { b -> BlogResult(b) { onOpenBlog(b.feedId) } }
            }
            if (posts.isNotEmpty()) {
                item(key = "postsHeader") { SectionHeader("Posts") }
                items(posts, key = { "p-${it.id}" }) { p ->
                    FoundPostRow(p, ageLabel(now, p.published), Modifier.testTag("searchPost-${p.id}"),
                        onOpen = { onOpenPost(p.id, p.feedId) }, onRule = { editing = it })
                }
            } else if (postsFor == query && query.isNotBlank()) {
                item(key = "noPosts") { Quiet("No stored post matches.", "searchNoPosts") }
            }
            if (indexing && query.isNotBlank()) {
                item(key = "indexing") { Quiet("Still indexing older posts, so some may be missing.", "searchIndexing") }
            }
            server?.let { answer ->
                item(key = "serverHeader") { SectionHeader("More from your server") }
                when (answer) {
                    ServerAnswer.Asking -> item(key = "serverAsking") { Quiet("Asking your server\u2026", "serverAsking") }
                    ServerAnswer.Failed -> item(key = "serverFailed") { Quiet("Couldn't reach your server.", "serverFailed") }
                    is ServerAnswer.Found -> if (answer.posts.isEmpty()) {
                        item(key = "serverNone") { Quiet("Nothing more there.", "serverNone") }
                    } else {
                        items(answer.posts, key = { "s-${it.entry.id}" }) { s ->
                            ServerPostRow(s, ageLabel(now, s.entry.published)) {
                                scope.launch {
                                    val id = runCatching { rex.keepServerPost(s) }.getOrNull() ?: return@launch
                                    server = ServerAnswer.Found(answer.posts - s)
                                    reload++
                                    onOpenPost(id, s.entry.feedId)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    editing?.let { rule -> EditRule(rex, rule, onDismiss = { editing = null }, onChanged = { reload++ }) }
}

/**
 * Every stored post, newest first, a page at a time, for those who want the flat list. Reached from Home's
 * menu, never shown as Home.
 */
@Composable
fun EverythingScreen(rex: RexApp, onOpenPost: (Long) -> Unit, modifier: Modifier = Modifier) {
    val now = remember { rex.now() }
    var posts by remember { mutableStateOf<List<FoundPost>?>(null) }
    var exhausted by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Rule?>(null) }
    val list = rememberLazyListState()
    var loadedPosts by rememberSaveable { mutableIntStateOf(PAGE) }
    LaunchedEffect(Unit) {
        rex.repo.homeChanges().collect {
            // Keep as many posts as were loaded, so a change, or coming back from a post, doesn't jump the list
            // back to the top
            val want = loadedPosts
            val got = withContext(Dispatchers.IO) { rex.repo.everything(want) }
            posts = got
            exhausted = got.size < want
        }
    }
    val shown = posts ?: return
    LoadMore(list, enabled = !exhausted) {
        val more = withContext(Dispatchers.IO) { rex.repo.everything(PAGE, shown.size) }
        posts = shown + more
        exhausted = more.size < PAGE
        loadedPosts = maxOf(PAGE, shown.size + more.size)
    }
    LazyColumn(modifier.fillMaxSize().testTag("everything"), state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
        if (shown.isEmpty()) item(key = "empty") { Quiet("No posts yet.", "everythingEmpty") }
        items(shown, key = { it.id }) { p ->
            FoundPostRow(p, ageLabel(now, p.published), Modifier.testTag("everythingPost-${p.id}"),
                onOpen = { onOpenPost(p.id) }, onRule = { editing = it })
        }
    }
    editing?.let { rule -> EditRule(rex, rule, onDismiss = { editing = null }) }
}

/**
 * Whether this list was given back a place further down than its top, on coming back to its screen. Such a list isn't
 * drawn before its items are loaded: a shorter one would lose the place.
 */
@Composable
internal fun LazyListState.returns(): Boolean = remember(this) {
    Snapshot.withoutReadObservation { firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0 }
}

/** Calls [load] when the list nears its end. */
@Composable
private fun LoadMore(list: LazyListState, enabled: Boolean, load: suspend () -> Unit) {
    LaunchedEffect(list, enabled) {
        if (!enabled) return@LaunchedEffect
        snapshotFlow {
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 10
        }.distinctUntilChanged().filter { it }.collect { load() }
    }
}

/** A post in search results or the Everything view: its title, blog and age, a line of its text, and, when a rule hides it, that rule. */
@Composable
fun FoundPostRow(p: FoundPost, age: String, modifier: Modifier = Modifier, onOpen: () -> Unit, onRule: (Rule) -> Unit) {
    val alpha = if (p.read) READ_ALPHA else 1f
    // Its menu, by long press or right click, when the menus have Listen next (M7)
    val listenNext = LocalListenNext.current
    var menu by remember(p.id) { mutableStateOf(false) }
    val clicks = if (listenNext == null) Modifier.clickable(onClick = onOpen)
        else Modifier.combinedClickable(onClick = onOpen, onLongClick = { menu = true }).onSecondaryClick { menu = true }
    Column(modifier.fillMaxWidth()) {
        if (listenNext != null) DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.testTag("postMenu")) {
            ListenNextItem { menu = false; listenNext(p.id) }
        }
        Column(Modifier.fillMaxWidth().then(clicks).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                p.title.ifBlank { "(untitled)" }, style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            // A long post's reading time goes before its age, as on Home
            val length = readingTimeLabel(p.length)?.let { "$it \u00B7 " }.orEmpty()
            Text(
                "${p.blogTitle} \u00B7 $length$age", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (p.snippet.isNotEmpty()) {
                Text(
                    p.snippet, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        p.rule?.let { rule ->
            Row(Modifier.padding(start = 16.dp, bottom = 4.dp)) {
                AssistChip(elevation = flatAssistChipElevation(), onClick = { onRule(rule) }, label = { Text(rule.label) }, modifier = Modifier.testTag("ruleChip-${p.id}"))
            }
        }
    }
}

@Composable
private fun ServerPostRow(s: ServerPost, age: String, onOpen: () -> Unit) {
    val alpha = if (s.entry.read) READ_ALPHA else 1f
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 8.dp)
        .testTag("serverPost-${s.entry.id}")) {
        Text(
            s.entry.title.ifBlank { "(untitled)" }, style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha), maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${s.blogTitle} \u00B7 $age", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        val line = s.snippet
        if (line.isNotEmpty()) {
            Text(line, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BlogResult(b: BlogRef, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("searchBlog-${b.feedId}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(b.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(12.dp))
        Text(b.siteUrl.substringAfter("://").removePrefix("www.").trimEnd('/'), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SectionHeader(text: String) {
    Column {
        HorizontalDivider()
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp))
    }
}

@Composable
private fun Quiet(text: String, tag: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag))
}
