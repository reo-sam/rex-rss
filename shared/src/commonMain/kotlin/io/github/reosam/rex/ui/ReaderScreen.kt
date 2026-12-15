package io.github.reosam.rex.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.ReaderPost
import kotlin.time.Instant

/** Everything the platform's post view needs. */
class PostBodyState(
    val post: ReaderPost,
    val html: String,
    val dark: Boolean,
    /** Where the reader left off, 0 to 1; null the first time. */
    val initialFraction: Double?,
    val savePosition: (Double) -> Unit,
    val openLink: (String) -> Unit,
)

/** The post itself: a WebView on Android, an "Open in browser" offer on desktop for M1. */
@Composable
expect fun PostBody(state: PostBodyState, modifier: Modifier = Modifier)

fun bylineFor(post: ReaderPost): String {
    val date = if (post.published > 0) Instant.fromEpochMilliseconds(post.published).toString().take(10) else ""
    return listOf(post.feedTitle, post.author, date).filter { it.isNotBlank() }.distinct().joinToString(" · ")
}

@Composable
fun ReaderScreen(
    rex: RexApp,
    entryId: Long,
    platform: RexPlatform,
    onOpenBlog: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val post = remember(entryId) { rex.repo.post(entryId) }
    if (post == null) {
        Box(modifier.fillMaxSize().padding(24.dp)) { Text("This post isn't on this device.") }
        return
    }
    var read by remember(entryId) { mutableStateOf(true) }
    // Opening a post marks it read; the change goes through the outbox
    LaunchedEffect(entryId) {
        rex.repo.setRead(entryId, true)
        platform.pushStatusSoon()
    }
    val dark = isSystemInDarkTheme()
    val state = remember(entryId, dark) {
        PostBodyState(
            post = post,
            html = readerHtml(post, if (dark) DarkReaderColors else LightReaderColors, bylineFor(post)),
            dark = dark,
            initialFraction = rex.repo.position(entryId),
            savePosition = { rex.repo.savePosition(entryId, it) },
            openLink = platform::openUrl,
        )
    }
    Column(modifier.fillMaxSize()) {
        PostBody(state, Modifier.weight(1f).fillMaxWidth())
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = { onOpenBlog(post.feedId) }) { Text(post.feedTitle.ifBlank { "Blog" }, maxLines = 1) }
            Row {
                TextButton(
                    onClick = {
                        read = !read
                        rex.repo.setRead(entryId, read)
                        platform.pushStatusSoon()
                    },
                    modifier = Modifier.testTag("toggleRead"),
                ) { Text(if (read) "Mark unread" else "Mark read") }
                if (post.url.isNotBlank()) {
                    TextButton(onClick = { platform.openUrl(post.url) }, modifier = Modifier.testTag("openOriginal")) {
                        Text("Open original")
                    }
                }
            }
        }
    }
}
