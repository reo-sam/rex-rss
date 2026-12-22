package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.ageLabel
import io.github.reosam.rex.local.DiscoveryException
import io.github.reosam.rex.local.FoundFeed
import io.github.reosam.rex.source.RemoteCategory
import io.github.reosam.rex.source.SourceException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * "Add a blog": one field for a feed or site address. The feeds found are shown, with their newest post when
 * the phone looked for them itself (Miniflux gives only their titles), and the person picks one to subscribe to; a blog they follow already is said to be
 * followed, with the way to its page. [onAdded] gets the new blog's id, [onOpenBlog] a followed one's.
 * With [initialAddress] (a page shared with Rex) the search is already running, as if it had been typed.
 */
@Composable
fun AddBlogScreen(
    rex: RexApp,
    onAdded: (Long) -> Unit,
    onOpenBlog: (Long) -> Unit,
    modifier: Modifier = Modifier,
    initialAddress: String = "",
    /** Says that sharing a page from the browser is the easier way, where Rex takes shares. */
    sharingHint: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(initialAddress) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<FoundFeed>>(emptyList()) }
    var categories by remember { mutableStateOf<List<RemoteCategory>>(emptyList()) }
    var category by remember { mutableStateOf<RemoteCategory?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var followed by remember { mutableStateOf<RexApp.FollowedBlog?>(null) }
    val now = remember { rex.now() }

    fun explain(e: Exception): String? = when (e) {
        is DiscoveryException -> e.message
        // Miniflux's own words: why it couldn't open the page, or refused the feed
        is SourceException.Server -> "Your server says: ${e.detail}"
        is SourceException -> e.message
        else -> "Couldn't look up that address."
    }

    fun find(otherFeeds: Boolean = false) {
        if (busy || address.isBlank()) return
        busy = true; error = null; notice = null; found = emptyList(); followed = null
        scope.launch {
            try {
                when (val r = rex.lookUp(address, otherFeeds)) {
                    is RexApp.BlogLookup.Followed -> followed = r.blog
                    is RexApp.BlogLookup.Found -> {
                        found = r.feeds
                        categories = r.categories
                        // The category picked for one address stays picked for the next
                        category = r.categories.firstOrNull { it.id == category?.id } ?: r.categories.firstOrNull()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = explain(e)
            } finally {
                busy = false
            }
        }
    }

    fun subscribe(feed: FoundFeed) {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try {
                val id = rex.addBlog(feed, category?.id)
                if (rex.repo.feed(id) != null) onAdded(id)
                else {
                    found = emptyList()
                    notice = "Subscribed to ${feed.title}. It appears here with the next sync."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = explain(e)
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) { if (initialAddress.isNotBlank()) find() }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("A blog's address or its feed's address.", style = MaterialTheme.typography.bodyMedium)
        if (sharingHint) {
            Text("The easier way: in your browser, share any page of the blog and choose Rex.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("sharingHint"))
        }
        OutlinedTextField(
            value = address,
            onValueChange = { address = it; error = null },
            label = { Text("Address") },
            placeholder = { Text("example.com") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { find() }),
            modifier = Modifier.fillMaxWidth().testTag("addBlogAddress"),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { find() }, enabled = !busy && address.isNotBlank(), modifier = Modifier.testTag("addBlogFind")) {
                Text("Find")
            }
            if (busy) CircularProgressIndicator(Modifier.padding(4.dp))
        }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("addBlogError"))
        }
        notice?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("addBlogNotice")) }
        followed?.let { blog ->
            Column(Modifier.fillMaxWidth().testTag("followed"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(blog.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                YouFollowThis(onOpen = { onOpenBlog(blog.id) }, tag = "openFollowed")
                // A site can have more than one feed, and this may be another of them
                TextButton(onClick = { find(otherFeeds = true) }, modifier = Modifier.testTag("otherFeeds")) {
                    Text("Look for other feeds here")
                }
            }
        }
        if (found.size > 1) {
            Text("This site has ${found.size} feeds. Pick one.", style = MaterialTheme.typography.bodyMedium)
        }
        if (found.isNotEmpty() && categories.size > 1) {
            CategoryPicker(categories, category) { category = it }
        }
        found.forEachIndexed { i, feed ->
            if (i > 0) HorizontalDivider()
            val existing = remember(feed.url) { rex.followedFeed(feed.url) }
            Column(Modifier.fillMaxWidth().testTag("foundFeed-$i"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(feed.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(feed.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val newest = feed.newest
                if (feed.feed != null) Text(
                    if (newest == null) "No posts yet" else buildString {
                        append("Newest: ")
                        append(newest.title.ifBlank { "(untitled)" })
                        newest.published?.let { append(" · ").append(ageLabel(now, it)) }
                    },
                    style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (existing != null) {
                    YouFollowThis(onOpen = { onOpenBlog(existing.id) }, tag = "openFollowed-$i")
                } else {
                    Button(onClick = { subscribe(feed) }, enabled = !busy, modifier = Modifier.testTag("subscribe-$i")) {
                        Text("Subscribe")
                    }
                }
            }
        }
    }
}

/** Which of Miniflux's categories the new blog goes in; its first unless another is picked. */
@Composable
private fun CategoryPicker(categories: List<RemoteCategory>, chosen: RemoteCategory?, onChoose: (RemoteCategory) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 10.dp).testTag("addBlogCategory"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Category in Miniflux", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(chosen?.title.orEmpty(), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("addBlogCategoryValue"))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            categories.forEach { c ->
                DropdownMenuItem(
                    text = { Text(c.title) },
                    onClick = { open = false; onChoose(c) },
                    modifier = Modifier.testTag("addBlogCategory-${c.id}"),
                )
            }
        }
    }
}

@Composable
private fun YouFollowThis(onOpen: () -> Unit, tag: String) {
    Text("You follow this blog", style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(onClick = onOpen, modifier = Modifier.testTag(tag)) { Text("Open its page") }
}
