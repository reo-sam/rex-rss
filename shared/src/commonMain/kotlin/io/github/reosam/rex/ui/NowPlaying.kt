package io.github.reosam.rex.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.listen.ListenControls
import io.github.reosam.rex.listen.SAMPLE_ENTRY

/**
 * The now-playing bar (M7 Part 3): while a post is read aloud, a slim bar at the foot of Home, the blog page,
 * Digest and Search with its title and play or pause. Tapping it opens the post; a long press shows the
 * Listen next queue. Nothing shows while nothing plays.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NowPlayingBar(
    rex: RexApp,
    listen: ListenControls,
    onOpen: (entryId: Long) -> Unit,
    onQueue: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val now by rex.listening.now.collectAsState()
    val playing = now ?: return
    Surface(
        modifier = modifier.fillMaxWidth().testTag("nowPlaying"),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) { Column {
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth()
                .combinedClickable(
                    onClick = { if (playing.entryId != SAMPLE_ENTRY) onOpen(playing.entryId) },
                    onClickLabel = "Open the post",
                    onLongClick = onQueue,
                    onLongClickLabel = if (onQueue != null) "Listen next queue" else null,
                )
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                playing.title.ifBlank { "(untitled)" },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).testTag("nowPlayingTitle"),
            )
            val label = if (playing.playing) "Pause" else "Play"
            IconButton(
                onClick = { listen.setPlaying(!playing.playing) },
                modifier = Modifier.testTag("nowPlayingToggle").semantics { contentDescription = label },
            ) { Icon(if (playing.playing) RexIcons.Pause else RexIcons.Play, contentDescription = null) }
        }
    } }
}
