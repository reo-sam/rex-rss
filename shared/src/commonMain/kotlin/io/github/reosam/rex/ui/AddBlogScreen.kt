package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Phone-only mode's "Add a blog": one field for a feed or site address. The feeds found are shown with
 * their newest post, and the person picks one to subscribe to. [onAdded] gets the new blog's id.
 */
@Composable
fun AddBlogScreen(rex: RexApp, onAdded: (Long) -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<FoundFeed>>(emptyList()) }
    val now = remember { rex.now() }

    fun find() {
        if (busy || address.isBlank()) return
        busy = true; error = null; found = emptyList()
        scope.launch {
            try {
                found = rex.findFeeds(address)
            } catch (e: CancellationException) {
                throw e
            } catch (e: DiscoveryException) {
                error = e.message
            } catch (e: Exception) {
                error = "Couldn't look up that address."
            } finally {
                busy = false
            }
        }
    }

    fun subscribe(feed: FoundFeed) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                onAdded(rex.addBlog(feed))
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("A blog's address or its feed's address.", style = MaterialTheme.typography.bodyMedium)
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
        if (found.size > 1) {
            Text("This site has ${found.size} feeds. Pick one.", style = MaterialTheme.typography.bodyMedium)
        }
        found.forEachIndexed { i, feed ->
            if (i > 0) HorizontalDivider()
            val existing = remember(feed.url) { rex.subscribedAt(feed.url) }
            Column(Modifier.fillMaxWidth().testTag("foundFeed-$i"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(feed.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(feed.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val newest = feed.newest
                Text(
                    if (newest == null) "No posts yet" else buildString {
                        append("Newest: ")
                        append(newest.title.ifBlank { "(untitled)" })
                        newest.published?.let { append(" · ").append(ageLabel(now, it)) }
                    },
                    style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (existing != null) {
                    Text("Already subscribed.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Button(onClick = { subscribe(feed) }, enabled = !busy, modifier = Modifier.testTag("subscribe-$i")) {
                        Text("Subscribe")
                    }
                }
            }
        }
    }
}
