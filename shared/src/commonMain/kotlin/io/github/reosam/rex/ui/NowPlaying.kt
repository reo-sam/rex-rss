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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.zIndex
import io.github.reosam.rex.data.QueuedPost
import kotlin.math.roundToInt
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

/**
 * The Listen next queue (M7 Part 3), from a long press on the now-playing bar or the reader's Listen button:
 * the post playing, then the queued posts in the order they will play. Each queued post can be removed, or
 * dragged by its handle to another place; screen readers offer Move up and Move down instead of dragging.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListenQueueSheet(rex: RexApp, onDismiss: () -> Unit) {
    val now by rex.listening.now.collectAsState()
    val queue by rex.listenQueue.collectAsState()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("listenQueue"),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
            Text("Listen next", style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            now?.takeIf { it.entryId != SAMPLE_ENTRY }?.let { playing ->
                Text("Playing: ${playing.title.ifBlank { "(untitled)" }}", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("queuePlaying"))
            }
            if (queue.isEmpty()) {
                Text("Nothing queued. Long-press a post and choose Listen next to add it here.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("queueEmpty"))
            }
            QueueList(queue, onMove = rex::moveInQueue, onRemove = rex::removeFromQueue)
        }
    }
}

/** The queued posts, each with a drag handle and a remove button. */
@Composable
private fun QueueList(queue: List<QueuedPost>, onMove: (Int, Int) -> Unit, onRemove: (Long) -> Unit) {
    var dragging by remember { mutableStateOf<Long?>(null) }
    var offset by remember { mutableStateOf(0f) }
    var rowHeight by remember { mutableStateOf(1) }
    Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
        queue.forEachIndexed { index, post ->
            val dragged = dragging == post.entryId
            val currentIndex by rememberUpdatedState(index)
            Row(
                Modifier.fillMaxWidth()
                    .onSizeChanged { if (it.height > 0) rowHeight = it.height }
                    .zIndex(if (dragged) 1f else 0f)
                    .graphicsLayer { translationY = if (dragged) offset else 0f }
                    .testTag("queued-${post.entryId}")
                    .semantics(mergeDescendants = true) {
                        customActions = buildList {
                            if (index > 0) add(CustomAccessibilityAction("Move up") { onMove(index, index - 1); true })
                            if (index < queue.lastIndex) add(CustomAccessibilityAction("Move down") { onMove(index, index + 1); true })
                        }
                    }
                    .padding(start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(48.dp)
                        .pointerInput(post.entryId) {
                            detectDragGestures(
                                onDragStart = { dragging = post.entryId; offset = 0f },
                                onDragEnd = {
                                    val to = (currentIndex + (offset / rowHeight).roundToInt()).coerceIn(0, queue.lastIndex)
                                    if (to != currentIndex) onMove(currentIndex, to)
                                    dragging = null; offset = 0f
                                },
                                onDragCancel = { dragging = null; offset = 0f },
                                onDrag = { change, amount -> change.consume(); offset += amount.y },
                            )
                        }
                        .testTag("queueHandle-${post.entryId}"),
                    contentAlignment = Alignment.Center,
                ) { Icon(RexIcons.DragHandle, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(post.title.ifBlank { "(untitled)" }, style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(post.blogTitle, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(
                    onClick = { onRemove(post.entryId) },
                    modifier = Modifier.testTag("queueRemove-${post.entryId}").semantics { contentDescription = "Remove from Listen next" },
                ) { Icon(RexIcons.Close, contentDescription = null) }
            }
        }
    }
}
